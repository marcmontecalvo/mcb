package com.vulpine.mcb.body;

import com.vulpine.mcb.body.WindLift.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The ways over ground that leave it on purpose, one route edge each, and what the ground must be for them. The planner
 * asks before it plans one and {@link LeapMotor} asks again before it leaves the ground, so the two agree.
 */
public enum Leap {
    /** A level sprint jump over 1 to {@link #GAP_MAX} open cells. */
    GAP,
    /** Up onto a ledge beside the body, lifted by a wind charge thrown at its own feet. */
    WIND,
    /** Down off an edge onto a water bucket poured just before the landing, and the water back in the bucket. */
    CLUTCH;

    /** The widest gap a sprint jump crosses with a run-up of one block. */
    public static final int GAP_MAX = 3;
    /** The least a wind charge is thrown for: one block up is a step. */
    public static final int WIND_MIN = 2;
    /** How far over the ledge the feet must get, for the time to drift onto it. */
    private static final double WIND_ROOM = 1;
    /** The least drop that hurts, so the least that water is poured for. */
    public static final int CLUTCH_MIN = 4;
    static final String CHARGE = "minecraft:wind_charge", WATER = "minecraft:water_bucket", BUCKET = "minecraft:bucket";

    /** A wind burst works these (its block interaction is "trigger"), and none is worked by accident. */
    private static final List<String> TRIGGERED = List.of("_door", "_trapdoor", "_fence_gate", "_button", "candle");
    private static final Set<String> TRIGGERED_BLOCKS = Set.of("minecraft:lever", "minecraft:bell");
    /** How far round the body a burst at its feet is taken to reach blocks. */
    private static final int BURST = 2;
    private static final Set<String> AIR = Set.of("minecraft:air", "minecraft:cave_air", "minecraft:void_air");
    private static final Set<String> STICKY = Set.of("minecraft:cobweb", "minecraft:powder_snow", "minecraft:sweet_berry_bush",
            "minecraft:bubble_column");

    /** The way to launch that lifts the body onto a ledge this many blocks up, the gentler first; null when none does. */
    public static Method launch(int rise) {
        WindLift table = Table.LIFT;
        for (Method m : List.of(Method.STAND, Method.JUMP)) if (table.peak(m) >= rise + WIND_ROOM) return m;
        return null;
    }

    /** The highest ledge a launch reaches. */
    public static int windMax() { return Table.WIND_MAX; }

    /** The committed table is read once, when a launch is first asked for. */
    private static final class Table {
        static final WindLift LIFT = WindLift.vanilla();
        static final int WIND_MAX = (int) Math.floor(LIFT.peak(Method.JUMP) - WIND_ROOM);
    }

    /**
     * Whether a body standing in (x, y, z) can be lifted onto the ledge {@code rise} blocks up in the next column: a whole
     * block to throw at, nothing in the way up or over the ledge, and nothing near that the burst would switch.
     */
    static boolean winds(RouteGeometry.Reader world, int x, int y, int z, int dx, int dz, int rise) {
        if (rise < WIND_MIN || launch(rise) == null) return false;
        int tx = x + dx, tz = z + dz;
        if (!floor(world.cell(x, y - 1, z)) || !floor(world.cell(tx, y + rise - 1, tz))) return false;
        for (int up = 0; up <= rise + 2; up++) if (!open(world.cell(x, y + up, z))) return false;
        for (int up = rise; up <= rise + 2; up++) if (!open(world.cell(tx, y + up, tz))) return false;
        for (int bx = -BURST; bx <= BURST; bx++) for (int by = -BURST; by <= BURST; by++) for (int bz = -BURST; bz <= BURST; bz++) {
            var cell = world.cell(x + bx, y + by, z + bz);
            if (cell != null && triggered(String.valueOf(cell.get("block")))) return false;
        }
        return true;
    }

    /**
     * Whether a body standing in (x, y, z) can drop {@code drop} blocks in the next column onto water it pours: open air
     * all the way, a whole block to pour on, and a cell there that is plain air, so that nothing is washed away.
     */
    static boolean clutches(RouteGeometry.Reader world, int x, int y, int z, int dx, int dz, int drop) {
        if (drop < CLUTCH_MIN || drop > RoutePlanner.LANDING_MAX) return false;
        int tx = x + dx, tz = z + dz, ty = y - drop;
        if (!floor(world.cell(tx, ty - 1, tz)) || !solid(world.cell(x, y - 1, z))) return false;
        var landing = world.cell(tx, ty, tz);
        if (landing == null || !AIR.contains(landing.get("block"))) return false;
        for (int cy = ty; cy <= y + 1; cy++) if (!open(world.cell(tx, cy, tz))) return false;
        return true;
    }

    /** Whether a missed pour from this height leaves the body alive: a landing on water is only tried when it does. */
    static boolean survivesMiss(int drop, String landing, FallDamage.Body body) {
        return FallDamage.damage(drop, landing, body) < body.hitPoints();
    }

    /** A whole dry block that hurts nobody. */
    private static boolean floor(Map<String, Object> c) {
        return RoutePlanner.fullDry(c) && !RoutePlanner.hazard(c);
    }

    private static boolean solid(Map<String, Object> c) {
        return c != null && c.get("collision_boxes") instanceof List<?> boxes && !boxes.isEmpty();
    }

    /** Known, dry, and nothing a flying body touches, holds on to or sticks in. */
    private static boolean open(Map<String, Object> c) {
        return c != null && RoutePlanner.dry(c) && c.get("collision_boxes") instanceof List<?> boxes && boxes.isEmpty()
                && !RoutePlanner.hazard(c) && !RoutePlanner.climbs(c) && !STICKY.contains(c.get("block"));
    }

    private static boolean triggered(String block) {
        if (TRIGGERED_BLOCKS.contains(block)) return true;
        for (String kind : TRIGGERED) if (block.endsWith(kind)) return true;
        return false;
    }
}
