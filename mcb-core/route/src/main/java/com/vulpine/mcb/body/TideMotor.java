package com.vulpine.mcb.body;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Takes a swimming body along open water on a Riptide trident: it draws the trident as it glides, lets go when it points
 * down a straight stretch as long as a throw, and is in the water again by the time the next one is drawn. Where the water
 * bends or ends too soon for another throw it stops, and the body swims on. Pure: the mod runs it over the live player and
 * the simulator over its own.
 */
public final class TideMotor {
    /** The body as this motor reads it; pitch 90 looks straight down. */
    public record Body(double x, double y, double z, double vx, double vy, double vz, double yaw, double pitch, boolean grounded,
                       boolean inWater) { }

    /** What the body holds for one tick; turn and tilt are the changes of its look, in degrees. */
    public record Input(double forward, double turn, double tilt, boolean jump) {
        public static final Input STOP = new Input(0, 0, 0, false);
    }

    /** The body's hands, on its best Riptide trident. */
    public interface Hands {
        /** Takes the trident in hand and begins to draw it; false when the game does not let it. */
        boolean draw();

        /** Ticks it has been drawn for, 0 when it is not. */
        int drawn();

        /** Lets go of a drawn trident, which throws the body along its look; false when it did not. */
        boolean loose();

        /** Lowers a drawn trident without a throw. */
        void lower();

        /** Whether nobody the throw would strike is in the way, this far along this yaw. */
        boolean clear(double yaw, double reach);
    }

    /** How far one throw of each level carries a gliding body before the next, in the simulator at {@link #PITCH}. */
    private static final double[] THROW = {0, 11, 17, 24};
    /** A throw is only made down water this much longer: the last one runs out before the end. */
    private static final double ROOM = 1.25;
    /** A throw from (nearly) no speed carries this much of that. */
    private static final double FROM_REST = .7;
    /** Ticks the game wants a trident drawn for before it throws. */
    public static final int DRAW = 10;
    /** A little up, so that the body skims over the water and not through it. */
    static final double PITCH = -5;
    private static final double MAX_TURN = 45, ALIGNED = 3, STEP = .5, SIDE = .5, AIR = 2.8;
    /** The body rides this far under the cell its route is in; lower than that it swims up. */
    private static final double RIDE = .8;
    private static final double SLOW = .25;
    private static final int LOOK_AHEAD = 48, BLOCKED = 40, REFUSED = 20, COAST = 60;

    private enum Phase { RIDE, COAST }

    private final String id;
    private final List<RouteMotor.Point> way;
    private final int level;
    private Phase phase = Phase.RIDE;
    private String state = "following", reason = "";
    private int at, waits, since, throwsMade;
    private boolean crowded;
    /** How fast the body was when it began to draw. */
    private double drawnAt;

    /** way: the cells over the water the body is to go along, one height. */
    public TideMotor(String id, List<RouteMotor.Point> way, int level) {
        if (level <= 0 || level >= THROW.length) throw new IllegalArgumentException("tide_level");
        if (way.size() < 2 || way.stream().anyMatch(p -> p.y() != way.getFirst().y())) throw new IllegalArgumentException("tide_shape");
        this.id = id;
        this.way = List.copyOf(way);
        this.level = level;
    }

    /** The straight open water a throw of this level is made down, by a body at this speed. */
    public static double room(int level, double speed) { return THROW[level] * ROOM * (speed < SLOW ? FROM_REST : 1); }

    /** Whether a slow body on point {@code from} of this way has a throw's length of straight open water before it. */
    public static boolean opens(RouteGeometry world, List<RouteMotor.Point> way, int from, int level) {
        var p = way.get(from);
        return target(world, way, from, p.x() + .5, p.z() + .5, level, 0) >= 0;
    }

    public boolean active() { return state.equals("following"); }

    /** Ends the order; the trident is lowered with the next tick, or by who takes the hands. */
    public void stop(String why) {
        if (!active()) return;
        state = "needs_replan";
        reason = why;
    }

    /** next_index is the last point of the way the body has come to. */
    public Map<String, Object> status() {
        return Map.of("tide_id", id, "state", state, "reason", reason, "phase", phase.name().toLowerCase(Locale.ROOT),
                "next_index", at, "throws", throwsMade, "detail", crowded ? "crowded" : "");
    }

