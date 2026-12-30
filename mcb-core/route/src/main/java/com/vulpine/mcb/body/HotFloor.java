package com.vulpine.mcb.body;

import java.util.List;
import java.util.Map;

/**
 * Magma as a body that already stands on it sees it. No way leads onto magma: it is a hazard to {@link RouteGeometry} and
 * {@link RoutePlanner}. But a jump may drift onto it, and there the same rule left the body no stance to set out from, not even
 * on open ground, so that it stood there until it had burned to death. For as long as it stands on magma all of it is a floor,
 * at a price ({@link #HURTS}), so the body takes the shortest way off and does its digging and building after that.
 */
public final class HotFloor {
    private static final String MAGMA = "minecraft:magma_block";
    /** Marks the cells of a hot floor. */
    private static final String HOT = "hot";
    /**
     * What a tick on magma counts for beside one elsewhere: it takes a point of health every ten ticks, and a point is worth
     * {@link RoutePlanner#HURT_TICKS_PER_POINT} ticks.
     */
    static final double HURTS = 1 + RoutePlanner.HURT_TICKS_PER_POINT / 10;
    /** Stands in for the magma: a full block that is none of the hazards and that nobody digs. */
    private static final Map<String, Object> FLOOR = Map.of("block", "minecraft:bedrock", "fluid", "minecraft:empty",
            "collision_boxes", List.of(List.of(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)), HOT, true);
    private static final double HALF_WIDTH = .3 - 1e-6;

    private HotFloor() { }

    /** The world as a body with its feet at (x, y, z) sees it: {@code world} itself unless magma is what holds it up. */
    public static RouteGeometry.Reader of(RouteGeometry.Reader world, double x, double y, double z) {
        if (!on(world, x, y, z)) return world;
        return (cx, cy, cz) -> {
            var cell = world.cell(cx, cy, cz);
            return magma(cell) ? FLOOR : cell;
        };
    }

    /** Magma is under the middle of the body, or under its edge with nothing under the middle. */
    private static boolean on(RouteGeometry.Reader world, double x, double y, double z) {
        int floor = (int) Math.floor(y + 1e-6) - 1;
        if (y - Math.floor(y + 1e-6) > .1) return false;  // on something lower than a block, or in the air
        var middle = world.cell((int) Math.floor(x), floor, (int) Math.floor(z));
        if (magma(middle)) return true;
        if (middle == null || !List.of().equals(middle.get("collision_boxes"))) return false;
        for (double ox : new double[] {-HALF_WIDTH, HALF_WIDTH}) for (double oz : new double[] {-HALF_WIDTH, HALF_WIDTH})
            if (magma(world.cell((int) Math.floor(x + ox), floor, (int) Math.floor(z + oz)))) return true;
        return false;
    }

    private static boolean magma(Map<String, Object> cell) { return cell != null && MAGMA.equals(cell.get("block")); }

    static boolean hot(Map<String, Object> cell) { return cell != null && cell.containsKey(HOT); }
}
