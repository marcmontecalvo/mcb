package com.vulpine.mcb.body;

import java.util.List;
import java.util.Map;

/**
 * Flies a body to a far place with an elytra and rockets: it puts the wings on, jumps, opens them, climbs on a rocket and
 * glides, lights the next one before the ground comes near, and comes down on a place it knows near the goal. Pure: the
 * mod runs it over the live player and the simulator over its own.
 *
 * <p>It steers by looking ahead: {@link GlidePath} rolls the game's own flight over the skyline, so a hill is climbed
 * before it is reached, and {@link Descent} picks the look that ends on the landing.
 */
public final class GlideMotor {
    /** The body as the flight reads it; yaw and pitch in degrees, a positive pitch looks down. */
    public record Body(double x, double y, double z, double vx, double vy, double vz, double yaw, double pitch,
                       boolean grounded, boolean inWater, boolean flying) { }

    /** What the body does for one tick: turn and tilt change its look; a jump pressed in the air opens the wings. */
    public record Input(double turn, double tilt, boolean jump) {
        public static final Input STOP = new Input(0, 0, false);
    }

    /** The body's bag and chest. */
    public interface Hands {
        /** Puts the elytra on; whether one is worn now. */
        boolean wear();

        /** Takes it off again for what was worn before. */
        void shed();

        /** Rockets the flight may still spend. */
        int rockets();

        /** Lights a rocket; whether it burns. */
        boolean light();
    }

    /** What the status says in {@code detail} once there is no going back. */
    public static final String COMMITTED = "committed";

    private enum Phase { READY, RISE, CRUISE, APPROACH, DOWN }

    private static final int READY_BY = 60, ALOFT_BY = 20, STILL_BY = 40;
    /** A flight out of this many ticks takes what ground there is under it, and says so. */
    static final int LAND_TICKS = 6000;
    /** How long a body circles for ground that does not load, and how near unknown ground may be. */
    private static final int HOLD_TICKS = 300, UNKNOWN_NEAR = 48;
    /**
     * The look of a long glide: steeper while the body is slow, for a climb leaves it with less speed than the glide that
     * carries farthest. With a climb at -40 that is .7 ticks a block and 330 blocks a rocket; the optimum is flat.
     */
    private static final double GLIDE = 12, GATHER = 28, SLOW = 1.6;
    /** How far ahead a glide is rolled, in ticks, and how far a climb is after its rocket. */
    private static final int AHEAD = 45, AFTER_BURN = 40;
    /** Height over the ground a flight keeps. */
    private static final double CLEAR = 7;
    private static final double[] CLIMBS = {-4, -12, -20, -30, -40, -50, -62, -75, -88}, LAUNCH_TURNS = {0, 30, -30, 60, -60, 100, -100, 140, -140, 180};
    /** The climb that carries a rocket farthest, and the flattest to leave the ground on. */
    private static final int STEEP = 4, LAUNCH_FLATTEST = 2, LAUNCH_STEEPEST = 7;
    /** Blocks a body surely glides for each block of height, with some left to steer by. */
    private static final double REACH = 7, SKIM = 2;
    private static final int LAST_LOOK = 20;
    /** How many places round the goal are looked at for a way down, and how long a body goes round them before it takes any ground. */
    private static final int PLACES = 8, NEAR_TICKS = 900;
    /** This near a body goes round its landing. After so long without a way down it climbs: from low over trees and hills few open. */
    private static final int ROUND_ABOUT = 130, BEST_TICKS = 240, LOW_TICKS = 120, UPWARDS = 5;
    /** From how far a body at the height of the landing can still float to it: its speed throws it up some twenty blocks first. */
    private static final double FLOATS = 80;
    /** How far round the goal the body looks for a landing. */
    private static final int LANDING_RADIUS = 24, LANDING_WIDE = 64;
    /** A way down is taken once it ends this near the landing, and given up when it is off by more than this for a while. */
    private static final double TAKE = 2.6, LOST = 9;
    private static final int LOST_TICKS = 8, MISSES = 4, LOOK_EVERY = 10, SEARCH_EVERY = 3;
    /** A drop off an edge that is worth opening the wings again for. */
    private static final double DROP = 3;
    /** A flight that comes to rest farther from its landing than this has not arrived. */
    private static final double ARRIVED = 6;
    private static final double ALIGNED = 1, STILL = .03, MAX_TURN = 60;
    /** The turn a body circles with: its motion follows the look by a tenth a tick, so this is a circle of some 25 blocks. */
    private static final double HOLD_TURN = 45;
    /** How a body that is too high goes round its landing: a little outward, nose down while there is this much height. */
    private static final double ROUND = 105, DIVE = 35, ROUND_LOW = 20;

