package com.vulpine.mcb.body;

/**
 * Where a jump-crit lands (pure, checked by CritForecastTest). A crit is struck on the way down
 * of a hop, ticks 7 to 11 after the jump; by then the target has walked on and the body has moved
 * with its own input. This simulates both along the line between them, tick by tick, for each way
 * to hop (in place, backward, walking or sprinting at it), and picks the hop whose strike comes
 * first with the target in reach and the body still outside the target's own reach. With no hop
 * that lands now, it picks the ground step that lets one land once the cooldown is back.
 * The forecast runs on past the strike to the landing: the target flies back and the body brakes
 * (recoil), and a strike that still leaves the body in its reach is taken only when no other lands.
 * The physics and the mob speeds are from docs/MOB_MOVEMENT_26.3.md.
 */
final class CritForecast {
    private CritForecast() {}

    // the body (Player): speed attribute, sprint, accelerations and drags per tick
    static final double WALK = 0.1, SPRINT = 0.13, INPUT = 0.98;
    /** The sprint's full speed on the ground, blocks a tick. */
    static final double RUN = SPRINT * INPUT / (1 - 0.546);
    static final double AIR_WALK = 0.02, AIR_SPRINT = 0.026, SPRINT_JUMP = 0.2;
    static final double GROUND_DRAG = 0.546, AIR_DRAG = 0.91;
    static final double JUMP = 0.42, GRAVITY = 0.08, FALL_DRAG = 0.98, EYE = 1.62;
    static final int HOP = 12;
    /** Struck on hop ticks FIRST..LAST with the target in reach on that tick and the next. */
    static final int FIRST = 7, LAST = 10;
    /** Mob.DEFAULT_ATTACK_REACH (sqrt 2.04 - 0.6) and the body's half width. */
    static final double MOB_REACH = Math.sqrt(2.04) - 0.6, BODY_HALF = 0.3;
    /** Margins against the forecast's error: kept outside a mob's reach, inside the body's. */
    static final double SAFE = 0.2, REACH_MARGIN = 0.2, RUN_ROOM = 1;
    /** A skeleton inside 7.5 blocks strafes backward: 0.0688 b/tick along its facing. */
    static final double ARCHER_BACK = 0.0688, ARCHER_CLOSE = 7.5;
    /** Past this gap beyond reach nothing is forecast: the body walks in. */
    static final double FAR = 6;
    /** A plain hit's push (LivingEntity.hurtServer), before the target's knockback resistance. */
    static final double KNOCK = 0.4;
    /** airTicks counts no further: a target falling longer is out of any strike's window. */
    static final int LONG_FALL = 40;

    /** Hop input: forward along the line (1 toward the target, -1 away), and sprinting. */
    enum Hop {
        STAND(0, false), BACK(-1, false), WALK(1, false), SPRINT(1, true);
        final int forward; final boolean sprint;
        Hop(int forward, boolean sprint) { this.forward = forward; this.sprint = sprint; }
    }

    /** A ground tick: hold, back off, walk in; STRIKE: nothing lands safely and the target is upon the body. */
    enum Step { HOLD, RETREAT, APPROACH, STRIKE }

    /**
     * The line from the body to the target, now. gap: centre to centre, horizontal; half: gap minus
     * the eye's horizontal distance to the target's box (its half extent along the line); boxLow and
     * boxHigh: the target's box above the body's feet; bodyV: the body's stored velocity toward it;
     * targetV: its last displacement per tick away from the body; intent: the displacement it heads
     * for (intent()); air: the ticks until it lands (airTicks; 0: on the ground); knock: the push a hit
     * gives it (KNOCK less its resistance); mobReach: the gap it hits the body within (0: it does not melee); ticksToFull:
     * the weapon's cooldown left; reach: the body's entity interaction range.
     */
    record Scene(double gap, double half, double boxLow, double boxHigh, double bodyV, double targetV, double intent,
                 int air, double knock, double mobReach, double ticksToFull, double reach) {}

