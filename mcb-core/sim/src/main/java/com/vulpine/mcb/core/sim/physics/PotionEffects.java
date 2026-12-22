package com.vulpine.mcb.core.sim.physics;

/**
 * Status effects and enchantments that change motion: Speed, Slowness, Jump Boost, Slow Falling, Levitation, Depth Strider,
 * Dolphin's Grace. Hook points of {@link PlayerPhysics}; with no effect set every method returns what it was given.
 * Amplifiers are the game's (0 is level I, {@link #NONE} is absent). Numbers are Minecraft 26.3's: MobEffects' attribute
 * modifiers and LivingEntity.travelInAir / travelInWater (see docs/MOVEMENT_RULES.md).
 */
public final class PotionEffects {
    /** An amplifier that means the effect is not there. */
    public static final int NONE = -1;

    private static final double SPEED_PER_LEVEL = .2f, SLOWNESS_PER_LEVEL = .15f;
    private static final float JUMP_PER_LEVEL = .1f;
    private static final double GRAVITY = .08, SLOW_FALL_GRAVITY = .01, AIR_DRAG = .98f;
    private static final double LEVITATION_PER_LEVEL = .05, LEVITATION_PULL = .2;
    /** Depth Strider's water_movement_efficiency per level, and the drag a full efficiency walks the water at. */
    private static final float STRIDER_PER_LEVEL = .33333334f, WALK_DRAG = .54600006f;
    private static final double GRACE_DRAG = .96f;

    private final PlayerPhysics body;
    private int speed = NONE, slowness = NONE, jumpBoost = NONE, levitation = NONE, depthStrider;
    private boolean slowFalling, dolphinsGrace, blindness;

    PotionEffects(PlayerPhysics body) {
        this.body = body;
    }

    /** Speed of amplifier {@code amp}, or {@link #NONE}. */
    public void speed(int amp) { speed = amp; }

    public void slowness(int amp) { slowness = amp; }

    public void jumpBoost(int amp) { jumpBoost = amp; }

    public void levitation(int amp) { levitation = amp; }

    public void slowFalling(boolean on) { slowFalling = on; }

    /** {@code LivingEntity.getEffectiveGravity}, as fluid travel reads it. */
    double fluidGravity(boolean falling) { return falling && slowFalling ? SLOW_FALL_GRAVITY : GRAVITY; }

    public void dolphinsGrace(boolean on) { dolphinsGrace = on; }

    /** A blinded body can neither start nor keep a sprint. */
    public void blindness(boolean on) { blindness = on; }

    boolean blind() { return blindness; }

    /** The Depth Strider level on the boots, 0 to 3. */
    public void depthStrider(int level) { depthStrider = Math.clamp(level, 0, 3); }

    /** Every effect and enchantment off. */
    public void clear() {
        speed = slowness = jumpBoost = levitation = NONE;
        slowFalling = dolphinsGrace = blindness = false;
        depthStrider = 0;
    }

    /** A factor on the walking speed (Speed, Slowness): ADD_MULTIPLIED_TOTAL modifiers multiply, and the attribute stops at 0. */
    double speedFactor() {
        double factor = 1;
        if (speed >= 0) factor *= 1 + SPEED_PER_LEVEL * (speed + 1);
        if (slowness >= 0) factor *= 1 - SLOWNESS_PER_LEVEL * (slowness + 1);
        return Math.max(0, factor);
    }

    /** The jump's push for a base already scaled by the block's factor: Jump Boost adds a tenth a level after it. */
    double jump(float base) {
        return jumpBoost >= 0 ? base + JUMP_PER_LEVEL * (jumpBoost + 1) : base;
    }

    /** Slow Falling and Levitation end the fall before the tick's travel (LivingEntity.aiStep), so only its drop is left. */
    void beforeTravel() {
        if (slowFalling || levitation >= 0) body.resetFall();
    }

    /**
     * The vertical velocity after this tick's gravity, where {@code vy} is the speed after the move and {@code plain} the
     * vanilla result. Slow Falling caps gravity at .01 unless rising; Levitation pulls toward .05 a level.
     */
    double gravity(double vy, double plain) {
        if (levitation >= 0) return (vy + (LEVITATION_PER_LEVEL * (levitation + 1) - vy) * LEVITATION_PULL) * AIR_DRAG;
        if (!slowFalling) return plain;
        return vy <= 0 ? (vy - Math.min(GRAVITY, SLOW_FALL_GRAVITY)) * AIR_DRAG : plain;
    }

    /** The water drag in place of {@code base}: Depth Strider blends it toward the land drag, Dolphin's Grace fixes it. */
    double waterDrag(double base) {
        return waterDrag(base, grip());
    }

    double waterDrag(double base, double grip) {
        if (dolphinsGrace) return GRACE_DRAG;
        float efficiency = efficiency(grip);
        // LivingEntity.travelInWater blends in floats.
        return efficiency > 0 ? (float) base + (WALK_DRAG - (float) base) * efficiency : base;
    }

    /** The swim acceleration in place of {@code base}: Depth Strider blends it toward the body's walking speed. */
    double swimSpeed(double base) {
        return swimSpeed(base, grip(), body.baseSpeed());
    }

    /** {@code walking} is the walking-speed attribute before the potion multipliers. */
    double swimSpeed(double base, double grip, double walking) {
        float efficiency = efficiency(grip);
        return efficiency > 0 ? (float) base + ((float) (walking * speedFactor()) - (float) base) * efficiency : base;
    }

    /** A swimmer off the ground has half the footing Depth Strider needs. */
    private double grip() {
        return body.onGround() ? 1 : .5;
    }

    /** The water_movement_efficiency attribute (0 to 1), scaled by the footing. */
    private float efficiency(double grip) {
        if (depthStrider == 0) return 0;
        return Math.min(1f, STRIDER_PER_LEVEL + STRIDER_PER_LEVEL * (depthStrider - 1)) * (float) grip;
    }
}
