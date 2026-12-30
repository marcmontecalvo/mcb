package com.vulpine.mcb.body;

/**
 * What a body does whose walk was called off while it was still moving: it comes to rest on what it stands on or comes down on. In
 * the air it holds back, on the ground it crouches until it stands still, for nobody crouching goes over an edge. With its keys
 * just let go a bot slid off the ledge it dropped to and fell 20 blocks (live tower, December 30).
 */
public final class EdgeCatch {
    /** Slower than this it stays where it is, on the ground and in the air. */
    private static final double STILL = .003, SLOW = .02;
    /** A fall further than this many ticks is over no ledge. */
    private static final int MOST = 60;

    private int left;

    /** A walk was called off. */
    public void begin() {
        left = MOST;
    }

    /** Somebody else has the keys. */
    public void end() {
        left = 0;
    }

    public boolean live() {
        return left > 0;
    }

    /** The keys for this tick, or null: the body is at rest, or somewhere it cannot slide off. */
    public RouteMotor.Input next(RouteMotor.Pose pose, RouteGeometry geometry) {
        if (left <= 0) return null;
        left--;
        double speed = Math.hypot(pose.vx(), pose.vz());
        int x = (int) Math.floor(pose.x()), y = (int) Math.floor(pose.y()), z = (int) Math.floor(pose.z());
        boolean held = pose.inWater() || geometry.climbable(new RouteMotor.Point(x, y, z));
        if (held || pose.grounded() && speed < STILL) {
            left = 0;
            return null;
        }
        if (pose.grounded()) { // crouching on a scaffold it would go down through it
            boolean sinks = geometry.scaffolding(new RouteMotor.Point(x, y - 1, z));
            return new RouteMotor.Input(0, 0, false, false, !sinks);
        }
        if (speed < SLOW) return new RouteMotor.Input(0, 0, false, false);
        double turn = Math.toDegrees(Math.atan2(pose.vx(), -pose.vz())) - pose.yaw();
        return new RouteMotor.Input(1, turn - 360 * Math.round(turn / 360), false, false);
    }
}