    private final String id;
    private final int budget;
    private final RouteMotor.Point goal;
    private final double gx, gy, gz;
    private Phase phase = Phase.READY;
    private String state = "following", reason = "", why = "";
    private int ticks, since, lit, burn, held, lost, misses;
    private boolean worn, over, away, pressed;
    private double launchYaw, launchPitch = Double.NaN, expectX = Double.NaN, expectY, expectZ, fromX, fromZ;
    private LandingSites.Site site;
    /** The places to land at round the goal, the best first, and which was looked at last for a way down. */
    private List<LandingSites.Site> places = List.of();
    private int looked, near;
    private Descent descent;

    /** goal: the cell the body wants to be at; rockets: how many it may light. */
    public GlideMotor(String id, RouteMotor.Point goal, int rockets) {
        this.budget = rockets;
        this.id = id;
        this.goal = goal;
        gx = goal.x() + .5;
        gy = goal.y();
        gz = goal.z() + .5;
    }

    public boolean active() { return state.equals("following"); }

    /** The body has left the ground: a flight that was stopped is still brought down safely. */
    public boolean committed() { return !over && phase != Phase.READY; }

    /** Still wants its tick: under way, or stopped with the body in the air or the wings still on. */
    public boolean driving() { return active() || committed() || worn; }

    /** Ends the order; the one who gave it reads this reason. A body in the air lands first, on the nearest safe ground. */
    public void stop(String why) {
        if (!active()) return;
        state = "needs_replan";
        reason = why;
        site = null;
    }

    /** Rockets lit so far. */
    public int lit() { return lit; }

    public Map<String, Object> status() {
        return Map.of("flight_id", id, "state", state, "reason", reason, "phase", phase.name().toLowerCase(java.util.Locale.ROOT),
                "rockets", lit, "ticks", ticks, "landing", site == null ? "" : site.x() + "," + site.y() + "," + site.z(),
                "detail", committed() ? COMMITTED : "");
    }

    /** One tick; the hands act at once, the input is for the body's next move. */
    public Input tick(Body b, Skyline sky, RouteGeometry.Reader world, Hands body) {
        var hands = new Budget(body);
        ticks++;
        since++;
        if (phase == Phase.READY) return ready(b, sky, hands);
        if (phase == Phase.RISE) return rise(b, hands);
        if (phase == Phase.DOWN) {
            // Slid off an edge: the wings are still on, so it flies on from there.
            if (!b.grounded() && !b.inWater() && b.y() - sky.top((int) Math.floor(b.x()), (int) Math.floor(b.z())) > DROP) go(Phase.CRUISE);
            else return down(b, hands);
        }
        if (b.grounded() || b.inWater()) {
            go(Phase.DOWN);
            return down(b, hands);
        }
        if (!b.flying()) return open(b);
        burned(b);
        var g = new Glide(b.x(), b.y(), b.z(), b.vx(), b.vy(), b.vz());
        var sites = new LandingSites(sky, world);
        if (ticks > LAND_TICKS) land("no_landing");
        double[] look = phase == Phase.APPROACH ? approach(g, sky) : null;
        if (look == null) look = cruise(g, sites, sky, hands);
        expect(g, look);
        return new Input(turn(b, look[0]), Math.clamp(look[1] - b.pitch(), -MAX_TURN, MAX_TURN), false);
    }

    /** The body's hands, which light no more rockets than the order allows. */
    private final class Budget implements Hands {
        private final Hands body;

        Budget(Hands body) { this.body = body; }

        @Override public boolean wear() { return body.wear(); }

        @Override public void shed() { body.shed(); }

        @Override public int rockets() { return Math.min(body.rockets(), budget - lit); }

        @Override public boolean light() { return rockets() > 0 && body.light(); }
    }

    // --- off the ground

