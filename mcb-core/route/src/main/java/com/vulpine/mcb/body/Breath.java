package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Vitals;

/**
 * Vanilla oxygen budgeting for underwater diving and surfacing. Uses vanilla player rates
 * (300 max air, -1 air/tick underwater slowed by {@code OXYGEN_BONUS} Respiration enchantment,
 * +4 air/tick when head is out, {@code water_breathing} / {@code conduit_power} /
 * {@code breath_of_the_nautilus} protection) and conservative movement speeds from {@link RoutePlanner}.
 */
public final class Breath {
    /** Vanilla maximum air supply in ticks (15 seconds). */
    public static final int MAX_AIR = 300;
    /** Minimum air buffer kept after returning from a planned dive. */
    public static final int RESERVE_AIR = 40;
    /** Emergency air margin above ascent cost before aborting an active dive or break. */
    public static final int EMERGENCY_RESERVE = 35;
    /** Air allowance for reaching and interacting with a submerged target at the goal stance. */
    public static final int ACTION_AIR = 20;
    /** Vanilla air gained per tick while head is out of water (LivingEntity.increaseAirSupply). */
    public static final int REFILL_PER_TICK = 4;

    /** Conservative air ticks spent per block for vertical descent, ascent, and horizontal underwater swim. */
    public static final double DESCENT_TICKS_PER_BLOCK = 6.0;
    public static final double ASCENT_TICKS_PER_BLOCK = 8.0;
    public static final double SWIM_TICKS_PER_BLOCK = 10.5;

    private Breath() { }

    /** Underwater oxygen state of one body. */
    public record Body(int air, int maxAir, double oxygenBonus, boolean waterBreathing, int waterBreathingTicks) {
        /** A full-breath body with no Respiration enchantment or breathing potion. */
        public static final Body FULL = new Body(MAX_AIR, MAX_AIR, 0, false, 0);

        public Body {
            if (maxAir <= 0) throw new IllegalArgumentException("maxAir <= 0: " + maxAir);
            if (!(oxygenBonus >= 0) || !Double.isFinite(oxygenBonus)) {
                throw new IllegalArgumentException("invalid oxygenBonus: " + oxygenBonus);
            }
        }

        /** Builds a breath profile from live/simulated air values, {@code OXYGEN_BONUS}, and {@link Vitals}. */
        public static Body from(int air, int maxAir, double oxygenBonus, Vitals vitals) {
            boolean wb = false;
            int ticks = 0;
            if (vitals != null) {
                for (Vitals.Effect e : vitals.effects()) {
                    if (!isBreathingEffect(e.id())) continue;
                    wb = true;
                    if (e.ticksLeft() < 0) {
                        ticks = -1;
                        break;
                    }
                    ticks = Math.max(ticks, e.ticksLeft());
                }
            }
            return new Body(air, maxAir, oxygenBonus, wb, ticks);
        }

        public Body withAir(int value) {
            return new Body(value, maxAir, oxygenBonus, waterBreathing, waterBreathingTicks);
        }

        public Body atFullAir() {
            return withAir(maxAir);
        }

        /** True when active water breathing will outlast the emergency/reserve buffer. */
        public boolean breathesUnderwater() {
            return waterBreathing && (waterBreathingTicks < 0 || waterBreathingTicks > RESERVE_AIR);
        }

        /**
         * Conservative expected air ticks consumed over {@code submergedTicks} underwater.
         * Timed water breathing covers its remaining ticks first; with {@code oxygenBonus > 0}
         * (Respiration), returns the {@code mu + 3*sigma} upper bound for Binomial drain probability
         * {@code p = 1 / (1 + oxygenBonus)}.
         */
        public double airCost(double submergedTicks) {
            if (submergedTicks <= 0) return 0;
            double exposed = submergedTicks;
            if (waterBreathing) {
                if (waterBreathingTicks < 0) return 0;
                exposed = Math.max(0, submergedTicks - waterBreathingTicks);
            }
            if (exposed <= 0) return 0;
            if (oxygenBonus <= 0) return exposed;
            double p = 1.0 / (1.0 + oxygenBonus);
            return exposed * p + 3.0 * Math.sqrt(exposed * p * (1.0 - p));
        }

        private static boolean isBreathingEffect(String id) {
            return "minecraft:water_breathing".equals(id)
                || "minecraft:conduit_power".equals(id)
                || "minecraft:breath_of_the_nautilus".equals(id);
        }
    }

    private static int reserve(Body body) {
        return Math.min(RESERVE_AIR, Math.max(0, body.maxAir() / 3));
    }

    /** True when spending {@code submergedTicks} leaves at least the reserve air buffer. */
    public static boolean leaves(Body body, double submergedTicks) {
        double cost = body.airCost(submergedTicks);
        return cost <= 0 || body.air() - cost >= reserve(body);
    }

    /** Extra air ticks needed before {@code submergedTicks} fits under {@link #leaves}; 0 when already covered. */
    public static int shortfall(Body body, double submergedTicks) {
        double cost = body.airCost(submergedTicks);
        int keep = reserve(body);
        if (cost <= 0 || body.air() - cost >= keep) return 0;
        return Math.max(0, (int) Math.ceil(keep + cost - body.air()));
    }

    /** True when this dive is possible once air is refilled to {@code body.maxAir()}. */
    public static boolean possibleAtFull(Body body, double submergedTicks) {
        return leaves(body.atFullAir(), submergedTicks);
    }

    /**
     * True when a submerged body should abort work/dive and swim for air now, based on
     * estimated {@code ascentTicks} back to breathable air (or <= maxAir/3 if air is unreachable).
     */
    public static boolean mustSurface(Body body, double ascentTicks) {
        if (body.breathesUnderwater()) return false;
        if (Double.isInfinite(ascentTicks)) return body.air() * 3 <= body.maxAir();
        int keep = Math.min(EMERGENCY_RESERVE, Math.max(0, body.maxAir() / 3));
        return body.air() <= keep + body.airCost(ascentTicks);
    }
}
