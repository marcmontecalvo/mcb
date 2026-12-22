package com.vulpine.mcb.body;

/**
 * The elytra dive smash (pure, checked by DiveLogicTest; docs/design/COMBAT_ABILITIES_2026-12-18.md sections 3.8 and
 * 3.9): rocket up above the target on the elytra, dive at it, take the elytra off when the fall from there lands on
 * it, and hand the fall to {@link SmashLogic}, which starts from "airborne above the target with a fall past 1.5".
 * The rocket is the approach: a wind charge at a glide's speed lifts only 2 blocks or so (docs/IMPLEMENTED.md), and
 * the rocket gives 16 to 34 blocks a second.
 *
 * <p>The elytra comes off for the blow because a smash needs a body that is not gliding. Putting it back on, with a
 * rocket in hand, is the cushion for a miss; whether that is enough is the choice layer's price, not this class's.
 */
final class DiveLogic {
    private DiveLogic() {}

    /** The item a climb burns. */
    static final String ROCKET = "minecraft:firework_rocket";
    /** Blocks a rocket climbs a body gliding straight up, by flight duration 1, 2 and 3 (the simulator, from y 105). */
    static final double[] CLIMB = {44.1, 58.9, 73.7};
    /** Blocks above the target the dive starts from at the least, and the margin a rocket is chosen with over it. */
    static final double MIN_HEIGHT = 12, CLIMB_MARGIN = 4;
    /** Straight up: the climb's look. */
    static final float PITCH_UP = -90f;
    /** The fall past which a dive is worth the elytra coming off. */
    static final double MIN_FALL = 6;
    /**
     * The steepest look of the dive, degrees down. Looking straight at a target from high above is 70 degrees or more,
     * which turns the glide into a fall that gains almost no flat speed and lands short (live, Dec 22: 3 to 4 blocks
     * short from 50 high); a shallow glide builds the flat speed, and the release then comes when the fall carries on.
     */
    static final float MAX_PITCH = 40f;
    /** Blocks over the target below which the body stops waiting for its release and glides on: too low to fall on it. */
    static final double TOO_LOW = 4;
    /** Flat blocks the body may be short of the target at its release: the drift of {@link SmashLogic} covers them. */
    static final double SHORT = 1;
    /** Ticks a phase may take before the dive is given up, loudly. */
    static final int TAKEOFF_WAIT = 60, CLIMB_WAIT = 120, DIVE_WAIT = 200, DROP_WAIT = 20;
    private static final double GRAVITY = .08, DRAG_V = .98, AIR = .91;

    /**
     * Where a body released at this height and speed lands.
     *
     * @param height blocks over the target's feet
     * @param vy its vertical speed, blocks a tick (negative: falling)
     * @param vh its speed toward the target, blocks a tick
     * @return {flat blocks travelled, ticks, blocks fallen from the release}
     */
    static double[] drop(double height, double vy, double vh) {
        double y = height, v = vy, h = vh, flat = 0;
        int ticks = 0;
        while (y > 0 && ticks < 400) {
            y += v;
            flat += h;
            v = (v - GRAVITY) * DRAG_V;
            h *= AIR;
            ticks++;
        }
        return new double[] {flat, ticks, height - y};
    }

    /** Whether the elytra comes off now: the fall from here lands the body within the drift of the target. */
    static boolean release(double height, double vy, double vh, double gap) {
        double[] land = drop(height, vy, vh);
        return land[2] >= MIN_FALL && land[0] >= gap - SHORT;
    }

    /** The shortest rocket (flight duration 1 to 3) that climbs to this many blocks over where it is lit, or 0 if none does. */
    static int rocketFor(double rise) {
        for (int i = 0; i < CLIMB.length; i++) if (CLIMB[i] >= rise) return i + 1;
        return 0;
    }

    /** The height over the target to dive from: what the open sky above the body allows, no more than the biggest rocket gives. */
    static double heightFor(double room) {
        return Math.min(room, CLIMB[CLIMB.length - 1]);
    }

    /** What the dive's body is doing. */
    enum Phase { TAKEOFF, CLIMB, DIVE, DROP, DONE, GIVEN_UP }

    /**
     * One look at the body for the dive.
     *
     * @param onGround the body stands on something
     * @param gliding the body is fall-flying
     * @param worn the elytra is on
     * @param rockets rockets carried
     * @param height blocks over the target's feet
     * @param gap flat blocks to the target
     * @param vy vertical speed, blocks a tick
     * @param vh speed toward the target, blocks a tick
     */
    record View(boolean onGround, boolean gliding, boolean worn, int rockets, double height, double gap, double vy, double vh) {}

