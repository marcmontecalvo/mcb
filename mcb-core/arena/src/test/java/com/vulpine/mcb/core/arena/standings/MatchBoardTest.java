package com.vulpine.mcb.core.arena.standings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.arena.standings.MatchBoard.Player;
import com.vulpine.mcb.core.arena.standings.MatchBoard.Respawns;
import com.vulpine.mcb.core.arena.standings.MatchBoard.TeamCount;
import com.vulpine.mcb.core.arena.standings.MatchBoard.WaveInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MatchBoardTest {
    private static Player player(String name, String team, int kills, boolean alive) { return new Player(name, team, kills, alive); }

    private static List<String> texts(List<Line> lines) {
        var out = new ArrayList<String>();
        for (var line : lines) out.add(line.text().strip() + "=" + line.value());
        return out;
    }

    private static List<Line> fitted(String mode, List<String> teams, List<Player> players, WaveInfo waves) {
        return Fit.fit(MatchBoard.sections(mode, teams, players, waves), Fit.BOARD_LINES);
    }

    private static Map<String, Integer> sides(int red, int blue) {
        var out = new LinkedHashMap<String, Integer>();
        out.put("red", red);
        out.put("blue", blue);
        return out;
    }

    @Test
    void eachTeamShowsAliveAndKillsThenItsPlayersByKills() {
        var duel = fitted("teams", List.of("red", "blue"), List.of(
                player("Ann", "red", 0, true), player("Cy", "red", 2, false), player("Bot", "blue", 1, true)), null);
        assertEquals(List.of("Red · 1 alive=2", "Cy=2", "Ann=0", "Blue · 1 alive=1", "Bot=1"), texts(duel));
        assertTrue(duel.get(0).bold());
        assertEquals("red", duel.get(0).color());
        assertEquals("blue", duel.get(4).color());
        assertTrue(duel.get(1).struck());
        assertEquals("dark_gray", duel.get(1).color());
        assertFalse(duel.get(2).struck());
        assertTrue(duel.get(1).text().startsWith(" "), "players sit under their team");
    }

    @Test
    void coOpShowsTheWavesThenEveryoneByKills() {
        var coop = fitted("waves", List.of(), List.of(player("Ann", "", 3, true), player("Bot", "", 9, true)), new WaveInfo(2, 5, 13));
        assertEquals(List.of("Wave=2/5", "Mobs left=13", "Bot=9", "Ann=3"), texts(coop));
        assertEquals("yellow", coop.get(0).color());
        assertEquals("white", coop.get(2).color());
    }

    @Test
    void aRaceShowsTheTeamsKills() {
        var race = fitted("race", List.of("red", "blue"),
                List.of(player("Ann", "red", 3, true), player("Bot", "blue", 4, true)), new WaveInfo(1, 1, 2));
        assertEquals("Red · 1 alive=3", texts(race).get(2));
    }

    @Test
    void eightAgainstEightKeepsEveryTeamLineAndFoldsTheRest() {
        var many = new ArrayList<Player>();
        for (int i = 0; i < 8; i++) { many.add(player("r" + i, "red", i, true)); many.add(player("b" + i, "blue", i, true)); }
        var shown = texts(fitted("teams", List.of("red", "blue"), many, null));
        assertEquals(15, shown.size());
        assertTrue(shown.get(0).startsWith("Red"));
        assertEquals("r7=7", shown.get(1));
        assertEquals("+2 more=", shown.get(7));
        assertTrue(shown.get(8).startsWith("Blue"));
        assertEquals("+3 more=", shown.get(14));
        var waves = texts(fitted("waves", List.of(), many, new WaveInfo(1, 3, 50)));
        assertEquals(15, waves.size());
        assertEquals("Wave=1/3", waves.get(0));
        assertEquals("+4 more=", waves.get(14));
    }

    @Test
    void theTitleIsTheArenaOrTheMatchOfTheSeries() {
        assertEquals("Kills · duel", MatchBoard.title("duel", null));
        assertEquals("Kills · Match 2/5", MatchBoard.title("duel", new int[] {2, 5}));
    }

    @Test
    void theEndTitleSaysHowTheMatchEnded() {
        assertEquals("Red wins!", MatchBoard.endTitle("teams", "won", "red", null));
        assertEquals("Draw", MatchBoard.endTitle("teams", "lost", null, "draw"));
        assertEquals("Victory!", MatchBoard.endTitle("waves", "won", null, null));
        assertEquals("Defeated", MatchBoard.endTitle("waves", "lost", null, "participants_down"));
        assertEquals("Blue wins!", MatchBoard.endTitle("race", "won", "blue", "participants_down"));
        assertEquals("Stopped", MatchBoard.endTitle("teams", "stopped", null, "stopped"));
        assertEquals("Victory!", MatchBoard.endTitle("waves", "won", "", null), "an empty winner is no winner");
    }

    @Test
    void respawnCountsShowAliveReturningAndRespawnsLeftPerTeam() {
        var respawns = new Respawns(true, false, Map.of("red", new TeamCount(0, 1, 0), "blue", new TeamCount(1, 1, 0)));
        var lines = Fit.fit(MatchBoard.sections("teams", List.of("red", "blue"), List.of(
                new Player("Ann", "red", 1, false, true, 0, 2),
                new Player("MCBot", "red", 0, false, false, 0, 0),
                new Player("Bob", "blue", 2, true, false, 0, 0),
                new Player("MCBot2", "blue", 0, false, true, 0, 3)), null, respawns), Fit.BOARD_LINES);
        var rendered = texts(lines);
        assertEquals("Red · 0 alive · 1 returning · 0 respawns left=1", rendered.get(0));
        assertEquals("yellow", lines.get(1).color());
        assertFalse(lines.get(1).struck());
        assertTrue(rendered.get(1).contains("Ann") && rendered.get(1).contains("2s"), rendered.get(1));
        assertTrue(lines.get(2).struck());
        assertEquals("dark_gray", lines.get(2).color());
        assertEquals("Blue · 1 alive · 1 returning · 0 respawns left=2", rendered.get(3));
    }

    @Test
    void aSingleRespawnLeftIsSingular() {
        var respawns = new Respawns(true, false, Map.of("red", new TeamCount(1, 0, 1)));
        var lines = MatchBoard.sections("teams", List.of("red"), List.of(player("Ann", "red", 0, true)), null, respawns);
        assertEquals("Red · 1 alive · 1 respawn left", lines.get(0).head().text());
    }

    @Test
    void perPlayerRespawnsShowEachPlayersCountAndAReturningLabel() {
        var respawns = new Respawns(true, true, Map.of("red", new TeamCount(0, 1, 1), "blue", new TeamCount(1, 0, 2)));
        var rendered = texts(Fit.fit(MatchBoard.sections("teams", List.of("red", "blue"), List.of(
                new Player("Ann", "red", 0, false, true, 1, 0),
                new Player("Bob", "blue", 1, true, false, 2, 0)), null, respawns), Fit.BOARD_LINES));
        assertTrue(rendered.get(1).contains("Ann (returning)"), rendered.toString());
        assertTrue(rendered.get(3).contains("Bob · 2 left"), rendered.toString());
    }

    @Test
    void aTeamMissingFromTheRespawnSummaryIsCountedFromItsPlayers() {
        var respawns = new Respawns(true, false, Map.of());
        var head = MatchBoard.sections("teams", List.of("red"), List.of(
                player("Ann", "red", 0, true), new Player("Cy", "red", 0, false, true, 0, 0)), null, respawns).get(0).head();
        assertEquals("Red · 1 alive · 1 returning · 0 respawns left", head.text());
    }

    @Test
    void disabledRespawnsShowThePlainHeading() {
        var off = new Respawns(false, false, Map.of());
        var head = MatchBoard.sections("teams", List.of("red"), List.of(player("Ann", "red", 0, true)), null, off).get(0).head();
        assertEquals("Red · 1 alive", head.text());
    }

    @Test
    void alliedMobsJoinTheirTeamsCountAndKills() {
        var board = Fit.fit(MatchBoard.sections("teams", List.of("red", "blue"), List.of(player("Ann", "red", 1, true)), null, null,
                sides(2, 3), sides(1, 2)), Fit.BOARD_LINES);
        var shown = texts(board);
        assertTrue(shown.size() <= Fit.BOARD_LINES);
        assertTrue(shown.get(0).contains("Red") && shown.get(0).contains("3 alive") && shown.get(0).contains("2 mobs") && shown.get(0).endsWith("=2"),
                shown.toString());
        assertTrue(shown.get(2).contains("Blue") && shown.get(2).contains("3 mobs") && shown.get(2).endsWith("=2"), shown.toString());
    }

    @Test
    void oneAlliedMobIsSingular() {
        var head = MatchBoard.sections("teams", List.of("red", "blue"), List.of(player("Ann", "red", 0, true)), null, null,
                sides(1, 1), sides(0, 0)).get(0).head();
        assertEquals("Red · 2 alive (1 mob)", head.text());
        var mobOnly = MatchBoard.sections("teams", List.of("red", "blue"), List.of(player("Ann", "red", 0, true)), null, null,
                sides(0, 1), sides(0, 0)).get(1).head();
        assertEquals("Blue · 1 mob alive", mobOnly.text());
    }

    @Test
    void respawnsAndAlliedMobsCombine() {
        var respawns = new Respawns(true, false, Map.of("red", new TeamCount(1, 0, 1)));
        var shown = texts(Fit.fit(MatchBoard.sections("teams", List.of("red", "blue"),
                List.of(new Player("Ann", "red", 1, true, false, 1, 0)), null, respawns, sides(1, 2), sides(0, 1)), Fit.BOARD_LINES));
        assertTrue(shown.get(0).contains("2 alive (1 mob)") && shown.get(0).contains("1 respawn left"), shown.toString());
        assertTrue(shown.get(2).contains("2 alive (2 mobs)"), shown.toString());
    }

    @Test
    void aNullRespawnSummaryAndNoAlliesAreTheSamePlainBoard() {
        var players = List.of(player("Ann", "red", 1, true));
        assertEquals(MatchBoard.sections("teams", List.of("red"), players, null),
                MatchBoard.sections("teams", List.of("red"), players, null, null, null, null));
        assertNull(MatchBoard.sections("waves", List.of(), players, null).get(0).head());
    }
}