    private Input ready(Body b, Skyline sky, Hands hands) {
        if (!active()) return off(hands);
        if (!b.grounded()) return fail("flight_ground", hands);
        if (since > READY_BY) return fail("flight_not_ready", hands);
        if (Double.isNaN(launchPitch)) {
            double[] up = launch(b.x(), b.y(), b.z(), goal, sky);
            if (up == null) return fail("flight_no_sky", hands);
            launchYaw = up[0];
            launchPitch = up[1];
            fromX = b.x();
            fromZ = b.z();
        }
        if (hands.rockets() < 1) return fail("flight_no_rocket", hands);
        if (!worn && !(worn = hands.wear())) return fail("flight_no_elytra", hands);
        double turn = turn(b, launchYaw), tilt = launchPitch - b.pitch();
        if (Math.abs(turn) > ALIGNED || Math.abs(tilt) > ALIGNED || Math.hypot(b.vx(), b.vz()) > STILL) return new Input(turn, tilt, false);
        go(Phase.RISE);
        return new Input(turn, tilt, true);
    }

    /**
     * The way up from here, as straight at the goal and as low as leaves the ground clear: the yaw and the pitch of it. Null
     * when there is none, under a roof or among trees.
     */
    static double[] launch(double x, double y, double z, RouteMotor.Point goal, Skyline sky) {
        var from = new Glide(x, y + 1.1, z, 0, 0, 0);
        double dx = goal.x() + .5 - x, dz = goal.z() + .5 - z, toGoal = Glide.yaw(dx, dz);
        // Straight up beside a wall is only for a body that has no other way out.
        for (int steepest : new int[] {LAUNCH_STEEPEST, CLIMBS.length}) for (double turn : LAUNCH_TURNS) {
            double pitch = climb(from, toGoal + turn, Glide.ROCKET_TICKS, LAUNCH_FLATTEST, steepest, Math.hypot(dx, dz), goal.y(), sky);
            if (!Double.isNaN(pitch)) return new double[] {toGoal + turn, pitch};
        }
        return null;
    }

    private Input rise(Body b, Hands hands) {
        if (b.flying()) {
            go(Phase.CRUISE);
            if (hands.light()) burning();
            expect(new Glide(b.x(), b.y(), b.z(), b.vx(), b.vy(), b.vz()), new double[] {launchYaw, launchPitch});
            return new Input(turn(b, launchYaw), launchPitch - b.pitch(), false);
        }
        if (b.grounded() && since > 2 || since > ALOFT_BY) return fail("flight_did_not_launch", hands);
        return open(b);
    }

    /** Presses jump once the body falls, and again every other tick until the wings are open. */
    private Input open(Body b) {
        pressed = !pressed && !b.grounded() && b.vy() < 0;
        return new Input(0, 0, pressed);
    }

    // --- aloft

    private void burning() {
        lit++;
        burn = Glide.ROCKET_TICKS;
    }

    /** A rocket burns {@link Glide#ROCKET_TICKS} at least; how much longer is rolled when it is lit, and shows in the motion. */
    private void burned(Body b) {
        boolean pulled = !Double.isNaN(expectX) && Math.abs(b.vx() - expectX) + Math.abs(b.vy() - expectY) + Math.abs(b.vz() - expectZ) > .04;
        burn = burn > 1 ? burn - 1 : burn == 1 && pulled ? 1 : 0;
    }

    private void expect(Glide g, double[] look) {
        var next = new Glide(0, 0, 0, g.vx, g.vy, g.vz);
        next.steer(Glide.look(look[0], look[1]), look[1]);
        expectX = next.vx;
        expectY = next.vy;
        expectZ = next.vz;
    }

