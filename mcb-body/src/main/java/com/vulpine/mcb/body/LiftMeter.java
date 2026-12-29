package com.vulpine.mcb.body;

/**
 * Measures one wind-charge launch (pure, checked by LiftMeterTest): the greatest height the feet reach above where they
 * left the ground, and the ticks the charge's item cooldown lasts after the throw. One sample ends when the body has
 * thrown, the cooldown is over and the body is on the ground again. The numbers feed
 * {@code knowledge/measured/wind_lift-26.4.1.json} (scripts/combat-trial.py --measure wind-lift).
 */
final class LiftMeter {
    /** One finished launch. */
    record Sample(double peak, int cooldownTicks, int airTicks) {}

    private double baseY;
    private double maxY;
    private boolean started;
    private boolean left;
    private boolean landed;
    private int tick;
    private int thrownAt = -1;
    private int cooledAt = -1;
    private int leftAt = -1;
    private int landedAt = -1;

    /** Begins the sample with the feet on the ground at {@code groundY}. */
    void start(double groundY) {
        baseY = groundY;
        maxY = groundY;
        started = true;
    }

    boolean started() { return started; }

    /**
     * One tick of the launch, after the body's input for the tick.
     *
     * @param onGround the body stands on something
     * @param y the height of the feet
     * @param threw the charge was thrown this tick
     * @param onCooldown the charge item is cooling down
     */
    void observe(boolean onGround, double y, boolean threw, boolean onCooldown) {
        if (!started) throw new IllegalStateException("the meter has not started");
        tick++;
        maxY = Math.max(maxY, y);
        if (threw && thrownAt < 0) thrownAt = tick;
        if (thrownAt >= 0 && cooledAt < 0 && tick > thrownAt && !onCooldown) cooledAt = tick;
        if (!onGround && !left) { left = true; leftAt = tick; }
        if (thrownAt >= 0 && left && onGround && !landed && tick > leftAt) { landed = true; landedAt = tick; }
    }

    /** The throw has been made (the cooldown clock runs from it). */
    boolean thrown() { return thrownAt >= 0; }

    /** The sample is whole: thrown, cooled down, and back on the ground. */
    boolean done() { return landed && cooledAt >= 0; }

    /** The finished sample; only once {@link #done()}. */
    Sample sample() {
        if (!done()) throw new IllegalStateException("the launch is not over");
        return new Sample(maxY - baseY, cooledAt - thrownAt, landedAt - leftAt);
    }
}
