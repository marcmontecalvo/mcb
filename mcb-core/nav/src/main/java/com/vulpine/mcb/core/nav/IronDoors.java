package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.reach.DoorSwitches;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One body's hands at the iron doors on its way, and at the trapdoors it climbs through: asked every tick of a walk, it names the button or lever
 * to use now, or the wooden trapdoor itself.
 * It uses one only for a shut door the route goes through next, and once behind it puts a lever back that it threw,
 * when it still gets at it. A switch that twice did not open its door is left alone: the walk finds the door shut and
 * goes round.
 */
public final class IronDoors {
    /** From here on a running body gets through before a stone button comes out again. */
    private static final double NEAR = 2.5;
    /** So long a door has to open; dust passes a signal on at once, and a door follows it. */
    private static final int OPENS_WITHIN = 5;
    private static final int TRIES = 2;
    /** Further off than this the body is done with a door. */
    private static final double LEFT = 8;
    private static final double HALF_WIDTH = .3;

    private static final class Used {
        Cell by;
        boolean lever, through;
        int times;
        long at;
    }

    private final Map<Cell, Used> used = new LinkedHashMap<>();

    /**
     * The switch to use now, or null.
     *
     * @param ahead the cells of the route the body has still to get to, the next one first
     */
    public Cell next(ReachWorld world, List<Cell> ahead, Set<Cell> keepShut, double x, double y, double z, long tick) {
        Vec eye = new Vec(x, y + ReachCheck.EYE_HEIGHT, z);
        Cell from = new Cell((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        for (int i = 0; i < ahead.size(); from = ahead.get(i++)) {
            Cell c = hatch(world, from, ahead.get(i));
            boolean hatch = c != null;
            if (!hatch) c = ahead.get(i);
            if (away(c, x, y, z) > NEAR) break;
            if (!hatch && !DoorSwitches.shut(world.state(c)) || keepShut.contains(c) || !hatch && keepShut.contains(c.offset(0, 1, 0))) continue;
            Used door = used.get(c);
            if (door != null && (door.times >= TRIES || tick - door.at < OPENS_WITHIN)) return null;
            Cell by = hatch && !DoorSwitches.iron(world.state(c)) ? c : DoorSwitches.inReach(world, DoorSwitches.of(world, c), eye);
            if (by == null) return null;
            if (door == null) used.put(c, door = new Used());
            door.by = by;
            door.lever = lever(world, by);
            door.through = false;
            door.times++;
            door.at = tick;
            return by;
        }
        return null;
    }

    /** The door or hatch {@link #next} last named this switch for, or null. */
    public Cell doorOf(Cell by) {
        Cell door = null;
        long at = Long.MIN_VALUE;
        for (Map.Entry<Cell, Used> entry : used.entrySet()) {
            if (!by.equals(entry.getValue().by) || entry.getValue().at < at) continue;
            door = entry.getKey();
            at = entry.getValue().at;
        }
        return door;
    }

    /** The shut hatch a step up or down goes through, or null; one the body only crosses is a floor. The climb is in the lower cell's column. */
    private static Cell hatch(ReachWorld world, Cell from, Cell to) {
        if (from.y() == to.y()) return null;
        Cell low = from.y() < to.y() ? from : to, high = low == from ? to : from;
        for (int y = low.y(); y <= high.y(); y++) {
            Cell c = new Cell(low.x(), y, low.z());
            if (!DoorSwitches.hatch(world, c)) continue;
            // in the lowest cell a lid at the bottom is what the body comes to stand on
            if (y > low.y() || low == to && "top".equals(BlockState.property(world.state(c), "half"))) return c;
        }
        return null;
    }

    /** The lever to put back now, or null: asked every tick, also when no walk runs. */
    public Cell putBack(ReachWorld world, double x, double y, double z) {
        for (Map.Entry<Cell, Used> entry : new ArrayList<>(used.entrySet())) {
            Cell c = entry.getKey();
            Used door = entry.getValue();
            String state = world.state(c);
            boolean open = state != null && "true".equals(BlockState.property(state, "open"));
            if (open) door.times = 0;
            boolean inside = Math.abs(x - c.x() - .5) < .5 + HALF_WIDTH && Math.abs(z - c.z() - .5) < .5 + HALF_WIDTH && Math.abs(y - c.y()) < 2;
            if (inside) door.through = true;
            else if (away(c, x, y, z) > LEFT) used.remove(c);
            else if (door.through && open && door.lever) {
                boolean on = lever(world, door.by) && "true".equals(BlockState.property(world.state(door.by), "powered"));
                if (!on) used.remove(c);
                else if (DoorSwitches.inReach(world, List.of(door.by), new Vec(x, y + ReachCheck.EYE_HEIGHT, z)) != null) {
                    used.remove(c);
                    return door.by;
                }
            }
        }
        return null;
    }

    private static boolean lever(ReachWorld world, Cell c) {
        String state = world.state(c);
        return state != null && BlockState.name(state).equals("minecraft:lever");
    }

    private static double away(Cell c, double x, double y, double z) {
        double dx = x - c.x() - .5, dy = y - c.y(), dz = z - c.z() - .5;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
