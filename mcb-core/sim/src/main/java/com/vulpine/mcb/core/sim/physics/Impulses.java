package com.vulpine.mcb.core.sim.physics;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.joml.Quaternionf;
import org.joml.Vector3d;

/**
 * Pushes from outside: knockback from a hit, an explosion, a wind burst. A hook of {@link PlayerPhysics}: pushes are queued
 * when they happen and applied, in order, at the start of the next tick, as the game applies them between two ticks.
 *
 * <p>Numbers are the 26.3 game's ({@code LivingEntity.knockback}, {@code ServerExplosion.hurtEntities},
 * {@code AbstractWindCharge}); the formulas are in docs/MOVEMENT_RULES.md.
 */
final class Impulses {
    /** The most a hit lifts a body standing on the ground, in blocks per tick. */
    static final double MAX_LIFT = .4;
    /** A wind charge's burst: its radius and the multiplier on the push (its damage calculator's knockback multiplier). */
    static final double WIND_RADIUS = 1.2f, WIND_MULTIPLIER = 1.22f;

    private final PlayerPhysics body;
    private final List<Consumer<PlayerPhysics>> queue = new ArrayList<>();

    Impulses(PlayerPhysics body) {
        this.body = body;
    }

    /** Called at the start of each tick: applies the pushes queued for it to the body's velocity. */
    void apply() {
        if (queue.isEmpty()) return;
        List<Consumer<PlayerPhysics>> now = List.copyOf(queue);
        queue.clear();
        for (Consumer<PlayerPhysics> push : now) push.accept(body);
    }

    /**
     * A spear jab's Lunge ({@code ApplyEntityImpulse}): a push along the level part of the look, {@code 0.458} per level in the
     * game's float arithmetic. The enchantment does nothing for a body that is gliding, in water or under 7 food.
     */
    void lunge(int level) {
        queue.add(p -> {
            if (p.gliding().flying() || p.inWater() || p.food() < 7) return;
            Vector3d push = new Quaternionf()
                .rotationY((float) -p.yaw() * 0.017453292f)
                .rotateX((float) p.pitch() * 0.017453292f)
                .transform(0, 0, 1, new Vector3d())
                .mul(1, 0, 1)
                .mul(0.458f + 0.458f * (level - 1));
            p.vx += push.x;
            p.vz += push.z;
        });
    }

    /**
     * A mace smash ({@code MaceItem.hurtEnemy}), which takes a fall of more than 1.5 blocks: the fall stops dead and counts
     * for nothing above where the blow landed.
     */
    void smash() {
        queue.add(p -> {
            if (p.fallDistance() <= 1.5 || p.gliding().flying()) return;
            p.vy = 0.01f;
            p.forgiveFallDownTo(p.y());
            p.fallDistance(0);
        });
    }

    /**
     * A hit's knockback.{@code (dx, dz)} points from the body toward whatever hit it; the body goes the other way. The
     * strength is scaled by {@code 1 - resistance} (the knockback-resistance attribute, 0 to 1) and nothing happens once that
     * is not positive. The motion already carried is halved first; a body on the ground is also lifted by half its rise plus
     * the strength, never past {@link #MAX_LIFT}.
     */
    void knockback(double strength, double dx, double dz, double resistance) {
        queue.add(p -> shove(p, strength * (1 - resistance), dx, dz));
    }

    private static void shove(PlayerPhysics p, double strength, double dx, double dz) {
        if (strength <= 0) return;
        double length = Math.sqrt(dx * dx + dz * dz);
        if (length * length < 1e-5) { // the game picks a random direction here; the simulator keeps to +x
            dx = 1;
            dz = 0;
            length = 1;
        }
        p.vx = p.vx / 2 - dx / length * strength;
        p.vz = p.vz / 2 - dz / length * strength;
        if (p.onGround()) p.vy = Math.min(MAX_LIFT, p.vy / 2 + strength);
    }

    /**
     * An explosion at (x, y, z). Reach is twice the radius: the push is {@code (1 - distance / reach) * seen * multiplier *
     * (1 - resistance)} along the line from the centre to the body's eyes, added to the motion, where {@code distance} is from
     * the centre to the feet and {@code seen} is the share of the body the centre can see (see {@link #seen}).
     */
    void explosion(double x, double y, double z, double radius, double multiplier, double resistance) {
        queue.add(p -> blast(p, x, y, z, radius, multiplier, resistance, false));
    }

    /** A wind charge's burst at (x, y, z); a body inside its reach also has the fall above where it stood forgiven. */
    void windBurst(double x, double y, double z) {
        queue.add(p -> blast(p, x, y, z, WIND_RADIUS, WIND_MULTIPLIER, 0, true));
    }

    private static void blast(PlayerPhysics p, double x, double y, double z, double radius, double multiplier,
            double resistance, boolean forgivesFall) {
        if (radius < 1e-5) return;
        double distance = Math.sqrt(sq(p.x() - x) + sq(p.y() - y) + sq(p.z() - z)) / (2 * radius);
        if (distance > 1) return;
        if (forgivesFall) p.forgiveFallFromHere();
        double ex = p.x() - x, ey = p.y() + p.eye() - y, ez = p.z() - z;
        double length = Math.sqrt(ex * ex + ey * ey + ez * ez);
        if (length == 0) return;
        double push = (1 - distance) * (float) seen(p, x, y, z) * multiplier * (1 - resistance);
        p.vx += ex / length * push;
        p.vy += ey / length * push;
        p.vz += ez / length * push;
    }

    /**
     * The share of the body's box that the point can see (ServerExplosion.getSeenPercent): rays from a grid of points across
     * the box, a step of {@code 1 / (2 * size + 1)} on each axis, centred in the box on x and z; the share not stopped by a
     * solid shape.
     */
    static double seen(PlayerPhysics p, double x, double y, double z) {
        Aabb box = p.box();
        double sx = 1 / ((box.maxX() - box.minX()) * 2 + 1);
        double sy = 1 / ((box.maxY() - box.minY()) * 2 + 1);
        double sz = 1 / ((box.maxZ() - box.minZ()) * 2 + 1);
        double ox = (1 - Math.floor(1 / sx) * sx) / 2, oz = (1 - Math.floor(1 / sz) * sz) / 2;
        int clear = 0, total = 0;
        for (double fx = 0; fx <= 1; fx += sx) {
            for (double fy = 0; fy <= 1; fy += sy) {
                for (double fz = 0; fz <= 1; fz += sz) {
                    double fromX = lerp(fx, box.minX(), box.maxX()) + ox;
                    double fromY = lerp(fy, box.minY(), box.maxY());
                    double fromZ = lerp(fz, box.minZ(), box.maxZ()) + oz;
                    if (unblocked(p, fromX, fromY, fromZ, x, y, z)) clear++;
                    total++;
                }
            }
        }
        return total == 0 ? 0 : (double) clear / total;
    }

    private static boolean unblocked(PlayerPhysics p, double x0, double y0, double z0, double x1, double y1, double z1) {
        Aabb span = new Aabb(Math.min(x0, x1), Math.min(y0, y1), Math.min(z0, z1),
            Math.max(x0, x1), Math.max(y0, y1), Math.max(z0, z1));
        for (Aabb solid : p.world().boxes(span, p.stance(false))) {
            if (solid.crosses(x0, y0, z0, x1, y1, z1)) return false;
        }
        return true;
    }

    private static double lerp(double f, double a, double b) {
        return a + f * (b - a);
    }

    private static double sq(double v) {
        return v * v;
    }
}
