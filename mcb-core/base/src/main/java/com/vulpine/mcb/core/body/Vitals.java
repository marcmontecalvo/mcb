package com.vulpine.mcb.core.body;

import java.util.List;

/**
 * How a body is doing: health and hunger in game points (two to a heart or a drumstick), and the potion effects it is
 * under. A dead body has health 0.
 *
 * @param absorption the golden hearts it has left, in health points
 * @param fireTicks ticks it will burn for; 0 when it is not on fire
 */
public record Vitals(double health, double maxHealth, int food, double saturation, List<Effect> effects,
                     double absorption, int fireTicks) {
    /** A full hunger bar. */
    public static final int MAX_FOOD = 20;

    /** A freshly spawned player. */
    public static final Vitals FULL = new Vitals(20, 20, MAX_FOOD, 5);

    /** An effect the body is under; {@code ticksLeft} is -1 for one that never wears off. */
    public record Effect(String id, int amplifier, int ticksLeft) {
        public Effect {
            if (id == null || id.isEmpty()) throw new IllegalArgumentException("an effect needs an id");
        }

        /** It runs, with more than {@code atLeast} ticks left. */
        public boolean lasts(int atLeast) {
            return ticksLeft < 0 || ticksLeft > atLeast;
        }
    }

    public Vitals {
        if (!(health >= 0)) throw new IllegalArgumentException("health < 0: " + health);
        if (!(maxHealth > 0)) throw new IllegalArgumentException("max health <= 0: " + maxHealth);
        if (food < 0 || food > MAX_FOOD) throw new IllegalArgumentException("food out of 0.." + MAX_FOOD + ": " + food);
        if (!(saturation >= 0)) throw new IllegalArgumentException("saturation < 0: " + saturation);
        if (!(absorption >= 0)) throw new IllegalArgumentException("absorption < 0: " + absorption);
        if (fireTicks < 0) throw new IllegalArgumentException("fire ticks < 0: " + fireTicks);
        effects = effects == null ? List.of() : List.copyOf(effects);
    }

    /** Neither absorbing nor burning. */
    public Vitals(double health, double maxHealth, int food, double saturation, List<Effect> effects) {
        this(health, maxHealth, food, saturation, effects, 0, 0);
    }

    /** Under no effect. */
    public Vitals(double health, double maxHealth, int food, double saturation) {
        this(health, maxHealth, food, saturation, List.of());
    }

    public Vitals withEffects(List<Effect> now) {
        return new Vitals(health, maxHealth, food, saturation, now, absorption, fireTicks);
    }

    /** The effect with this id (namespaced), or null. */
    public Effect effect(String id) {
        for (Effect e : effects) if (e.id().equals(id)) return e;
        return null;
    }
}
