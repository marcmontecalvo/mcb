package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Repeaters that are locked in the drawing. A repeater or comparator that runs into its side with power locks it, and
 * then it goes on giving what it gave, whatever it gets: it remembers. So what it remembers depends on the order in
 * which the two come. One that is off goes in after its lock has power, and is locked before it hears of its input; one
 * that is on gets its lock last.
 */
public final class Latches {
    /** Each locked repeater with the cells that lock it. */
    private final Map<Cell, List<Cell>> locks = new LinkedHashMap<>();
    /** The other way round: which one a lock is for. */
    private final Map<Cell, Cell> of = new LinkedHashMap<>();
    private final Map<Cell, String> plan;
    private final WorldView world;

    public Latches(Map<Cell, String> plan, WorldView world) {
        this.plan = plan;
        this.world = world;
        plan.forEach((cell, state) -> {
            if (!state.startsWith("minecraft:repeater[") || !"true".equals(BlockState.property(state, "locked"))) return;
            boolean alongX = List.of("east", "west").contains(String.valueOf(BlockState.property(state, "facing")));
            List<Cell> sides = new ArrayList<>();
            for (int way : new int[] {-1, 1}) {
                Cell side = alongX ? cell.offset(0, 0, way) : cell.offset(way, 0, 0);
                String facing = alongX ? way < 0 ? "north" : "south" : way < 0 ? "west" : "east"; // away from the repeater it runs into
                String there = plan.get(side);
                if (there != null && (there.startsWith("minecraft:repeater[") || there.startsWith("minecraft:comparator["))
                        && facing.equals(BlockState.property(there, "facing")) && on(there)) sides.add(side);
            }
            if (sides.isEmpty()) return;
            locks.put(cell, sides);
            sides.forEach(side -> of.put(side, cell));
        });
    }

    /** There is no locked repeater in the drawing. */
    public boolean none() {
        return locks.isEmpty();
    }

    /** A locked repeater or a lock of one belongs there. */
    public boolean part(Cell cell) {
        return locks.containsKey(cell) || of.containsKey(cell);
    }

    /** Every locked repeater of the drawing and every lock of one. */
    public Set<Cell> parts() {
        Set<Cell> out = new TreeSet<>(locks.keySet());
        out.addAll(of.keySet());
        return out;
    }

    /** What belongs in the cell would make a repeater remember the wrong thing if it went in now. */
    public boolean early(Cell cell) {
        List<Cell> sides = locks.get(cell);
        if (sides != null && !on(plan.get(cell))) return sides.stream().noneMatch(side -> on(world.state(side)));
        Cell latch = of.get(cell);
        return latch != null && on(plan.get(latch)) && !on(world.state(latch));
    }

    /**
     * What has to come out and go in again, for a repeater that is locked now and remembers the wrong thing: that one, or
     * its locks when it should be on.
     */
    public List<Cell> wrong() {
        TreeSet<Cell> out = new TreeSet<>();
        locks.forEach((cell, sides) -> {
            String now = world.state(cell);
            if (now == null || !"true".equals(BlockState.property(now, "locked")) || on(now) == on(plan.get(cell))) return;
            if (!on(plan.get(cell))) out.add(cell);
            else sides.stream().filter(side -> on(world.state(side))).forEach(out::add);
        });
        return List.copyOf(out);
    }

    private static boolean on(String state) {
        return state != null && "true".equals(BlockState.property(state, "powered"));
    }
}
