package com.vulpine.mcb.lab;

import java.util.List;
import java.util.Set;

/**
 * The viewing aid's input and output: the stance and block tags each body publishes (mcb-body's BodyMarksTest holds the
 * same literals) and the dust points drawn from them.
 */
public final class NaturalMarksTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static long count(List<NaturalMarks.Dot> dots, boolean goal) {
        return dots.stream().filter(d -> d.goal() == goal).count();
    }

    public static void main(String[] args) {
        // What a body publishes.
        var both = NaturalMarks.parse(Set.of("mcb_bot", "mcb_mark_stance=8,64,5", "mcb_mark_block=9,65,5"));
        check(both.stance().equals(new NaturalMarks.Cell(8, 64, 5)) && both.block().equals(new NaturalMarks.Cell(9, 65, 5)), "both tags read");
        var negative = NaturalMarks.parse(Set.of("mcb_mark_stance=-3,-60,-1000"));
        check(negative.stance().equals(new NaturalMarks.Cell(-3, -60, -1000)) && negative.block() == null, "negative cells, no block");
        check(NaturalMarks.parse(Set.of("mcb_bot", "someone")).equals(NaturalMarks.NONE), "no mark tags, no marks");
        check(NaturalMarks.parse(Set.of("mcb_mark_stance=1,2", "mcb_mark_block=a,b,c", "mcb_mark_stance=")).equals(NaturalMarks.NONE),
                "a mangled tag is no mark");

        // A bot's stance: the green ring (24 dots, 0.6 out, 0.2 above the feet) and a short beam (2 dots).
        var one = NaturalMarks.dots(List.of(NaturalMarks.parse(Set.of("mcb_mark_stance=8,64,5"))), null);
        check(count(one, true) == 24 + 2 && count(one, false) == 0, "ring and beam: " + one.size());
        var ring = one.get(0);
        check(Math.abs(Math.hypot(ring.x() - 8.5, ring.z() - 5.5) - 0.6) < 1e-9 && Math.abs(ring.y() - 64.2) < 1e-9, "the ring's place");
        check(one.stream().skip(24).allMatch(d -> d.x() == 8.5 && d.z() == 5.5 && (d.y() == 64 || d.y() == 66)), "the beam stands over the cell");

        // A bot's block: the yellow outline, 12 edges of 4 dots, round the block.
        var block = NaturalMarks.dots(List.of(NaturalMarks.parse(Set.of("mcb_mark_block=9,65,5"))), null);
        check(count(block, false) == 48 && count(block, true) == 0, "outline only: " + block.size());
        check(block.stream().allMatch(d -> d.x() >= 9 && d.x() <= 10 && d.y() >= 65 && d.y() <= 66 && d.z() >= 5 && d.z() <= 6), "inside the block's box");

        // Several bots: each one's stance and block.
        var team = NaturalMarks.dots(List.of(NaturalMarks.parse(Set.of("mcb_mark_stance=0,64,0", "mcb_mark_block=1,64,0")),
                NaturalMarks.parse(Set.of("mcb_mark_stance=30,70,30", "mcb_mark_block=31,70,30")), NaturalMarks.NONE), null);
        check(count(team, true) == 2 * 26 && count(team, false) == 2 * 48, "two bots, two rings and two outlines: " + team.size());

        // No bot has a stance: the session's goal and its radius, a tall beam; nothing at all without one.
        var goal = new NaturalMarks.Goal(100.5, 64, 100.5, 3);
        var fallback = NaturalMarks.dots(List.of(NaturalMarks.NONE), goal);
        check(count(fallback, true) == 24 + 12 && fallback.get(0).x() > 100.5 + 2.9, "the session's own goal ring");
        check(NaturalMarks.dots(List.of(), null).isEmpty(), "nothing to show");
        var blockOnly = NaturalMarks.dots(List.of(NaturalMarks.parse(Set.of("mcb_mark_block=9,65,5"))), goal);
        check(count(blockOnly, true) == 36 && count(blockOnly, false) == 48, "a block alone keeps the session goal in view");
        var withStance = NaturalMarks.dots(List.of(NaturalMarks.parse(Set.of("mcb_mark_stance=8,64,5"))), goal);
        check(count(withStance, true) == 26, "a stance replaces the session goal");
        System.out.println("NaturalMarksTest ok");
    }
}
