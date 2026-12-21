package com.vulpine.mcb.body;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * A wind charge thrown at a foe to knock it away (pure, checked by WindPushTest;
 * docs/design/COMBAT_ABILITIES_2026-12-18.md section 3.3): off a lit creeper the body cannot run from, or a foe into the
 * void, lava or a deep drop. The numbers are the game's own (docs/COMBAT_MECHANICS_26.3.md section 16): the charge
 * strikes the foe like any blow, which knocks it back and off the ground, and then bursts. The burst pushes from its centre
 * to the foe's eye and fades with its distance from the feet, so what carries the foe furthest is a burst on its near side,
 * not one at its feet or beyond it.
 */
final class WindPush {
    private WindPush() {}

    /** Blocks a tick a thrown charge flies, straight. */
    static final double SPEED = 1.5;
    /** Blocks from the burst to a mob's feet past which it moves nothing: twice the burst's radius. */
    static final double RANGE = 2.4;
    /** Blocks a tick the burst gives at no distance. */
    static final double KNOCK = 1.22;
    /** Blocks a tick the charge's own hit gives, along its flight and up. */
    static final double HIT = .4;
    /** A creeper's fuse, ticks. */
    static final int FUSE = 30;
    /** A fall this deep counts as a hazard for a foe; the body or a bystander is never knocked down more than {@link #OWN_DROP}. */
    static final double DEEP = 10, OWN_DROP = 3;
    /** The share of the full knock that must still carry the foe over: the throw scatters and the foe may be moving. */
    static final double SURE = .8;

    private static final double STEP = .3, STILL = .003;
    private static final int LONGEST = 400;

    /** A point or a motion. */
    record Vec(double x, double y, double z) {
        static final Vec ZERO = new Vec(0, 0, 0);

        Vec times(double k) { return new Vec(x * k, y * k, z * k); }

        Vec plus(Vec o) { return new Vec(x + o.x, y + o.y, z + o.z); }
    }

    /**
     * What is pushed.
     *
     * @param x its feet, with y and z
     * @param vx blocks a tick it walks at, with vz
     * @param half half its box's width
     * @param height its box's height
     * @param eye its eye above its feet
     * @param resistance the share of an explosion's knock it takes nothing of
     * @param firm the same for a blow's
     * @param struck whether the charge's hit counts: not on one hurt a moment ago or behind a shield, which take the burst alone
     * @param rise blocks a tick it goes up or, negative, down in the air; null with its feet on the ground
     */
    record Foe(double x, double y, double z, double vx, double vz, double half, double height, double eye, double resistance,
            double firm, boolean struck, Double rise) {
        /** One on the ground. */
        Foe(double x, double y, double z, double vx, double vz, double half, double height, double eye, double resistance,
                double firm, boolean struck) {
            this(x, y, z, vx, vz, half, height, eye, resistance, firm, struck, null);
        }
    }

    /**
     * A throw.
     *
     * @param burst where the charge meets the foe
     * @param at the foe's feet by then
     * @param ticks how long the charge flies
     */
    record Shot(Vec burst, Vec at, double ticks, float yaw, float pitch) {}

    /** The ground a pushed thing flies over, asked with its feet at a point. */
    interface World {
        /** Its box touches no block there. */
        boolean free(double x, double y, double z);

        /** Its box touches lava there. */
        boolean lava(double x, double y, double z);

        /** The height under which there is only the void. */
        double bottom();
    }

    /** What a flight ends in. */
    enum Fate {
        NONE, VOID, LAVA, DROP;

        String why() { return name().toLowerCase(java.util.Locale.ROOT); }
    }

    /**
     * Where a flight ends.
     *
     * @param flew blocks on the flat at its first landing
     * @param down blocks from the start down to where it came to rest
     */
    record Landing(Fate fate, double flew, double down) {}