    /** One tick; the hands act at once, the input is for the body's next move. */
    public Input tick(Body b, RouteGeometry world, Hands hands) {
        since++;
        advance(b);
        double speed = Math.hypot(b.vx(), b.vz());
        if (phase == Phase.COAST) {
            // Slow again, it may have room for one more.
            if (crowded || !b.inWater() || speed >= SLOW || target(world, way, at, b.x(), b.z(), level, speed) < 0) return coast(b);
            phase = Phase.RIDE;
        }
        if (b.grounded() && !b.inWater()) return coastFrom(b, hands); // washed up on the bank
        int to = target(world, way, at, b.x(), b.z(), level, hands.drawn() > 0 ? Math.min(speed, drawnAt) : speed);
        if (to < 0) return b.inWater() ? coastFrom(b, hands) : Input.STOP; // what it is over now is judged from the water
        var aim = way.get(to);
        double turn = turn(b, aim.x() + .5 - b.x(), aim.z() + .5 - b.z()), tilt = PITCH - b.pitch();
        if (b.inWater()) {
            if (hands.drawn() == 0) {
                if (hands.draw()) {
                    waits = 0;
                    drawnAt = speed;
                }
                else if (++waits > REFUSED) return refuse("tide_draw_refused");
            } else if (hands.drawn() >= DRAW && Math.abs(turn) < ALIGNED && Math.abs(tilt) < ALIGNED) {
                if (!hands.clear(b.yaw(), THROW[level])) {
                    if (++waits > BLOCKED) { // somebody stays in the way: past them it swims
                        crowded = true;
                        return coastFrom(b, hands);
                    }
                } else if (hands.loose()) {
                    throwsMade++;
                    waits = 0;
                } else if (++waits > REFUSED) return refuse("tide_throw_refused");
            }
        }
        return new Input(Math.abs(turn) < MAX_TURN ? 1 : 0, clamp(turn), clamp(tilt), swimsUp(b));
    }

    /** The farthest point of the way in a straight line over open water, if that is far enough for a throw; else -1. */
    private static int target(RouteGeometry world, List<RouteMotor.Point> way, int from, double x, double z, int level,
                              double speed) {
        double room = room(level, speed);
        for (int i = Math.min(way.size() - 1, from + LOOK_AHEAD); i > from; i -= 2) {
            var p = way.get(i);
            double dx = p.x() + .5 - x, dz = p.z() + .5 - z, far = Math.hypot(dx, dz);
            if (far < room) return -1;
            if (open(world, x, z, dx / far, dz / far, far, p.y())) return i;
        }
        return -1;
    }

    private static boolean open(RouteGeometry world, double x, double z, double ux, double uz, double far, double y) {
        for (double d = 1; d <= far; d += STEP) for (double side = -SIDE; side <= SIDE; side += SIDE) {
            double px = x + ux * d - uz * side, pz = z + uz * d + ux * side;
            if (!world.swimSurface(new RouteMotor.Point(Math.floor(px), y, Math.floor(pz)))) return false;
            if (!world.clear(px, pz, y, y + AIR)) return false;
        }
        return true;
    }

    private void advance(Body b) {
        double best = Double.POSITIVE_INFINITY;
        int near = at;
        for (int i = at; i < Math.min(way.size(), at + LOOK_AHEAD); i++) {
            double d = Math.hypot(way.get(i).x() + .5 - b.x(), way.get(i).z() + .5 - b.z());
            if (d < best) { best = d; near = i; }
        }
        at = near;
    }

    private Input coastFrom(Body b, Hands hands) {
        hands.lower();
        phase = Phase.COAST;
        since = 0;
        return coast(b);
    }

    /** What is left of the last throw runs out before the body is handed on. */
    private Input coast(Body b) {
        boolean held = b.grounded() || b.inWater();
        if (held && Math.hypot(b.vx(), b.vz()) < SLOW || since > COAST) {
            if (active()) state = "done";
            return Input.STOP;
        }
        return new Input(0, 0, clamp(-b.pitch()), swimsUp(b));
    }

    private Input refuse(String why) {
        stop(why);
        return Input.STOP;
    }

    private boolean swimsUp(Body b) { return b.inWater() && b.y() < way.getFirst().y() - RIDE; }

    private static double turn(Body b, double x, double z) {
        double turn = Math.toDegrees(Math.atan2(-x, z)) - b.yaw();
        return ((turn + 180) % 360 + 360) % 360 - 180;
    }

    private static double clamp(double degrees) { return Math.clamp(degrees, -MAX_TURN, MAX_TURN); }
}
