package com.vulpine.mcb.core.sim.physics;

import java.util.ArrayList;
import java.util.List;

/**
 * The ender pearls a body has thrown. A hook of {@link PlayerPhysics}: each flies one step at the end of the body's tick,
 * gravity (0.03) first, then 1% drag, then a ray along the new velocity ({@code ThrowableProjectile.tick}). On reaching a
 * solid shape the thrower is set down at the pearl's position <em>before</em> that last step, with no velocity, and loses
 * 5 health ({@code ThrownEnderpearl.onHit}); the arrival keeps no fall, and its tick keeps the body's previous footing.
 *
 * <p>A pearl that ended its last step in water keeps 0.8 of its speed instead of 0.99.
 *
 * <p>Measured against live recordings (tests/data/moves/pearl-*.jsonl: wall, floor, ledge, long arc, water).
 */
final class EnderPearls {
    private static final float POWER = 1.5f, RADIANS = (float) (Math.PI / 180);
    private static final double DRAG = 0.99f, WATER_DRAG = 0.8f, GRAVITY = .03, DAMAGE = 5; // the game's drag is a float
    private static final float SIZE = .25f;
    /** A thrown projectile starts this far under the thrower's eye ({@code Projectile(entity, level)}). */
    private static final double SPAWN_BELOW_EYE = 0.1f;
    /** The use cooldown, in ticks, that starts on a throw. */
    static final int COOLDOWN = 20;
    /** A pearl below this height is out of the world. */
    private static final double VOID = -128;
    /** The game removes a pearl after this many ticks. */
    private static final int MAX_AGE = 1200;

    private static final class Pearl {
        double x, y, z, vx, vy, vz;
        int age;
        boolean wet; // set after a step's move, so it drags from the next step on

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
        flying.add(new Pearl(body.x(), body.y() + body.eye() - SPAWN_BELOW_EYE, body.z(),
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
        // ThrowableProjectile.tick: gravity, then drag, then the ray for this step; a hit ends the pearl where it stood
        // before the step, not at the point the ray struck.
        double drag = p.wet ? WATER_DRAG : DRAG;
        p.vy -= GRAVITY;
        p.vx *= drag;
        p.vy *= drag;
        p.vz *= drag;
        double[] from = {p.x, p.y, p.z}, by = {p.vx, p.vy, p.vz};
        if (Raycast.first(body, from, by) != null) {
            body.teleport(p.x, p.y, p.z);
            body.take(DAMAGE);
            return true;
        }
        p.x += p.vx;
        p.y += p.vy;
        p.z += p.vz;
        p.wet = body.world().waterOver(Aabb.at(p.x, p.y, p.z, SIZE, SIZE)) > 0;
        return ++p.age >= MAX_AGE || p.y < VOID;
    }
}
