package com.vulpine.mcb.body;

/**
 * The glide boost (pure, checked by GlideBoostLogicTest): a body gliding on its elytra throws wind charges low and
 * ahead of itself, one {@link #CHAIN_GAP} ticks apart, and each burst pushes it on. Measured (docs/MOVEMENT_MEASUREMENTS.md,
 * "Elytra and rockets"): one throw does not beat the plain glide, a chain of three carries 57 m against 33 m, to 26 m/s
 * against 21. The body takes off like a dive (wings on, a jump, the wings open on the way down, one rocket for height),
 * throws only with speed and height under it, and gives up loudly otherwise.
 */
final class GlideBoostLogic {
    private GlideBoostLogic() {}

    /** The look a charge is thrown at: steeply down, so the burst goes off below and behind the glide. */
    static final float THROW_PITCH = 60f;
    /** The look between throws: level, which keeps the glide's speed. */
    /** The look of the takeoff: up, as the dive takes off (its wings opened live with it). */
    static final float TAKEOFF_PITCH = -90f;
    /** The look while the rocket burns: steeply up, for the height the throws need. */
    static final float CLIMB_PITCH = -70f;
    static final float GLIDE_PITCH = 0f;
    /** Ticks between throws: the charge's item cooldown is 10, and the recordings chain at 11. */
    static final int CHAIN_GAP = 11;
    /** Blocks per tick the glide must have before a throw: slower, the burst goes off behind a body it cannot push. */
    static final double MIN_SPEED = .35;
    /** Blocks of air under the body a throw needs: a burst that is not enough to carry on is a fall. */
    static final double MIN_HEIGHT = 12;
    /** Ticks the rocket's climb gets before height is asked of the glide. */
    static final int CLIMB_TICKS = 20;
    /** Ticks without the wings that end the boost. */
    static final int LOST_TICKS = 10;
    /** Ticks under {@link #MIN_HEIGHT}, after the climb, that end the boost. */
    static final int LOW_TICKS = 40;
    /** Ticks the takeoff may take. */
    static final int TAKEOFF_TICKS = 60;
    /** The whole boost may take this long once gliding: the throws, the gaps and a margin. */
    static final int GLIDE_TICKS = 400;
    static final String CHARGE = "minecraft:wind_charge";
    static final String ROCKET = "minecraft:firework_rocket";

    enum Phase { TAKEOFF, GLIDE, DONE, GIVEN_UP }

    /**
     * What the body is in this tick.
     *
     * @param height blocks of air under the feet
     * @param speed blocks a tick over the ground
     * @param cooldown the charge item is cooling down
     * @param vy blocks a tick up (the wings open on a jump pressed while falling, not while rising)
     */
    record View(boolean onGround, boolean gliding, boolean worn, int rockets, int charges, double height, double speed, boolean cooldown, double vy) {}

    /**
     * What the body does this tick. {@code pitch} is NaN when the look is free (the takeoff).
     *
     * @param wear put the elytra on
     * @param jump press jump
     * @param rocket light a rocket
     * @param selectCharge take the wind charge in hand
     * @param throwNow use the item now; tell the boost when it went ({@link Boost#threw})
     */
    record Step(boolean wear, boolean jump, boolean rocket, boolean selectCharge, boolean throwNow, float pitch) {}

    /** One boost of {@code chain} charges, asked once a tick for the body's next input. */
    static final class Boost {
        private final int chain;
        private Phase phase = Phase.TAKEOFF;
        private String why;
        private int ticks, glideTicks, lost, low, sinceRocket = -1, sinceThrow = -1, thrown;

        Boost(int chain) {
            if (chain < 1) throw new IllegalArgumentException("chain must be at least 1");
            this.chain = chain;
        }

        Phase phase() { return phase; }
        String why() { return why; }
        int thrown() { return thrown; }

        /** The throw asked for went. */
        void threw() {
            thrown++;
            sinceThrow = 0;
            if (thrown >= chain) phase = Phase.DONE;
        }

        private Step giveUp(String reason) {
            phase = Phase.GIVEN_UP;
            why = reason;
            return new Step(false, false, false, false, false, Float.NaN);
        }

        Step next(View view) {
            if (phase == Phase.DONE || phase == Phase.GIVEN_UP) return new Step(false, false, false, false, false, Float.NaN);
            if (view.charges() < chain - thrown) return giveUp("no_wind_charge");
            if (sinceThrow >= 0) sinceThrow++;
            if (phase == Phase.TAKEOFF) {
                if (view.gliding()) phase = Phase.GLIDE;
                else if (++ticks > TAKEOFF_TICKS) return giveUp("takeoff_late");
                else return new Step(!view.worn(), view.onGround() || view.worn() && view.vy() < 0, false, false, false, TAKEOFF_PITCH);
            }
            if (++glideTicks > GLIDE_TICKS) return giveUp("glide_late");
            lost = view.gliding() ? 0 : lost + 1;
            if (lost > LOST_TICKS) return giveUp("glide_lost");
            if (sinceRocket >= 0) sinceRocket++;
            if (sinceRocket < 0 && view.rockets() > 0) {
                sinceRocket = 0;
                return new Step(false, false, true, false, false, CLIMB_PITCH);
            }
            boolean high = view.height() >= MIN_HEIGHT;
            boolean climbing = sinceRocket >= 0 && sinceRocket < CLIMB_TICKS;
            low = high || climbing ? 0 : low + 1;
            if (low > LOW_TICKS) return giveUp("too_low");
            boolean due = sinceThrow < 0 || sinceThrow >= CHAIN_GAP;
            boolean fits = view.gliding() && high && view.speed() >= MIN_SPEED && !view.cooldown() && due;
            return new Step(false, false, false, fits, fits, fits ? THROW_PITCH : climbing && !high ? CLIMB_PITCH : GLIDE_PITCH);
        }
    }
}
