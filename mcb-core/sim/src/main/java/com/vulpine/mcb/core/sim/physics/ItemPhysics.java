package com.vulpine.mcb.core.sim.physics;

import java.util.random.RandomGenerator;

/**
 * An item entity's motion for one tick, as vanilla's {@code ItemEntity.tick}: it falls, slides, floats in water,
 * sinks slowly through lava and works its way out of a block put on it. Currents do not carry it: the simulated
 * water does not flow.
 */
public final class ItemPhysics extends Mover {
    public static final double SIZE = .25;
    private static final double GRAVITY = .04, DRAG = .98, GROUND_FRICTION = .6, FLUID_DEEP = .1;
    private static final double WATER_DRAG = .99, LAVA_DRAG = .95, BUOYANCY = 5e-4, RISE_LIMIT = .06;
    private static final double STILL = 1e-5;

    private final RandomGenerator random;

    /** Popped out at this place with the game's little hop in a random direction. */
    public ItemPhysics(PhysicsWorld world, double x, double y, double z, RandomGenerator random) {
        super(world, x, y, z, SIZE, SIZE, 0);
        this.random = random;
        vx = random.nextDouble() * .2 - .1;
        vy = .2;
        vz = random.nextDouble() * .2 - .1;
        leaveGround();
    }

    /** A player's throw: ahead at its look, with the game's small spread. */
    public void thrown(double yaw, double pitch) {
        double turn = random.nextDouble() * Math.PI * 2, spread = .02 * random.nextDouble();
        double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
        vx = -Math.sin(y) * Math.cos(p) * .3 + Math.cos(turn) * spread;
        vy = -Math.sin(p) * .3 + .1 + (random.nextDouble() - random.nextDouble()) * .1;
        vz = Math.cos(y) * Math.cos(p) * .3 + Math.sin(turn) * spread;
    }

    public boolean inLava() { return world().lavaOver(box()) > 0; }

    /** It floats: the water over its box is deep enough to buoy it ({@code ItemEntity.isInWater}'s test in {@link #tick}). */
    public boolean inWater() { return world().waterOver(box()) > FLUID_DEEP; }

    /** One tick; {@code age} in ticks (a resting item looks for its footing every fourth). */
    public void tick(long age) {
        if (world().waterOver(box()) > FLUID_DEEP) buoy(WATER_DRAG);
        else if (world().lavaOver(box()) > FLUID_DEEP) buoy(LAVA_DRAG);
        else vy -= GRAVITY;
        if (!world().free(box().inflate(-1e-7, -1e-7), stance(false))) {
            squeezeOut();
            moveThroughBlocks();
            drag(DRAG);
        } else if (!onGround() || vx * vx + vz * vz > STILL || age % 4 == 0) {
            moveByVelocity(false, false);
            drag(onGround() ? GROUND_FRICTION * DRAG : DRAG);
            if (onGround() && vy < 0) vy *= -.5;
        }
    }

    private void drag(double sideways) {
        vx *= sideways;
        vy *= DRAG;
        vz *= sideways;
    }

    private void buoy(double drag) {
        vx *= drag;
        vz *= drag;
        if (vy < RISE_LIMIT) vy += BUOYANCY;
    }

    /** {@code Entity.moveTowardsClosestSpace}: towards the nearest side of its cell that is open. */
    private void squeezeOut() {
        double cy = y() + SIZE / 2;
        int bx = PhysicsWorld.floor(x()), by = PhysicsWorld.floor(cy), bz = PhysicsWorld.floor(z());
        double fx = x() - bx, fy = cy - by, fz = z() - bz;
        int[][] ways = {{0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, 1, 0}};
        double[] far = {fz, 1 - fz, fx, 1 - fx, 1 - fy};
        int best = 4;
        double nearest = Double.MAX_VALUE;
        for (int i = 0; i < ways.length; i++) {
            if (far[i] >= nearest || world().fullCube(bx + ways[i][0], by + ways[i][1], bz + ways[i][2])) continue;
            best = i;
            nearest = far[i];
        }
        double speed = random.nextDouble() * .2 + .1;
        int[] way = ways[best];
        vx = way[0] != 0 ? way[0] * speed : vx * .75;
        vy = way[1] != 0 ? speed : vy * .75;
        vz = way[2] != 0 ? way[2] * speed : vz * .75;
    }
}
