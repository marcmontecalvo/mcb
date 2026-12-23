package com.vulpine.mcb.core.combat;

import java.util.List;
import java.util.Set;

/**
 * How an ordered boss fight is run. A never-engaged type is only fought when the owner orders it and a plan exists for
 * it here; every other boss stays refused. The phase follows the boss's health, so the bot changes what it wields as the
 * fight turns (docs/design/MOB_LADDER_2026-12-18.md section 4).
 */
public final class BossPlan {
    /** The health fraction when the body could not read it. */
    public static final double UNKNOWN = -1.0;
    /** A wither is powered at or below this share of its health: arrows and wind charges then do nothing. */
    public static final double WITHER_POWERED = 0.5;
    /** What heals the dragon from the top of each pillar: shot down before the dragon itself. */
    public static final String END_CRYSTAL = "minecraft:end_crystal";
    /** The bosses a plan exists for. */
    private static final Set<String> PLANNED = Set.of("minecraft:wither", "minecraft:ender_dragon");

    /** What the bot does against the boss now. */
    public enum Phase { RANGED, MELEE }

    /** Ticks a wither is invulnerable while it builds; its completion blast then reaches about 14 blocks. */
    public static final int BUILD_TICKS = 220;
    /** How long a wither is waited out from first sight: the build plus a margin for the blast. */
    public static final int HOLD_TICKS = BUILD_TICKS + 60;
    /** Distance kept from a building wither: past the blast's reach (power 7 hurts to about 14 blocks). */
    public static final double SAFE_DISTANCE = 16.0;
    /** How far off a boss on the ground, or near it, is looked for. */
    public static final double SIGHT = 32.0;
    /** The dragon circles its whole island, out past the pillars: it is looked for this far. */
    public static final double DRAGON_SIGHT = 192.0;
    /** How far off a flying dragon is worth an arrow. */
    public static final double DRAGON_BOW_RANGE = 60.0;
    /** How far from an end crystal its stand is, in a straight line: in bow range with a few blocks to spare. */
    private static final double CRYSTAL_SHOT = 57.0;
    /** The least and the most a stand lies back from the crystal along the ground. */
    private static final double CRYSTAL_BACK_MIN = 20.0;
    private static final double CRYSTAL_BACK_MAX = 50.0;
    /**
     * How near a perched dragon's middle the body walks: the head reaches out some 7 blocks and hurts whoever touches it,
     * and the wings throw back whoever comes closer. From here the sword meets the head.
     */
    public static final int PERCH_REACH = 10;
    /** An end crystal explodes with power 6 when it is shot: it hurts out to 12 blocks, and a margin for the body's step. */
    private static final double CRYSTAL_BLAST = 14.0;
    /** How far from a crystal beside it the body walks before shooting: the walk may stop short and still be clear. */
    public static final double CRYSTAL_CLEAR = 20.0;
    /** How far from the island's middle a stand stays: off the exit portal, whose pool takes the body out of the End. */
    private static final double PORTAL_CLEAR = 6.0;
    /** Where the dragon is fought from: this far from the island's middle, and walked back to from past the second. */
    private static final double DRAGON_STAND = 20.0;
    private static final double DRAGON_STAND_MAX = 30.0;

    private BossPlan() {
    }

    /** Whether an ordered fight with this type has a plan. */
    public static boolean has(String type) {
        return PLANNED.contains(type);
    }

    /** {@link #phase(String, double, boolean)} for a boss that is not perched. */
    public static Phase phase(String type, double healthFraction) {
        return phase(type, healthFraction, false);
    }

    /**
     * The phase at a health fraction (0..1, or {@link #UNKNOWN}). A wither is shot until it powers up, then met in
     * melee (a powered wither shrugs off arrows); the dragon is shot while it flies and met in melee while it is
     * perched on its portal (a perched dragon shrugs off arrows).
     */
    public static Phase phase(String type, double healthFraction, boolean perched) {
        if ("minecraft:wither".equals(type) && healthFraction >= 0 && healthFraction <= WITHER_POWERED) return Phase.MELEE;
        if ("minecraft:ender_dragon".equals(type) && perched) return Phase.MELEE;
        return Phase.RANGED;
    }

    /** Whether a boss is still building (waited out, not fought) this many ticks after it was first seen. */
    public static boolean holding(String type, long sinceSeen) {
        return "minecraft:wither".equals(type) && sinceSeen >= 0 && sinceSeen < HOLD_TICKS;
    }

    /** Whether a body this far from a building boss stands inside its blast. */
    public static boolean tooClose(String type, double distance) {
        return "minecraft:wither".equals(type) && distance < SAFE_DISTANCE;
    }

