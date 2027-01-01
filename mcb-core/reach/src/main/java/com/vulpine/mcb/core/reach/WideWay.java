package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The way of an animal that is led: through no gate or door that is shut, and one that is wider than a block (a horse, a camel) only where two blocks side
 * by side are free.
 */
public final class WideWay {
    private static final int[] LEVELS = {0, 1, -1};
    /** How many cells are looked at before there is said to be no way. */
    private static final int MOST = 20_000;

    private WideWay() {}

    /** Two by two columns are free, this one among them. */
    public static boolean roomy(ReachWorld world, Cell c) {
        for (int x = -1; x <= 0; x++) {
            for (int z = -1; z <= 0; z++) {
                Cell a = c.offset(x, 0, z);
                if (world.hangs(a) && world.hangs(a.offset(1, 0, 0)) && world.hangs(a.offset(0, 0, 1)) && world.hangs(a.offset(1, 0, 1))) return true;
            }
        }
        return false;
    }

    /** The shortest way on foot, the start left out; empty when there is none, or when it starts at the goal. */
    public static List<Cell> path(ReachWorld world, Cell from, Set<Cell> to, boolean wide) {
        Map<Cell, Cell> before = new HashMap<>();
        ArrayDeque<Cell> open = new ArrayDeque<>(List.of(from));
        before.put(from, from);
        while (!open.isEmpty() && before.size() < MOST) {
            Cell c = open.poll();
            if (to.contains(c)) return back(before, c);
            for (Face f : Face.values()) {
                if (!f.horizontal()) continue;
                for (int dy : LEVELS) {
                    Cell n = f.step(c).offset(0, dy, 0);
                    if (before.containsKey(n) || !world.standable(n) || wide && !roomy(world, n)) continue;
                    before.put(n, c);
                    open.add(n);
                }
            }
        }
        return List.of();
    }

    private static List<Cell> back(Map<Cell, Cell> before, Cell end) {
        List<Cell> way = new ArrayList<>();
        for (Cell c = end; !before.get(c).equals(c); c = before.get(c)) way.add(c);
        return way.reversed();
    }
}
