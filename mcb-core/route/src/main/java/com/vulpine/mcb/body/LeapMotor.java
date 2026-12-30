package com.vulpine.mcb.body;

import com.vulpine.mcb.body.WindLift.Method;
import java.util.Map;

/**
 * Carries out one {@link Leap}: over a gap, up a wind charge, or down onto poured water. It lines the body up on the
 * ground, asks the ground once more, leaves it, and steers in the air until the body stands where the route goes on. Pure:
 * the mod runs it over the live player and the simulator over its own.
 *
 * <p>Reference for the gap: Baritone v1.20.0 MovementParkour (admitted gap, runway, clearance, sprint and landing before
 * success). This implementation is original.
 */
public final class LeapMotor {
    /** The body as the leap reads it; pitch 90 looks straight down. */
    public record Body(double x, double y, double z, double vx, double vy, double vz, double yaw, double pitch,
                       boolean grounded, boolean inWater, int food, FallDamage.Body fall) { }

    /** What the body holds for one tick; turn and tilt are the changes of its look, in degrees. */
    public record Input(double forward, double turn, double tilt, boolean jump, boolean sprint) {
        public static final Input STOP = new Input(0, 0, 0, false, false);
    }

    /** The body's hands and bag. */
    public interface Hands {
        /** Whether it carries one, in hand or in the bag. */
        boolean carries(String item);

        /** Whether the item was used too recently to be used again. */
        boolean cooling(String item);

        /** Takes the item in hand and uses it along the look, now; whether it did something. */
        boolean use(String item);

        /** Takes the item in hand, for use on a later tick. */
        void hold(String item);
    }

    /** What the status says in {@code detail} once there is no going back. */
    public static final String COMMITTED = "committed";

    private enum Phase { POSITIONING, RUNUP, LAUNCH, FLIGHT, SCOOP }

    private static final int DEADLINE = 120, AIRBORNE_BY = 12, LOW_FOOD = 6, SCOOP_TICKS = 20;
    /** As near the middle of a block as the body lines up, and how slow it must be there. */
    private static final double LINED_UP = .08, STILL = .03;
    /** Ground a body on the last block of a runway still stands on: its box reaches .3 past its middle. */
    private static final double[] TAKEOFF = {0, .05, .05, .42};
    private static final double TAKEOFF_LIMIT = .78;
    private static final double DOWN = 90, MAX_TURN = 45, ALIGNED = 1;
    /** Eye height, and the longest a bucket reaches (4.5) with a margin. */
    private static final double EYE = 1.62, POUR_REACH = 4.4;
    /** The top of a water source over the block it stands on. */
    private static final double WATER_TOP = .9;
    private static final double GRAVITY = .08, AIR_DRAG = .98;
    /** What the keys change the speed of a body in the air by in a tick, and how hard it steers back over a spot. */
    private static final double AIR_PUSH = .02, STEER = .12, STEER_MAX = .15;
    private static final double EDGE_PACE = .35;

    private final String id;
    private final Leap kind;
    private final int sx, sy, sz, dx, dz, span, rise;
    private final Method launch;
    private Phase phase = Phase.POSITIONING;
    private String state = "following", reason = "";
    private int ticks, since;
    private boolean aired, poured, over;

    /** Refuses, with the reason as the message, a leap of a shape or with a permission this motor does not take. */
    public LeapMotor(String id, Leap kind, RouteMotor.Point source, RouteMotor.Point target, boolean sprint, int maxGap) {
        this.id = id;
        this.kind = kind;
        sx = (int) source.x(); sy = (int) source.y(); sz = (int) source.z();
        int alongX = (int) target.x() - sx, alongZ = (int) target.z() - sz;
        rise = (int) target.y() - sy;
        span = Math.abs(alongX) + Math.abs(alongZ);
        boolean straight = (alongX == 0) != (alongZ == 0) && source.y() == sy && target.y() == Math.rint(target.y());
        boolean shaped = straight && switch (kind) {
            case GAP -> rise == 0 && span >= 2 && span <= Leap.GAP_MAX + 1;
            case WIND -> span == 1 && rise >= Leap.WIND_MIN && Leap.launch(rise) != null;
            case CLUTCH -> span == 1 && -rise >= Leap.CLUTCH_MIN && -rise <= RoutePlanner.LANDING_MAX;
        };
        if (!shaped) throw new IllegalArgumentException("leap_shape");
        if (kind == Leap.GAP && (span - 1 > maxGap || span > 2 && !sprint)) throw new IllegalArgumentException("leap_permission");
        dx = Integer.signum(alongX);
        dz = Integer.signum(alongZ);
        launch = kind == Leap.WIND ? Leap.launch(rise) : null;
    }

    public boolean active() { return state.equals("following"); }

    /**
     * The body has left the ground, or its water is still out: there is no going back, so nothing takes it off the leap
     * now, and a leap that was stopped is flown to its landing all the same.
     */
    public boolean committed() {
        return !over && (phase == Phase.FLIGHT || phase == Phase.SCOOP);
    }

