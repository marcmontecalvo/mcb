package com.vulpine.mcb.core.orders;

import static com.vulpine.mcb.core.orders.ArgumentsTest.json;
import static com.vulpine.mcb.core.orders.OrderDeskTest.KID;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CommandsTest {
    static final Actor OWNER = new Actor("command", "Owner", "u-1", null);

    final FakeWorld world = new FakeWorld();
    int made;
    final OrderDesk desk = new OrderDesk(world, new JobPlansTest.Shelf(), () -> new Authority(false, Set.of("u-1")), () -> "j-" + ++made, () -> 0,
            (what, error) -> fail(what, error));
    final Commands commands = new Commands(desk, world);

    String run(String sub, String given) { return commands.run(OWNER, sub, json(given)); }

    @Test
    void anOrderIsAnsweredWithItsJob() {
        assertEquals("Started job j-1: goto 10 64 -5", run("goto", "{'x':10,'y':64,'z':-5}"));
        assertEquals("Started job j-2: gather 16 oak_log", run("gather", "{'item':'oak_log','count':16}"));
        assertEquals("Can't do that: I have no base here. Stand where it is to be and name it: /mcb remember base", run("gather", "{'item':'dirt','count':16,'store':true}"));
        assertEquals("Started job j-3: build hut", run("build", "{'name':'hut'}"));
        assertEquals("Started job j-4: open iron_door", run("device", "{'name':'iron_door','action':'open'}"));
        assertEquals("command", Json.text(Json.object(world.last("job_queued"), "actor"), "source"));
    }

    @Test
    void whatIsNotDoneSaysWhy() {
        assertTrue(run("build", "{'name':'castle'}").startsWith("Can't do that: No build template called 'castle'"));
        assertEquals("Can't do that: Not allowed: Kid may not use goto; ask the bot's owner", commands.run(KID, "goto", json("{'x':1,'y':2,'z':3}")));
        assertEquals("Unknown command.", run("dance", "{}"));
        world.bots.clear();
        for (String sub : List.of("status", "goto", "stop")) assertEquals("Can't do that: no companion is here", run(sub, "{}"));
    }

    @Test
    void statusIsOpenToEverybody() { assertEquals("Idle at 0 64 0. Health 20/20, food 18/20.", commands.run(KID, "status", json("{}"))); }

    @Test
    void anAttackTakesOneWord() {
        assertEquals("Started job j-1: attack Kid with bow", run("attack", "{'target':'kid','weapon':'bow'}"));
        assertEquals("Kid", Json.text(Json.object(world.started.getLast(), "target"), "player"));
        assertEquals("Started job j-2: attack the nearest hostile", run("attack", "{'target':'Hostile'}"));
        assertEquals("Started job j-3: attack every wave mob in the arena", run("attack", "{'target':'arena'}"));
        assertEquals("Started job j-4: attack zombie", run("attack", "{'target':'zombie'}"));
        assertEquals(json("{'mob':'minecraft:zombie'}"), world.started.getLast().get("target"));
        assertTrue(commands.run(KID, "attack", json("{'target':'Owner'}")).startsWith("Can't do that: Not allowed"));
    }

    @Test
    void theGuardsSettingsAreOneLine() {
        assertEquals("Defence: fall back below 3.5 hearts, threats within 12 blocks, allies within 32, base within 64.", run("defense", "{'floor_hearts':3.5}"));
        assertEquals("defense {\"floor_health\":7}", world.did.getLast());
        assertTrue(run("defense", "{'floor_hearts':2.2}").startsWith("Can't do that: floor_hearts"));
    }

    @Test
    void theOthersAreSentToTheBuildThatIsGoingOn() {
        world.bots.add("Moss");
        world.at.put("Moss", List.of(1.5, 64.0, 1.5));
        assertEquals("Can't do that: Nobody is building anything", run("join", "{'bot':'moss'}"));
        run("build", "{'name':'hut'}");
        world.jobs.put("j-1", Json.of("kind", "build", "status", "RUNNING", "state", json("{'phase':'site'}")));
        assertEquals("On the build: Moss (roof).", run("join", "{'bot':'moss','part':'roof'}"));
        assertEquals("On the build: MCBot, Moss.", run("join", "{'bot':'all'}"));
        assertTrue(run("join", "{'bot':'Moss','part':'cellar'}").startsWith("Can't do that: part must be one of"));
        assertEquals("Can't do that: no companion Reed; here: MCBot, Moss", run("join", "{'bot':'Reed'}"));
        assertTrue(commands.run(KID, "join", json("{'bot':'Moss'}")).startsWith("Can't do that: Not allowed"));
    }

    @Test
    void anybodyMayStopABot() {
        assertEquals("Stopped MCBot.", commands.run(KID, "stop", json("{}")));
        world.bots.add("Moss");
        assertEquals("Which companion? /mcb stop <MCBot|Moss> or /mcb stop all.", run("stop", "{}"));
        assertEquals("Stopped Moss.", run("stop", "{'bot':'moss'}"));
        assertEquals("Can't do that: no companion Reed; here: MCBot, Moss", run("stop", "{'bot':'Reed'}"));
        assertEquals("Stopped MCBot, Moss.", run("stop", "{'bot':'all'}"));
        assertEquals(List.of("halt MCBot", "halt Moss", "halt MCBot", "halt Moss"), world.did);
    }

    // ---- the everyday ones

    static final Actor THERE = new Actor("command", "Owner", "u-1", java.util.List.of(9.5, 64.0, 9.5));

    String here(String sub, String given) { return commands.run(THERE, sub, json(given)); }

    @Test
    void comeAndFollowAreAboutWhoeverAsks() {
        assertEquals("Started job j-1: come to you", here("come", "{}"));
        assertEquals(json("{'player':'Owner'}"), world.started.getLast().get("target"));
        assertEquals(json("{'h':[9,64,9]}").get("h"), world.started.getLast().get("hint"));
        assertEquals("Started job j-2: follow you", here("follow", "{}"));
        assertEquals("Started job j-3: follow Kid", here("follow", "{'player':'Kid'}"));
        assertEquals("Kid", Json.text(world.started.getLast(), "player"));
    }

    @Test
    void guardTakesNobodyAPlayerOrAPlace() {
        assertEquals("Started job j-1: guard you", here("guard", "{}"));
        assertEquals("Started job j-2: guard Kid", here("guard", "{'target':'kid'}"));
        assertEquals(json("{'player':'Kid'}"), world.started.getLast().get("target"));
        assertEquals("Started job j-3: guard gold farm", here("guard", "{'target':'Gold Farm'}"));
        assertEquals(json("{'place':'gold farm'}"), world.started.getLast().get("target"));
        assertEquals("Started job j-4: stay here", here("stay", "{}"));
        assertEquals(json("{'pos':[0,64,0]}"), world.started.getLast().get("target"));
    }

    @Test
    void gotoTakesAPlaceAPlayerOrCoordinates() {
        assertEquals("Started job j-1: goto home", here("goto", "{'target':'home'}"));
        assertEquals("Started job j-2: goto Kid", here("goto", "{'target':'kid'}"));
        assertEquals("Started job j-3: goto 1 64 -2", here("goto", "{'target':'1 64 -2'}"));
        assertEquals(json("{'pos':[1,64,-2]}"), world.started.getLast().get("target"));
        assertEquals("Started job j-4: goto home", here("home", "{}"));
    }

    @Test
    void placesAreNamedWhereThePlayerStands() {
        assertEquals("I'll remember this as gold farm (9 64 9).", here("remember", "{'name':'Gold Farm'}"));
        assertEquals("I forgot mine.", here("forget", "{'name':'mine'}"));
        assertEquals("Can't do that: I don't know a place called 'attic'", here("forget", "{'name':'attic'}"));
        assertEquals("I know no places yet. Name one with /mcb remember <name>.", commands.run(KID, "places", json("{}")));
        world.places = com.google.gson.JsonParser.parseString("[{'name':'base','position':[1,64,2],'dimension':'minecraft:overworld'},{'name':'fort','position':[3,70,4],'dimension':'minecraft:the_nether'}]").getAsJsonArray();
        assertEquals("Places: base (1 64 2), fort (3 70 4, the nether).", commands.run(KID, "places", json("{}")));
    }

    @Test
    void itemsAreHandedOverFetchedAndPutAway() {
        assertEquals("Started job j-1: give you 10 oak_log", here("give", "{'item':'oak_log','count':10}"));
        assertEquals("Started job j-2: give you all the oak_log", here("give", "{'item':'oak_log'}"));
        assertEquals("Started job j-3: fetch 5 dirt", here("fetch", "{'item':'dirt','count':5}"));
        assertEquals(List.of("gather", "give"), world.started.subList(2, 4).stream().map(job -> Json.text(job, "kind")).toList());
        assertEquals("Can't do that: I have no base here. Stand where it is to be and name it: /mcb remember base", here("store", "{}"));
        world.base = json("{'h':[1,2,3]}").getAsJsonArray("h");
        assertEquals("Can't do that: I carry nothing to put away", here("store", "{}"));
        world.spare = java.util.Map.of("minecraft:dirt", 12);
        assertEquals("Started job j-5: put everything away", here("store", "{}"));
        assertEquals("I carry 12 oak log, 3 torch.", here("inventory", "{}"));
    }

    @Test
    void aStoppedJobIsTakenUpAgain() {
        assertEquals("Can't do that: Nothing was stopped", here("resume", "{}"));
        here("come", "{}");
        here("stop", "{}");
        assertEquals("Going on: goto.", here("resume", "{}"));
    }

    @Test
    void anyBotCanBeMeant() {
        world.bots.add("Moss");
        world.at.put("Moss", List.of(1.5, 64.0, 1.5));
        assertEquals("Moss: Started job j-1: come to you", here("come", "{'companion':'moss'}"));
        assertEquals("Moss", world.jobOf.entrySet().iterator().next().getKey());
        assertEquals("MCBot: Started job j-2: follow you\nMoss: Started job j-3: follow you", here("follow", "{'companion':'all'}"));
        assertEquals("Can't do that: no companion Reed; here: MCBot, Moss", here("come", "{'companion':'Reed'}"));
        assertEquals("Stopped Moss.", here("stop", "{'companion':'Moss'}"));
    }

    @Test
    void helpNamesTheCommands() {
        String help = commands.run(KID, "help", json("{}"));
        for (String word : List.of("come", "follow", "stay", "guard", "goto", "home", "give", "fetch", "gather", "store", "build", "stop", "resume", "status", "ask"))
            assertTrue(help.contains(word), word);
    }
}
