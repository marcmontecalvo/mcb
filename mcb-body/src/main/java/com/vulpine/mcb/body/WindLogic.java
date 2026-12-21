package com.vulpine.mcb.body;

import com.vulpine.mcb.body.WindLift.Method;
import com.vulpine.mcb.core.body.FightOrder;
import java.util.function.DoublePredicate;

/**
 * The wind-charge launch (pure, checked by WindLogicTest): the body looks straight down and throws a wind charge at its
 * own feet; the burst carries it up (docs/design/COMBAT_ABILITIES_2026-12-18.md section 3.2). STAND throws from the
 * ground; JUMP and SPRINT_JUMP also jump, a tick after the throw ({@link #THROW_AFTER_JUMP}): the burst then meets a body
 * that has just left the ground, at the jump's full speed and still near it, and adds to that speed. The launch starts
 * only once the charge's item cooldown is over and, but for a sprint jump, the body stands still: it brakes ({@link Ground}).
 */
final class WindLogic {
    private WindLogic() {}

    /** Straight down: the thrown charge bursts under the feet. */
    static final float PITCH_DOWN = 90f;
    /**
     * Ticks from pressing jump to throwing (negative: the throw goes first). Measured live, 3 rounds each
     * (combat-trial.py --measure wind-timing): -2 lifts 6.1 blocks, -1 12.1, 0 9.1, 1 7.0, 2 5.5, 3 4.5, 4 3.9.
     */
    static final int THROW_AFTER_JUMP = -1;
    /** The timings that can be asked for, either way: a jump is on its way down after this many ticks. */
    static final int MAX_THROW_AFTER_JUMP = 6;
    /** Ticks the body may take to get its launch off the ground (the cooldown of a charge just thrown is under 2 s); past it the smash is given up, loudly. */
    static final int LAUNCH_WAIT = 60;
    /** Ticks the body may walk to reach the launch gap before the smash is given up, loudly. */
    static final int CLOSE_IN_WALK = 300;
    /** Blocks a tick at which the body counts as standing still. */
    static final double STILL = .03;
    /** Ticks from standing still to off the ground: the throw, the jump a tick later, and one the mob's own step may be ahead by. */
    private static final int LEAVE = 3;
    /** Ticks a walking hop onto a block one up keeps the body off the ground: it cannot launch in them. */
    static final int CLIMB = 9;
    /** Blocks a hop onto a step carries the body forward: as from a stand, for the step's side stops its run. */
    static final double CLIMB_ADVANCE = CritForecast.body(0, CritForecast.Step.HOLD, 0, CritForecast.Hop.WALK)[CLIMB - 1];
    /** The item a launch throws. */
    static final String CHARGE = "minecraft:wind_charge";

    /**
     * @param selectCharge take the charge into the main hand
     * @param jump press jump
     * @param throwNow use the item now; tell the launch when it went ({@link Launch#threw})
     * The body always looks straight down while it launches.
     */
    record Step(boolean selectCharge, boolean jump, boolean throwNow) {}

    /**
     * The launch a spot has room for: the ordered one, else the standing one, which rises half as high, else null.
     *
     * @param clear whether the body can rise this many blocks from where it stands
     */
    static Method fit(Method ordered, DoublePredicate clear) {
        WindLift table = WindLift.vanilla();
        if (clear.test(table.peak(ordered))) return ordered;
        return clear.test(table.peak(Method.STAND)) ? Method.STAND : null;
    }

    /**
     * Whether a mob that swings reaches the body before it is off the ground: its hit is a knock, and the launch is lost.
     *
     * @param gap blocks between the two on the flat, centre to centre
     * @param mobReach the gap it hits within ({@link CritForecast#mobReach})
     * @param closing blocks a tick it walks in at (negative: backing off)
     * @param speed the body's own motion toward it, blocks a tick: it brakes, and slides on that much, until it stands
     * @param ground what it brakes on
     */
    static boolean pressed(double gap, double mobReach, double closing, double speed, Ground ground) {
        var stop = ground.stop(speed);
        int ticks = Math.max(1, stop.ticks()) + LEAVE;  // the charge is taken in hand meanwhile, a tick at the least
        return gap - Math.max(0, stop.distance()) <= mobReach + Math.max(0, closing) * ticks;
    }

