package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.FightOrder;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Pure combat technique of the fight op (no Minecraft types), checked by CombatLogicTest.
 * Game rules are from the 26.3 bytecode (docs/COMBAT_MECHANICS_26.3.md); the tactic comes
 * from mcb-core's combat unit (docs/COMBAT.md).
 */
final class CombatLogic {
    private CombatLogic() {}

    /** Player.attack: a hit is strong (crit, sprint knockback, sweep) above this scale. */
    static final double STRONG = 0.9;
    /** Ticks from leaving the ground to the start of the fall (jump 0.42, gravity 0.08, drag 0.98). */
    static final int JUMP_LEAD = 6;
    static final double JAB_MIN = 2.0, JAB_MAX = 4.5;  // spear AttackRange, from the eye
    static final double CREEPER_SAFE = 7.5;  // a started swell runs down only past 7 blocks
    static final double SNIPE_CLOSE = 4.0;  // a target this close is fought with the melee weapon
    static final int FULL_DRAW = 20;  // BowItem.getPowerForTime reaches 1.0
    static final double ARROW_SPEED = 3.0, ARROW_DRAG = .99, ARROW_GRAVITY = .05;
    /** A thrown trident: TridentItem releases after 10 ticks of use, at 2.5 a tick (no Riptide); an arrow's drag and drop. */
    static final int TRIDENT_DRAW = 10;
    static final double TRIDENT_SPEED = 2.5;
    private static final Set<String> STYLES = Set.of("melee", "poke", "lance", "hit_and_back", "snipe", "throw", "hunt", "smash", "kite", "deflect");
    /** The lifts a smash may name (FightOrder.Lift, lowercase). */
    static final Set<String> LIFTS = Arrays.stream(FightOrder.Lift.values()).map(l -> l.name().toLowerCase(Locale.ROOT))
            .collect(Collectors.toUnmodifiableSet());

    enum Kind {
        SWORD, AXE, SPEAR, TRIDENT, BOW, MACE, OTHER;
        /** Swung through Player.attack, which can crit whatever is held; a spear jab and an arrow cannot. */
        boolean crits() { return this != SPEAR && this != BOW; }
    }

    static Kind kind(String item) {
        if (item == null) return Kind.OTHER;
        if (item.endsWith("_sword")) return Kind.SWORD;
        if (item.endsWith("_axe") && !item.endsWith("_pickaxe")) return Kind.AXE;
        if (item.endsWith("_spear")) return Kind.SPEAR;
        if (item.equals("minecraft:trident")) return Kind.TRIDENT;
        if (item.equals("minecraft:bow")) return Kind.BOW;
        if (item.equals("minecraft:mace")) return Kind.MACE;
        return Kind.OTHER;
    }

    /** keepMin/keepMax are 0 without a stand-off band. A smash names the lift that launches it (a wind charge, with a jump or without). */
    record Tactic(String style, boolean crit, boolean sweep, double keepMin, double keepMax, String melee, boolean noGaze,
                  String lift) {
        Tactic(String style, boolean crit, boolean sweep, double keepMin, double keepMax, String melee, boolean noGaze) {
            this(style, crit, sweep, keepMin, keepMax, melee, noGaze, null);
        }
    }

    static final Tactic DEFAULT = new Tactic("melee", true, true, 0, 0, null, false);

