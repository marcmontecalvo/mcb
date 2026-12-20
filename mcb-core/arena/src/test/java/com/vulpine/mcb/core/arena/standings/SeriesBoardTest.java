package com.vulpine.mcb.core.arena.standings;

import static com.vulpine.mcb.core.arena.standings.SeriesFixtures.stat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The sidebar between matches: each team's wins with its players' series kills, or in co-op the matches won. */
class SeriesBoardTest {
    @Test
    void theBoardShowsEachTeamsWinsAndEachPlayersKills() {
        var board = SeriesBoard.draw(SeriesFixtures.duel());
        assertEquals("duel · 3 of 5 played", board.title());
        assertEquals(List.of(
                new Line("Red", "1 win", "red", true, false),
                new Line(" MCBot", "2 kills", "red", false, false),
                new Line("Blue", "1 win", "blue", true, false),
                new Line(" Ann", "1 kill", "blue", false, false),
                new Line(" Bob", "0 kills", "blue", false, false),
                new Line("Draws", "1", "gray", false, false)), board.lines());
    }

    @Test
    void aCoOpBoardShowsTheMatchesWonAndEveryonesKills() {
        var board = SeriesBoard.draw(SeriesFixtures.hunt());
        assertEquals("vault · final", board.title());
        assertEquals(List.of(
                new Line("Won", "1 of 2", "gold", true, false),
                new Line("MCBot", "11 kills", "white", false, false),
                new Line("Ann", "9 kills", "white", false, false)), board.lines());
    }

    @Test
    void playersAreRankedByKillsAndTiesKeepRosterOrder() {
        var record = new SeriesRecord("s", "duel", "teams", 1);
        record.add(new MatchResult(1, "won", "red", null, List.of("red", "blue"), List.of(
                stat("Ann", "red", 0, 1, 0, 0, 0, 0), stat("Bob", "red", 0, 3, 0, 0, 0, 0), stat("Cy", "red", 0, 1, 0, 0, 0, 0),
                stat("Dee", "blue", 0, 0, 0, 0, 0, 0))));
        var texts = SeriesBoard.draw(record).lines().stream().map(l -> l.text().strip()).toList();
        assertEquals(List.of("Red", "Bob", "Ann", "Cy", "Blue", "Dee"), texts);
    }

    @Test
    void noDrawsLineWhenNobodyDrew() {
        var record = new SeriesRecord("s", "duel", "teams", 1);
        record.add(new MatchResult(1, "won", "red", null, List.of("red", "blue"),
                List.of(stat("Ann", "red", 0, 0, 0, 0, 0, 0), stat("Bob", "blue", 0, 0, 0, 0, 0, 0))));
        assertTrue(SeriesBoard.draw(record).lines().stream().noneMatch(l -> l.text().equals("Draws")));
    }

    @Test
    void eightAgainstEightFitsFifteenLines() {
        var players = new ArrayList<Stat>();
        for (int i = 0; i < 8; i++) { players.add(stat("r" + i, "red", 0, i, 0, 0, 0, 0)); players.add(stat("b" + i, "blue", 0, i, 0, 0, 0, 0)); }
        var record = new SeriesRecord("s", "big", "teams", 1);
        record.add(new MatchResult(1, "won", "red", null, List.of("red", "blue"), players));
        var texts = SeriesBoard.draw(record).lines().stream().map(l -> l.text().strip()).toList();
        assertEquals(15, texts.size());
        assertEquals("Red", texts.get(0));
        assertEquals("r7", texts.get(1));
        assertEquals("+2 more", texts.get(7));
        assertEquals("Blue", texts.get(8));
        assertEquals("+3 more", texts.get(14));
    }

    @Test
    void aRaceSeriesIsBoardedLikeTeams() {
        var record = new SeriesRecord("s", "pits", "race", 2);
        record.add(new MatchResult(1, "won", "blue", null, List.of("red", "blue"),
                List.of(stat("Ann", "red", 1, 0, 0, 0, 0, 0), stat("Bob", "blue", 4, 0, 0, 0, 0, 0))));
        var lines = SeriesBoard.draw(record).lines();
        assertEquals("Blue", lines.get(2).text());
        assertEquals("1 win", lines.get(2).value());
        assertEquals("pits · 1 of 2 played", SeriesBoard.draw(record).title());
    }

    @Test
    void theTitleSaysFinalOnceEveryMatchIsPlayed() {
        var record = new SeriesRecord("s", "duel", "teams", 1);
        record.add(new MatchResult(1, "won", "red", null, List.of("red"), List.of(stat("Ann", "red", 0, 0, 0, 0, 0, 0))));
        assertEquals("duel · final", SeriesBoard.draw(record).title());
    }

    @Test
    void aSeriesNoMatchHasBeenPlayedInIsAnEmptyCoOpBoard() {
        var board = SeriesBoard.draw(new SeriesRecord("s", "vault", "waves", 3));
        assertEquals("vault · 0 of 3 played", board.title());
        assertEquals(List.of(new Line("Won", "0 of 0", "gold", true, false)), board.lines());
    }
}
