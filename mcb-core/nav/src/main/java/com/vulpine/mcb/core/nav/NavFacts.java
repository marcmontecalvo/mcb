package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The cells a walk reads, for the planner and the motors alike: {@code ReachWorld.routeFacts}
 * over the terrain, with the doors and gates the motor opens on the way reading as open.
 * The motors must read exactly what the planner read, or the planner's route meets a closed
 * door the motor's geometry refuses and every replan ends the same way.
 */
public final class NavFacts {
    private static final String IRON_DOOR = "minecraft:iron_door";

    private NavFacts() { }

    /**
     * A reader over a fresh {@code ReachWorld}: it caches what it reads, so make one per tick.
     * StepMotor reads {@code replaceable} to tell ground cover it places straight into from a plant it must punch first.
     */
    public static RouteGeometry.Reader reader(NavTerrain terrain, Set<Cell> keepShut) {
        return reader(new ReachWorld(terrain.world(), terrain.shapes(), terrain.blocks()), keepShut);
    }

    static RouteGeometry.Reader reader(ReachWorld world, Set<Cell> keepShut) {
        return (x, y, z) -> {
            Cell c = new Cell(x, y, z);
            return openable(world.routeFacts(c), c, keepShut);
        };
    }

    /** Doors and gates the motor can open read as open passages, except the ones the owner keeps shut. */
    public static Map<String, Object> openable(Map<String, Object> facts, Cell c, Set<Cell> keepShut) {
        if (facts == null || keepShut.contains(c) || !(facts.get("block") instanceof String block)) return facts;
        if (!opensByHand(block)) return facts;
        Map<String, Object> open = new HashMap<>(facts);
        open.put("collision_boxes", List.of());
        return open;
    }

    /** Wooden doors and every fence gate: what a hand opens. Iron needs redstone. */
    public static boolean opensByHand(String block) {
        return block.endsWith("_door") && !block.equals(IRON_DOOR) || block.endsWith("_fence_gate");
    }
}