    /** The motion a burst adds to something with its feet at (x, y, z) in full sight of it: vanilla's explosion knock. */
    static Vec knock(Vec burst, double x, double y, double z, double eye, double resistance) {
        double dx = x - burst.x, dy = y - burst.y, dz = z - burst.z;
        double far = Math.sqrt(dx * dx + dy * dy + dz * dz) / RANGE;
        double up = dy + eye, length = Math.sqrt(dx * dx + up * up + dz * dz);
        if (far >= 1 || length == 0) return Vec.ZERO;
        double k = (1 - far) * KNOCK * (1 - resistance) / length;
        return k == 0 ? Vec.ZERO : new Vec(dx * k, up * k, dz * k);
    }

    /**
     * The motion of a foe once the charge has struck it and burst: what its last step leaves it, halved by the hit, and
     * {@code share} of the hit and the burst. The hit lifts only one on the ground.
     */
    static Vec struck(Shot shot, Foe foe, double share) {
        var burst = knock(shot.burst, shot.at.x, shot.at.y, shot.at.z, foe.eye, foe.resistance).times(share);
        double drag = foe.rise == null ? CritForecast.GROUND_DRAG : CritForecast.AIR_DRAG, hit = HIT * (1 - foe.firm);
        double wx = foe.vx * drag, wy = foe.rise == null ? 0 : foe.rise, wz = foe.vz * drag;
        if (!foe.struck || hit <= 0) return burst.plus(new Vec(wx, wy, wz));
        double yaw = Math.toRadians(shot.yaw), up = foe.rise == null ? hit * share : wy;
        return burst.plus(new Vec(wx / 2 - Math.sin(yaw) * hit * share, up, wz / 2 + Math.cos(yaw) * hit * share));
    }

    /** The height up a foe's near side where a charge carries it furthest over level ground. */
    static double aimHeight(Foe foe) {
        var still = new Foe(0, 0, 0, 0, 0, foe.half, foe.height, foe.eye, foe.resistance, foe.firm, foe.struck);
        double best = foe.height / 2, most = -1;
        for (int i = 1; i / 20.0 < foe.height; i++) {
            double h = i / 20.0;
            double flew = fly(LEVEL, 0, 0, 0, struck(new Shot(new Vec(-foe.half, h, 0), Vec.ZERO, 0, -90, 0), still, 1)).flew();
            if (flew > most) { most = flew; best = h; }
        }
        return best;
    }

    private static final World LEVEL = new World() {
        @Override public boolean free(double x, double y, double z) { return y >= 0; }
        @Override public boolean lava(double x, double y, double z) { return false; }
        @Override public double bottom() { return -1; }
    };

    /**
     * The throw that bursts on the foe's near side where it will be by then, or null when it walks off faster than the
     * charge flies.
     *
     * @param eye the thrower's eye, where the charge starts
     * @param own the thrower's motion, which the game adds to the charge's
     */
    static Shot aim(Vec eye, Vec own, Foe foe) {
        double up = foe.y + aimHeight(foe);
        double dx = foe.x - eye.x, dz = foe.z - eye.z, wide = Math.max(Math.abs(dx), Math.abs(dz));
        double in = wide <= foe.half ? 0 : foe.half / wide;  // over the body itself there is no near side: its middle
        double rx = dx * (1 - in), ry = up - eye.y, rz = dz * (1 - in);
        double wx = foe.vx - own.x, wy = -own.y, wz = foe.vz - own.z;
        // |r / t + w| = SPEED
        double a = SPEED * SPEED - (wx * wx + wy * wy + wz * wz), b = rx * wx + ry * wy + rz * wz, c = rx * rx + ry * ry + rz * rz;
        if (a <= 0) return null;
        double t = Math.max(1e-6, (b + Math.sqrt(b * b + a * c)) / a);
        double tx = rx / t + wx, ty = ry / t + wy, tz = rz / t + wz;
        var at = new Vec(foe.x + foe.vx * t, foe.y, foe.z + foe.vz * t);
        var burst = new Vec(eye.x + rx + foe.vx * t, up, eye.z + rz + foe.vz * t);
        return new Shot(burst, at, t, (float) Math.toDegrees(Math.atan2(-tx, tz)),
                (float) -Math.toDegrees(Math.atan2(ty, Math.hypot(tx, tz))));
    }

