package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Grown leaves more than six leaves away from any log go, each at a random tick of its own, and leave their loot. */
final class LeafDecay {
    private static final int HOLDS = 6;
    /** The game ticks 3 random cells of the 4096 of a section each tick. */
    private static final double CHANCE = 3.0 / 4096;
    private static final int[][] SIDES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private final SimWorld world;
    private final Random random = new Random(0);
    private final Set<Cell> suspects = new TreeSet<>();
    private final Map<Cell, Long> due = new TreeMap<>();
    private long now;

    LeafDecay(SimWorld world) { this.world = world; }

    private static boolean log(String state) {
        return state != null && (BlockState.name(state).endsWith("_log") || BlockState.name(state).endsWith("_wood"));
    }

    private static boolean leaf(String state) { return state != null && BlockState.name(state).endsWith("_leaves"); }

    private static boolean grown(String state) { return leaf(state) && !"true".equals(BlockState.property(state, "persistent")); }

    /** A log or a leaf that went may have held the leaves near it. */
    void changed(Cell cell, String was, String now) {
        if (!log(was) && !leaf(was) || log(now)) return;
        for (Cell near : new Box(cell.offset(-HOLDS, -HOLDS, -HOLDS), cell.offset(HOLDS, HOLDS, HOLDS))) {
            if (grown(world.state(near))) suspects.add(near);
        }
    }

    void tick() {
        now++;
        for (Cell cell : suspects) {
            if (!due.containsKey(cell) && !held(cell)) due.put(cell, now + (long) Math.ceil(Math.log(1 - random.nextDouble()) / Math.log(1 - CHANCE)));
        }
        suspects.clear();
        for (Cell cell : due.entrySet().stream().filter(e -> e.getValue() <= now).map(Map.Entry::getKey).toList()) {
            due.remove(cell);
            String state = world.state(cell);
            if (!grown(state) || held(cell)) continue;
            world.set(cell, BlockState.AIR);
            world.lose(cell, state);
        }
    }

    private boolean held(Cell leaf) {
        Set<Cell> seen = new HashSet<>(Set.of(leaf));
        var edge = new ArrayDeque<>(Set.of(leaf));
        for (int steps = 0; steps < HOLDS; steps++) {
            var next = new ArrayDeque<Cell>();
            for (Cell at : edge) {
                for (int[] side : SIDES) {
                    Cell to = at.offset(side[0], side[1], side[2]);
                    String state = world.state(to);
                    if (log(state)) return true;
                    if (leaf(state) && seen.add(to)) next.add(to);
                }
            }
            edge = next;
        }
        return false;
    }
}
