package com.vulpine.mcb.core.sim.physics;

import java.util.ArrayList;
import java.util.List;

/**
 * The wind charges a body has thrown. A hook of {@link PlayerPhysics}: each flies one step at the start of a tick, in a
 * straight line at a constant speed, and on reaching a solid shape bursts a quarter block off the face it hit.
 *
 * <p>Numbers are the 26.3 game's ({@code WindChargeItem.use}, {@code Projectile.shootFromRotation},
 * {@code AbstractWindCharge}). The game also scatters each throw a little at random; the live recorder throws with that
 * scatter off so that a recording can be replayed.
 */
final class WindCharges {
    private static final float POWER = 1.5f, RADIANS = (float) (Math.PI / 180);
    private static final double BURST_OFFSET = .25;
    /** A charge the game drops after flying this many ticks with nothing hit (it is far outside any scene by then). */
    private static final int MAX_AGE = 100;

    private static final class Charge {
        double x, y, z;
        final double vx, vy, vz;
        int age;

        Charge(double x, double y, double z, double vx, double vy, double vz) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
        }
    }

    private final PlayerPhysics body;
    private final List<Charge> flying = new ArrayList<>();

    WindCharges(PlayerPhysics body) {
        this.body = body;
    }

    /** Throws one along the body's look, carrying the body's last movement (its rise or fall only when airborne). */
    void throwOne() {
        float yaw = (float) body.yaw() * RADIANS, pitch = (float) body.pitch() * RADIANS;
        double dx = -Gliding.sin(yaw) * Gliding.cos(pitch);
        double dy = -Gliding.sin(pitch);
        double dz = Gliding.cos(yaw) * Gliding.cos(pitch);
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double[] moved = body.moved();
        flying.add(new Charge(body.x(), body.y() + body.eye(), body.z(),
                dx / length * POWER + moved[0],
                dy / length * POWER + (body.onGround() ? 0 : moved[1]),
                dz / length * POWER + moved[2]));
    }

    double[] velocity(int i) {
        Charge c = flying.get(i);
        return new double[] {c.vx, c.vy, c.vz};
    }

    /** Flies every charge one tick; one that reaches a solid shape queues its burst's push and is gone. */
    void step() {
        flying.removeIf(this::fly);
    }

    private boolean fly(Charge c) {
        double toX = c.x + c.vx, toY = c.y + c.vy, toZ = c.z + c.vz;
        Aabb span = new Aabb(Math.min(c.x, toX), Math.min(c.y, toY), Math.min(c.z, toZ),
                Math.max(c.x, toX), Math.max(c.y, toY), Math.max(c.z, toZ));
        double first = Double.POSITIVE_INFINITY;
        int axis = -1;
        for (Aabb solid : body.world().boxes(span, body.stance(false))) {
            double[] from = {c.x, c.y, c.z}, by = {c.vx, c.vy, c.vz};
            double[] lo = {solid.minX(), solid.minY(), solid.minZ()}, hi = {solid.maxX(), solid.maxY(), solid.maxZ()};
            double enter = 0, leave = 1;
            int face = -1;
            for (int a = 0; a < 3; a++) {
                if (by[a] == 0) {
                    if (from[a] <= lo[a] || from[a] >= hi[a]) leave = -1;
                    continue;
                }
                double t0 = ((by[a] > 0 ? lo[a] : hi[a]) - from[a]) / by[a];
                double t1 = ((by[a] > 0 ? hi[a] : lo[a]) - from[a]) / by[a];
                if (t0 >= enter) {
                    enter = t0;
                    face = a;
                }
                leave = Math.min(leave, t1);
            }
            if (face >= 0 && enter <= leave && enter < first) {
                first = enter;
                axis = face;
            }
        }
        if (axis < 0) {
            c.x = toX;
            c.y = toY;
            c.z = toZ;
            return ++c.age >= MAX_AGE;
        }
        double[] hit = {c.x + c.vx * first, c.y + c.vy * first, c.z + c.vz * first};
        double[] by = {c.vx, c.vy, c.vz};
        hit[axis] -= Math.signum(by[axis]) * BURST_OFFSET;
        body.impulses().windBurst(hit[0], hit[1], hit[2]);
        return true;
    }
}
