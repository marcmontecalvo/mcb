package com.vulpine.mcb.core.arena.standings;

import static com.vulpine.mcb.core.arena.standings.SeriesFixtures.stat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The standings table when a series ends (or is stopped): the score, then every player's totals. */
class SeriesStandingsTest {
    private static String plain(List<Seg> line) {
        var out = new StringBuilder();
        for (var s : line) out.append(s.text());
        return out.toString();
    }

    @Test
    void aStoppedSeriesIsTheScoreAndEveryPlayersTotals() {
        var standings = SeriesStandings.of(SeriesFixtures.duel());
        assertEquals("duel · stopped after 3 of 5", standings.title());
        assertEquals(1, standings.lines().size());
        var score = standings.lines().get(0);
        assertEquals("Red 1 · Blue 1 · 1 draw", plain(score));
        assertEquals(new Seg("Red 1", "red", true), score.get(0));
        assertEquals(new Seg(" · ", "gray", false), score.get(1));
        assertEquals(List.of("red", "blue"), standings.teams());
        assertEquals(List.of(
                stat("MCBot", "red", 0, 2, 1, 70, 32, 18),
                stat("Ann", "blue", 0, 1, 1, 20, 30, 4),
                stat("Bob", "blue", 0, 0, 1, 14, 26, 0)), standings.players());
    }

    @Test
    void aFinishedCoOpSeriesIsTitledFinalStandingsWithTheMatchesWon() {
        var standings = SeriesStandings.of(SeriesFixtures.hunt());
        assertEquals("vault · final standings", standings.title());
        assertEquals(List.of(), standings.teams());
        assertEquals(List.of(List.of(new Seg("Won 1 of 2", "gold", false))), standings.lines());
        assertEquals(List.of("MCBot", "Ann"), standings.players().stream().map(Stat::name).toList());
        assertEquals("", standings.players().get(0).team());
        assertEquals(9, standings.players().get(1).mobKills());
    }

    @Test
    void severalDrawsArePlural() {
        var record = new SeriesRecord("s", "duel", "teams", 2);
        for (int m = 1; m <= 2; m++)
            record.add(new MatchResult(m, "lost", null, "draw", List.of("red", "blue"),
                    List.of(stat("Ann", "red", 0, 0, 0, 0, 0, 0), stat("Bob", "blue", 0, 0, 0, 0, 0, 0))));
        assertEquals("Red 0 · Blue 0 · 2 draws", plain(SeriesStandings.of(record).lines().get(0)));
    }

    @Test
    void noDrawsMeansNoDrawsPart() {
        var record = new SeriesRecord("s", "duel", "teams", 1);
        record.add(new MatchResult(1, "won", "red", null, List.of("red", "blue"),
                List.of(stat("Ann", "red", 0, 0, 0, 0, 0, 0), stat("Bob", "blue", 0, 0, 0, 0, 0, 0))));
        assertEquals("Red 1 · Blue 0", plain(SeriesStandings.of(record).lines().get(0)));
    }

    @Test
    void theTableDrawsLikeAMatchsOwn() {
        var rows = SeriesStandings.table(SeriesFixtures.duel());
        assertEquals("duel · stopped after 3 of 5", plain(rows.get(0)));
        assertEquals("Red 1 · Blue 1 · 1 draw", plain(rows.get(1)));
        assertTrue(plain(rows.get(2)).replaceAll(" +", " ").trim().equals("Kills Downs Dealt Taken Healed"), plain(rows.get(2)));
        assertTrue(rows.stream().anyMatch(r -> plain(r).startsWith("Red")), "the team rows");
        var mcbot = rows.stream().filter(r -> plain(r).trim().startsWith("MCBot")).findFirst().orElseThrow();
        assertTrue(plain(mcbot).contains("★"), "the top damage dealer is starred");
    }
}
