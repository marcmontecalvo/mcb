package com.vulpine.mcb.body;

/**
 * How a body that fights moves in water over its head: like a player it keeps its head out, and swims at its target or
 * out onto the bank. The live fight and the simulator's share it. A fight steers itself, so the walk's own surfacing
 * ({@link RouteMotor#drowning}) does not run then: without this a body that fell into a pool stood on its bed and traded
 * bow shots until it drowned (lagoon match 20261223T090458026962Z).
 */
public final class FightSwim {
    private FightSwim() { }

    /** Whether it is in water over its head: the jump key is held there, which lifts it to the top and keeps it there. */
    public static boolean floats(RouteGeometry geometry, RouteMotor.Pose pose) {
        return geometry.deepWater(pose);
    }

    /**
     * The stance one cell on toward (dx, dz) along {x step, z step} for a floating body: over open water, or on a bank no
     * higher than the water's top cell, which is as high as a swimmer hops out. Null when neither is there, or on land.
     */
    public static RouteMotor.Point next(RouteGeometry geometry, RouteMotor.Pose pose, int dx, int dz) {
        if (!floats(geometry, pose)) return null;
        var on = new RouteMotor.Point(Math.floor(pose.x()) + dx, geometry.waterTop(pose), Math.floor(pose.z()) + dz);
        return geometry.swimSurface(on) || geometry.standable(on) ? on : null;
    }
}
