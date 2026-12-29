package com.vulpine.mcb.core.sim.physics;

import java.util.List;
import java.util.TreeSet;

/**
 * Anything that moves through the world: a box with a velocity that slides along what it hits, steps up
 * what is low enough and remembers how far it has fallen. The rules are vanilla's {@code Entity.move}.
 */
public class Mover {
    private final PhysicsWorld world;
    private final double width, stepHeight;
    private double height;
    private double x, y, z;
    protected double vx, vy, vz;
    private boolean onGround, horizontalCollision;
    private double fallDistance;
    /** How far up or down the last move went, and every move since the fall was last counted. */
    private double movedY, uncounted;

    public Mover(PhysicsWorld world, double x, double y, double z, double width, double height, double stepHeight) {
        this.world = world;
        this.width = width;
        this.height = height;
        this.stepHeight = stepHeight;
        place(x, y, z);
    }

    public double x() { return x; }

    public double y() { return y; }

    public double z() { return z; }

    public double vx() { return vx; }

    public double vy() { return vy; }

    public double vz() { return vz; }

    public double width() { return width; }

    public double height() { return height; }

    /** A pose changes the box's height; its feet stay where they are. */
    protected final void resize(double newHeight) { height = newHeight; }

    public boolean onGround() { return onGround; }

    public boolean horizontalCollision() { return horizontalCollision; }

    /** Blocks fallen since the last footing; a landing reads it through {@link #landed}. */
    public double fallDistance() { return fallDistance; }

    /** Sets the fall so far (a scene that starts a body part-way down a drop). */
    public final void fallDistance(double blocks) { fallDistance = blocks; }

    public PhysicsWorld world() { return world; }

    public Aabb box() {
        return Aabb.at(x, y, z, width, height);
    }

    /** Puts it somewhere without moving there: no collision, no fall. */
    public final void place(double nx, double ny, double nz) {
        x = nx;
        y = ny;
        z = nz;
        vx = vy = vz = 0;
        resetFall();
        horizontalCollision = false;
        movedY = 0;
        uncounted = 0;
        onGround = !world.free(box().expand(0, -1e-4, 0), stance(false));
        // one already at rest: without its fall the next move would stand on nothing
        if (onGround) vy = restingFall();
    }

    /** The speed a body resting on the ground carries between ticks: none for one that falls before it moves. */
    double restingFall() { return 0; }

    /** How far up or down the last move went. */
    final double movedY() { return movedY; }

    /** A teleport (an ender pearl's arrival): placed as {@link #place}, but the footing flag is the one the body had. */
    public final void teleport(double nx, double ny, double nz) {
        boolean grounded = onGround;
        place(nx, ny, nz);
        onGround = grounded;
        vy = 0;
    }

    /** A blow that lands on something breaks the fall, as the mace's does: nothing is taken on the landing after it. */
    public final void forgiveFall() {
        fallDistance = 0;
    }

    /** The fall so far is over: footing, water or a climb took it, or the body was put somewhere. */
    protected void resetFall() {
        fallDistance = 0;
    }

    /** {@code Entity.checkFallDistanceAccumulation}: a fall that is not steep counts at most {@code max} blocks (gliding). */
    protected final void capFallDistance(double max) {
        if (fallDistance > max) fallDistance = max;
    }

    /** Nothing holds it up any more (it was thrown or popped out). */
    protected final void leaveGround() {
        onGround = false;
    }

    /** Moves by the velocity whatever is in the way. */
    protected final void moveThroughBlocks() {
        x += vx;
        y += vy;
        z += vz;
        onGround = false;
        horizontalCollision = false;
    }

    /** Sneaking down: the body passes through the top of scaffolding. */
    protected boolean descending() {
        return false;
    }

    /** Called on the tick it lands after falling {@code blocks} onto this block (null = not loaded). */
    protected void landed(double blocks, String block) { }

    /** Leather boots on the feet: powder snow holds the body up. */
    protected boolean walksOnPowderSnow() {
        return false;
    }

    /** How the next move is scaled on each axis (powder snow's stuck multiplier), or null for no scaling. */
    protected double[] stuck() {
        return null;
    }

    /** The vertical speed a body keeps after it hits the ground moving {@code wanted}, having moved {@code moved} (slime sends it back up). */
    protected double bounced(double wanted, double moved, String block) {
        return 0;
    }

    final PhysicsWorld.Stance stance(boolean descending) {
        return new PhysicsWorld.Stance(y, descending, fallDistance, walksOnPowderSnow());
    }

    /** Moves by the velocity, sliding along what is in the way; a blocked axis loses its speed. */
    protected final void moveByVelocity(boolean careful) {
        double[] stuck = stuck();
        double wantX = vx, wantY = vy, wantZ = vz;
        if (stuck != null) {
            wantX *= stuck[0];
            wantY *= stuck[1];
            wantZ *= stuck[2];
        }
        if (careful && wantY <= 0) {
            double[] kept = keepFooting(wantX, wantZ);
            wantX = kept[0];
            wantZ = kept[1];
        }
        double[] d = collide(wantX, wantY, wantZ);
        // Entity.move: a move cut down to next to nothing leaves the body where it is, but still counts as a collision
        double went = d[0] * d[0] + d[1] * d[1] + d[2] * d[2];
        if (went > 1e-7 || wantX * wantX + wantY * wantY + wantZ * wantZ - went < 1e-7) {
            double from = y;
            x += d[0];
            y += d[1];
            z += d[2];
            uncounted += y - from;
        }
        boolean hitX = Math.abs(d[0] - wantX) > Aabb.EPSILON, hitZ = Math.abs(d[2] - wantZ) > Aabb.EPSILON;
        boolean hitY = Math.abs(d[1] - wantY) > Aabb.EPSILON;
        horizontalCollision = hitX || hitZ;
        // Entity.move: only a downward move that was stopped stands on something; a move with no fall at all does not
        onGround = hitY && wantY < 0;
        movedY = d[1];
        if (hitX) vx = 0;
        if (hitZ) vz = 0;
        if (hitY) vy = wantY < 0 ? bounced(wantY, d[1], world.landedOn(x, y, z)) : 0;
        // Entity.move: a stuck body loses all its motion once it has moved
        if (stuck != null) vx = vy = vz = 0;
    }