    /**
     * The ways open to the body. hops: those that come down on safe ground (SafeHop); in: it can walk in, a step up
     * counting; behind: the next cell away from the target is level or lower; away: it can get away, round a step or
     * a wall behind it if need be; run: it can sprint.
     */
    record Ways(java.util.Set<Hop> hops, boolean in, boolean behind, boolean away, boolean run) {
        static final Ways ALL = new Ways(java.util.EnumSet.allOf(Hop.class), true, true, true, true);
        /** It stays where it stands. */
        static final Ways NONE = new Ways(java.util.EnumSet.of(Hop.STAND), false, false, false, false);
    }

    /** hop: jump now with it; else step this tick. strikeIn: ticks to the planned strike (-1: none). */
    record Plan(Hop hop, Step step, int strikeIn) {}

    /** The body's displacement toward the target after each tick: wait ground ticks of `during`, then the hop. */
    static double[] body(double v0, Step during, int wait, Hop hop) { return body(v0, during, true, wait, hop); }

    private static double[] body(double v0, Step during, boolean sprintOk, int wait, Hop hop) {
        double[] out = new double[wait + HOP];
        double v = v0, at = 0;
        int f = during == Step.RETREAT ? -1 : during == Step.APPROACH ? 1 : 0;
        boolean run = f > 0 && sprintOk;
        for (int t = 0; t < wait; t++) {  // ground: accelerate, move, ground drag
            v += f * (run ? SPRINT : WALK) * INPUT;
            at += v; v *= GROUND_DRAG; out[t] = at;
        }
        // the jump tick still moves with ground physics (its flag is read before the move)
        v += hop.forward * (hop.sprint ? SPRINT : WALK) * INPUT + (hop.sprint ? SPRINT_JUMP : 0);
        at += v; v *= GROUND_DRAG; out[wait] = at;
        for (int t = wait + 1; t < wait + HOP; t++) {
            v += hop.forward * (hop.sprint ? AIR_SPRINT : AIR_WALK) * INPUT;
            at += v; v *= AIR_DRAG; out[t] = at;
        }
        return out;
    }

    /** The body's feet height after each tick: flat for `wait` ticks, then a hop (apex 1.25 at tick 6, down at 12). */
    static double[] feet(int wait) {
        double[] out = new double[wait + HOP];
        double y = 0, vy = JUMP;
        for (int t = wait; t < wait + HOP; t++) {
            y += vy; vy = (vy - GRAVITY) * FALL_DRAG;
            out[t] = Math.max(0, y);
        }
        return out;
    }

    /**
     * The target's displacement away from the body after each of n ticks. In the air (knocked back) it
     * coasts at the air drag for `air` ticks; on the ground its walk relaxes from the last one seen to the
     * one it heads for at the ground drag.
     */
    static double[] target(double seen, double intent, int air, int n) {
        double[] out = new double[n];
        double d = seen, at = 0;
        for (int t = 0; t < n; t++) {
            d = t >= air ? intent + GROUND_DRAG * (d - intent) : d * AIR_DRAG;
            at += d; out[t] = at;
        }
        return out;
    }

    /** The ticks until a body `height` above its ground, rising vy a tick, stands on it. */
    static int airTicks(double height, double vy) {
        double y = height;
        for (int t = 1; t < LONG_FALL; t++) {
            y += vy; vy = (vy - GRAVITY) * FALL_DRAG;
            if (y <= 0) return t;
        }
        return LONG_FALL;
    }

    /**
     * The displacement away from the body after each of n ticks from a plain hit on a target that last moved
     * `seen`, with `air` ticks to its landing: half its stored speed and the push; one on the ground still
     * thrusts once and loses the ground's drag, and flies from there.
     */
    static double[] knocked(double seen, double intent, int air, double knock, int n) {
        double[] out = new double[n];
        boolean ground = air <= 0;
        double v = seen * (ground ? GROUND_DRAG : AIR_DRAG) / 2 + knock + (ground ? intent * (1 - GROUND_DRAG) : 0), at = 0;
        for (int t = 0; t < n; t++) {
            at += v; out[t] = at;
            v *= t == 0 && ground ? GROUND_DRAG : AIR_DRAG;
        }
        return out;
    }

