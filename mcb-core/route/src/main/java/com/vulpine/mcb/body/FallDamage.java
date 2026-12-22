package com.vulpine.mcb.body;

import java.util.Collection;
import java.util.Map;

/**
 * Health a fall costs a player body, exactly as Minecraft 26.3 computes it (read from the server jar's bytecode:
 * LivingEntity.calculateFallDamage, Block.fallOn and its overrides, CombatRules.getDamageAfterMagicAbsorb, the
 * feather_falling / protection enchantment data and the damage-type tags). Pure.
 *
 * <p>raw = floor((D' + 1e-6 - safeFall) * m * multiplier), where D' is the fall distance after the landing block
 * (beds halve it, a dripstone tip adds 2.5) and m is the landing block's factor (hay and honey 0.2, slime 0). Fall
 * damage bypasses armour; resistance takes 20% per level, then protection points (protection L, feather falling 3L,
 * capped at 20) take 4% each. Absorption soaks before health, so a body's hit points are health plus absorption.
 * Slow falling resets the fall distance every tick: no fall hurts.
 */
public final class FallDamage {
    /**
     * Health points a planned fall must leave in hand (three hearts). A fall is never the last thing that happens on a
     * walk: a mob's hit, a misjudged landing or a second unplanned drop must not kill the body after it.
     */
    public static final double HEALTH_FLOOR = 6;
    /** Vanilla Attributes.SAFE_FALL_DISTANCE default. */
    public static final double SAFE_FALL = 3;
    /** calculateFallDamage adds this before flooring: float drift in the summed fall must not hide a whole block. */
    private static final double DRIFT = 1e-6;
    private static final int MAX_PROTECTION = 20, FULL_ABSORB = 25, RESISTANCE_LEVEL = 5;
    private static final String PROTECTION = "minecraft:protection", FEATHER_FALLING = "minecraft:feather_falling";
    private static final int PROTECTION_PER_LEVEL = 1, FEATHER_FALLING_PER_LEVEL = 3;

    private FallDamage() { }

    /**
     * What decides a fall's cost for one body. safeFall is the SAFE_FALL_DISTANCE attribute (jump boost adds one a
     * level), multiplier FALL_DAMAGE_MULTIPLIER, protection the enchantment points for a fall summed over the armour
     * (EnchantmentHelper.getDamageProtection), resistance the effect's level (amplifier + 1, 0 without it).
     */
    public record Body(double health, double absorption, double safeFall, double multiplier, int protection,
                       int resistance, boolean slowFalling) {
        /** A full-health player with no effects or enchantments. */
        public static final Body HEALTHY = new Body(20, 0, SAFE_FALL, 1, 0, 0, false);

        public double hitPoints() {
            return health + absorption;
        }

        public Body withSlowFalling(boolean on) {
            return new Body(health, absorption, safeFall, multiplier, protection, resistance, on);
        }

        public Body withSafeFall(double blocks) {
            return new Body(health, absorption, blocks, multiplier, protection, resistance, slowFalling);
        }

        public Body withResistance(int levels) {
            return new Body(health, absorption, safeFall, multiplier, protection, levels, slowFalling);
        }

        public Body withHealth(double h) {
            return new Body(h, absorption, safeFall, multiplier, protection, resistance, slowFalling);
        }

        /** The same body in the armor whose pieces are enchanted with {@code worn} (see {@link FallDamage#protection}). */
        public Body withArmor(Collection<Map<String, Integer>> worn) {
            return new Body(health, absorption, safeFall, multiplier, FallDamage.protection(worn), resistance, slowFalling);
        }
    }

    /**
     * The enchantment points against a fall that worn armor gives: per piece Protection 1 a level and Feather Falling 3 a
     * level (enchantment/protection.json and feather_falling.json, damage_protection add, linear; summed over the pieces
     * by EnchantmentHelper.getDamageProtection). {@link #damage} caps the sum at 20 points.
     *
     * @param worn each worn piece's enchantments, registry id to level
     */
    public static int protection(Collection<Map<String, Integer>> worn) {
        int points = 0;
        for (Map<String, Integer> piece : worn) {
            points += Math.max(0, piece.getOrDefault(PROTECTION, 0)) * PROTECTION_PER_LEVEL;
            points += Math.max(0, piece.getOrDefault(FEATHER_FALLING, 0)) * FEATHER_FALLING_PER_LEVEL;
        }
        return points;
    }

    /** Hit points lost by falling {@code fall} blocks onto {@code landing} (a block id; null = a plain block). */
    public static double damage(double fall, String landing, Body body) {
        if (body.slowFalling() || fall <= 0) return 0;
        double distance = fall, factor = 1;
        String block = landing == null ? "" : landing;
        switch (block) {
            // SlimeBlock.fallOn: factor 0, and a sneaking body skips the damage call altogether.
            // PowderSnowBlock.fallOn never calls causeFallDamage.
            case "minecraft:slime_block", "minecraft:powder_snow" -> { return 0; }
            case "minecraft:hay_block", "minecraft:honey_block" -> factor = .2;
            // The planner sees only the block id: assume the tip points up (the worse case).
            case "minecraft:pointed_dripstone" -> { distance += 2.5; factor = 2; }
            default -> {
                // Block.fallOn multiplies the distance by 1 - fallDistanceReduction (0.5 for beds and shelf mushrooms).
                if (block.endsWith("_bed") || block.equals("minecraft:shelf_mushroom")) distance *= .5;
            }
        }
        double raw = Math.floor((distance + DRIFT - body.safeFall()) * factor * body.multiplier());
        if (raw <= 0) return 0;
        // LivingEntity.getDamageAfterMagicAbsorb and CombatRules, in the game's floats: health is a float, so the loss
        // has to round the way the game's does.
        float hurt = (float) raw;
        hurt = hurt * Math.max(0, FULL_ABSORB - RESISTANCE_LEVEL * body.resistance()) / FULL_ABSORB;
        float points = Math.max(0, Math.min(MAX_PROTECTION, body.protection()));
        return hurt * (1f - points / FULL_ABSORB);
    }

    /** A loss of {@code hp} leaves the body at {@link #HEALTH_FLOOR} or above; a harmless fall always does. */
    public static boolean leaves(Body body, double hp) {
        return hp <= 0 || body.hitPoints() - hp >= HEALTH_FLOOR;
    }

    /**
     * The deepest whole-block drop onto a plain block in 0..cap this body may take: harmless only when
     * {@code harmless}, else one that {@link #leaves} the floor. Bounds how far below a stance the planner and the
     * motors look for a landing.
     */
    public static int deepestDrop(Body body, boolean harmless, int cap) {
        for (int h = cap; h > 0; h--) {
            double hp = damage(h, null, body);
            if (hp == 0 || (!harmless && leaves(body, hp))) return h;
        }
        return 0;
    }
}
