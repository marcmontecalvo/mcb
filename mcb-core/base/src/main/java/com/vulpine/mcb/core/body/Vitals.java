package com.vulpine.mcb.core.body;

/**
 * How a body is doing: health and hunger in game points (two to a heart or a drumstick). A dead body
 * has health 0.
 */
public record Vitals(double health, double maxHealth, int food, double saturation) {
    /** A full hunger bar. */
    public static final int MAX_FOOD = 20;

    /** A freshly spawned player. */
    public static final Vitals FULL = new Vitals(20, 20, MAX_FOOD, 5);

    public Vitals {
        if (!(health >= 0)) throw new IllegalArgumentException("health < 0: " + health);
        if (!(maxHealth > 0)) throw new IllegalArgumentException("max health <= 0: " + maxHealth);
        if (food < 0 || food > MAX_FOOD) throw new IllegalArgumentException("food out of 0.." + MAX_FOOD + ": " + food);
        if (!(saturation >= 0)) throw new IllegalArgumentException("saturation < 0: " + saturation);
    }
}