    /** Still wants its tick: under way, or stopped too late to be broken off. */
    public boolean driving() { return active() || committed(); }

    /** Ends the order; the one who gave it reads this reason. A committed leap lands first ({@link #driving}). */
    public void stop(String why) {
        if (!active()) return;
        state = "needs_replan";
        reason = why;
    }

    public Map<String, Object> status() {
        return Map.of("leap_id", id, "kind", kind.name().toLowerCase(java.util.Locale.ROOT), "state", state, "reason", reason,
                "phase", phase.name().toLowerCase(java.util.Locale.ROOT), "detail", committed() ? COMMITTED : "");
    }

    /** One tick; the hands act at once, the input is for the body's next move. */
    public Input tick(Body b, RouteGeometry.Reader world, Hands hands) {
        since++;
        if (++ticks > DEADLINE) return fail("leap_deadline");
        String why = refusal(b, world, hands);
        if (!why.isEmpty()) return fail(why);
        return switch (kind) {
            case GAP -> gap(b);
            case WIND -> wind(b, hands);
            case CLUTCH -> clutch(b, hands);
        };
    }

    private String refusal(Body b, RouteGeometry.Reader world, Hands hands) {
        boolean grounded = phase == Phase.POSITIONING || phase == Phase.RUNUP || phase == Phase.LAUNCH;
        if (grounded && (!b.grounded() || Math.abs(b.y() - sy) > .1) && !(phase == Phase.RUNUP && kind == Leap.CLUTCH)) return "leap_ground";
        double along = along(b), across = across(b);
        if (Math.abs(across) > (kind == Leap.GAP ? .22 : .3)) return "leap_displaced";
        if (kind == Leap.GAP) {
            if (!runway(world)) return "leap_geometry_changed_or_unknown";
            if (span > 2 && b.food() <= LOW_FOOD) return "leap_food";
            if (b.y() < sy - .1 || b.y() > sy + 1.4 || along < -1.5 || along > span + 1.5) return "leap_displaced";
            return "";
        }
        if (along < -.7 || along > 1.7) return "leap_displaced";
        if (!grounded) return "";
        // Once the body is on its way the world is as it is: only the ground can still say no.
        if (kind == Leap.WIND) {
            if (!Leap.winds(world, sx, sy, sz, dx, dz, rise)) return "leap_geometry_changed_or_unknown";
            return hands.carries(Leap.CHARGE) ? "" : "leap_no_charge";
        }
        if (!Leap.clutches(world, sx, sy, sz, dx, dz, -rise)) return "leap_geometry_changed_or_unknown";
        if (!Leap.survivesMiss(-rise, null, b.fall())) return "leap_miss_would_kill";
        return hands.carries(Leap.WATER) ? "" : "leap_no_water";
    }

    /** Runway and landing are whole floors, the gap between is open two deep, and the way is clear overhead. */
    private boolean runway(RouteGeometry.Reader world) {
        var geometry = new RouteGeometry(world);
        for (int at = -1; at < span + 3; at++) {
            int x = sx + dx * at, z = sz + dz * at;
            if (!geometry.clear(x + .5, z + .5, sy, sy + 3.2)) return false;
            if (at > 0 && at < span) {
                for (int deep = 1; deep <= 2; deep++) if (!RoutePlanner.fillable(world.cell(x, sy - deep, z))) return false;
            } else if (!RoutePlanner.fullCube(world.cell(x, sy - 1, z)) || !geometry.standable(new RouteMotor.Point(x, sy, z))) {
                return false;
            }
        }
        return true;
    }

    private Input gap(Body b) {
        int width = span - 1;
        if (phase == Phase.POSITIONING) {
            Input to = lineUp(b, -1);
            if (to != null) return to;
            go(Phase.RUNUP);
        }
        double turn = turn(b, dx, dz), along = along(b);
        if (phase == Phase.RUNUP) {
            if (Math.abs(turn) > 4) return new Input(0, clamp(turn), level(b), false, false);
            if (along > TAKEOFF_LIMIT) return fail("leap_takeoff_window");
            boolean jump = along >= TAKEOFF[width] && b.vx() * dx + b.vz() * dz > .1;
            if (jump) go(Phase.FLIGHT);
            return new Input(1, clamp(turn), level(b), jump, width >= 2);
        }
        if (!b.grounded()) aired = true;
        else if (aired && along >= span - .45 && Math.abs(b.y() - sy) < .1) return done();
        else if (!aired && since > AIRBORNE_BY) return fail("leap_did_not_launch");
        return new Input(along > span ? 0 : 1, clamp(turn), level(b), false, width >= 2);
    }

