package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.core.nav.IronDoors;
import com.vulpine.mcb.core.nav.NavFacts;
import com.vulpine.mcb.core.nav.NavTerrain;
import com.vulpine.mcb.core.reach.DoorSwitches;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.sim.physics.Aabb;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * A walking body opens the doors and gates it comes to, the way a player does, and shuts each one behind
 * it (the mod's BuildingMoves). Doors the walk keeps shut are walls.
 */
final class Doors {
    private static final double OPEN_REACH = 1.5, PASSED_BY = 2.5;

    private final MotorBody body;
    private final WorldView world;
    /** Doors this body opened, and whether it has stood in the doorway since. */
    private final Map<Cell, Boolean> opened = new TreeMap<>();

    private record Pressed(Cell door, long until) {}

    /** How long a stone button stays in. */
    private static final int BUTTON = 20;
    private final NavTerrain terrain;
    private final IronDoors iron = new IronDoors();
    private final Map<Cell, Pressed> pressed = new TreeMap<>();
    private final Map<Cell, Cell> thrown = new TreeMap<>();
    private long ticks;

    Doors(MotorBody body, NavTerrain terrain) {
        this.body = body;
        this.terrain = terrain;
        this.world = terrain.world();
    }

    private ReachWorld reach() {
        return new ReachWorld(world, terrain.shapes(), terrain.blocks());
    }

    void openNear(Set<Cell> keepShut) {
        PlayerPhysics p = body.physics();
        Cell feet = new Cell((int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z()));
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 0; dy <= 1; dy++) {
                    Cell c = feet.offset(dx, dy, dz);
                    if (isShut(c) && !kept(c, keepShut) && !DoorSwitches.hatch(reach(), c) && distance(p, c) <= OPEN_REACH) {
                        body.toggle(c);
                        opened.put(c, false);
                    }
                }
            }
        }
    }

    /** Opens a hatch to climb through, or uses the switch of an iron door on the way, which opens at once and shuts when a button comes out again. */
    void switchNear(List<Cell> ahead, Set<Cell> keepShut) {
        PlayerPhysics p = body.physics();
        Cell by = iron.next(reach(), ahead, keepShut, p.x(), p.y(), p.z(), ticks);
        if (by == null) return;
        if (isShut(by)) { // a wooden hatch
            body.toggle(by);
            opened.put(by, false);
            return;
        }
        Cell door = iron.doorOf(by);
        body.toggle(by);
        body.toggle(door);
        if (!BlockState.name(world.state(by)).equals("minecraft:lever")) pressed.put(by, new Pressed(door, ticks + BUTTON));
        else thrown.put(by, door);
    }

    void closeBehind() {
        ticks++;
        PlayerPhysics p = body.physics();
        for (var it = pressed.entrySet().iterator(); it.hasNext();) {
            var button = it.next();
            if (ticks < button.getValue().until) continue;
            body.toggle(button.getKey());
            if ("true".equals(BlockState.property(world.state(button.getValue().door), "open"))) body.toggle(button.getValue().door);
            it.remove();
        }
        Cell back = thrown.isEmpty() ? null : iron.putBack(reach(), p.x(), p.y(), p.z());
        if (back != null) {
            body.toggle(back);
            body.toggle(thrown.remove(back));
        }
        for (var it = opened.entrySet().iterator(); it.hasNext();) {
            var door = it.next();
            Cell c = door.getKey();
            if (!"true".equals(open(c))) {
                it.remove(); // broken, or shut already
                continue;
            }
            if (p.box().intersects(new Aabb(c.x(), c.y() - 1, c.z(), c.x() + 1, c.y() + 2, c.z() + 1))) {
                door.setValue(true);
            } else if (door.getValue() || distance(p, c) > PASSED_BY) {
                body.toggle(c);
                it.remove();
            }
        }
    }

    private boolean isShut(Cell c) {
        return "false".equals(open(c));
    }

    /** The open property of a door or gate a hand opens, else null. */
    private String open(Cell c) {
        String state = world.state(c);
        return state != null && NavFacts.opensByHand(BlockState.name(state)) ? BlockState.property(state, "open") : null;
    }

    private boolean kept(Cell c, Set<Cell> keepShut) {
        String half = BlockState.property(world.state(c), "half");
        boolean door = "lower".equals(half) || "upper".equals(half); // a trapdoor's half is top or bottom: one cell
        return keepShut.contains(c) || (door && keepShut.contains(c.offset(0, half.equals("lower") ? 1 : -1, 0)));
    }

    private static double distance(PlayerPhysics p, Cell c) {
        double dx = p.x() - c.x() - .5, dy = p.y() - c.y(), dz = p.z() - c.z() - .5;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