    /**
     * The fall this tick's moves add, counted once the blocks the body is in have had their say
     * ({@code Entity.updateFallDistanceAndCheckFallDamage}): a web, a ladder or a column forgives what was fallen before the
     * tick, never the tick's own drop. The fluid it is in then keeps {@code share} of it (water none, lava half), and what
     * is left lands with it.
     */
    protected final void countFall(float share) {
        if (uncounted < 0) fallDistance -= uncounted;
        uncounted = 0;
        if (share == 0) resetFall();
        else fallDistance *= share;
        if (!onGround) return;
        if (fallDistance > 0) landed(fallDistance, world.landedOn(x, y, z));
        resetFall();
    }

    private double[] collide(double dx, double dy, double dz) {
        if (dx == 0 && dy == 0 && dz == 0) return new double[3];
        Aabb box = box();
        PhysicsWorld.Stance stance = stance(descending());
        double[] plain = slide(box, world.boxes(box.expand(dx, dy, dz), stance), dx, dy, dz);
        boolean blocked = plain[0] != dx || plain[2] != dz;
        boolean landing = plain[1] != dy && dy < 0;
        if (!blocked || stepHeight <= 0 || !(landing || onGround)) return plain;
        // Standing on something and stopped sideways: try the floor heights in reach, lowest first.
        Aabb from = landing ? box.move(0, plain[1], 0) : box;
        Aabb region = from.expand(dx, stepHeight, dz);
        if (!landing) region = region.expand(0, -1e-5, 0);
        List<Aabb> around = world.boxes(region, stance);
        for (double up : heights(from, around, plain[1])) {
            double[] over = slide(from, around, dx, up, dz);
            if (over[0] * over[0] + over[2] * over[2] > plain[0] * plain[0] + plain[2] * plain[2]) {
                return new double[] {over[0], over[1] + from.minY() - box.minY(), over[2]};
            }
        }
        return plain;
    }

    private TreeSet<Double> heights(Aabb from, List<Aabb> around, double taken) {
        var out = new TreeSet<Double>();
        for (Aabb b : around) {
            for (double edge : new double[] {b.minY(), b.maxY()}) {
                double up = edge - from.minY();
                if (up >= 0 && up <= stepHeight && up != taken) out.add(up);
            }
        }
        return out;
    }

    /** Vertical first, then the longer horizontal axis: the order the game resolves a move in. */
    private static double[] slide(Aabb box, List<Aabb> obstacles, double dx, double dy, double dz) {
        double my = along(1, box, obstacles, dy);
        box = box.move(0, my, 0);
        double mx = 0, mz = 0;
        boolean zFirst = Math.abs(dx) < Math.abs(dz);
        if (zFirst) {
            mz = along(2, box, obstacles, dz);
            box = box.move(0, 0, mz);
        }
        mx = along(0, box, obstacles, dx);
        if (!zFirst) {
            box = box.move(mx, 0, 0);
            mz = along(2, box, obstacles, dz);
        }
        return new double[] {mx, my, mz};
    }

    private static double along(int axis, Aabb box, List<Aabb> obstacles, double by) {
        for (Aabb o : obstacles) {
            if (Math.abs(by) < Aabb.EPSILON) return 0;
            by = o.limit(axis, box, by);
        }
        return by;
    }

    /** {@code Player.maybeBackOffFromEdge}: a careful body never steps where it would drop more than a step. */
    private double[] keepFooting(double dx, double dz) {
        boolean standing = onGround || (fallDistance < stepHeight && !drops(0, 0, stepHeight - fallDistance));
        if (!standing) return new double[] {dx, dz};
        while (dx != 0 && drops(dx, 0, stepHeight)) dx = shorter(dx);
        while (dz != 0 && drops(0, dz, stepHeight)) dz = shorter(dz);
        while (dx != 0 && dz != 0 && drops(dx, dz, stepHeight)) {
            dx = shorter(dx);
            dz = shorter(dz);
        }
        return new double[] {dx, dz};
    }

    private static double shorter(double d) {
        double step = .05;
        return Math.abs(d) <= step ? 0 : d - Math.signum(d) * step;
    }

    private boolean drops(double dx, double dz, double depth) {
        Aabb b = box();
        var below = new Aabb(b.minX() + Aabb.EPSILON + dx, b.minY() - depth - 1e-5, b.minZ() + Aabb.EPSILON + dz,
            b.maxX() - Aabb.EPSILON + dx, b.minY(), b.maxZ() - Aabb.EPSILON + dz);
        return world.free(below, stance(descending()));
    }
}
