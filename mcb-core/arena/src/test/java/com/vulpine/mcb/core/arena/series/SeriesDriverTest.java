package com.vulpine.mcb.core.arena.series;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SeriesDriverTest {
    private static final String WAVES = "'match':{'name':'pit','mode':'waves','waves':[{}],'participants':['MCBot']}";

    private final FakeField field = new FakeField();
    private SeriesDriver driver;

    @BeforeEach
    void people() {
        field.bot("MCBot");
        field.match = running("[{'name':'MCBot','alive':true}]");
    }

    private static JsonObject running(String participants) {
        return SeriesSpecTest.json("{'mode':'waves','state':'running','ticks':0,'wave_index':0,'waves':2,'participants':" + participants + "}");
    }

    private void series(String fields) { driver = new SeriesDriver(SeriesSpecTest.spec("{'id':'s1'," + fields + "}"), field); }

    private void ticks(int n) { for (int i = 0; i < n; i++) driver.tick(); }

    private void seconds(int n) { ticks(n * 20); }

    private JsonObject status() { return driver.status(0, 0); }

    private String state() { return status().get("state").getAsString(); }

    private List<JsonObject> rows() {
        var out = new ArrayList<JsonObject>();
        status().getAsJsonArray("rows").forEach(r -> out.add(r.getAsJsonObject()));
        return out;
    }

    private List<String> notes() {
        var out = new ArrayList<String>();
        status().getAsJsonArray("notes").forEach(n -> out.add(n.getAsString()));
        return out;
    }

    private static String text(JsonObject o, String key) { return Json.text(o, key); }

    // ---- one match

    @Test
    void oneBotPlaysAMatchToItsEnd() {
        series(WAVES + ",'bots':['mcbot']");
        assertEquals("running", state());
        assertFalse(status().get("playing").getAsBoolean());
        seconds(1);
        assertTrue(status().get("playing").getAsBoolean());
        assertEquals(List.of("dress MCBot wear", "start", "team m-s1-1 {coop=[MCBot]}", "attack MCBot"), field.calls);
        assertTrue(field.starts.getFirst().get("keep_inventory").getAsBoolean());
        driver.step(field.jobOf("MCBot"), SeriesSpecTest.json("{'action':'fight','ok':true,'weapon':'bow','target_type':'zombie','hurt_by':{'zombie':2.5}}"));
        driver.step("someone-elses", SeriesSpecTest.json("{'action':'died','ok':false}"));
        field.botIs("MCBot", true, true, 11.5);
        seconds(1);
        field.match.addProperty("wave_index", 1);
        seconds(1);
        field.over("MCBot", Field.Job.SUCCEEDED, null, "{'kills':4,'hits':9,'damage':31.257,'waves_cleared':2,'waves':2}");
        field.match.addProperty("state", "won");
        field.match.addProperty("wave_index", 2);
        field.match.addProperty("ticks", 246);
        seconds(2);
        assertEquals("finished", state());
        var row = rows().getFirst();
        assertEquals("won", text(row, "outcome"));
        assertEquals("MCBot", text(row, "bot"));
        assertEquals("succeeded", text(row, "job_state"));
        assertEquals(12.3, row.get("seconds").getAsDouble());
        assertEquals(11.5, row.get("min_health").getAsDouble());
        assertEquals(2, row.get("waves_cleared").getAsInt());
        assertEquals(4, row.get("bot_kills").getAsInt());
        assertEquals(31.26, row.get("damage").getAsDouble());
        assertEquals(2.5, row.getAsJsonObject("hurt_by").get("zombie").getAsDouble());
        assertFalse(row.get("died").getAsBoolean());
        assertEquals(2, row.getAsJsonArray("wave_times").size());
        assertEquals(1, row.getAsJsonArray("wave_times").get(0).getAsJsonObject().get("wave").getAsInt());
        assertEquals("disband m-s1-1", field.calls.getLast());
        assertEquals(List.of("run 1/1: won waves 2/2 in 12.3s, min health 11.5"), notes());
        assertEquals(1, status().getAsJsonObject("summary").get("won").getAsInt());
        assertNull(driver.hunting());
    }

    @Test
    void aKitIsPutOnThePlayersTheModDoesNotDress() {
        field.join("Ann");
        field.match = running("[{'name':'Ann','alive':true}]");
        series("'match':{'name':'pit','mode':'waves','waves':[{}],'participants':['MCBot','Ann'],'roles':{'players':{'Ann':'medic'}}},"
                + "'bots':['MCBot'],'kit':[{'item':'minecraft:bow'}]");
        seconds(1);
        assertEquals("dress MCBot kit1 wear", field.calls.getFirst());
        assertFalse(field.calls.stream().anyMatch(c -> c.startsWith("dress Ann")));
        assertFalse(field.starts.getFirst().get("keep_inventory").getAsBoolean());
    }

    @Test
    void peopleAloneAreHealedAndWatched() {
        field.join("Ann");
        field.match = running("[{'name':'Ann','alive':true}]");
        series("'match':{'name':'pit','mode':'waves','waves':[{}],'participants':['Ann']}");
        seconds(2);
        assertEquals(List.of("dress Ann", "start"), field.calls);
        assertNull(driver.hunting());
        assertEquals("running", state());
        field.match.addProperty("state", "lost");
        field.match.addProperty("reason", "all_down");
        seconds(1);
        var row = rows().getFirst();
        assertEquals("lost", text(row, "outcome"));
        assertEquals("all_down", text(row, "reason"));
        assertTrue(row.has("job_state") && row.get("job_state").isJsonNull());
        assertFalse(row.has("bot"));
    }

    @Test
    void theMatchPlaysOnWhileAPersonIsAlive() {
        field.join("Ann");
        field.match = running("[{'name':'Ann','alive':true},{'name':'MCBot','alive':false,'state':'eliminated'}]");
        series("'match':{'name':'pit','mode':'waves','waves':[{}],'participants':['Ann','MCBot']},'bots':['MCBot']");
        seconds(1);
        field.over("MCBot", Field.Job.FAILED, "died", "{'kills':1}");
        seconds(30);
        assertEquals("running", state());
        field.match.addProperty("state", "won");
        seconds(1);
        assertEquals("won", text(rows().getFirst(), "outcome"));
        assertEquals("died", text(rows().getFirst(), "error"));
    }

    @Test
    void theMatchPlaysOnForItsMobsOnTheSides() {
        series("'match':{'name':'pit','mode':'teams','teams':{'red':['MCBot'],'blue':[]},'team_mobs':{'blue':[{}]}},'bots':['MCBot']");
        field.match.add("teams_allied_mobs_alive", SeriesSpecTest.json("{'red':0,'blue':2}"));
        seconds(1);
        field.over("MCBot", Field.Job.FAILED, "died", "{}");
        seconds(5);
        assertEquals("running", state());
        field.match.addProperty("state", "lost");
        field.match.addProperty("winner", "blue");
        seconds(1);
        var row = rows().getFirst();
        assertEquals("blue", text(row, "winner"));
        assertEquals("red", text(row, "bot_team"));
        assertFalse(row.get("bot_won").getAsBoolean());
        assertFalse(row.has("team"));
        assertEquals(2, row.getAsJsonObject("teams_allied_mobs_alive").get("blue").getAsInt());
        assertEquals(List.of("run 1/1: blue won waves 0/2 in 0.0s, min health 20.0 (died)"), notes());
    }

    @Test
    void aBotThatGaveUpOnALiveMatchEndsItAsAbandoned() {
        series(WAVES + ",'bots':['MCBot']");
        seconds(1);
        field.over("MCBot", Field.Job.FAILED, "no targets", "{}");
        seconds(1);
        assertEquals("running", state(), "the match gets one more second to end by itself");
        seconds(1);
        assertEquals("abandoned", text(rows().getFirst(), "outcome"));
        assertTrue(field.calls.containsAll(List.of("halt MCBot", "stop pit")));
    }

    @Test
    void theMatchsOwnEndASecondLaterCounts() {
        series(WAVES + ",'bots':['MCBot']");
        seconds(1);
        field.over("MCBot", Field.Job.FAILED, "died", "{}");
        seconds(1);
        field.match.addProperty("state", "lost");
        seconds(1);
        assertEquals("lost", text(rows().getFirst(), "outcome"));
        assertFalse(field.calls.contains("stop pit"));
    }

    @Test
    void tooLongIsATimeout() {
        series(WAVES + ",'bots':['MCBot'],'timeout_s':5");
        seconds(4);
        assertEquals("running", state());
        seconds(2);
        assertEquals("timeout", text(rows().getFirst(), "outcome"));
        assertTrue(field.calls.contains("halt MCBot"));
        assertTrue(field.calls.contains("stop pit"));
        assertTrue(field.calls.contains("disband m-s1-1"));
    }

    @Test
    void aRefusedStartIsARowWithItsReasonAndIssues() {
        field.refuseStart = new Field.Refused("bad_teams: red has too many", List.of("red: 5 of 4"));
        series(WAVES + ",'bots':['MCBot']");
        seconds(1);
        var row = rows().getFirst();
        assertEquals("not_started", text(row, "outcome"));
        assertEquals("bad_teams: red has too many", text(row, "error"));
        assertEquals("red: 5 of 4", row.getAsJsonArray("issues").get(0).getAsString());
        assertEquals("finished", state());
        assertFalse(field.calls.contains("attack MCBot"));
    }

    @Test
    void aKitThatDoesNotFitStopsTheMatchBeforeItStarts() {
        field.refuseDress = new Field.Refused("unknown_item: minecraft:bwo");
        series(WAVES + ",'bots':['MCBot'],'kit':[{'item':'minecraft:bwo'}]");
        seconds(1);
        assertEquals("unknown_item: minecraft:bwo", text(rows().getFirst(), "error"));
        assertEquals("minecraft:bwo", rows().getFirst().getAsJsonArray("kit").get(0).getAsString());
        assertFalse(field.calls.contains("start"));
    }

    @Test
    void aBotThatRefusesToFightEndsTheMatch() {
        field.refuseAttack.put("MCBot", new Field.Refused("no_weapon"));
        series(WAVES + ",'bots':['MCBot']");
        seconds(1);
        var row = rows().getFirst();
        assertEquals("refused", text(row, "outcome"));
        assertEquals("no_weapon", text(row, "error"));
        assertEquals("MCBot", text(row, "refused_by"));
        assertTrue(field.calls.containsAll(List.of("halt MCBot", "stop pit", "disband m-s1-1")));
    }

    /** Found live: the start's move into the arena left the bodies settling, and the attack a tick later was refused. */
    @Test
    void theBotsAreSentInOnceTheirMoveIntoTheArenaHasSettled() {
        field.bot("MCBot2");
        field.startMoves = true;
        series("'match':{'name':'pit','mode':'waves','waves':[{}],'participants':['MCBot','MCBot2']},'bots':['MCBot','MCBot2']");
        seconds(1);
        field.botIs("MCBot", true, false, 20);
        ticks(5);
        assertFalse(field.calls.stream().anyMatch(c -> c.startsWith("attack")));
        field.botIs("MCBot2", true, false, 20);
        ticks(1);
        assertEquals(List.of("attack MCBot", "attack MCBot2"), field.calls.subList(field.calls.size() - 2, field.calls.size()));
    }

    /** Raid ladder 20261229T182826: the bot listed first died in wave 10, and the raid was recorded a wave short. */
    @Test
    void theWavesClearedAreTheTeamsNotTheFirstDeadBots() {
        field.bot("MCBot2");
        series("'match':{'name':'pit','mode':'waves','waves':[{},{},{}],'participants':['MCBot','MCBot2']},'bots':['MCBot','MCBot2']");
        seconds(2);
        field.over("MCBot", Field.Job.FAILED, "died", "{'waves_cleared':1,'waves':3}");
        field.over("MCBot2", Field.Job.FAILED, "died", "{'waves_cleared':2,'waves':3}");
        field.match.addProperty("state", "lost");
        field.match.addProperty("wave_index", 2);
        seconds(2);
        assertEquals("finished", state());
        assertEquals(2, rows().getFirst().get("waves_cleared").getAsInt());
        assertEquals(3, rows().getFirst().get("waves").getAsInt());
    }

    @Test
    void aBotThatNeverSettlesIsRefusedWithItsReason() {
        field.startMoves = true;
        field.refuseAttack.put("MCBot", new Field.Refused("body_not_ready: b1"));
        series(WAVES + ",'bots':['MCBot']");
        seconds(9);
        assertEquals("running", state());
        seconds(2);
        var row = rows().getFirst();
        assertEquals("refused", text(row, "outcome"));
        assertEquals("body_not_ready: b1", text(row, "error"));
        assertTrue(field.calls.contains("stop pit"));
    }

    @Test
    void aMatchThatEndsWhileABotSettlesIsOver() {
        field.startMoves = true;
        series(WAVES + ",'bots':['MCBot']");
        seconds(2);
        field.match.addProperty("state", "lost");
        field.refuseAttack.put("MCBot", new Field.Refused("no_match: pit"));
        seconds(2);
        assertEquals("finished", state());
        assertEquals("lost", text(rows().getFirst(), "outcome"));
        assertFalse(field.calls.contains("attack MCBot"));
    }

    @Test
    void aTeamBookThatRefusesNeverBlocksAMatch() {
        field.refuseTeam = true;
        series(WAVES + ",'bots':['MCBot']");
        seconds(1);
        assertEquals("running", state());
        assertTrue(field.calls.contains("attack MCBot"));
        assertNull(driver.hunting(), "a side that was not registered is not told to the fleet");
    }

    @Test
    void whoIsPlayingIsToldWhileItRuns() {
        field.bot("Two");
        series("'match':{'name':'pit','mode':'teams','teams':{'red':['MCBot'],'blue':['Two']},'roles':{'players':{'Two':'medic'}}},"
                + "'bots':['MCBot','Two'],'solo':['red']");
        seconds(1);
        var hunting = driver.hunting();
        assertNotNull(hunting);
        assertEquals("m-s1-1", text(hunting, "match_id"));
        assertEquals("pit", text(hunting, "arena"));
        assertEquals("teams", text(hunting, "mode"));
        assertEquals("Two", hunting.getAsJsonObject("teams").getAsJsonArray("blue").get(0).getAsString());
        assertEquals("red", hunting.getAsJsonArray("solo").get(0).getAsString());
        assertEquals("medic", text(hunting.getAsJsonObject("roles"), "Two"));
        assertEquals("running", text(hunting.getAsJsonObject("match"), "state"));
    }

    @Test
    void severalBotsEachHaveARowAndTheMatchTheirSum() {
        field.bot("Two");
        field.match = running("[{'name':'MCBot','alive':true,'team':'red','mob_kills':0,'player_kills':1},{'name':'Two','alive':true,'team':'blue'}]");
        series("'match':{'name':'pit','mode':'teams','teams':{'red':['MCBot'],'blue':['Two']}},'bots':['MCBot','Two']");
        seconds(1);
        field.botIs("Two", true, true, 3);
        seconds(1);
        field.over("MCBot", Field.Job.SUCCEEDED, null, "{'kills':1,'hits':5,'damage':20.1}");
        field.over("Two", Field.Job.FAILED, "died", "{'kills':0,'hits':2,'damage':4.25}");
        field.match.addProperty("state", "won");
        field.match.addProperty("winner", "red");
        seconds(1);
        var row = rows().getFirst();
        assertFalse(row.has("bot_team"));
        assertEquals(1, row.get("bot_kills").getAsInt());
        assertEquals(24.35, row.get("damage").getAsDouble());
        assertEquals(3, row.get("min_health").getAsDouble());
        var bots = row.getAsJsonObject("bots");
        assertTrue(bots.getAsJsonObject("MCBot").get("bot_won").getAsBoolean());
        assertFalse(bots.getAsJsonObject("Two").get("bot_won").getAsBoolean());
        assertEquals(20, bots.getAsJsonObject("MCBot").get("min_health").getAsDouble());
        assertEquals("red", text(row.getAsJsonObject("players").getAsJsonObject("MCBot"), "team"));
        assertEquals(1, row.getAsJsonObject("players").getAsJsonObject("MCBot").get("player_kills").getAsInt());
        assertEquals(0, row.getAsJsonObject("players").getAsJsonObject("Two").get("deaths").getAsInt());
    }

    // ---- respawns

    private void respawning(String extra) {
        series("'match':{'name':'pit','mode':'waves','waves':[{}],'participants':['MCBot'],'respawn_mode':'fixed','respawn_count':2}"
                + ",'bots':['MCBot']" + extra);
        field.answer = SeriesSpecTest.json("{'respawn_mode':'fixed','respawn_count':2,'respawn_delay_ticks':60}");
        seconds(1);
        field.over("MCBot", Field.Job.FAILED, "died", "{'kills':2,'hits':3,'damage':1.5}");
        field.match.add("participants", SeriesSpecTest.json("{'p':[{'name':'MCBot','alive':false,'state':'returning','returning':true}]}").get("p"));
        seconds(3);
    }

    private void back() {
        field.match.add("participants", SeriesSpecTest.json(
                "{'p':[{'name':'MCBot','alive':true,'state':'active','returning':false,'respawns_used':1,'respawns_left':1,'deaths':1}]}").get("p"));
    }

    @Test
    void aBotThatComesBackFightsOn() {
        respawning("");
        assertEquals("running", state());
        assertEquals(1, field.jobs.size());
        back();
        seconds(1);
        assertEquals(2, field.jobs.size());
        driver.step(field.jobOf("MCBot"), SeriesSpecTest.json("{'action':'eat','ok':true,'purpose':'heal','item':'bread'}"));
        driver.step(field.jobOf("MCBot"), SeriesSpecTest.json("{'action':'fight','weapon':'mace','target_type':'player','moves':{'lunges':2,'launches':1}}"));
        driver.step(field.jobOf("MCBot"), SeriesSpecTest.json("{'action':'fight','weapon':'mace','target_type':'player','moves':{'lunges':1}}"));
        driver.step(field.jobOf("MCBot"), SeriesSpecTest.json("{'action':'pearl_hop','ok':true}"));
        driver.step(field.jobOf("MCBot"), SeriesSpecTest.json("{'action':'pearl_hop','ok':false}"));
        driver.step(field.jobOf("MCBot"), SeriesSpecTest.json("{'action':'fight','weapon':'mace','target_type':'player','smash_given_up':'missed'}"));
        driver.step(field.jobOf("MCBot"), SeriesSpecTest.json("{'action':'fight','weapon':'mace','target_type':'player','smash_given_up':'missed'}"));
        driver.step(field.jobOf("MCBot"), SeriesSpecTest.json("{'action':'fight','weapon':'mace','target_type':'player','fly_log':[{'ended':'missed','struck':false,'strike_trace':'a'},{'ended':'done','struck':true}]}"));
        driver.step(field.jobOf("MCBot"), SeriesSpecTest.json("{'action':'fight','weapon':'diamond_spear','target_type':'player','lance':{'charge':12,'jab':30},'charge_log':[{'tick':9,'dealt':11.0},{'tick':40,'dealt':8.0}]}"));
        driver.step(field.jobOf("MCBot"), SeriesSpecTest.json("{'action':'fight','weapon':'diamond_spear','target_type':'player','lance':{'jab':5}}"));
        field.over("MCBot", Field.Job.SUCCEEDED, null, "{'kills':1,'hits':1,'damage':1}");
        field.match.addProperty("state", "won");
        seconds(1);
        var row = rows().getFirst();
        assertEquals("won", text(row, "outcome"));
        assertEquals("succeeded", text(row, "job_state"));
        assertEquals(3, row.get("bot_kills").getAsInt());
        assertEquals(1, row.get("respawn_resumes").getAsInt());
        assertEquals(1, row.getAsJsonObject("uses").getAsJsonObject("heal").get("bread").getAsInt());
        var abilities = row.getAsJsonObject("abilities");
        assertEquals(3, abilities.get("lunges").getAsInt());
        assertEquals(1, abilities.get("launches").getAsInt());
        assertEquals(1, abilities.get("pearl_hop").getAsInt());
        assertEquals(1, abilities.get("pearl_hop_failed").getAsInt());
        assertEquals(2, abilities.get("smash_given_up_missed").getAsInt());
        assertEquals(1, abilities.get("flight_ended_missed").getAsInt());
        assertEquals(1, abilities.get("flight_ended_done").getAsInt());
        assertEquals(12, abilities.get("lance_charge").getAsInt());
        assertEquals(35, abilities.get("lance_jab").getAsInt());
        assertEquals(2, abilities.get("charge_hits").getAsInt());
        assertEquals(2, row.getAsJsonArray("flights").size());
        var respawns = row.getAsJsonObject("respawns");
        assertEquals("fixed", text(respawns, "mode"));
        assertEquals(60, respawns.get("delay_ticks").getAsInt());
        var resume = respawns.getAsJsonArray("bot_resumes").get(0).getAsJsonObject();
        assertEquals("MCBot", text(resume, "bot"));
        assertFalse(resume.get("rekitted").getAsBoolean());
        assertEquals(1, respawns.getAsJsonObject("participants").getAsJsonObject("MCBot").get("respawns_used").getAsInt());
        assertEquals("fixed", text(row, "respawn_mode"));
    }

    @Test
    void aReturnTheLooksMissedStillCounts() {
        series(WAVES + ",'bots':['MCBot']");
        seconds(1);
        field.over("MCBot", Field.Job.FAILED, "died", "{}");
        back();
        seconds(1);
        assertEquals(2, field.jobs.size());
    }

    @Test
    void aBotWithoutItsKitIsDressedAgain() {
        respawning(",'kit':[{'item':'minecraft:bow'}]");
        field.carried = false;
        back();
        int before = (int) field.calls.stream().filter(c -> c.startsWith("dress")).count();
        seconds(1);
        assertEquals(before + 1, field.calls.stream().filter(c -> c.startsWith("dress")).count());
        field.over("MCBot", Field.Job.SUCCEEDED, null, "{}");
        field.match.addProperty("state", "won");
        seconds(1);
        assertTrue(rows().getFirst().getAsJsonObject("respawns").getAsJsonArray("bot_resumes").get(0).getAsJsonObject().get("rekitted").getAsBoolean());
    }

    @Test
    void aBotThatIsNotReadyYetIsAskedLater() {
        respawning("");
        back();
        field.botIs("MCBot", false, false, 20);
        seconds(2);
        assertEquals(1, field.jobs.size());
        field.botIs("MCBot", true, false, 20);
        seconds(1);
        assertEquals(2, field.jobs.size());
    }

    @Test
    void aBotThatIsOutForGoodIsNotWaitedFor() {
        respawning("");
        field.match.add("participants", SeriesSpecTest.json("{'p':[{'name':'MCBot','alive':false,'state':'eliminated'}]}").get("p"));
        field.match.addProperty("state", "lost");
        seconds(1);
        assertEquals("lost", text(rows().getFirst(), "outcome"));
    }

    @Test
    void theSecondRefusalAfterAReturnEndsItsWaitWithTheReason() {
        respawning("");
        back();
        field.refuseAttack.put("MCBot", new Field.Refused("no_arena: pit"));
        seconds(6);
        assertEquals(3, field.calls.stream().filter("attack MCBot"::equals).count(), "the first fight and two tries");
        assertEquals("abandoned", text(rows().getFirst(), "outcome"));
        assertEquals("no_arena: pit", text(rows().getFirst(), "error"));
    }

    @Test
    void theRerolledKitsAreInTheRow() {
        field.answer = SeriesSpecTest.json("{'kits':{'mode':'random'}}");
        field.match.add("kit_rerolls", SeriesSpecTest.json("{'r':[{'player':'MCBot','kit_id':'tank'}]}").get("r"));
        series(WAVES + ",'bots':['MCBot']");
        seconds(1);
        field.over("MCBot", Field.Job.SUCCEEDED, null, "{}");
        field.match.addProperty("state", "won");
        seconds(1);
        var kits = rows().getFirst().getAsJsonObject("kit_assignment");
        assertEquals("random", text(kits, "mode"));
        assertEquals("tank", text(kits.getAsJsonArray("respawn_rerolls").get(0).getAsJsonObject(), "kit_id"));
        assertFalse(field.answer.getAsJsonObject("kits").has("respawn_rerolls"));
    }

    // ---- a series

    private void win() {
        field.over("MCBot", Field.Job.SUCCEEDED, null, "{}");
        field.match.addProperty("state", "won");
        seconds(1);
        field.match = running("[{'name':'MCBot','alive':true}]");
    }

    @Test
    void matchesFollowEachOtherInOneSeries() {
        series(WAVES + ",'bots':['MCBot'],'matches':2");
        seconds(1);
        win();
        assertEquals("running", state());
        assertEquals(1, rows().size());
        seconds(1);
        assertEquals(2, field.starts.get(1).getAsJsonObject("series").get("match").getAsInt());
        assertEquals("team m-s1-2 {coop=[MCBot]}", field.calls.stream().filter(c -> c.startsWith("team")).toList().getLast());
        win();
        assertEquals("finished", state());
        assertEquals(2, status().getAsJsonObject("summary").get("runs").getAsInt());
    }

    @Test
    void theSameFailureTwiceEndsTheSeries() {
        field.refuseStart = new Field.Refused("bad_teams: red");
        series(WAVES + ",'bots':['MCBot'],'matches':9");
        seconds(2);
        assertEquals(2, rows().size());
        assertEquals("failed", state());
        assertEquals("bad_teams: red", text(status(), "error"));
        assertEquals("run 2: the same failure as the match before; the series stops", notes().getLast());
    }

    @Test
    void aBotThatIsBusyIsWaitedForNinetySeconds() {
        field.botIs("MCBot", true, true, 20);
        series(WAVES + ",'bots':['MCBot']");
        seconds(89);
        assertEquals("running", state());
        assertTrue(field.starts.isEmpty());
        seconds(2);
        assertEquals("failed", state());
        assertEquals("MCBot is not ready", text(status(), "error"));
        assertEquals(List.of("run 1: MCBot is not ready; the series stops"), notes());
        assertEquals(0, status().getAsJsonObject("summary").get("runs").getAsInt());
    }

    @Test
    void peopleAreAskedBeforeTheFirstMatchOnlyWhenAskedForAndBeforeEveryLaterOne() {
        field.join("Ann");
        series("'match':{'name':'pit','mode':'waves','waves':[{}],'participants':['Ann','MCBot']},'bots':['MCBot'],'matches':2,'wait_first':true");
        seconds(3);
        assertTrue(field.starts.isEmpty());
        assertEquals("Waiting for Ann to type /mcb ready.", notes().getFirst());
        driver.heard("Ann");
        seconds(2);
        assertEquals(1, field.starts.size());
        win();
        seconds(1);
        assertTrue(field.said.getLast().startsWith("Ann < Arena pit, match 2 of 2, is waiting for you"), field.said.toString());
        driver.heard("Ann");
        seconds(2);
        assertEquals(2, field.starts.size());
    }

    @Test
    void peopleWhoNeverComeStopTheSeries() {
        series("'match':{'name':'pit','mode':'waves','waves':[{}],'participants':['Ann']},'wait_first':true,'ready_timeout_s':10");
        seconds(12);
        assertEquals("failed", state());
        assertEquals("players_not_ready: Ann has not joined after 10s", text(status(), "error"));
    }

    @Test
    void operatorsAreSetOnceAndNeverABot() {
        field.join("Ann");
        field.match = running("[{'name':'Ann','alive':true}]");
        series("'match':{'name':'pit','mode':'waves','waves':[{}],'participants':['Ann','MCBot']},'bots':['MCBot'],'ops':{'Ann':true,'mcbot':true}");
        seconds(1);
        assertEquals("op Ann true", field.calls.getFirst());
        assertEquals("Ann: operator on", notes().getFirst());
        assertFalse(field.calls.contains("op mcbot true"));
    }

    @Test
    void anOperatorThatCouldNotBeSetIsSaidAndTheMatchGoesOn() {
        field.refuseOp = new Field.Refused("unknown_player: Ann");
        series("'match':{'name':'pit','mode':'waves','waves':[{}],'participants':['Ann']},'ops':{'Ann':false}");
        seconds(1);
        assertEquals("Ann: operator status not set (unknown_player: Ann)", notes().getFirst());
        assertEquals(1, field.starts.size());
    }

    // ---- stopping and telling

    @Test
    void aStopEndsTheMatchAndTheSeries() {
        series(WAVES + ",'bots':['MCBot'],'matches':5");
        seconds(2);
        driver.stop("operator");
        assertEquals("stopped", state());
        assertEquals("stopped", text(rows().getFirst(), "outcome"));
        assertEquals("operator", text(status(), "error"));
        assertTrue(field.calls.containsAll(List.of("halt MCBot", "stop pit", "disband m-s1-1")));
        int calls = field.calls.size();
        driver.stop("again");
        seconds(3);
        assertEquals(calls, field.calls.size());
        assertEquals("operator", text(status(), "error"));
    }

    @Test
    void aStopBeforeTheMatchHasNoRow() {
        series("'match':{'name':'pit','mode':'waves','waves':[{}],'participants':['Ann']},'wait_first':true");
        seconds(1);
        driver.stop("operator");
        assertEquals("stopped", state());
        assertTrue(rows().isEmpty());
        assertFalse(field.calls.contains("stop pit"));
    }

    @Test
    void theStatusTellsOnlyWhatIsNew() {
        series(WAVES + ",'bots':['MCBot'],'matches':2");
        seconds(1);
        win();
        var first = driver.status(0, 0);
        assertEquals(1, first.get("next_note").getAsInt());
        assertEquals(1, first.get("next_row").getAsInt());
        var second = driver.status(1, 1);
        assertTrue(second.getAsJsonArray("notes").isEmpty());
        assertTrue(second.getAsJsonArray("rows").isEmpty());
        assertEquals("s1", text(second, "id"));
        assertEquals("pit", text(second, "arena"));
        assertEquals(2, second.get("match").getAsInt());
        assertEquals(2, second.get("of").getAsInt());
        assertTrue(driver.status(99, -4).getAsJsonArray("notes").isEmpty());
    }

    @Test
    void aJobNobodyKnowsAnyMoreIsOver() {
        series(WAVES + ",'bots':['MCBot']");
        seconds(2);
        field.jobs.clear();
        field.match.addProperty("state", "lost");
        seconds(2);
        assertEquals("lost", text(rows().getFirst(), "outcome"));
    }
}