    /** What the body does about the gap to the mob this tick: step at it, stand and let it come, or launch. */
    enum Go { STEP, HOLD, LAUNCH }

    /**
     * The approach to the launch: it goes within {@link FightOrder#LAUNCH_GAP}, or further off when another step would
     * leave the body {@link #pressed} (a fast mob, or one on the diagonal, where its box reaches further). A step up is a
     * hop, and in the air there is no launch: none is made that would carry the body over the launch gap, which is
     * launched from this side of the step; nor one that gives a mob walking in the time to get there. That one is waited
     * for, not launched at: from there the body falls short of it if it stops.
     *
     * @param stepUp the next step toward it is a hop onto a block one up
     * @param ground what the body runs on, and brakes on
     */
    static Go go(double gap, double mobReach, double closing, boolean stepUp, Ground ground) {
        double ran = CritForecast.RUN * ground.drag(), in = Math.max(0, closing);
        if (gap <= FightOrder.LAUNCH_GAP || pressed(gap - CritForecast.RUN - in, mobReach, closing, ran, ground)) return Go.LAUNCH;
        if (!stepUp) return Go.STEP;
        double after = gap - CLIMB_ADVANCE;
        if (after <= FightOrder.LAUNCH_GAP) return Go.LAUNCH;
        return pressed(after - in * CLIMB, mobReach, closing, ran, ground) ? Go.HOLD : Go.STEP;
    }

    /** One launch, asked once a tick for the body's next input. */
    static final class Launch {
        private static final int NOT_YET = -1;
        private static final Step WAIT = new Step(false, false, false);

        private final boolean jumps, running;
        private final int throwAfterJump;
        private String held;
        private int sinceJump = NOT_YET, sinceThrow = NOT_YET;

        Launch(Method method) { this(method, THROW_AFTER_JUMP); }

        /** A launch with its own timing, for measuring (the wind_lift op). */
        Launch(Method method, int throwAfterJump) {
            if (Math.abs(throwAfterJump) > MAX_THROW_AFTER_JUMP) throw new IllegalArgumentException("throw_after_jump out of range: " + throwAfterJump);
            this.jumps = method != Method.STAND;
            this.running = method == Method.SPRINT_JUMP;
            this.throwAfterJump = throwAfterJump;
        }

        /**
         * The next input.
         *
         * @param onGround the body stands on something
         * @param speed its speed over the ground, blocks a tick
         * @param holdingCharge a wind charge is in the main hand
         * @param onCooldown the charge item is cooling down
         */
        Step next(boolean onGround, double speed, boolean holdingCharge, boolean onCooldown) {
            if (sinceJump >= 0) sinceJump++;
            if (sinceThrow >= 0) sinceThrow++;
            held = thrown() ? null : !holdingCharge ? "hand" : !onGround && sinceJump < 0 ? "air" : onCooldown ? "cooldown"
                    : !running && sinceJump < 0 && speed > STILL ? "moving" : "refused";
            if (!holdingCharge && !thrown()) return new Step(true, false, false);
            boolean begun = sinceJump >= 0 || thrown();
            if (!begun && (!onGround || onCooldown || !running && speed > STILL)) return WAIT;
            boolean jump = jumps && sinceJump < 0 && onGround && (throwAfterJump >= 0 ? !begun : sinceThrow >= -throwAfterJump);
            if (jump) sinceJump = 0;
            boolean mayThrow = !jumps || throwAfterJump < 0 || sinceJump >= throwAfterJump;
            return new Step(false, jump, !thrown() && mayThrow && !onCooldown);
        }

        /** The throw asked for went. */
        void threw() { sinceThrow = 0; held = null; }

        /** Why the charge has not gone by the end of this tick: hand, air, cooldown, moving, or refused by the game (null: it has). */
        String held() { return held; }

        /** The body has to stand still for it, and it has not begun: brake ({@link Ground#brake}). */
        boolean stands() { return !running && sinceJump < 0 && !thrown(); }

        /** The charge has gone. */
        boolean thrown() { return sinceThrow >= 0; }

        /** The launch is over: the charge has gone and the body is off the ground. */
        boolean away(boolean onGround) { return thrown() && !onGround; }
    }
}
