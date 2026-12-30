package com.vulpine.mcb.body;

import com.vulpine.mcb.body.WindLift.Method;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.combat.Weapons;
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

    /** A foe going off faster than this, blocks a tick, runs: a launch that rises straight up comes down behind it. */
    static final double RUNS = .1;
    /** The share of a tick in the pace a foe has fled at: a couple of seconds count, as long as a flight takes. */
    static final double FLEE_SMOOTHING = .04;

    /** A foe whose last step is this far from its pace, blocks a tick, has just stopped or turned. */
    static final double STEADY = .08;

    /** Blocks a tick the burst adds to a sprint: the body has run on ahead of the charge when it bursts (flights of December 30). */
    static final double SPRINT_PUSH = .33;
    /** How far the blow reaches on the flat past the target's side, with room for a runner that turns. */
    private static final double BLOW_REACH = 3 - 2 * CritForecast.REACH_MARGIN;

    /**
     * A foe as a launch finds it, measured along the line from the body: blocks a tick.
     *
     * @param off its pace off along the line (negative: it comes), evened out over a few ticks
     * @param across its pace across the line, likewise
     * @param fled {@code off}, evened out over the last seconds ({@link #FLEE_SMOOTHING})
     * @param steady it goes on as it went: it has not just stopped or turned
     */
    record Course(double off, double across, double fled, boolean steady) {
        static final Course STANDS = new Course(0, 0, 0, true);

        /**
         * It runs from the body, or past it, or has just been running: one that fled and stops for half a second (at a
         * corner) is off again before the body comes down. One that mostly comes is let come.
         */
        boolean runs() {
            double now = -off >= Math.abs(across) ? off : Math.hypot(Math.max(0, off), across);
            return Math.max(now, fled) > RUNS;
        }
    }

    /**
     * The launch that comes down on the target, or null when none does. One that stands or comes is launched at as
     * ordered. One that runs is a tick's run further off for every tick of the flight, and a body lifted from a stand
     * drifts slower than that: it takes the lead with a sprint jump, which carries the run through the air. One that has
     * just stopped or turned is followed until it is seen where it goes.
     *
     * @param gap blocks to the target on the flat, centre to centre
     * @param half the target's half width
     * @param speed the body's own motion toward it, blocks a tick
     * @param clear whether the body can rise this many blocks from where it stands
     * @param sprints whether the body can sprint
     */
    static Method lead(Method ordered, double gap, double half, double speed, Course course, Ground ground, DoublePredicate clear, boolean sprints) {
        if (!course.runs()) return fit(ordered, clear);
        if (!course.steady()) return null;
        WindLift table = WindLift.vanilla();
        for (Method m : new Method[] {ordered, Method.STAND, Method.SPRINT_JUMP}) {
            if (m == Method.SPRINT_JUMP && !sprints || !clear.test(table.peak(m))) continue;
            if (landing(m, gap, speed, course, ground) - half <= BLOW_REACH) return m;
        }
        return null;
    }

    /** The gap left when the body comes down from a launch begun now: the target goes on as it does, the body steers at it in the air. */
    static double landing(Method method, double gap, double speed, Course course, Ground ground) {
        double peak = WindLift.vanilla().peak(method), x, vx, z = 0, vz = 0;
        int ticks, air = Weapons.riseTicks(peak) + Weapons.fallTicks(peak);
        boolean running = method == Method.SPRINT_JUMP;
        if (running) {
            x = 0;
            vx = speed;
            ticks = LEAVE;  // the charge taken in hand, the throw, the jump
            for (int t = 1; t <= LEAVE; t++) {
                vx += CritForecast.SPRINT * CritForecast.INPUT + (t == LEAVE ? CritForecast.SPRINT_JUMP : 0);
                x += vx;
                vx *= ground.drag();
            }
            vx += SPRINT_PUSH;
        } else {
            var stop = ground.stop(speed);
            x = stop.distance();
            vx = 0;
            ticks = stop.ticks() + LEAVE;
        }
        double dx = 0, dz = 0;
        for (int t = 0; t <= air; t++) {
            dx = gap + course.off() * (ticks + t) - x;
            dz = course.across() * (ticks + t) - z;
            if (t == air) break;
            double flat = Math.max(1e-6, Math.hypot(dx, dz));
            // SmashLogic: at it, and braked once beside it
            double push = flat > 2 * SmashLogic.CLOSE ? running ? CritForecast.AIR_SPRINT : CritForecast.AIR_WALK : -CritForecast.AIR_WALK;
            vx += push * CritForecast.INPUT * dx / flat;
            vz += push * CritForecast.INPUT * dz / flat;
            x += vx;
            z += vz;
            vx *= CritForecast.AIR_DRAG;
            vz *= CritForecast.AIR_DRAG;
        }
        return Math.hypot(dx, dz);
    }

    /** Whether a launch has the body: its charge has gone, or it is falling on the target. The fight's clock waits for that blow. */
    static boolean lifted(boolean launching, boolean falling, Launch launch) {
        return falling || launching && launch.thrown();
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

        /** It is made in the run: the sprint is held to the jump and through the air. */
        boolean runs() { return running; }

        /** The charge has gone. */
        boolean thrown() { return sinceThrow >= 0; }

        /** The launch is over: the charge has gone and the body is off the ground. */
        boolean away(boolean onGround) { return thrown() && !onGround; }
    }
}
