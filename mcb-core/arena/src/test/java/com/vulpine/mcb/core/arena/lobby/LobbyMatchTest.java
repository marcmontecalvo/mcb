package com.vulpine.mcb.core.arena.lobby;

import static com.vulpine.mcb.core.arena.lobby.FakeStage.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.WaveSpec;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** One lobby match: the lobby's settings as a series, and the recap its results screen shows. */
class LobbyMatchTest {
    private static final String CONFIG = "{'revision':9,'map':'crossroads','mode':'teams','teams':{'red':['Ann'],'blue':['MCBot']},"
        + "'participants':['Ann','MCBot'],'bots':[{'name':'MCBot','bot_id':'default'}],'mob_groups':[],'waves':[],'waves_preset':null,"
        + "'kit':'keep','kit_mode':'uniform','kit_pool':[],'team_kits':{},'player_kits':{},'reroll_on_respawn':false,"
        + "'weapon_material':'iron','armor_material':'iron','kit_overrides':{},'respawn_mode':'team','respawn_count':2}";
    private static final String WON = "{'outcome':'won','winner':'red','reason':'eliminated','seconds':18.4,"
        + "'players':{'Ann':{'player_kills':1}},'team_kills':{'red':1,'blue':0},'kit_assignment':{'seed':5},'samples':[1]}";

    private final FakeStage stage = new FakeStage();
    private final FakeShelf shelf = new FakeShelf(Map.of("fighter", "Fighter", "archer", "Archer"));
    private JsonObject config = json(CONFIG);

    private LobbyMatch match() {
        return new LobbyMatch("lobby-1", config, stage, shelf, name -> List.of(new WaveSpec(Map.of("minecraft:zombie", 3), 40, name.equals("raid") ? 20 : null)));
    }

    private LobbyMatch match(String changes) {
        json(changes).entrySet().forEach(e -> config.add(e.getKey(), e.getValue()));
        return match();
    }

    /** The series these settings start. */
    private JsonObject series(String changes) {
        match(changes).tick();
        return stage.series;
    }

    private JsonObject arena(String changes) { return series(changes).getAsJsonObject("match"); }

    @Test void aTeamBattleIsOneSeriesWithItsTeamsBotsAndRespawns() {
        var match = match();
        match.tick();
        assertEquals(json("{'do':'start','id':'lobby-1','bots':['MCBot'],'matches':1,'timeout_s':600,'match':{'name':'crossroads',"
            + "'mode':'teams','teams':{'red':['Ann'],'blue':['MCBot']},'exit':[0,102,0],'respawn_mode':'team','respawn_count':2}}"),
            stage.series);
        assertFalse(match.over());
        stage.ends(WON);
        match.tick();
        assertTrue(match.over());
        assertNull(match.failure());
        assertEquals(json("{'outcome':'won','winner':'red','reason':'eliminated','seconds':18.4,'players':{'Ann':{'player_kills':1}},"
            + "'team_kills':{'red':1,'blue':0},'kit_assignment':{'seed':5},'record_path':'matches/lobby-1.json'}"), match.recap());
    }

    @Test void theRecordSaysWhatWasPlayedAndEverythingThatCameOfIt() {
        var match = match("{'kit':'sword+shield','mob_groups':[{'id':'m-1','team':'red','mob':'minecraft:wolf','count':1}]}");
        match.tick();
        stage.ends(WON);
        match.tick();
        var kept = stage.kept.getFirst();
        assertEquals(json("{'arena':'crossroads','label':'lobby-rev-9','mode':'teams','respawn_mode':'team','respawn_count':2,'waves':[],"
            + "'participants':['Ann','MCBot'],'teams':{'red':['Ann'],'blue':['MCBot']},'solo':[],'exit':[0,102,0],'ops':{},"
            + "'kit':['minecraft:iron_sword','minecraft:shield'],'repeat':1,'bots':{'MCBot':'default'},"
            + "'team_mobs':{'red':[{'type':'minecraft:wolf','count':1}]},'runs':[" + WON + "],'summary':{'runs':1}}"), kept);
    }

