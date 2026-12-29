package com.vulpine.mcb.body;

/**
 * The game's own elytra flight, one tick at a time, for a body nothing stands in the way of:
 * {@code LivingEntity.updateFallFlyingMovement} and the pull of {@code FireworkRocketEntity.tick}. The simulator flies by
 * it, and {@link GlideMotor} looks ahead with it, so what the motor expects is what the body does.
 *
 * <p>The game's sine table ({@code Mth.sin}, a float table with 65536 steps) is used, so a look vector comes out as the
 * server computes it. Yaw 0 looks along +z, a positive pitch looks down.
 */
public final class Glide {
    private static final double SCALE = 10430.378350470453;
    private static final float[] SIN = new float[65536];
    public static final float RADIANS = 0.017453292f;
    private static final double DRAG_H = .99f, DRAG_V = .98f;
    private static final double GRAVITY = .08, LIFT = .1, CLIMB_LOSS = .04, TURN = .1;
    private static final double ROCKET_PULL = 1.5, ROCKET_SHARE = .5, ROCKET_PUSH = .1;
    /** The shortest a rocket of flight duration 1 pulls: 10 ticks a level, no roll, and the push it gives before it is asked. */
    public static final int ROCKET_TICKS = 21;

    static {
        for (int i = 0; i < SIN.length; i++) SIN[i] = (float) Math.sin(i / SCALE);
        // the quarter turns are exact in the game's table
        SIN[0] = SIN[32768] = 0;
        SIN[16384] = 1;
        SIN[49152] = -1;
    }

    public double x, y, z, vx, vy, vz;

    public Glide(double x, double y, double z, double vx, double vy, double vz) {
        this.x = x; this.y = y; this.z = z;
        this.vx = vx; this.vy = vy; this.vz = vz;
    }

    /** The nearest table entry, the same size for an angle and its opposite. */
    public static float sin(double radians) {
        return radians >= 0 ? SIN[(int) (long) (radians * SCALE + .5) & 65535] : -SIN[(int) (long) (-radians * SCALE + .5) & 65535];
    }

    public static float cos(double radians) {
        return SIN[(int) (long) (Math.abs(radians) * SCALE + 16384.0 + .5) & 65535];
    }

    /** {@code Entity.calculateViewVector}: the unit look direction for a yaw and pitch in degrees. */
    public static double[] look(double yaw, double pitch) {
        float p = (float) pitch * RADIANS;
        float y = -(float) yaw * RADIANS;
        float cp = cos(p);
        return new double[] {sin(y) * cp, -sin(p), cos(y) * cp};
    }

    /** The yaw that looks along (dx, dz). */
    public static double yaw(double dx, double dz) { return Math.toDegrees(Math.atan2(-dx, dz)); }

    /**
     * What the wings do to the motion in one tick: gravity eased by their lift, a climb that trades speed for height, then
     * speed turned toward the look.
     */
    public void steer(double[] look, double pitchDegrees) {
        float pitch = (float) pitchDegrees * RADIANS;
        double lookH = Math.sqrt(look[0] * look[0] + look[2] * look[2]);
        double moveH = Math.sqrt(vx * vx + vz * vz);
        double lean = Math.cos(pitch); // the game takes the exact cosine here, not the table's
        double cosSq = lean * lean;
        double mx = vx, my = vy + GRAVITY * (-1 + cosSq * .75), mz = vz;
        if (my < 0 && lookH > 0) {
            double f = my * -LIFT * cosSq;
            mx += look[0] * f / lookH;
            my += f;
            mz += look[2] * f / lookH;
        }
        if (pitch < 0 && lookH > 0) {
            double f = moveH * -sin(pitch) * CLIMB_LOSS;
            mx += -look[0] * f / lookH;
            my += f * 3.2;
            mz += -look[2] * f / lookH;
        }
        if (lookH > 0) {
            mx += (look[0] / lookH * moveH - mx) * TURN;
            mz += (look[2] / lookH * moveH - mz) * TURN;
        }
        vx = mx * DRAG_H;
        vy = my * DRAG_V;
        vz = mz * DRAG_H;
    }

    /** One push of a burning rocket: the rider is pulled toward 1.5 times the look. */
    public void pull(double[] look) {
        vx += look[0] * ROCKET_PUSH + (look[0] * ROCKET_PULL - vx) * ROCKET_SHARE;
        vy += look[1] * ROCKET_PUSH + (look[1] * ROCKET_PULL - vy) * ROCKET_SHARE;
        vz += look[2] * ROCKET_PUSH + (look[2] * ROCKET_PULL - vz) * ROCKET_SHARE;
    }

    /** One tick through open air. The rocket ticks after its rider: its pull moves the body from the next tick on. */
    void tick(double[] look, double pitch, boolean burning) {
        steer(look, pitch);
        x += vx;
        y += vy;
        z += vz;
        if (burning) pull(look);
    }
}
