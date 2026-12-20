package com.vulpine.mcb.core.arena.standings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class FitTest {
    private static Line row(String text) { return new Line(text, "", "white", false, false); }

    private static Section section(String head, int members) {
        var rows = new ArrayList<Line>();
        for (int i = 0; i < members; i++) rows.add(row(head + i));
        return new Section(head.isEmpty() ? null : new Line(head, "", "red", true, false), rows);
    }

    private static List<String> texts(List<Line> lines) { return lines.stream().map(l -> l.text().strip()).toList(); }

    @Test
    void nothingToShow() {
        assertTrue(Fit.fit(List.of(), 15).isEmpty());
    }

    @Test
    void everythingThatFitsIsShownInOrder() {
        var out = Fit.fit(List.of(section("A", 2), section("B", 1)), 15);
        assertEquals(List.of("A", "A0", "A1", "B", "B0"), texts(out));
    }

    @Test
    void sectionsWithoutAHeadHaveNoHeadLine() {
        var out = Fit.fit(List.of(section("", 2)), 15);
        assertEquals(List.of("0", "1"), texts(out));
    }

    @Test
    void everyHeadStaysAndMembersShareWhatIsLeftRoundRobin() {
        var out = Fit.fit(List.of(section("A", 8), section("B", 8)), 15);
        assertEquals(15, out.size());
        var shown = texts(out);
        assertEquals("A", shown.get(0));
        assertEquals("A0", shown.get(1));
        assertEquals("+2 more", shown.get(7));
        assertEquals("B", shown.get(8));
        assertEquals("+3 more", shown.get(14));
    }

    @Test
    void aFoldNoteIsGrayAndPlain() {
        var note = Fit.fit(List.of(section("A", 20)), 5).get(4);
        assertEquals("  +17 more", note.text());
        assertEquals("gray", note.color());
        assertTrue(!note.bold() && !note.struck());
        assertEquals("", note.value());
    }

    @Test
    void aSmallSectionKeepsAllItsMembersWhileABigOneFolds() {
        var out = Fit.fit(List.of(section("A", 1), section("B", 30)), 10);
        var shown = texts(out);
        assertEquals(10, out.size());
        assertEquals(List.of("A", "A0", "B"), shown.subList(0, 3));
        assertTrue(shown.get(9).startsWith("+"), "the big one ends with its count: " + shown);
    }

    @Test
    void headsAlonePastTheLimitAreCutAtTheLimit() {
        var out = Fit.fit(List.of(section("A", 0), section("B", 0), section("C", 0)), 2);
        assertEquals(List.of("A", "B"), texts(out));
    }

    @Test
    void theBoardHoldsFifteenLines() {
        assertEquals(15, Fit.BOARD_LINES);
    }
}