    private double[] cruise(Glide g, LandingSites sites, Skyline sky, Hands hands) {
        boolean cut = !active() || !why.isEmpty();
        if (cut && burn == 0 && (site == null || since % LOOK_EVERY == 0)) site = Descent.anywhere(g, sites, sky);
        if (!cut && (site == null || since % LOOK_EVERY == 0)) choose(g, sites, sky);
        // Given up with nothing to land on in sight: back the way it came, where it knows there is ground.
        boolean back = cut && site == null && hands.rockets() > 0;
        double tx = back ? fromX : site == null ? gx : site.x() + .5, tz = back ? fromZ : site == null ? gz : site.z() + .5;
        double far = Math.hypot(tx - g.x, tz - g.z), yaw = Glide.yaw(tx - g.x, tz - g.z);
        if (site != null) {
            double high = g.y - site.y();
            if (burn == 0 && since % SEARCH_EVERY == 0 && far < 14 * high + 30) {
                // The best place for a while, then the others in between, for trees may wall it in.
                var place = cut || near < BEST_TICKS || looked % 2 == 0 || places.isEmpty() ? site : places.get(looked / 2 % places.size());
                looked++;
                double[] look = descend(Descent.to(g, place, sky), place);
                if (look == null && far < 2.5 * high + 15) look = descend(Descent.afloat(g, place, sky), place);
                if (look != null) return look;
            }
            if (!cut && far < ROUND_ABOUT && ++near > NEAR_TICKS) land("no_landing");
            if (site == null) return keepUp(g, yaw, far, sky, hands);
            // Over the landing and too high for any way down: round it and lower, until there is one.
            if (far < high * 1.2 + 10) away = true;
            else if (far > high * 3 + 40) away = false;
            if (away) {
                yaw += ROUND;
                var dive = GlidePath.roll(g, yaw, (f, t) -> DIVE, burn, AHEAD, sky);
                if (burn == 0 && high > ROUND_LOW && dive.end() == GlidePath.End.ALOFT && dive.margin() > ROUND_LOW) return new double[] {yaw, DIVE};
            }
        }
        return keepUp(g, yaw, far, sky, hands);
    }

    /** Sets out on the way down when it ends on the landing; the look for it, or null. */
    private double[] descend(Descent way, LandingSites.Site place) {
        if (way == null || way.off() >= TAKE) return null;
        site = place;
        go(Phase.APPROACH);
        away = false;
        descent = way;
        return new double[] {way.yaw(), way.pitch()};
    }

    /** The landing nearest the goal, once the ground there is known. */
    private void choose(Glide g, LandingSites sites, Skyline sky) {
        if (sky.top((int) Math.floor(gx), (int) Math.floor(gz)) == Skyline.UNKNOWN) return;
        boolean here = Math.hypot(gx - g.x, gz - g.z) < LANDING_WIDE;
        var found = sites.near(gx, gy, gz, LANDING_RADIUS, PLACES);
        if (found.isEmpty() && here) found = sites.near(gx, gy, gz, LANDING_WIDE, PLACES);
        // Better ground may lie where nothing is loaded yet: the body is far enough off to wait for it.
        if (!found.isEmpty() && (here || !sites.unknown())) {
            places = found;
            site = found.getFirst();
        } else if (found.isEmpty() && here && !sites.unknown()) land("no_landing");
    }

    /** Glides on, or climbs on a rocket when the ground ahead comes too near. */
    private double[] keepUp(Glide g, double yaw, double far, Skyline sky, Hands hands) {
        var on = GlidePath.roll(g, yaw, (f, t) -> glide(f), burn, AHEAD, sky);
        if (on.end() == GlidePath.End.UNKNOWN && Math.hypot(on.at().x - g.x, on.at().z - g.z) < UNKNOWN_NEAR) {
            if (++held > HOLD_TICKS) land("flight_unloaded");
            yaw = Glide.yaw(g.vx, g.vz) + HOLD_TURN;
            on = GlidePath.roll(g, yaw, (f, t) -> 0, burn, AHEAD / 3, sky);
        }
        boolean low = on.end() == GlidePath.End.DOWN || on.end() == GlidePath.End.WALL || on.margin() < CLEAR;
        if (burn == 0 && low && !reaches(g, far, on)) {
            // Rather than another rocket this near the landing: its speed throws the body up, and it floats down from there.
            double[] look = site == null || far > 2.5 * (g.y - site.y()) + FLOATS ? null : descend(Descent.afloat(g, site, sky), site);
            if (look != null) return look;
            if (hands.rockets() > 0 && hands.light()) burning();
            else if (hands.rockets() == 0) land("flight_out_of_rockets");
        }
        if (burn == 0) return new double[] {yaw, low ? stretch(g, yaw, sky) : glide(g)};
        double up = climb(g, yaw, burn, near > LOW_TICKS ? UPWARDS : 0, CLIMBS.length, far, gy, sky);
        return new double[] {yaw, Double.isNaN(up) ? CLIMBS[CLIMBS.length - 1] : up};
    }