    /**
     * Flies something knocked to {@code v} off (x, y, z) until it lies still: the ground takes nearly half its speed a
     * tick, the air a tenth, and what is left with a foot on a ledge stays there.
     */
    static Landing fly(World world, double x, double y, double z, Vec v) {
        if (world.lava(x, y, z)) return new Landing(Fate.LAVA, 0, 0);  // it stands in it already
        double x0 = x, y0 = y, z0 = z, vx = v.x, vy = v.y, vz = v.z, flew = 0;
        boolean ground = !world.free(x, y - .02, z), landed = false, left = !ground;
        for (int tick = 0; tick < LONGEST; tick++) {
            int parts = (int) Math.ceil(Math.max(Math.abs(vy), Math.max(Math.abs(vx), Math.abs(vz))) / STEP);
            double drag = ground ? CritForecast.GROUND_DRAG : CritForecast.AIR_DRAG;
            double mx = vx / Math.max(1, parts), my = vy / Math.max(1, parts), mz = vz / Math.max(1, parts);
            for (int i = 0; i < parts; i++) {
                if (my != 0 && world.free(x, y + my, z)) y += my;
                else if (my != 0) {
                    y = touch(world, x, y, z, my);
                    vy = 0;
                    my = 0;
                }
                if (mx != 0 && world.free(x + mx, y, z)) x += mx; else { mx = 0; vx = 0; }
                if (mz != 0 && world.free(x, y, z + mz)) z += mz; else { mz = 0; vz = 0; }
                if (world.lava(x, y, z)) return new Landing(Fate.LAVA, landed ? flew : Math.hypot(x - x0, z - z0), y0 - y);
                if (y < world.bottom()) return new Landing(Fate.VOID, landed ? flew : Math.hypot(x - x0, z - z0), y0 - y);
            }
            ground = !world.free(x, y - .02, z);
            if (!ground) left = true;
            if (ground && left && !landed) { landed = true; flew = Math.hypot(x - x0, z - z0); }
            vx *= drag;
            vz *= drag;
            vy = (vy - CritForecast.GRAVITY) * CritForecast.FALL_DRAG;
            if (ground && Math.abs(vx) < STILL && Math.abs(vz) < STILL) break;
        }
        if (!landed) flew = Math.hypot(x - x0, z - z0);
        return new Landing(y0 - y >= DEEP ? Fate.DROP : Fate.NONE, flew, y0 - y);
    }

    /** The last free height on the way from y by {@code by}. */
    private static double touch(World world, double x, double y, double z, double by) {
        double free = 0, blocked = 1;
        for (int i = 0; i < 8; i++) {
            double mid = (free + blocked) / 2;
            if (world.free(x, y + by * mid, z)) free = mid; else blocked = mid;
        }
        return y + by * free;
    }

    /** The hazard this shot surely knocks the foe into: at its full knock and at {@link #SURE} of it. */
    static Fate fate(Shot shot, Foe foe, World world) {
        if (sent(shot, foe, world, 0).fate != Fate.NONE) return Fate.NONE;  // it walks in by itself
        var less = sent(shot, foe, world, SURE).fate;
        return less == Fate.NONE ? Fate.NONE : sent(shot, foe, world, 1).fate;
    }

    /** Where the foe ends with this share of the charge's knock. */
    static Landing sent(Shot shot, Foe foe, World world, double share) {
        return fly(world, shot.at.x, shot.at.y, shot.at.z, struck(shot, foe, share));
    }

    /** Whether the body or a bystander, its feet at (x, y, z), its eye that far above them and moving at {@code v}, keeps safe ground under it in this burst. */
    static boolean stands(Vec burst, double x, double y, double z, double eye, Vec v, World world) {
        var knock = knock(burst, x, y, z, eye, 0);
        if (knock.equals(Vec.ZERO)) return true;
        var end = fly(world, x, y, z, knock.plus(v));
        return end.fate() == Fate.NONE && end.down() <= OWN_DROP;
    }

    /** Ticks until a creeper this far swollen blows. */
    static int fuse(int swell) { return Math.max(0, FUSE - swell); }