    /** The key held from the strike to the landing: back off a target that hits (only braking where there is no room behind), on after any other. */
    static int recoil(int forward, boolean threat, boolean behind) {
        if (!threat) return forward;
        return forward > 0 || behind ? -1 : 0;
    }

    /**
     * The walk a target heads for, away from the body per tick. A melee mob hunting the body walks in
     * at its speed (MoveControl thrust f * f on the ground: speed^2 / 0.454); a skeleton holding its bow
     * backs off inside 7.5 blocks; anything else (an animal, a mob after something else) keeps on as seen.
     */
    static double intent(boolean chasing, boolean archer, double distance, double seen, double speed) {
        if (!chasing) return seen;
        if (archer) return distance < ARCHER_CLOSE ? ARCHER_BACK : seen;
        return -(speed * speed / (1 - GROUND_DRAG));
    }

    /** The centre gap a mob of this half width hits within along (ux, uz): its box inflated MOB_REACH on x and z. */
    static double mobReach(double half, double ux, double uz) {
        return (BODY_HALF + MOB_REACH + half) / Math.max(Math.abs(ux), Math.abs(uz));
    }

    private static double eyeGap(Scene s, double gap, double feet) {
        double h = Math.max(0, gap - s.half()), eye = EYE + feet;
        double v = Math.max(0, Math.max(s.boxLow() - eye, eye - s.boxHigh()));
        return Math.hypot(h, v);
    }

    private static boolean reaches(Scene s, double gap, double feet) { return eyeGap(s, gap, feet) < s.reach() - REACH_MARGIN; }

    private static boolean threat(Scene s) { return s.mobReach() > 0; }

    /**
     * The target closes faster than this body backs off, with most of a charge still to wait for and room left: turn
     * and sprint, shield down, instead of being walked down. One already on the body is met behind the shield.
     */
    static boolean outpaced(Scene s) {
        return threat(s) && -s.intent() >= WALK * INPUT / (1 - GROUND_DRAG)
                && s.ticksToFull() > FIRST && s.gap() > s.mobReach() + RUN_ROOM;
    }

    /**
     * {strike tick, safety margin up to it}, or null when this course strikes nothing before the target reaches the
     * body; clear: nor when the target reaches it between the strike and the landing.
     */
    private static double[] course(Scene s, Step during, Ways ways, boolean clear, int wait, Hop hop) {
        double[] me = body(s.bodyV(), during, ways.run(), wait, hop), up = feet(wait);
        double[] it = target(s.targetV(), s.intent(), s.air(), wait + HOP);
        double margin = Double.POSITIVE_INFINITY;
        for (int j = 1; j <= wait + LAST + 1; j++) {
            double gap = s.gap() + it[j - 1] - me[j - 1];
            if (threat(s)) {
                margin = Math.min(margin, gap - s.mobReach());
                if (gap <= s.mobReach() + SAFE) return null;  // it reaches the body first
            }
            int i = j - wait - 1;  // the strike tick j-1 as a hop tick
            if (i >= FIRST && i <= LAST && j - 1 >= s.ticksToFull()) {
                double before = s.gap() + it[j - 2] - me[j - 2];
                if (reaches(s, before, up[j - 2]) && reaches(s, gap, up[j - 1])
                        && (!clear || !threat(s) || landsClear(s, me, it, j - 1, before, hop, ways.behind()))) {
                    // the next tick is checked safe already (it is j); the strike is j - 1
                    return new double[] {j - 1, margin};
                }
            }
        }
        return null;
    }