    @Test void aRecordThatCouldNotBeSavedCostsTheResultsNothing() {
        stage.keeps = false;
        var match = match();
        match.tick();
        stage.ends(WON);
        match.tick();
        assertEquals("red", match.recap().get("winner").getAsString());
        assertFalse(match.recap().has("record_path"));
    }

    @Test void onlyATeamBattleHasRespawnsAndAlliedMobs() {
        var race = arena("{'mode':'race','waves_preset':'raid','mob_groups':[{'team':'red','mob':'minecraft:zombie','count':2}]}");
        assertTrue(race.has("teams"));
        assertFalse(race.has("team_mobs"));
        assertEquals("elimination", race.get("respawn_mode").getAsString());
        assertEquals(0, race.get("respawn_count").getAsInt());
    }

    @Test void aMatchWithoutSidesNamesItsPlayersAndNeedsNoBots() {
        var asked = series("{'mode':'waves','participants':['Ann'],'bots':[],'waves':[{'mobs':{'minecraft:husk':1}}]}");
        assertEquals(json("{'name':'crossroads','mode':'waves','participants':['Ann'],'waves':[{'mobs':{'minecraft:husk':1}}],"
            + "'exit':[0,102,0],'respawn_mode':'elimination','respawn_count':0}"), asked.get("match"));
        assertEquals(0, asked.getAsJsonArray("bots").size());
    }

    @Test void aWavePresetIsWrittenOut() {
        assertEquals(json("{'w':[{'mobs':{'minecraft:zombie':3},'delay_ticks':40,'mob_cap':20}]}").get("w"),
            arena("{'waves_preset':'raid'}").get("waves"));
    }

    @Test void aWaveWithoutItsOwnLimitSaysNone() {
        assertEquals(json("{'w':[{'mobs':{'minecraft:zombie':3},'delay_ticks':40}]}").get("w"), arena("{'waves_preset':'calm'}").get("waves"));
    }

    @Test void alliedMobsAreGroupedByTeam() {
        assertEquals(json("{'red':[{'type':'minecraft:skeleton','count':2},{'type':'minecraft:wolf','count':1}],"
                + "'blue':[{'type':'minecraft:zombie','count':1,'kit':'fighter'}]}"),
            arena("{'mob_groups':[{'team':'red','mob':'minecraft:skeleton','count':2},"
                + "{'team':'blue','mob':'minecraft:zombie','count':1,'kit':'fighter'},"
                + "{'team':'red','mob':'minecraft:wolf','count':1}]}").get("team_mobs"));
    }

    @Test void aLoadoutIsMadeOfTheChosenMaterials() {
        var asked = series("{'kit':'sword+armor','weapon_material':'diamond','armor_material':'golden'}");
        assertEquals(Loadout.of("sword+armor", "diamond", "golden"), asked.get("kit"));
        assertFalse(asked.getAsJsonObject("match").has("kits"));
    }

    @Test void aLibraryKitForEveryoneIsTheMatchsToHandOut() {
        for (var kit : List.of("Fighter ", "random")) {
            stage.series = null;
            var asked = series("{'kit':'" + kit + "'}");
            assertFalse(asked.has("kit"));
            assertEquals(json("{'mode':'uniform','kit':'" + kit.strip().toLowerCase(java.util.Locale.ROOT) + "'}"),
                asked.getAsJsonObject("match").get("kits"));
        }
    }

    @Test void whatThePlayersPickedGoesToTheMatchUnrolled() {
        assertEquals(json("{'mode':'class_picker','player_choices':{'Ann':'fighter','MCBot':'random'},'reroll_on_respawn':true}"),
            arena("{'kit':'sword+shield','kit_mode':'class_picker','player_kits':{'Ann':'fighter','MCBot':'random'},'reroll_on_respawn':true}")
                .get("kits"));
    }

    @Test void aTeamsOverrideFillsInForAMissingTeamKit() {
        assertEquals(json("{'mode':'per_team','team_kits':{'red':'fighter','blue':'archer'},'pool':['fighter']}"),
            arena("{'kit_mode':'per_team','team_kits':{'red':'fighter'},'kit_pool':['fighter'],"
                + "'kit_overrides':{'team:red':'tank','team:blue':'archer','slot:Ann':'tank'}}").get("kits"));
    }

