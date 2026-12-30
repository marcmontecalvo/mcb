package com.vulpine.mcb.core.orders;

import static com.vulpine.mcb.core.orders.ArgumentsTest.json;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OrderDeskTest {
    static final Actor OWNER = new Actor("chat", "Owner", "u-1", List.of(9.5, 64.0, 9.5));
    static final Actor KID = new Actor("command", "Kid", "u-2", null);

    final FakeWorld world = new FakeWorld();
    final List<String> broke = new ArrayList<>();
    Authority who = new Authority(false, Set.of("u-1"));
    double now = 1_000;
    int made;
    final OrderDesk desk = new OrderDesk(world, new JobPlansTest.Shelf(), () -> who, () -> "j-" + ++made, () -> now, (what, error) -> broke.add(what));

    JsonObject call(Actor from, String intent, String args) { return desk.call(from, "MCBot", intent, json(args), null); }

    JsonObject ok(Actor from, String intent, String args) {
        var reply = call(from, intent, args);
        assertTrue(Json.yes(reply, "ok"), reply.toString());
        return Json.object(reply, "result");
    }

    String no(Actor from, String intent, String args) {
        var reply = call(from, intent, args);
        assertFalse(Json.yes(reply, "ok"), reply.toString());
        return Json.text(reply, "error");
    }

    /** One look at the jobs. */
    void look() { for (int i = 0; i < 5; i++) desk.tick(); }

    String gather(String when) { return Json.text(Json.object(ok(OWNER, "gather", "{'item':'dirt','count':4,'when':'" + when + "'}"), "job"), "id"); }

    JsonObject job(String id) { return Json.object(ok(Actor.API, "job_status", "{'job_id':'" + id + "'}"), "job"); }

    String state(String id) { return Json.text(job(id), "state"); }

    String explained() { return Json.text(ok(KID, "status", "{}"), "explanation"); }

    // ---- who may

    @Test
    void aStrangerOnlyLooks() {
        for (String intent : List.of("goto", "stop", "say", "defense", "tactic", "job_status", "remember_place"))
            assertEquals("Not allowed: Kid may not use " + intent + "; ask the bot's owner", no(KID, intent, "{}"));
        ok(KID, "status", "{}");
        ok(KID, "list_places", "{}");
        assertEquals("Not allowed: MCBot2 may not use stop; ask the bot's owner", no(new Actor("bot", "MCBot2", null, null), "stop", "{}"));
        assertTrue(world.did.isEmpty() && world.started.isEmpty());
        assertTrue(no(KID, "dance", "{}").startsWith("Unknown intent"));
    }

    @Test
    void hittingAPlayerTakesSomebodyTheConfigNames() {
        who = Authority.EVERYONE;
        ok(KID, "attack", "{'mob':'zombie'}");
        assertEquals("Not allowed: Kid may not attack a player; only the bot's owner or an allowlisted player may", no(KID, "attack", "{'player':'Owner'}"));
        ok(Actor.API, "attack", "{'player':'Kid'}");
        who = new Authority(false, Set.of("u-1"));
        ok(OWNER, "attack", "{'player':'Owner'}"); // whoever they name
        assertEquals("The bot cannot attack itself", no(OWNER, "attack", "{'player':'mcbot'}"));
    }

    @Test
    void onlyTheLabsOwnApiOrdersABossFight() {
        ok(Actor.API, "attack", "{'mob':'wither','boss':true}");
        assertTrue(Json.yes(world.started.getLast(), "boss"));
        ok(Actor.API, "attack", "{'mob':'wither','boss':false}");
        assertFalse(world.started.getLast().has("boss"));
        assertEquals("boss must be true or false", no(Actor.API, "attack", "{'mob':'wither','boss':'yes'}"));
        assertTrue(no(OWNER, "attack", "{'mob':'wither','boss':true}").contains("'boss'"));
        assertTrue(no(new Actor("mcp", null, null, null), "attack", "{'mob':'wither','boss':true}").contains("'boss'"));
    }

    // ---- a job from its order to its end

    @Test
    void aJobIsStartedAtOnceAndKeptOnRecord() {
        String id = gather("now");
        assertEquals(json("{'want':{'minecraft:dirt':4},'job_id':'j-1','kind':'gather','replace':true}"), world.started.getFirst());
        assertEquals("queued", state(id));
        assertEquals(json("{'item':'minecraft:dirt','count':4,'when':'now'}"), job(id).get("args"));
        world.job(id, "RUNNING", "{'phase':'gathering','have':{'minecraft:dirt':1},'plan':[{}]}");
        look();
        assertEquals("running", state(id));
        assertEquals("Running gather: gathering 1/4 (1 tasks).", explained());
        now += 3;
        world.job(id, "DONE", "{'phase':'done','have':{'minecraft:dirt':4},'plan':[{}]}");
        look();
        var over = job(id);
        assertEquals("succeeded", Json.text(over, "state"));
        assertEquals(3, Json.object(over, "result").get("gathered").getAsInt());
        assertEquals(1_003, over.get("finished_at").getAsDouble());
        assertEquals(List.of(id), world.told("job_queued"));
        assertEquals(List.of(id), world.told("job_started"));
        assertEquals(List.of(id, id), world.told("job_progress"));
        assertEquals(List.of(id), world.told("job_finished"));
        assertEquals(List.of("job_progress j-1", "job_progress j-1", "job_finished j-1"), world.news);
        look();
        assertEquals(1, world.told("job_finished").size());
        assertEquals("Idle at 0 64 0.", explained());
    }

    @Test
    void progressIsToldOnceASecondAndWhenTheStageTurns() {
        String id = gather("now");
        for (int have = 0; have < 4; have++) {
            world.job(id, "RUNNING", "{'phase':'gathering','have':{'minecraft:dirt':" + have + "}}");
            look();
            now += 0.4;
        }
        assertEquals(2, world.told("job_progress").size());
        assertEquals(3, Json.object(job(id), "progress").get("done").getAsInt());
        world.job(id, "RUNNING", "{'phase':'smelting','have':{'minecraft:dirt':3}}");
        look();
        assertEquals("smelting", Json.text(Json.object(world.last("job_progress"), "progress"), "stage"));
    }

    @Test
    void theOperatorsOwnJobsAreNoNewsInChat() {
        ok(Actor.API, "goto", "{'x':1,'y':64,'z':1}");
        world.job("j-1", "FAILED", "{'reason':'unreachable'}");
        look();
        assertTrue(world.news.isEmpty());
        assertEquals("I could not get to 1 64 1; I stopped at 0 64 0 (unreachable)", Json.text(job("j-1"), "error"));
        assertEquals("Idle at 0 64 0. Last failure: goto: I could not get to 1 64 1; I stopped at 0 64 0 (unreachable).", explained());
    }

    @Test
    void nextWaitsItsTurnAndNowTakesOver() {
        String first = gather("now"), second = gather("next");
        assertEquals("queue", Json.text(world.started.getLast(), "when"));
        assertFalse(world.started.getLast().has("replace"));
        look();
        assertEquals("running", state(first));
        assertEquals("queued", state(second));
        assertEquals(1, ok(KID, "status", "{}").getAsJsonArray("queue").size());
        String third = gather("now");
        assertEquals("replaced by " + third, Json.text(job(first), "error"));
        assertEquals("cancelled", state(second));
        look();
        assertEquals("running", state(third));
    }

    @Test
    void anOrderThatIsRefusedLeavesTheBotAtItsWork() {
        String id = gather("now");
        look();
        world.refusal = new IllegalStateException("bad_request: want");
        assertEquals("the gather was refused: want", no(OWNER, "gather", "{'item':'dirt','count':4}"));
        world.refusal = new IllegalStateException();
        assertEquals("the goto was refused: IllegalStateException", no(OWNER, "goto", "{'place':'home'}"));
        assertTrue(no(OWNER, "build", "{'template':'teleporter'}").startsWith("No build template called"));
        assertEquals("running", state(id));
        assertEquals(1, world.told("job_queued").size());
    }

    @Test
    void theSameKeyIsTheSameJob() {
        var first = desk.call(OWNER, "MCBot", "goto", json("{'place':'home'}"), "k");
        assertEquals(first, desk.call(OWNER, "mcbot", "goto", json("{'place':'away'}"), "k"));
        assertEquals(1, world.started.size());
        assertNotEquals(first, desk.call(OWNER, "MCBot", "goto", json("{'place':'home'}"), "other"));
        assertTrue(Json.text(desk.call(OWNER, "MCBot", "goto", json("{'place':'home'}"), ""), "error").startsWith("key must be"));
    }

    @Test
    void whatComesWhileTheBodyIsAwayWaitsForIt() {
        world.ready = false;
        String first = gather("now"), second = gather("next");
        look();
        assertTrue(world.started.isEmpty());
        world.ready = true;
        String third = gather("next"); // not ahead of the two
        look();
        assertEquals(List.of(first, second, third), world.started.stream().map(r -> Json.text(r, "job_id")).toList());
        world.ready = false;
        gather("now");
        world.ready = true;
        world.refusal = new IllegalArgumentException("bad_request: nope");
        look();
        assertEquals("the gather was refused: nope", Json.text(world.last("job_finished"), "error"));
        assertEquals("job_finished j-4", world.news.getLast());
    }

    @Test
    void aBotThatLeavesForGoodTakesItsOrdersAlong() {
        world.ready = false;
        String id = gather("now");
        desk.gone("mcbot");
        assertEquals("the bot left", Json.text(job(id), "error"));
    }

    @Test
    void aJobThatLostItsBodyDied() {
        String id = gather("now");
        world.job(id, "FAILED", "{'reason':'no_bodies'}");
        look();
        assertEquals("died", Json.text(job(id), "error"));
        String lost = gather("now");
        world.jobs.remove(lost);
        look();
        assertEquals("the mod lost track of the job", Json.text(job(lost), "error"));
    }

    @Test
    void aBuildSetAsideWaitsAndGoesOn() {
        ok(OWNER, "build", "{'template':'hut'}");
        look();
        world.job("j-1", "PARKED", "{}");
        look();
        assertEquals("running", state("j-1"));
        world.job("j-1", "DONE", "{'done':1}");
        look();
        assertEquals("succeeded", state("j-1"));
    }

    @Test
    void whatOnlyAPersonCanBringIsSaidAsTheBuildStarts() {
        var shelf = new JobPlansTest.Shelf();
        shelf.hut = json("{'materials':{'" + JobPlansTest.RELIC + "':2}}");
        var other = new OrderDesk(world, shelf, () -> who, () -> "b", () -> now, (what, error) -> broke.add(what));
        other.call(OWNER, "MCBot", "build", json("{'template':'hut'}"), null);
        assertTrue(world.spoken.isEmpty());
        other.tick();
        assertTrue(world.spoken.getFirst().startsWith("MCBot: The hut needs items I can't make: 2 stone \"Relic\"."));
    }

    @Test
    void aJobTheGameGaveIsOnRecordToo() {
        world.jobs.put("arena-1", Json.of("kind", "attack", "status", "RUNNING", "state", json("{'stage':'fight','kills':1}")));
        world.jobOf.put("MCBot", "arena-1");
        look();
        look();
        assertEquals("running", state("arena-1"));
        assertEquals("attack", Json.text(job("arena-1"), "intent"));
        assertEquals(1, world.told("job_queued").size());
        ok(OWNER, "stop", "{}");
        assertEquals(1, Json.object(job("arena-1"), "result").get("kills").getAsInt());
    }

    @Test
    void aJobsOwnLogLevelEndsWithIt() {
        ok(OWNER, "goto", "{'place':'home','log':'lab'}");
        look();
        assertEquals("lab", world.level);
        world.job("j-1", "DONE", "{}");
        look();
        assertEquals("live", world.level);
        assertEquals(json("{'level':'lab'}"), ok(OWNER, "log_level", "{'level':'lab'}"));
    }

    // ---- stop

    @Test
    void aStopEndsTheJobAndTheQueue() {
        String first = Json.text(Json.object(ok(OWNER, "attack", "{'mob':'cow'}"), "job"), "id"), second = gather("next");
        world.job(first, "RUNNING", "{'kills':2}");
        look();
        assertEquals(json("{'stopped':'j-1','cancelled':['j-2']}"), ok(OWNER, "stop", "{}"));
        assertEquals(List.of("halt MCBot"), world.did);
        assertEquals(2, Json.object(job(first), "result").get("kills").getAsInt());
        assertEquals("stopped", Json.text(job(second), "error"));
        assertEquals(json("{'stopped':null,'cancelled':[]}"), ok(OWNER, "stop", "{}"));
    }

    @Test
    void aStopInAFightRestsTheGuard() {
        world.guarding = new World.Guarding("a zombie", false, false, 0);
        ok(OWNER, "stop", "{}");
        assertEquals(List.of("halt MCBot", "rest MCBot"), world.did);
    }

    @Test
    void aJobEndedInTheGameReadsAsStopped() {
        String id = gather("now");
        world.job(id, "CANCELLED", "{}");
        look();
        assertEquals("cancelled", state(id));
        assertEquals("stopped", Json.text(job(id), "error"));
    }

    // ---- what the guard does

    @Test
    void theBotSaysWhyItLeavesItsJob() {
        String id = gather("now");
        world.job(id, "RUNNING", "{'phase':'gathering'}");
        look();
        desk.guard("MCBot", "defense", json("{'reason':'a zombie is near'}"));
        assertEquals("defending", Json.text(Json.object(job(id), "progress"), "stage"));
        look();
        assertEquals("defending", Json.text(Json.object(job(id), "progress"), "stage"), "the job stands still meanwhile");
        desk.guard("MCBot", "defense_end", json("{}"));
        look();
        assertEquals("gathering", Json.text(Json.object(job(id), "progress"), "stage"));
        desk.guard("MCBot", "sleep", json("{}"));
        desk.guard("MCBot", "sleep_end", json("{}"));
        desk.guard("MCBot", "chore_end", json("{'title':'Kelp farm','outcome':'took out 9 kelp'}"));
        desk.guard("MCBot", "chore_end", json("{'title':'Kelp farm','outcome':''}"));
        desk.guard("MCBot", "defense_step", json("{}"));
        assertEquals(List.of("MCBot: A zombie is near.", "MCBot: Going to bed.", "MCBot: Kelp farm: took out 9 kelp."), world.spoken);
        world.at.clear();
        desk.guard("MCBot", "sleep", json("{}")); // nobody hears it
        assertTrue(broke.isEmpty());
    }

    // ---- what it says of itself

    @Test
    void whatItIsDoingIsOneLine() {
        gather("now");
        world.job("j-1", "RUNNING", "{'phase':'gathering','have':{'minecraft:dirt':1}}");
        look();
        now += 30;
        assertEquals("Stalled on gather (gathering 1/4), no progress for 30s; no failure reported.", explained());
        world.at.put("MCBot", List.of(5.5, 64.0, 0.5));
        look();
        assertTrue(explained().startsWith("Running gather"), "it walks");
        world.guarding = new World.Guarding("a zombie", false, false, 0);
        assertEquals("Defending: a zombie (gather paused).", explained());
        world.guarding = new World.Guarding(null, true, false, 0);
        assertEquals("Sleeping in a bed until morning (gather paused).", explained());
        desk.guard("MCBot", "chore", json("{'title':'Kelp farm'}"));
        world.guarding = new World.Guarding(null, false, true, 0);
        assertEquals("Looking after the farm: Kelp farm.", explained());
        world.at.clear();
        assertEquals("My body is not in the world right now.", explained());
    }

    @Test
    void standingStillIsTheJobOfAnEscort() {
        ok(OWNER, "follow", "{'player':'Owner'}");
        world.job("j-1", "RUNNING", "{'stage':'waiting','detail':'near Owner'}");
        look();
        now += 300;
        assertEquals("Running follow: waiting (near Owner).", explained());
    }

    @Test
    void somethingToBringIsGatheredAndHandedOver() {
        ok(OWNER, "gather", "{'item':'dirt','count':4,'bring':true}");
        assertEquals(List.of("gather", "give"), world.started.stream().map(job -> Json.text(job, "kind")).toList());
        assertEquals("queue", Json.text(world.started.getLast(), "when"));
        assertEquals("Owner", Json.text(world.started.getLast(), "player"));
        assertEquals("bring needs a player who asks; give it to them with give", no(Actor.API, "gather", "{'item':'dirt','count':4,'bring':true}"));
        assertEquals("give needs a player", no(Actor.API, "give", "{'item':'dirt'}"));
        String key = "k";
        desk.call(OWNER, "MCBot", "gather", json("{'item':'dirt','count':4,'bring':true}"), key);
        desk.call(OWNER, "MCBot", "gather", json("{'item':'dirt','count':4,'bring':true}"), key);
        assertEquals(4, world.started.size());
    }

    @Test
    void handingOverSaysWhatWasGiven() {
        ok(OWNER, "give", "{'item':'dirt','count':4}");
        world.job("j-1", "DONE", "{'given':{'minecraft:dirt':3}}");
        look();
        assertEquals(json("{'player':'Owner','given':{'minecraft:dirt':3}}"), job("j-1").get("result"));
        ok(OWNER, "give", "{'item':'dirt'}");
        world.job("j-2", "FAILED", "{'reason':'nothing_to_give'}");
        look();
        assertEquals("I have no dirt to give", Json.text(job("j-2"), "error"));
    }

    @Test
    void puttingAwayIsADeliveryOfWhatItHolds() {
        world.base = json("{'h':[1,2,3]}").getAsJsonArray("h");
        world.spare = java.util.Map.of("minecraft:dirt", 12);
        ok(OWNER, "store", "{}");
        var job = world.started.getLast();
        assertEquals("gather", Json.text(job, "kind"));
        assertEquals(json("{'minecraft:dirt':12}"), job.get("want"));
        assertEquals(json("{'base':[1,2,3]}"), job.get("deliver"));
        world.job("j-1", "FAILED", "{'reason':'stuck'}");
        look();
        assertEquals("I could not put everything away (stuck)", Json.text(job("j-1"), "error"));
    }

    @Test
    void statusHoldsWhatAModelAsksFor() {
        assertEquals(Set.of("bot", "health", "food", "inventory", "job", "queue", "last_failure", "defense", "sleeping", "tactic", "explanation"), ok(KID, "status", "{}").keySet());
    }

    // ---- the rest

    @Test
    void theInstantOnesGoStraightToTheGame() {
        assertEquals(json("{'said':'hi','to':'Kid'}"), ok(OWNER, "say", "{'text':'hi','to':'Kid'}"));
        assertEquals("bot_said", Json.text(world.events.getLast(), "type"));
        ok(OWNER, "tactic", "{}");
        ok(OWNER, "tactic", "{'mode':'split'}");
        ok(OWNER, "defense", "{'floor_hearts':4}");
        assertEquals(List.of("tactic {\"mode\":\"split\"} by Owner", "defense {\"floor_health\":8}"), world.did);
        assertEquals("base", Json.text(Json.object(ok(OWNER, "remember_place", "{'name':'base'}"), "place"), "name"));
        ok(OWNER, "team_status", "{}");
        assertEquals("No job j-9", no(OWNER, "job_status", "{'job_id':'j-9'}"));
        world.at.clear();
        for (String intent : List.of("list_places", "defense", "log_level")) assertEquals("The bot is not in the world right now", no(OWNER, intent, "{}"));
    }

    @Test
    void aFaultInHereIsLoggedAndAnswered() {
        world.jobOf.put("MCBot", "odd");
        world.jobs.put("odd", new JsonObject());
        world.jobs.put("j-1", null);
        who = null;
        assertEquals("Internal error: NullPointerException", no(OWNER, "goto", "{}"));
        assertEquals(List.of("goto for MCBot"), broke);
        gatherBroken();
    }

    private void gatherBroken() {
        who = Authority.EVERYONE;
        String id = gather("now");
        world.job(id, "DONE", "{'have':{'minecraft:dirt':'many'}}");
        look();
        assertEquals("job " + id, broke.getLast());
    }

    @Test
    void oldRecordsAreLetGo() {
        for (int i = 0; i < OrderDesk.KEEP + 3; i++) desk.call(OWNER, "MCBot", "goto", json("{'place':'home'}"), "k" + i);
        assertEquals("No job j-1", no(OWNER, "job_status", "{'job_id':'j-1'}"));
        assertEquals("cancelled", state("j-3"));
    }

    // ---- a team's own words

    private JsonObject teamSay(String... sides) {
        world.teams.clear();
        for (String side : sides) world.teams.put(side.substring(0, side.indexOf(':')), List.of(side.substring(side.indexOf(':') + 1).split(",")));
        world.spoken.clear();
        return ok(OWNER, "team_say", "{'text':'go'}");
    }

    @Test
    void whatIsSaidToATeamStaysInIt() {
        world.bots.add("MCBot2");
        assertEquals(json("{'said':'go','team':'red','delivered_to':['MCBot2','Kid']}"), teamSay("red:mcbot,MCBot2,Kid", "blue:Owner"));
        assertEquals(List.of("MCBot>Kid: [red] go"), world.spoken);
        assertEquals("red/MCBot: go", world.did.getLast());
        assertEquals(json("{'name':'MCBot','team':'red','text':'go','heard':['MCBot2']}"), world.last("team_said"));
        teamSay("red:MCBot", "blue:Owner");
        assertTrue(world.spoken.isEmpty(), "the other side has a person");
        teamSay("red:MCBot", "blue:MCBot2");
        assertEquals(List.of("MCBot: [red] go"), world.spoken, "nobody plays, whoever watches can follow");
        teamSay("red:MCBot,Kid");
        assertEquals(List.of("MCBot: go"), world.spoken, "one side only");
        assertEquals(json("{'said':'go','team':null,'delivered_to':['public']}"), teamSay("blue:Owner"));
    }

    // ---- several bots on one build

    private void crew() {
        world.bots.addAll(List.of("Bob", "Carol"));
        world.at.put("Bob", List.of(5.5, 64.0, 5.5));
        world.at.put("Carol", List.of(6.5, 64.0, 5.5));
    }

    private JsonObject help(String bot, String args) { return desk.call(OWNER, bot, "help", json(args), null); }

    private void builds(String id, String parts) {
        world.jobs.put(id, Json.of("kind", "build", "status", "RUNNING", "state", json("{'phase':'structure','done':3,'total':9,'parts':" + parts + "}")));
    }

    @Test
    void aBotHelpsWithTheBuildOfAnother() {
        crew();
        assertEquals("Nobody is building anything", Json.text(help("Bob", "{}"), "error"));
        String id = Json.text(Json.object(ok(OWNER, "build", "{'template':'hut'}"), "job"), "id");
        assertEquals("MCBot is not building anything", Json.text(help("Bob", "{'whose':'mcbot'}"), "error"), "it has not begun");
        builds(id, "{'body-MCBot':'the south side','body-Bob':'the roof'}");
        assertEquals("No bot Dave; here: MCBot, Bob, Carol", Json.text(help("Bob", "{'whose':'Dave'}"), "error"));
        assertEquals("part must be one of north, south, east, west, upstairs, downstairs, roof, anywhere", Json.text(help("Bob", "{'part':'cellar'}"), "error"));

        var reply = help("Bob", "{'whose':'mcbot','part':'roof'}");
        assertTrue(Json.yes(reply, "ok"), reply.toString());
        String mine = Json.text(Json.object(Json.object(reply, "result"), "job"), "id");
        assertNotEquals(id, mine, "each bot has a record of its own");
        assertEquals("join Bob " + id + " roof", world.did.getLast());
        look();
        assertEquals("running", state(mine));
        assertEquals("the roof", Json.text(Json.object(job(mine), "progress"), "part"));
        assertEquals("the south side", Json.text(Json.object(job(id), "progress"), "part"));
        assertEquals("Running help: structure 3/9 (the roof).", Json.text(Json.object(desk.call(KID, "Bob", "status", json("{}"), null), "result"), "explanation"));

        var again = help("Bob", "{'part':'anywhere'}");
        assertEquals(mine, Json.text(Json.object(Json.object(again, "result"), "job"), "id"), "another part of the same build is no other job");
        assertEquals("join Bob " + id + " null", world.did.getLast());

        world.job(id, "DONE", "{'phase':'done','done':9,'total':9}");
        look();
        assertEquals("succeeded", state(mine));
        assertEquals("succeeded", state(id));
        assertFalse(Json.yes(job(mine), "lead"), "the one that was told to build says so");
    }

    @Test
    void aBuildIsGivenToSeveralAtOnce() {
        crew();
        String id = Json.text(Json.object(ok(OWNER, "build", "{'template':'hut','part':'north','helpers':['all']}"), "job"), "id");
        builds(id, "{}");
        look();
        assertTrue(world.did.containsAll(List.of("join MCBot " + id + " north", "join Bob " + id + " null", "join Carol " + id + " null")), world.did.toString());
        assertEquals(id, world.jobOf("Carol"));
        assertEquals("helpers must be a list of bot names", no(OWNER, "build", "{'template':'hut','helpers':'Bob'}"));
    }

    @Test
    void theMaterialsAreInTheChestsThePlayerStandsBy() {
        assertEquals("I see no chest within 16 blocks of you", no(OWNER, "build", "{'template':'hut','chests':true}"));
        assertTrue(world.started.isEmpty());
        world.chests = json("{'c':[[5,64,5],[6,64,5]]}").getAsJsonArray("c");
        ok(OWNER, "build", "{'template':'hut','chests':true}");
        assertEquals(world.chests, world.started.getLast().get("supply_chests"));
        assertTrue(Json.yes(world.started.getLast(), "chests_here"), "and in those that come to stand here later");
        ok(OWNER, "build", "{'template':'hut','chests':false}");
        assertFalse(world.started.getLast().has("supply_chests"), "nobody's chests are emptied without a word");
        assertFalse(world.started.getLast().has("chests_here"));
        assertEquals("chests must be true or false", no(OWNER, "build", "{'template':'hut','chests':'yes'}"));
    }

    @Test
    void whatIsToBePutAwayGoesToTheBase() {
        assertEquals("I have no base here. Stand where it is to be and name it: /mcb remember base", no(OWNER, "gather", "{'item':'dirt','count':4,'store':true}"));
        assertTrue(world.started.isEmpty());
        world.base = json("{'c':[5,64,-5]}").getAsJsonArray("c");
        ok(OWNER, "gather", "{'item':'dirt','count':4,'store':true}");
        assertEquals(json("{'base':[5,64,-5]}"), world.started.getLast().get("deliver"));
        ok(OWNER, "gather", "{'item':'dirt','count':4,'store':false}");
        assertFalse(world.started.getLast().has("deliver"), "a bot keeps what nobody told it to put away");
        assertEquals("store must be true or false", no(OWNER, "gather", "{'item':'dirt','count':4,'store':1}"));
    }

    @Test
    void whenTheFirstBotIsStoppedTheOthersGoOnAndOneTellsTheEnd() {
        crew();
        String id = Json.text(Json.object(ok(OWNER, "build", "{'template':'hut','helpers':['bob','carol']}"), "job"), "id");
        builds(id, "{}");
        look();
        ok(OWNER, "stop", "{}");
        world.jobOf.remove("MCBot");
        look();
        assertEquals("cancelled", state(id));
        world.job(id, "DONE", "{'phase':'done','done':9,'total':9}");
        look();
        var leads = world.events.stream().filter(e -> "job_finished".equals(Json.text(e, "type"))).map(e -> Json.object(e, "job"))
            .filter(j -> "succeeded".equals(Json.text(j, "state"))).map(j -> Json.yes(j, "lead")).toList();
        assertEquals(List.of(false, true), leads, "one of them, once all are through");
    }

    @Test
    void aBotTheBuildLetsGoIsOffIt() {
        crew();
        String id = Json.text(Json.object(ok(OWNER, "build", "{'template':'hut','helpers':['Bob']}"), "job"), "id");
        builds(id, "{}");
        look();
        world.jobOf.remove("Bob");
        look();
        assertEquals(id, world.jobOf("MCBot"));
        assertTrue(world.told("job_finished").isEmpty(), "it may only have died: it comes back");
        for (int i = 0; i < 25; i++) look();
        assertEquals("I am off the build; the others go on", Json.text(world.last("job_finished"), "error"));
        assertEquals("running", state(id));
    }
}