    /** Whether the target, struck at `strike` with the gap at `gap`, stays out of reach until the body is down. */
    private static boolean landsClear(Scene s, double[] me, double[] it, int strike, double gap, Hop hop, boolean behind) {
        int left = me.length - strike;
        double[] kick = knocked(it[strike - 1] - it[strike - 2], s.intent(), s.air() - strike, s.knock(), left);
        double v = (me[strike - 1] - me[strike - 2]) * AIR_DRAG, moved = 0;
        int key = recoil(hop.forward, true, behind);
        for (int t = 0; t < left; t++) {
            v += key * AIR_WALK * INPUT;
            moved += v; v *= AIR_DRAG;
            if (gap + kick[t] - moved <= s.mobReach() + SAFE) return false;
        }
        return true;
    }

    /** Earlier strike; then, against a threat, the wider margin; then the earlier option. */
    private static boolean better(double[] a, int aOrder, double[] best, int bestOrder, boolean threat) {
        if (best == null) return true;
        if (a[0] != best[0]) return a[0] < best[0];
        if (threat && a[1] != best[1]) return a[1] > best[1];
        return aOrder < bestOrder;
    }

    static Plan plan(Scene s, Ways ways) {
        if (s.gap() - s.half() > s.reach() + FAR) return new Plan(null, Step.APPROACH, -1);
        java.util.List<Hop> hops = new java.util.ArrayList<>();
        for (var h : Hop.values())
            if (ways.hops().contains(h) && (!h.sprint || ways.run())) hops.add(h);
        int wait = Math.max(1, (int) Math.ceil(s.ticksToFull()) - (FIRST + 1));
        var clear = strike(s, ways, hops, wait, true);
        if (clear != null) return clear;
        // the hit that follows the strike cannot be kept off (a golem is not knocked back): a strike that lands first is worth it
        var traded = threat(s) ? strike(s, ways, hops, wait, false) : null;
        return traded != null ? traded : new Plan(null, fallback(s, wait, ways.away()), -1);
    }

    /** The hop that strikes first now, else the ground step after which one does once the cooldown is back; null: none. */
    private static Plan strike(Scene s, Ways ways, java.util.List<Hop> hops, int wait, boolean clear) {
        double[] best = null; Hop bestHop = null; int bestOrder = 0;
        for (var h : hops) {
            double[] c = course(s, Step.HOLD, ways, clear, 0, h);
            if (c != null && better(c, h.ordinal(), best, bestOrder, threat(s))) { best = c; bestHop = h; bestOrder = h.ordinal(); }
        }
        if (bestHop != null) return new Plan(bestHop, null, (int) best[0]);
        // a tie on the strike goes to the step with the least motion (the forecast errs more the more it moves)
        Step bestStep = null;
        for (var step : Step.values()) {
            if (step == Step.STRIKE || step == Step.RETREAT && !ways.away() || step == Step.APPROACH && !ways.in()) continue;
            for (var h : hops) {
                double[] c = course(s, step, ways, clear, wait, h);
                if (c == null) continue;
                boolean first = bestStep == null || c[0] < best[0]
                        || c[0] == best[0] && step == bestStep && better(c, h.ordinal(), best, bestOrder, threat(s));
                if (first) { best = c; bestStep = step; bestOrder = h.ordinal(); }
            }
        }
        return bestStep == null ? null : new Plan(null, bestStep, (int) best[0]);
    }

    /** Nothing lands: back off from a threat about to reach the body (or strike it now, penned); walk in to one out of reach. */
    private static Step fallback(Scene s, int wait, boolean away) {
        double[] it = target(s.targetV(), s.intent(), s.air(), wait + LAST + 1);
        double[] me = body(s.bodyV(), Step.HOLD, wait, Hop.STAND), up = feet(wait);
        for (int j = 0; j < wait + LAST + 1; j++) {
            double gap = s.gap() + it[j] - me[j];
            if (threat(s) && gap <= s.mobReach() + SAFE) {
                boolean ready = s.ticksToFull() <= 0 && reaches(s, s.gap(), 0);
                return ready ? Step.STRIKE : away ? Step.RETREAT : Step.HOLD;
            }
        }
        int mid = wait + (FIRST + LAST) / 2;
        return reaches(s, s.gap() + it[mid] - me[mid], up[mid]) ? Step.HOLD : Step.APPROACH;
    }
}