    /** How far off this boss is looked for. */
    public static double sight(String type) {
        return "minecraft:ender_dragon".equals(type) ? DRAGON_SIGHT : SIGHT;
    }

    /**
     * Whether the body shoots this from where it is instead of walking after it: the dragon flies, and under it may be
     * the void; an end crystal sits on its pillar and blows up whoever is beside it.
     */
    public static boolean standsGround(String type) {
        return standsGround(type, false);
    }

    /** {@link #standsGround(String)}, but a dragon perched on its portal is walked to. */
    public static boolean standsGround(String type, boolean perched) {
        return END_CRYSTAL.equals(type) || ("minecraft:ender_dragon".equals(type) && !perched);
    }

    /** Whether a boss the body does not walk after is near enough to shoot. */
    public static boolean inRange(String type, double distance) {
        return !standsGround(type) || distance <= DRAGON_BOW_RANGE;
    }

    /**
     * Where to stand, as {x, z}, to shoot an end crystal its own pillar hides or that is out of range: as far back as
     * the bow still carries, so the arrow comes in over the pillar's edge, on the side of the island's middle (0, 0),
     * where there is ground underfoot and not the void.
     */
    public static double[] crystalStand(double x, double y, double z, double bodyY) {
        return crystalStand(x, y, z, bodyY, List.of());
    }

    /** The same stand, turned about the pillar until it is off the exit portal and out of every crystal's blast. */
    public static double[] crystalStand(double x, double y, double z, double bodyY, List<double[]> crystals) {
        double out = Math.hypot(x, z);
        if (out < 1) return standToward(x, y, z, 1, 0, bodyY, List.of());
        return standToward(x, y, z, -x / out, -z / out, bodyY, crystals);
    }

    /** The stand for a crystal on the side the unit vector (ux, uz) points to. */
    static double[] standToward(double x, double y, double z, double ux, double uz, double bodyY, List<double[]> crystals) {
        double up = y - bodyY;
        double back = Math.sqrt(Math.max(0, CRYSTAL_SHOT * CRYSTAL_SHOT - up * up));
        back = Math.max(CRYSTAL_BACK_MIN, Math.min(CRYSTAL_BACK_MAX, back));
        return around(x, z, ux, uz, back, bodyY, crystals);
    }

    /**
     * Where to fight the flying dragon from, as {x, z}, for a body at (x, z) in the End: near the island's middle, which
     * the dragon circles and lands on, on the body's own side; null when it is near enough already. Out by the rim the
     * dragon is seldom in bow range, and its wings knock a body there into the void.
     */
    public static double[] dragonStand(double x, double z) {
        double out = Math.hypot(x, z);
        return out <= DRAGON_STAND_MAX ? null : new double[] {x / out * DRAGON_STAND, z / out * DRAGON_STAND};
    }

    /** Whether an end crystal going off this far away hurts the body. */
    public static boolean inBlast(double distance) {
        return distance < CRYSTAL_BLAST;
    }

    /** Where a body beside a crystal walks before shooting it: straight away from it, clear of the others too. */
    public static double[] clearOf(double[] crystal, double bodyX, double bodyY, double bodyZ, List<double[]> crystals) {
        double dx = bodyX - crystal[0];
        double dz = bodyZ - crystal[2];
        double away = Math.hypot(dx, dz);
        if (away < 0.01) {
            dx = 1;
            dz = 0;
            away = 1;
        }
        return around(crystal[0], crystal[2], dx / away, dz / away, CRYSTAL_CLEAR, bodyY, crystals);
    }

    /** The point {@code back} from (x, z), turned as little as it takes to be a safe place to stand. */
    private static double[] around(double x, double z, double ux, double uz, double back, double bodyY,
                                   List<double[]> crystals) {
        for (int i = 0; i <= 72; i++) {
            double turn = Math.toRadians(5.0 * ((i + 1) / 2) * (i % 2 == 0 ? -1 : 1));
            double px = x + (ux * Math.cos(turn) - uz * Math.sin(turn)) * back;
            double pz = z + (ux * Math.sin(turn) + uz * Math.cos(turn)) * back;
            boolean safe = Math.hypot(px, pz) >= PORTAL_CLEAR && crystals.stream().noneMatch(c ->
                inBlast(Math.sqrt(Math.pow(px - c[0], 2) + Math.pow(bodyY - c[1], 2) + Math.pow(pz - c[2], 2))));
            if (safe) return new double[] {px, pz};
        }
        return new double[] {x + ux * back, z + uz * back};
    }
}