    /**
     * @param wear put the elytra on
     * @param jump press jump (off the ground; in the air, on the way down, it opens the wings)
     * @param rocket take a rocket in hand and use it, once
     * @param pitch the look's pitch, degrees positive down (NaN: leave it)
     * @param drop take the elytra off
     * @param mace take the mace in hand
     */
    record Step(boolean wear, boolean jump, boolean rocket, float pitch, boolean drop, boolean mace) {
        static final Step WAIT = new Step(false, false, false, Float.NaN, false, false);
    }

    /** One dive, asked once a tick for the body's next input. */
    static final class Dive {
        private final int flight;
        private Phase phase = Phase.TAKEOFF;
        private int ticks;
        private boolean lit;
        private String why;

        /**
         * @param room blocks of open sky over the body, which bound the climb
         * @param drop the dive starts from this high at the most (the choice's price of it)
         */
        Dive(double room, double drop) {
            double want = Math.min(heightFor(room) , drop);
            this.flight = want < MIN_HEIGHT ? 0 : rocketFor(want + CLIMB_MARGIN) == 0 ? CLIMB.length : rocketFor(want + CLIMB_MARGIN);
            if (flight == 0) giveUp("no_room");
        }

        /** The flight duration of the rocket the climb is lit with (0: no dive). */
        int flight() { return flight; }

        Phase phase() { return phase; }

        /** Why the dive was given up (null: it was not), for the result. */
        String why() { return why; }

        private Step giveUp(String reason) {
            phase = Phase.GIVEN_UP;
            if (why == null) why = reason;
            return Step.WAIT;
        }

        /** The next input. */
        Step next(View v) {
            if (phase == Phase.GIVEN_UP || phase == Phase.DONE) return Step.WAIT;
            ticks++;
            return switch (phase) {
                case TAKEOFF -> takeoff(v);
                case CLIMB -> climb(v);
                case DIVE -> dive(v);
                case DROP -> drop(v);
                default -> Step.WAIT;
            };
        }

        private void enter(Phase next) { phase = next; ticks = 0; }

        private Step takeoff(View v) {
            if (!v.worn()) return ++ticks > TAKEOFF_WAIT ? giveUp("no_elytra") : new Step(true, false, false, Float.NaN, false, false);
            if (v.rockets() < 1) return giveUp("no_rocket");
            if (ticks > TAKEOFF_WAIT) return giveUp("takeoff_late");
            if (v.gliding()) {
                enter(Phase.CLIMB);
                lit = true;
                return new Step(false, false, true, PITCH_UP, false, false);
            }
            // off the ground the wings open on a jump pressed while falling; on it, the first jump gets the body up
            boolean falling = !v.onGround() && v.vy() < 0;
            return new Step(false, v.onGround() || falling, false, PITCH_UP, false, false);
        }

        private Step climb(View v) {
            if (!v.gliding()) return giveUp("glide_lost");
            if (ticks > CLIMB_WAIT) return giveUp("climb_late");
            double want = Math.min(CLIMB[flight - 1] - CLIMB_MARGIN, Math.max(MIN_HEIGHT, v.height()));
            // dive once the rise is spent: the rocket's burn is over when the body stops gaining height
            if (v.height() >= MIN_HEIGHT && v.vy() <= 0 && lit) {
                enter(Phase.DIVE);
                return dive(v);
            }
            return new Step(false, false, false, PITCH_UP, false, false);
        }

        private Step dive(View v) {
            if (!v.gliding()) return giveUp("glide_lost");
            if (ticks > DIVE_WAIT) return giveUp("dive_late");
            if (v.height() < TOO_LOW) return giveUp("too_low");
            if (release(v.height(), v.vy(), v.vh(), v.gap())) {
                enter(Phase.DROP);
                return new Step(false, false, false, Float.NaN, true, true);
            }
            double pitch = Math.toDegrees(Math.atan2(v.height(), Math.max(v.gap(), 1e-6)));
            return new Step(false, false, false, (float) Math.min(MAX_PITCH, pitch), false, false);
        }

        private Step drop(View v) {
            if (!v.gliding()) { enter(Phase.DONE); return new Step(false, false, false, Float.NaN, false, true); }
            if (ticks > DROP_WAIT) return giveUp("drop_late");
            return new Step(false, false, false, Float.NaN, true, true);
        }
    }
}