    private void fails(LobbyMatch match, String why) {
        assertTrue(match.over());
        assertNull(match.recap());
        assertEquals(why, match.failure());
    }

    @Test void aLoadoutThatIsNoneSaysSo() {
        var match = match("{'kit':'club'}");
        match.tick();
        fails(match, assertThrowsMessage());
        assertNull(stage.series);
    }

    private static String assertThrowsMessage() {
        return org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> Loadout.of("club", "iron", "iron")).getMessage();
    }

    // ---- the arena

    @Test void anArenaThatIsNotThereIsBuiltFirst() {
        stage.arenas.clear();
        var match = match();
        match.tick();
        match.tick();
        assertEquals(List.of("build crossroads"), stage.calls);
        assertNull(stage.series);
        stage.arenas.put("crossroads", "built");
        match.tick();
        assertEquals("lobby-1", stage.series.get("id").getAsString());
    }

    @Test void anArenaBeingClearedIsWaitedForAndBuiltAgain() {
        stage.arenas.put("crossroads", "clearing");
        var match = match();
        match.tick();
        assertEquals(List.of(), stage.calls);
        stage.arenas.clear();
        match.tick();
        assertEquals(List.of("build crossroads"), stage.calls);
    }

    @Test void aBuildCutShortByARestartStartsOver() {
        stage.arenas.put("crossroads", "incomplete");
        var match = match();
        match.tick();
        stage.arenas.clear();
        match.tick();
        assertEquals(List.of("clear crossroads", "build crossroads"), stage.calls);
        assertFalse(match.over());
    }

    @Test void anArenaThatDoesNotGetBuiltEndsTheMatchWithTheReason() {
        stage.arenas.clear();
        var match = match();
        match.tick();
        stage.arenas.put("crossroads", "incomplete");
        match.tick();
        fails(match, "arena_build_aborted: crossroads could not be built");
        assertEquals(List.of("build crossroads"), stage.calls, "it is not tried again and again");
    }

    // ---- matches that are not played

    @Test void aSeriesThatIsRefusedSaysWhy() {
        stage.refuseStart = FakeStage.refused("series_running: crossroads runs series s1");
        var match = match();
        match.tick();
        fails(match, "series_running: crossroads runs series s1");
    }

    @Test void aMatchThatNeverStartedIsAFailureWithItsReason() {
        for (var outcome : List.of("not_started", "refused", "error")) {
            var match = match();
            match.tick();
            stage.ends("{'outcome':'" + outcome + "','error':'participant_offline: Ann'}");
            match.tick();
            fails(match, "participant_offline: Ann");
            match = match();
            match.tick();
            stage.ends("{'outcome':'" + outcome + "'}");
            match.tick();
            fails(match, outcome);
        }
    }

    @Test void aSeriesOverWithoutAMatchIsAFailure() {
        var match = match();
        match.tick();
        stage.now = json("{'state':'failed','error':'MCBot is not ready','rows':[],'summary':{}}");
        match.tick();
        fails(match, "MCBot is not ready");
        match = match();
        match.tick();
        stage.now = json("{'state':'stopped','rows':[],'summary':{}}");
        stage.now.add("error", JsonNull.INSTANCE);
        match.tick();
        fails(match, "stopped");
        assertEquals(List.of(), stage.kept);
    }

    @Test void aSeriesThatIsGoneEndsTheMatch() {
        var match = match();
        match.tick();
        stage.refuseStatus = FakeStage.refused("unknown_series: lobby-1");
        match.tick();
        fails(match, "unknown_series: lobby-1");
    }

    @Test void aFaultOfOursEndsTheMatchAndIsReported() {
        stage.refuseStart = new IllegalStateException("boom");
        var match = match();
        match.tick();
        fails(match, "internal: java.lang.IllegalStateException: boom");
        assertEquals(List.of(stage.refuseStart), stage.faults);
    }

    @Test void aMatchThatIsOverStaysOver() {
        var match = match();
        match.tick();
        stage.ends(WON);
        match.tick();
        match.tick();
        assertEquals(1, stage.kept.size());
    }
}
