package com.vulpine.mcb.core.arena.standings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** What the server log keeps of a series' board and standings: the words the players saw, without colours or padding. */
class PlainTextTest {
    @Test
    void aBoardIsItsTitleThenEachLineWithItsValue() {
        assertEquals("duel · 3 of 5 played | Red 1 win | MCBot 2 kills | Blue 1 win | Ann 1 kill | Bob 0 kills | Draws 1",
                PlainText.board(SeriesBoard.draw(SeriesFixtures.duel())));
    }

    @Test
    void aLineWithoutAValueIsItsTextAlone() {
        assertEquals("lobby | Ready up", PlainText.board(new SeriesBoard.Board("lobby", List.of(new Line("Ready up", "", "white", false, false)))));
    }

    @Test
    void aTableIsOneRowPerLineWithThePaddingClosedUp() {
        var rows = PlainText.table(SeriesStandings.table(SeriesFixtures.duel()));
        assertTrue(rows.startsWith("duel · stopped after 3 of 5 | Red 1 · Blue 1 · 1 draw | Kills Downs Dealt Taken Healed | Red "), rows);
        for (var name : List.of("MCBot", "Ann", "Bob")) assertTrue(rows.contains(" | " + name + " "), rows);
        assertTrue(!rows.contains("  "), "no padding: " + rows);
    }
}
