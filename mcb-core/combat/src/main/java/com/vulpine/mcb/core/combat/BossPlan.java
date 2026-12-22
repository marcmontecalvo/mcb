package com.vulpine.mcb.core.combat;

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
    /** The bosses a plan exists for. */
    private static final Set<String> PLANNED = Set.of("minecraft:wither", "minecraft:ender_dragon");

    /** What the bot does against the boss now. */
    public enum Phase { RANGED, MELEE }

    private BossPlan() {
    }

    /** Whether an ordered fight with this type has a plan. */
    public static boolean has(String type) {
        return PLANNED.contains(type);
    }

    /**
     * The phase at a health fraction (0..1, or {@link #UNKNOWN}). A wither is shot until it powers up, then met in
     * melee (a powered wither shrugs off arrows); the dragon is shot, its perch not being read yet.
     */
    public static Phase phase(String type, double healthFraction) {
        if ("minecraft:wither".equals(type) && healthFraction >= 0 && healthFraction <= WITHER_POWERED) return Phase.MELEE;
        return Phase.RANGED;
    }
}
