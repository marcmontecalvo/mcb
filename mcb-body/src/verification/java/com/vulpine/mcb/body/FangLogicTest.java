package com.vulpine.mcb.body;

import java.util.List;

public final class FangLogicTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    private static boolean[] open(int... shut) {
        boolean[] out = {true, true, true, true, true, true, true, true};
        for (int i : shut) out[i] = false;
        return out;
    }

    public static void main(String[] args) {
        // a line of fangs along x, the way an evoker 8 blocks off sends them: the body steps across it, not along it
        var line = List.of(new double[] {-1.25, 0}, new double[] {0, 0}, new double[] {1.25, 0});
        check(FangLogic.bites(line), "standing in the line");
        int way = FangLogic.way(line, open(), -1);
        check(FangLogic.DX[way] == 0 && FangLogic.DZ[way] != 0, "straight across the line: " + way);
        check(FangLogic.way(line, open(way), -1) != way, "the shut side is not taken");
        // keeps to the side it set off on, once its first step has made the two sides unequal or not
        int other = FangLogic.way(line, open(way), -1);
        check(FangLogic.way(line, open(), other) == other, "no turning back halfway");
        check(FangLogic.way(line, open(0, 1, 2, 3, 4, 5, 6, 7), -1) == -1, "walled in: nowhere");
        // out of their bite: nothing to do
        check(!FangLogic.bites(List.of(new double[] {0, 1.2})), "a step off the line");
        check(!FangLogic.bites(List.of()), "no fangs");
        check(FangLogic.bites(List.of(new double[] {0.5, 0.5})), "a corner of the bite");
        System.out.println("FangLogicTest ok");
    }
}