    /** Blocks off a lit creeper that are far enough: out of its blast, or for a charged one out of the 7 within which its fuse burns on. */
    static double clear(boolean charged) { return charged ? 7.5 : 6; }

    /** The feet's change of height over a step along a heading from a cell with the feet at y; null when it is not safe. */
    interface Steps { Integer at(int x, int z, double y, int heading); }

    private record Cell(int x, int z, double y, double ran) {}

    /**
     * Whether a body can get {@code safe} blocks off a foe within {@code run} blocks of running, over safe cells and
     * never nearer to the foe than it already is: the flee does not run past it.
     */
    static boolean outruns(double x, double y, double z, double fx, double fz, double safe, double run, Steps steps) {
        if (Math.hypot(x - fx, z - fz) >= safe) return true;
        var open = new PriorityQueue<Cell>(java.util.Comparator.comparingDouble(Cell::ran));
        var best = new HashMap<Long, Double>();
        open.add(new Cell((int) Math.floor(x), (int) Math.floor(z), y, 0));
        while (!open.isEmpty()) {
            var cell = open.poll();
            double off = Math.hypot(cell.x + .5 - fx, cell.z + .5 - fz);
            if (cell.ran > 0 && off >= safe) return true;
            for (int h = 0; h < 8; h++) {
                int nx = cell.x + EscapeLogic.DX[h], nz = cell.z + EscapeLogic.DZ[h];
                double ran = cell.ran + Math.hypot(EscapeLogic.DX[h], EscapeLogic.DZ[h]);
                if (ran > run || Math.hypot(nx + .5 - fx, nz + .5 - fz) < off) continue;
                long key = ((long) nx << 32) ^ (nz & 0xffffffffL);
                if (best.getOrDefault(key, Double.MAX_VALUE) <= ran) continue;
                var rise = steps.at(cell.x, cell.z, cell.y, h);
                if (rise == null) continue;
                best.put(key, ran);
                open.add(new Cell(nx, nz, cell.y + rise, ran));
            }
        }
        return false;
    }

    /** One push's row in the {@code push_log}: what it was thrown at and why, and how far that flew. */
    static final class Flight {
        /** Ticks a pushed foe is followed. */
        static final int WATCH = 40;

        private final int tick, fuse;
        private final String type, why;
        private final double gap, reckoned, x, y, z;
        private double flew, down, endGap;
        private boolean left, landed, gone;

        /**
         * @param gap blocks from the body to it on the flat
         * @param fuse ticks left of a creeper's fuse, negative for none
         * @param reckoned blocks it was reckoned to fly
         * @param x its feet when the charge went, with y and z
         */
        Flight(int tick, String type, String why, double gap, int fuse, double reckoned, double x, double y, double z) {
            this.tick = tick; this.type = type; this.why = why; this.gap = gap; this.endGap = gap; this.fuse = fuse; this.reckoned = reckoned;
            this.x = x; this.y = y; this.z = z;
        }

        /** One tick of it: its feet, its flat distance to the body, and whether it stands on something. */
        void seen(int tick, double x, double y, double z, double gap, boolean ground) {
            endGap = gap;
            if (landed) return;
            flew = Math.hypot(x - this.x, z - this.z);
            down = this.y - y;
            if (!ground) left = true;
            landed = ground && left;
        }

        /** It is dead or no longer there. */
        void gone(int tick) { gone = true; }

        boolean over(int tick) { return gone || tick - this.tick >= WATCH; }

        Map<String, Object> row() {
            var out = new LinkedHashMap<String, Object>();
            out.put("tick", tick);
            out.put("type", type);
            out.put("why", why);
            out.put("gap", tenth(gap));
            if (fuse >= 0) out.put("fuse", fuse);
            out.put("reckoned", tenth(reckoned));
            out.put("flew", tenth(flew));
            out.put("down", tenth(down));
            out.put("end_gap", tenth(endGap));
            if (gone) out.put("gone", true);
            return out;
        }

        private static double tenth(double v) { return Math.round(v * 10) / 10.0; }
    }
}