    /**
     * Stands still on the middle of the block, looks straight down and throws; a jump goes a tick after the throw, so
     * that the burst meets a body that has just left the ground (docs/COMBAT_MECHANICS_26.3.md section 15). Then it leans
     * on the wall until it is over the ledge.
     */
    private Input wind(Body b, Hands hands) {
        double turn = turn(b, dx, dz);
        if (phase == Phase.POSITIONING) {
            hands.hold(Leap.CHARGE);
            Input to = lineUp(b, 0);
            if (to != null) return to;
            if (Math.abs(turn) > ALIGNED || Math.abs(DOWN - b.pitch()) > ALIGNED || hands.cooling(Leap.CHARGE)) {
                return new Input(0, clamp(turn), clamp(DOWN - b.pitch()), false, false);
            }
            if (!hands.use(Leap.CHARGE)) return fail("leap_throw_refused");
            go(Phase.FLIGHT);
            return Input.STOP;
        }
        if (!b.grounded()) aired = true;
        boolean up = b.y() > sy + rise - .1;
        if (aired && b.grounded()) {
            if (up && along(b) > .5) return done();
            if (!up) return fail("leap_fell_short");
            return new Input(Math.min(1, (1 - along(b)) * 2), clamp(turn), level(b), false, false);
        }
        if (!aired && since > AIRBORNE_BY) return fail("leap_did_not_launch");
        boolean jump = since == 1 && launch == Method.JUMP;
        return new Input(!aired ? 0 : up ? steer(b) : 1, clamp(turn), aired ? level(b) : 0, jump, false);
    }

    /** Walks off the edge with the water in hand, comes down over the middle of the landing, pours, and takes the water back. */
    private Input clutch(Body b, Hands hands) {
        double turn = turn(b, dx, dz), clear = b.y() - (sy + rise);
        switch (phase) {
            case POSITIONING -> {
                hands.hold(Leap.WATER);
                Input to = lineUp(b, 0);
                if (to != null) return to;
                if (Math.abs(turn) > ALIGNED) return new Input(0, clamp(turn), 0, false, false);
                go(Phase.RUNUP);
                return new Input(EDGE_PACE, 0, 0, false, false);
            }
            case RUNUP -> {
                if (b.grounded()) return new Input(EDGE_PACE, clamp(turn), 0, false, false);
                go(Phase.FLIGHT);
            }
            default -> { }
        }
        Input over = new Input(steer(b), clamp(turn), clamp(DOWN - b.pitch()), false, false);
        if (phase == Phase.FLIGHT) {
            // The water runs out to the sides five ticks after it is poured, so it goes down two before the landing.
            double next = -(b.vy() - GRAVITY) * AIR_DRAG;
            boolean soon = clear - 2 * next <= WATER_TOP, there = along(b) > .5 && along(b) < 1.5;
            if (!poured && soon && there && clear + EYE <= POUR_REACH && DOWN - b.pitch() <= ALIGNED) poured = hands.use(Leap.WATER);
            if (poured && (b.inWater() || b.grounded())) go(Phase.SCOOP);
            else if (b.grounded()) return fail("leap_water_missed");
            return over;
        }
        if (hands.use(Leap.BUCKET)) return done();
        return since > SCOOP_TICKS ? fail("leap_water_left") : over;
    }

    /** Walks to the middle of the block {@code at} blocks along the way and stands still there; null once it does. */
    private Input lineUp(Body b, int at) {
        double x = sx + .5 + dx * at - b.x(), z = sz + .5 + dz * at - b.z(), distance = Math.hypot(x, z);
        if (distance > LINED_UP) {
            double turn = turn(b, x, z);
            return new Input(Math.abs(turn) < 8 ? Math.min(.3, Math.max(.08, distance / 2)) : 0, clamp(turn), 0, false, false);
        }
        return Math.hypot(b.vx(), b.vz()) > STILL ? Input.STOP : null;
    }

    /** The key that brings a body in the air over the middle of the target and holds it there. */
    private double steer(Body b) {
        double speed = b.vx() * dx + b.vz() * dz;
        double wanted = Math.clamp((1 - along(b)) * STEER, -STEER_MAX, STEER_MAX);
        return Math.clamp((wanted - speed) / AIR_PUSH, -1, 1);
    }

    private double along(Body b) { return (b.x() - sx - .5) * dx + (b.z() - sz - .5) * dz; }

    private double across(Body b) { return (b.x() - sx - .5) * dz - (b.z() - sz - .5) * dx; }

    private static double turn(Body b, double x, double z) {
        double turn = Math.toDegrees(Math.atan2(-x, z)) - b.yaw();
        return ((turn + 180) % 360 + 360) % 360 - 180;
    }

    private static double clamp(double degrees) { return Math.clamp(degrees, -MAX_TURN, MAX_TURN); }

    private static double level(Body b) { return RouteMotor.levelPitch(b.pitch()); }

    private void go(Phase next) {
        phase = next;
        since = 0;
    }

    private Input done() {
        over = true;
        if (active()) state = "done";
        return Input.STOP;
    }

    private Input fail(String why) {
        over = true;
        stop(why);
        return Input.STOP;
    }
}