    /** The body can glide to the landing from here: the way down is looked for a while yet before a rocket takes it up again. */
    private boolean reaches(Glide g, double far, GlidePath.Outcome on) {
        if (site == null || far > REACH * (g.y - site.y())) return false;
        return on.end() == GlidePath.End.ALOFT && on.margin() > SKIM || on.ticks() > LAST_LOOK;
    }

    /**
     * The climb to hold while a rocket burns: the flattest from which the body glides the rest of a short way, on a long one
     * the one that carries farthest, steeper where the ground asks for it. NaN when none keeps clear of the ground.
     */
    private static double climb(Glide g, double yaw, int burn, int flattest, int steepest, double far, double floor, Skyline sky) {
        double carries = Double.NaN;
        for (int i = flattest; i < steepest; i++) {
            var up = GlidePath.roll(g, yaw, climb(CLIMBS[i], burn), burn, burn + AFTER_BURN, sky);
            boolean open = up.end() == GlidePath.End.ALOFT || up.end() == GlidePath.End.UNKNOWN;
            if (!open || up.at().y - g.y < CLEAR && up.margin() < CLEAR) continue;
            if ((up.at().y - floor) * REACH > far - Math.hypot(up.at().x - g.x, up.at().z - g.z)) return CLIMBS[i];
            if (i >= STEEP && Double.isNaN(carries)) carries = CLIMBS[i];
        }
        return carries;
    }

    /** With no rocket left: the look that stays up longest. */
    private static double stretch(Glide g, double yaw, Skyline sky) {
        double best = 0;
        int most = 0;
        for (double pitch : new double[] {4, 0, -4, -10, -20}) {
            var on = GlidePath.roll(g, yaw, (f, t) -> pitch, 0, AHEAD, sky);
            if (on.ticks() > most) {
                most = on.ticks();
                best = pitch;
            }
        }
        return best;
    }

    private static GlidePath.Tilt climb(double pitch, int burn) { return (g, t) -> t <= burn ? pitch : glide(g); }

    private static double glide(Glide g) { return Math.hypot(g.vx, g.vz) < SLOW ? GATHER : GLIDE; }

    // --- down

    /** The look down onto the landing; null when it was lost, and the body flies on for another go. */
    private double[] approach(Glide g, Skyline sky) {
        if (site == null) {
            go(Phase.CRUISE);
            return null;
        }
        var way = descent.trimmed(g, site, sky);
        if (way != null) descent = way;
        lost = way == null || way.off() > LOST ? lost + 1 : 0;
        if (lost > LOST_TICKS) {
            lost = 0;
            if (++misses >= MISSES && why.isEmpty()) land("no_landing");
            else if (!why.isEmpty() || !active()) site = null;
            away = site != null;
            go(Phase.CRUISE);
            return null;
        }
        return new double[] {descent.yaw(), descent.pitch()};
    }

    /** The goal's landing is given up: the body comes down where it can, and says why. */
    private void land(String because) {
        if (!why.isEmpty()) return;
        why = because;
        site = null;
        if (phase == Phase.APPROACH) go(Phase.CRUISE);
    }

    private Input down(Body b, Hands hands) {
        // The tick a body touches down in leaves it hanging for one more.
        boolean still = b.inWater() || since > 2 && b.grounded() && Math.hypot(b.vx(), b.vz()) < STILL * 2;
        if (!still && since < STILL_BY) return Input.STOP;
        if (!why.isEmpty()) return fail(why, hands);
        off(hands);
        if (active() && Math.hypot(b.x() - site.x() - .5, b.z() - site.z() - .5) > (b.inWater() ? 2 : 1) * ARRIVED) stop("flight_landed_short");
        else if (active()) state = "done";
        return Input.STOP;
    }

    private void go(Phase next) {
        phase = next;
        since = 0;
    }

    private Input off(Hands hands) {
        if (worn) hands.shed();
        worn = false;
        over = true;
        return Input.STOP;
    }

    private Input fail(String because, Hands hands) {
        stop(because);
        return off(hands);
    }

    private static double turn(Body b, double yaw) {
        double turn = ((yaw - b.yaw() + 180) % 360 + 360) % 360 - 180;
        return Math.clamp(turn, -MAX_TURN, MAX_TURN);
    }
}
