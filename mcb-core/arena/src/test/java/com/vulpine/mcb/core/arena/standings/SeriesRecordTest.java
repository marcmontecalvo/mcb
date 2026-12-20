package com.vulpine.mcb.core.arena.standings;

import static com.vulpine.mcb.core.arena.standings.SeriesFixtures.stat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SeriesRecordTest {
    @Test
    void theTotalsAddEachPlayersMatches() {
        var totals = SeriesFixtures.duel().totals();
        var bot = totals.get("MCBot");
        assertEquals(new Totals("MCBot", "red", 3, 1, 0, 2, 1, 70.0, 32.0, 18.0), bot);
        assertEquals(2, bot.kills());
        assertEquals(1, totals.get("Ann").wins());
        assertEquals(1, totals.get("Bob").deaths());
        var coop = SeriesFixtures.hunt().totals();
        assertEquals(1, coop.get("Ann").wins(), "a co-op win is the match won");
        assertEquals("", coop.get("Ann").team());
        assertEquals(11, coop.get("MCBot").kills());
    }

    @Test
    void healthTotalsAreKeptToATenth() {
        var record = new SeriesRecord("s", "duel", "teams", 3);
        for (int m = 1; m <= 3; m++)
            record.add(new MatchResult(m, "won", "red", null, List.of("red"), List.of(stat("Ann", "red", 0, 0, 0, 0.1, 0.1, 0.1))));
        var ann = record.totals().get("Ann");
        assertEquals(0.3, ann.dealt());
        assertEquals(0.3, ann.taken());
        assertEquals(0.3, ann.healing());
    }

    @Test
    void aStoppedMatchCountsAsPlayedButWinsNothing() {
        var record = new SeriesRecord("s", "duel", "teams", 2);
        record.add(new MatchResult(1, "stopped", null, "stopped", List.of("red", "blue"),
                List.of(stat("Ann", "red", 0, 1, 0, 3, 0, 0), stat("Bob", "blue", 0, 0, 1, 0, 3, 0))));
        assertEquals(1, record.played());
        assertEquals(0, record.wins("red") + record.wins("blue") + record.won() + record.draws());
        assertEquals(0, record.totals().get("Ann").wins());
        assertEquals(1, record.totals().get("Ann").matches());
    }

    @Test
    void teamWinsDrawsAndCoOpWinsAreCounted() {
        var duel = SeriesFixtures.duel();
        assertEquals(1, duel.wins("red"));
        assertEquals(1, duel.wins("blue"));
        assertEquals(0, duel.wins("green"));
        assertEquals(1, duel.draws());
        assertEquals(1, SeriesFixtures.hunt().won());
        assertEquals(0, SeriesFixtures.hunt().draws());
    }

    @Test
    void theRosterIsTeamsInOrderWithEachTeamsPlayersInTheOrderTheyAppeared() {
        var record = new SeriesRecord("s", "duel", "teams", 3);
        record.add(new MatchResult(1, "won", "red", null, List.of("red", "blue"),
                List.of(stat("Bob", "blue", 0, 0, 0, 0, 0, 0), stat("MCBot", "red", 0, 0, 0, 0, 0, 0))));
        record.add(new MatchResult(2, "won", "red", null, List.of("red", "blue"),
                List.of(stat("Cy", "red", 0, 0, 0, 0, 0, 0), stat("Bob", "blue", 0, 0, 0, 0, 0, 0), stat("Ann", "blue", 0, 0, 0, 0, 0, 0))));
        assertEquals(List.of("MCBot", "Cy", "Bob", "Ann"), record.roster());
        assertEquals(List.of("red", "blue"), record.teams());
        assertEquals(List.of("MCBot", "Cy", "Bob", "Ann"), List.copyOf(record.totals().keySet()), "totals follow the roster");
        assertEquals(1, record.totals().get("Cy").matches(), "a late joiner played one match");
    }

    @Test
    void aCoOpRosterIsTheOrderPlayersAppeared() {
        assertEquals(List.of("MCBot", "Ann"), SeriesFixtures.hunt().roster());
        assertEquals(List.of(), SeriesFixtures.hunt().teams());
    }

    @Test
    void aTeamNotInTheMatchesTeamListStillGetsItsPlayersInTheRoster() {
        var record = new SeriesRecord("s", "duel", "teams", 1);
        record.add(new MatchResult(1, "won", "red", null, List.of("red"),
                List.of(stat("Ann", "red", 0, 0, 0, 0, 0, 0), stat("Zed", "green", 0, 0, 0, 0, 0, 0))));
        assertEquals(List.of("Ann", "Zed"), record.roster());
    }

    @Test
    void aMatchAddedAgainReplacesTheEarlierOne() {
        var record = new SeriesRecord("s", "duel", "teams", 2);
        record.add(new MatchResult(1, "lost", null, "draw", List.of("red", "blue"), List.of(stat("Ann", "red", 0, 0, 0, 0, 0, 0))));
        record.add(new MatchResult(1, "won", "red", null, List.of("red", "blue"), List.of(stat("Ann", "red", 0, 3, 0, 5, 0, 0))));
        assertEquals(1, record.played());
        assertEquals(1, record.wins("red"));
        assertEquals(0, record.draws());
        assertEquals(3, record.totals().get("Ann").playerKills());
    }

    @Test
    void matchesAreKeptInMatchOrderWhateverOrderTheyArrived() {
        var record = new SeriesRecord("s", "duel", "teams", 3);
        record.add(new MatchResult(2, "won", "red", null, List.of("red"), List.of(stat("Ann", "red", 0, 0, 0, 0, 0, 0))));
        record.add(new MatchResult(1, "won", "red", null, List.of("red"), List.of(stat("Ann", "red", 0, 0, 0, 0, 0, 0))));
        assertEquals(List.of(1, 2), record.runs().stream().map(MatchResult::match).toList());
    }

    @Test
    void theSeriesIsFinishedWhenEveryMatchIsPlayed() {
        var duel = SeriesFixtures.duel();
        assertFalse(duel.finished());
        assertEquals(3, duel.played());
        assertEquals(5, duel.of());
        assertTrue(SeriesFixtures.hunt().finished());
    }

    @Test
    void aMatchOutsideTheSeriesIsRefused() {
        var record = new SeriesRecord("s", "duel", "teams", 2);
        var players = List.of(stat("Ann", "red", 0, 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> record.add(new MatchResult(0, "won", "red", null, List.of("red"), players)));
        assertThrows(IllegalArgumentException.class, () -> record.add(new MatchResult(3, "won", "red", null, List.of("red"), players)));
        assertThrows(IllegalArgumentException.class, () -> new SeriesRecord("s", "duel", "teams", 0));
    }

    @Test
    void theRecordNamesItself() {
        var record = SeriesFixtures.duel();
        assertEquals("s1", record.id());
        assertEquals("duel", record.arena());
        assertEquals("teams", record.mode());
    }

    @Test
    @SuppressWarnings("unchecked")
    void theReportCarriesTheSeriesForStatusAndEvents() {
        var report = SeriesFixtures.duel().report();
        assertEquals("s1", report.get("id"));
        assertEquals("duel", report.get("arena"));
        assertEquals(5, report.get("of"));
        assertEquals(3, report.get("played"));
        assertEquals(false, report.get("finished"));
        assertEquals(List.of("red", "blue"), report.get("teams"));
        assertEquals(Map.of("red", 1, "blue", 1), report.get("wins"));
        assertEquals(1, report.get("draws"));
        assertNull(report.get("won"), "co-op wins are not a team series' score");
        var runs = (List<Map<String, Object>>) report.get("runs");
        assertEquals(Map.of("match", 1, "outcome", "won", "winner", "red"), runs.get(0));
        assertEquals(Map.of("match", 3, "outcome", "lost", "reason", "draw"), runs.get(2));
        var players = (Map<String, Map<String, Object>>) report.get("players");
        assertEquals(List.of("MCBot", "Ann", "Bob"), List.copyOf(players.keySet()));
        var bot = players.get("MCBot");
        assertEquals("red", bot.get("team"));
        assertEquals(3, bot.get("matches"));
        assertEquals(1, bot.get("wins"));
        assertEquals(2, bot.get("kills"));
        assertEquals(0, bot.get("mob_kills"));
        assertEquals(2, bot.get("player_kills"));
        assertEquals(1, bot.get("deaths"));
        assertEquals(70.0, bot.get("damage_dealt"));
        assertEquals(32.0, bot.get("damage_taken"));
        assertEquals(18.0, bot.get("healing"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aCoOpReportHasNoTeamsAndTheMatchesWon() {
        var report = SeriesFixtures.hunt().report();
        assertEquals(true, report.get("finished"));
        assertEquals(List.of(), report.get("teams"));
        assertNull(report.get("wins"), "no team wins in co-op");
        assertEquals(1, report.get("won"));
        var players = (Map<String, Map<String, Object>>) report.get("players");
        assertFalse(players.get("Ann").containsKey("team"));
        assertEquals(9, players.get("Ann").get("kills"));
    }
}
