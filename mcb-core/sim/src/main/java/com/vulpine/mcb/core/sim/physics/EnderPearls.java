package com.vulpine.mcb.core.sim.physics;

import java.util.ArrayList;
import java.util.List;

/**
 * The ender pearls a body has thrown. A hook of {@link PlayerPhysics}: each flies one step at the start of a tick, then
 * loses 1% of its speed and 0.03 of its rise ({@code ThrowableProjectile.tick}). On reaching a solid shape it carries the
 * thrower to the spot and costs 5 health ({@code ThrownEnderpearl.onHit}); the arrival keeps no momentum and no fall.
 *
 * <p>Not yet measured against a live body (docs/MOVEMENT_RECORDINGS.md, pearl-throw): water drag (0.8) is left out, and
 * the arrival is the hit point backed out of the face by the body's own size rather than the game's push-out.
 */
final class EnderPearls {
    private static final float POWER = 1.5f, RADIANS = (float) (Math.PI / 180);
    private static final double DRAG = .99, GRAVITY = .03, DAMAGE = 5;
    /** The use cooldown, in ticks, that starts on a throw. */
    static final int COOLDOWN = 20;
    /** A pearl below this height is out of the world. */
    private static final double VOID = -128;
    /** The game removes a pearl after this many ticks. */
    private static final int MAX_AGE = 1200;

    private static final class Pearl {
        double x, y, z, vx, vy, vz;
        int age;

        Pearl(double x, double y, double z, double vx, double vy, double vz) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
        }
    }

    private final PlayerPhysics body;
    private final List<Pearl> flying = new ArrayList<>();
    private int cooldown;

    EnderPearls(PlayerPhysics body) {
        this.body = body;
    }

    /** Throws one along the look, carrying the body's last movement; false while the cooldown runs. */
    boolean throwOne() {
        if (cooldown > 0) return false;
        float yaw = (float) body.yaw() * RADIANS, pitch = (float) body.pitch() * RADIANS;
        double dx = -Gliding.sin(yaw) * Gliding.cos(pitch);
        double dy = -Gliding.sin(pitch);
        double dz = Gliding.cos(yaw) * Gliding.cos(pitch);
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double[] moved = body.moved();
        flying.add(new Pearl(body.x(), body.y() + body.eye(), body.z(),
                dx / length * POWER + moved[0],
                dy / length * POWER + (body.onGround() ? 0 : moved[1]),
                dz / length * POWER + moved[2]));
        cooldown = COOLDOWN;
        return true;
    }

    int cooldown() { return cooldown; }

    boolean isEmpty() { return flying.isEmpty(); }

    double[] velocity(int i) {
        Pearl p = flying.get(i);
        return new double[] {p.vx, p.vy, p.vz};
    }

    /** Ticks the cooldown and flies every pearl one step; the first to land moves the body (later ones fly on from there). */
    void step() {
        if (cooldown > 0) cooldown--;
        flying.removeIf(this::fly);
    }

    private boolean fly(Pearl p) {
        double[] from = {p.x, p.y, p.z}, by = {p.vx, p.vy, p.vz};
        Raycast.Hit hit = Raycast.first(body, from, by);
        if (hit != null) {
            double[] at = {p.x + p.vx * hit.t(), p.y + p.vy * hit.t(), p.z + p.vz * hit.t()};
            arrive(at, hit.axis(), by[hit.axis()] > 0);
            return true;
        }
        p.x += p.vx;
        p.y += p.vy;
        p.z += p.vz;
        p.vx *= DRAG;
        p.vy = p.vy * DRAG - GRAVITY;
        p.vz *= DRAG;
        return ++p.age >= MAX_AGE || p.y < VOID;
    }

    /** Puts the body where the pearl struck, outside the face it hit, and charges the five health. */
    private void arrive(double[] at, int axis, boolean movingUp) {
        double half = body.width() / 2;
        double x = at[0], y = at[1], z = at[2];
        switch (axis) {
            case 0 -> x += movingUp ? -half : half;
            case 1 -> y -= movingUp ? body.height() : 0;
            default -> z += movingUp ? -half : half;
        }
        body.place(x, y, z);
        body.take(DAMAGE);
    }
}
