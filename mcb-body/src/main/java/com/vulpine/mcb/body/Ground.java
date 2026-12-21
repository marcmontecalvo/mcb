package com.vulpine.mcb.body;

/**
 * The grip of the ground a body stands on (pure, checked by GroundTest). Most blocks have friction .6: a body keeps .546
 * of its speed a tick and stands two ticks after it lets go. Ice has .98: it keeps .892, slides on for a second, and its
 * keys push with less than a quarter of their force. A player who means to stop there presses against the slide.
 * The physics are from docs/MOB_MOVEMENT_26.3.md.
 *
 * @param friction the block's friction (Block.getFriction)
 */
record Ground(double friction) {
    /** Up to this friction the keys push with their full force. */
    private static final double FULL_GRIP = .6;
    static final Ground ORDINARY = new Ground(FULL_GRIP);

    /** The share of its speed over the ground a body keeps each tick. */
    double drag() { return friction * CritForecast.AIR_DRAG; }

    /** Speed a tick of a held key adds, from the body's speed attribute (LivingEntity.getFrictionInfluencedSpeed). */
    double thrust(double speedAttribute) {
        return friction <= FULL_GRIP ? speedAttribute : speedAttribute * .21600002 / (friction * friction * friction);
    }

    /** The key that stops a body moving at this speed along its facing: -1 back, 1 forward, 0 none (a key would send it the other way). */
    int brake(double speed) {
        double half = walk() / 2;
        return speed > half ? -1 : speed < -half ? 1 : 0;
    }

    /** What stopping takes. distance: blocks the body still moves until it rests; ticks: until it stands ({@link WindLogic#STILL}). */
    record Stop(double distance, int ticks) {}

    /** The stop of a body at this stored speed that brakes ({@link #brake}) from now on. */
    Stop stop(double speed) {
        double v = speed, at = 0;
        int ticks = 0;
        for (; Math.abs(v) > WindLogic.STILL; ticks++) {
            v += brake(v) * walk();
            at += v;
            v *= drag();
        }
        return new Stop(at + v / (1 - drag()), ticks);
    }

    private double walk() { return thrust(CritForecast.WALK) * CritForecast.INPUT; }
}