    private static boolean flag(JsonObject t, String key, boolean fallback) {
        if (!t.has(key)) return fallback;
        var e = t.get(key);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean()) throw new BodyActions.Fail("bad_request");
        return e.getAsBoolean();
    }

    /** The request's optional "tactic" object; absent means crit melee. */
    static Tactic parseTactic(JsonObject request) {
        if (!request.has("tactic")) return DEFAULT;
        var raw = request.get("tactic");
        if (!raw.isJsonObject()) throw new BodyActions.Fail("bad_request");
        var t = raw.getAsJsonObject();
        if (!t.has("style") || !t.get("style").isJsonPrimitive() || !STYLES.contains(t.get("style").getAsString()))
            throw new BodyActions.Fail("bad_request");
        double min = 0, max = 0;
        if (t.has("keep")) {
            var k = t.get("keep");
            if (!k.isJsonArray() || k.getAsJsonArray().size() != 2) throw new BodyActions.Fail("bad_request");
            for (var n : k.getAsJsonArray())
                if (!n.isJsonPrimitive() || !n.getAsJsonPrimitive().isNumber()) throw new BodyActions.Fail("bad_request");
            min = k.getAsJsonArray().get(0).getAsDouble();
            max = k.getAsJsonArray().get(1).getAsDouble();
            if (!(min >= 0 && min < max && max <= 32)) throw new BodyActions.Fail("bad_request");
        }
        String melee = null;
        if (t.has("melee")) {
            var m = t.get("melee");
            if (!m.isJsonPrimitive() || !m.getAsJsonPrimitive().isString() || m.getAsString().isBlank())
                throw new BodyActions.Fail("bad_request");
            melee = m.getAsString();
        }
        var style = t.get("style").getAsString();
        String lift = null;
        if (t.has("lift")) {
            var l = t.get("lift");
            if (!l.isJsonPrimitive() || !l.getAsJsonPrimitive().isString() || !LIFTS.contains(l.getAsString()))
                throw new BodyActions.Fail("bad_request");
            lift = l.getAsString();
        }
        // Only a smash lifts, and a smash cannot do without its lift.
        if (style.equals("smash") != (lift != null)) throw new BodyActions.Fail("bad_request");
        return new Tactic(style, flag(t, "crit", false), flag(t, "sweep", true), min, max, melee, flag(t, "no_gaze", false), lift);
    }

    enum Act { NONE, JUMP, STRIKE, SPRINT_STRIKE }

    /**
     * Ticks until a swing is at full strength. {@code speed} is the body's attack speed with {@code applied}, the
     * modifier of the weapon the game last saw in the hand; {@code held} is the one held now. They differ on the tick a
     * weapon is drawn: the game swaps the modifier on its next tick, so an axe drawn from the bow would read as fast.
     */
    static double ticksToFull(double scale, double speed, double applied, double held) {
        return Math.max(0, (1 - scale) * 20 / (speed - applied + held));
    }

    /**
     * One tick of a swung weapon. With a crit wanted and possible here (not in water, on a
     * ladder or under a low ceiling), jump when the cooldown will be full as the fall starts
     * and strike on the way down. Otherwise strike only at full strength; when a grounded
     * sword hit would sweep bystanders the hunt must spare, strike sprinting (no sweep).
     */
    static Act melee(boolean inReach, double scale, double ticksToFull, boolean onGround, boolean falling,
                     boolean critHere, boolean critWanted, boolean kindCrits, boolean sweepRisk, boolean sweepOk) {
        if (!inReach) return Act.NONE;
        boolean strong = scale > STRONG;
        if (critWanted && kindCrits && critHere) {
            if (!onGround) return falling && strong ? Act.STRIKE : Act.NONE;
            return ticksToFull <= JUMP_LEAD ? Act.JUMP : Act.NONE;
        }
        if (!strong) return Act.NONE;
        return sweepRisk && !sweepOk ? Act.SPRINT_STRIKE : Act.STRIKE;
    }

    /** FLEE: sprint away, facing away (outrunning a creeper's swell). */
    enum Move { HOLD, APPROACH, RETREAT, FLEE }

    /** Stay inside the stand-off band [min, max]. */
    static Move keep(double distance, double min, double max) {
        if (distance < min) return Move.RETREAT;
        if (distance > max) return Move.APPROACH;
        return Move.HOLD;
    }

    /** A draining swell at least this far on (of the fuse) is still kept off: re-lit, it would blow too soon. */
    static final double LIT_RESIDUAL = .5;

    /**
     * Creeper.tick explodes when the swell reaches its maximum, and it climbs only while the swell
     * direction is up (SwellGoal: the target's feet within 3 blocks). A draining swell (direction -1)
     * is not lit: a jab leaves a one-tick flicker that drains at once.
     */
    static boolean lit(int swellDir, double swelling) {
        return swellDir > 0 || swelling >= LIT_RESIDUAL;
    }

    /** Ticks a poke leads the gap by: the body takes about five to turn from walking in to backing off. */
    static final int POKE_LEAD = 6;

    /**
     * Spear: hold the band (eye to box) judged where the gap will be POKE_LEAD ticks on at
     * {@code closing} (blocks a tick it shrank by; an opening gap is not led), so the body
     * backs off before a target walking in is inside the band's near edge. A swelling
     * creeper, or one still being fled from, is outrun past CREEPER_SAFE (feet to feet)
     * before the band is taken again.
     */
    static Move poke(double eye, double closing, double distance, double min, double max, boolean swelling,
                     boolean fleeing) {
        if (swelling || fleeing && distance <= CREEPER_SAFE) return Move.FLEE;
        return keep(eye - Math.max(0, closing) * POKE_LEAD, min, max);
    }

    /**
     * Creeper.SwellGoal lights with the target's feet inside 3 blocks of its own; a box edge is
     * a half-width nearer than the feet, so a poke whose whole band (eye to box) keeps the feet
     * past the fuse may fight one, as hit-and-back does.
     */
    static final double CREEPER_FUSE = 3.0, CREEPER_HALF_WIDTH = 0.3;

    static boolean fightsCreepers(Tactic t) {
        if (t.style().equals("hit_and_back") || t.style().equals("lance")) return true;  // lance: LanceLogic flees after a hit
        return t.style().equals("poke") && t.keepMin() + CREEPER_HALF_WIDTH > CREEPER_FUSE;
    }

    static boolean jabReach(double eyeDistance) { return eyeDistance >= JAB_MIN && eyeDistance <= JAB_MAX; }

    /**
     * Creeper: a sprint hit knocks it back; then keep off past CREEPER_SAFE until its swell is
     * gone (it only runs down out there) and go again. A swelling creeper is never hit.
     */
    static String hitAndBack(boolean retreating, double distance, boolean swelling, boolean inReach, double scale) {
        if (retreating || swelling) return distance > CREEPER_SAFE && !swelling ? "approach" : "retreat";
        if (inReach && scale > STRONG) return "strike";
        return "approach";
    }

    /** A creeper as the hit and back sees it: feet to feet, and whether any swell is left in it. */
    record Fuse(double distance, boolean swelling) {}

    /**
     * What {@link #hitAndBack} keeps off: the nearest of the creepers around, lit when the target is, or when any other
     * is within {@link #CREEPER_SAFE}. The blast of the one not being hit kills just the same.
     */
    static Fuse fuse(Fuse target, List<Fuse> others) {
        double nearest = target.distance();
        boolean lit = target.swelling();
        for (Fuse f : others) {
            nearest = Math.min(nearest, f.distance());
            lit |= f.swelling() && f.distance() <= CREEPER_SAFE;
        }
        return new Fuse(nearest, lit);
    }

    static boolean snipeClose(double distance, boolean hasMelee) { return hasMelee && distance < SNIPE_CLOSE; }

    enum Draw { NONE, START, HOLD, RELEASE }

    /**
     * One tick of a bow (or trident) draw the fight runs itself: start with the target in sight,
     * release at full draw with it in sight and a shot solved, else hold the draw.
     */
    static Draw draw(boolean using, int ticksUsing, int fullDraw, boolean sight, boolean aimed) {
        if (!using) return sight ? Draw.START : Draw.NONE;
        return ticksUsing >= fullDraw && sight && aimed ? Draw.RELEASE : Draw.HOLD;
    }

    /**
     * {yaw, pitch} in degrees (Minecraft: yaw 0 = +z, pitch up negative) for a full-draw arrow
     * from (0,0,0) to hit a target at (dx,dy,dz) moving (vx,vy,vz) per tick; null out of range.
     * Low arc, three lead passes; each pass bisects the pitch on the simulated flight.
     */
    static double[] aim(double dx, double dy, double dz, double vx, double vy, double vz) {
        return aim(dx, dy, dz, vx, vy, vz, ARROW_SPEED);
    }

    /** As aim, for a projectile leaving at `speed` blocks a tick (an arrow 3, a thrown trident 2.5); same drag and drop. */
    static double[] aim(double dx, double dy, double dz, double vx, double vy, double vz, double speed) {
        double ax = dx, ay = dy, az = dz;
        double[] shot = null;
        for (int pass = 0; pass < 3; pass++) {
            shot = solve(Math.hypot(ax, az), ay, speed);
            if (shot == null) return null;
            double t = shot[1];
            ax = dx + vx * t; ay = dy + vy * t; az = dz + vz * t;
        }
        shot = solve(Math.hypot(ax, az), ay, speed);
        if (shot == null) return null;
        return new double[]{Math.toDegrees(Math.atan2(-ax, az)), -shot[0]};
    }

    /** Whether a projectile can cross the straight segment a-b; coordinates relative to where it leaves. */
    interface Clear { boolean test(double ax, double ay, double az, double bx, double by, double bz); }

    /**
     * {yaw, pitch} for the first of these points (each {dx, dy, dz}, a target that stands still) whose whole flight is
     * clear, or null when none is. An arc can pass over an edge that hides the target from the eye, and the other way
     * round, so the flight itself is tested, one segment a tick as the game moves it. When no low arc is clear the high
     * ones are tried: slower and less exact, but they come down over a rim, and this target does not move.
     */
    static double[] clearShot(java.util.List<double[]> points, double speed, Clear clear) {
        for (double[] p : points) {
            double[] shot = aim(p[0], p[1], p[2], 0, 0, 0, speed);
            if (shot != null && flightClear(shot, Math.hypot(p[0], p[2]), speed, clear)) return shot;
        }
        for (double[] p : points) {
            double horizontal = Math.hypot(p[0], p[2]);
            double up = lob(horizontal, p[1], speed);
            if (Double.isNaN(up)) continue;
            double[] shot = {Math.toDegrees(Math.atan2(-p[0], p[2])), -up};
            if (flightClear(shot, horizontal, speed, clear)) return shot;
        }
        return null;
    }

    /** The elevation in degrees of the high arc to a still target, or NaN when it is out of range. */
    private static double lob(double horizontal, double height, double speed) {
        double lo = peak(horizontal, speed), hi = 89.5;
        double[] top = fly(lo, horizontal, speed);
        if (top == null || top[0] < height) return Double.NaN;
        for (int i = 0; i < 50; i++) {
            double mid = (lo + hi) / 2;
            double[] at = fly(mid, horizontal, speed);
            if (at != null && at[0] >= height) lo = mid; else hi = mid;
        }
        return lo;
    }

    /** Ticks without a clear flight before a standing shot at a target that stands still is given up (1 s). */
    static final int SHOT_BLOCKED = 20;

    /** No flight has been clear since tick {@code since} (-1: one is), so nothing shot from here reaches the target. */
    static boolean shotBlocked(int since, int now) {
        return since >= 0 && now - since >= SHOT_BLOCKED;
    }

    private static boolean flightClear(double[] shot, double horizontal, double speed, Clear clear) {
        double yaw = Math.toRadians(shot[0]), r = Math.toRadians(-shot[1]);
        double ex = -Math.sin(yaw), ez = Math.cos(yaw);
        double vh = Math.cos(r) * speed, vy = Math.sin(r) * speed, h = 0, y = 0;
        for (int t = 1; t <= 200; t++) {
            double f = h + vh >= horizontal ? (horizontal - h) / vh : 1;
            double nh = h + vh * f, ny = y + vy * f;
            if (!clear.test(ex * h, y, ez * h, ex * nh, ny, ez * nh)) return false;
            if (f < 1 || nh >= horizontal) return true;
            h = nh; y = ny;
            vh *= ARROW_DRAG; vy = vy * ARROW_DRAG - ARROW_GRAVITY;
        }
        return false;
    }

    /** {elevation degrees (up positive), flight ticks} on the low arc, or null. */
    private static double[] solve(double horizontal, double height, double speed) {
        double lo = -80, hi = peak(horizontal, speed);
        double[] top = fly(hi, horizontal, speed);
        if (top == null || top[0] < height) return null;
        double[] at = null;
        for (int i = 0; i < 50; i++) {
            double mid = (lo + hi) / 2;
            at = fly(mid, horizontal, speed);
            if (at != null && at[0] >= height) hi = mid; else lo = mid;
        }
        at = fly(hi, horizontal, speed);
        return at == null ? null : new double[]{hi, at[1]};
    }

    /**
     * The elevation that puts the arrow highest at this horizontal distance: about 42 degrees far out
     * (the drag-limited range peak), steeper the closer in (straight overhead is the limit at none).
     */
    private static double peak(double horizontal, double speed) {
        double best = 42, top = Double.NEGATIVE_INFINITY;
        for (double e = 20; e <= 88; e += 2) {
            double[] at = fly(e, horizontal, speed);
            if (at != null && at[0] > top + 1e-9) { top = at[0]; best = e; }
        }
        return best;
    }

    /** {height at the horizontal distance, ticks}, or null when it falls short within 200 ticks. */
    private static double[] fly(double elevation, double horizontal, double speed) {
        double r = Math.toRadians(elevation);
        double vh = Math.cos(r) * speed, vy = Math.sin(r) * speed, h = 0, y = 0;
        for (int t = 1; t <= 200; t++) {
            double nh = h + vh, ny = y + vy;
            if (nh >= horizontal) {
                double f = vh == 0 ? 0 : (horizontal - h) / vh;
                return new double[]{y + vy * f, t - 1 + f};
            }
            h = nh; y = ny;
            vh *= ARROW_DRAG; vy = vy * ARROW_DRAG - ARROW_GRAVITY;
            if (y < -64) return null;
        }
        return null;
    }
}
