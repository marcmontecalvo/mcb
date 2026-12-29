package com.vulpine.mcb.core.sim.physics;

import java.util.Arrays;

/**
 * Elytra flight, firework-rocket boosts and Riptide: the 26.3 game's {@code LivingEntity.updateFallFlyingMovement},
 * {@code handleFallFlyingCollisions}, {@code FireworkRocketEntity.tick} and {@code TridentItem.releaseUsing}. Hook of
 * {@link PlayerPhysics}: {@link #watch} runs at the start of each tick, {@link #tick} replaces the walk or swim while
 * {@link #active}.
 *
 * <p>The game's own sine table ({@code Mth.sin}, a float table with 65536 steps) is used, so a look vector and a pitch
 * come out as the server computes them.
 */
public final class Gliding {
    private static final double SCALE = 10430.378350470453;
    private static final float[] SIN = new float[65536];
    static final float RADIANS = 0.017453292f;
    private static final double DRAG_H = .99f, DRAG_V = .98f;
    private static final double GRAVITY = .08, LIFT = .1, CLIMB_LOSS = .04, TURN = .1;
    /** A wall hit at more than this much lost speed hurts, ten times over ({@code handleFallFlyingCollisions}). */
    private static final double WALL_FREE = 3, WALL_FACTOR = 10;
    /** A glide that is not steep counts at most this much of its fall ({@code Entity.checkFallDistanceAccumulation}). */
    private static final double STEEP = -.5, CAPPED_FALL = 1;
    private static final double ROCKET_PULL = 1.5, ROCKET_SHARE = .5, ROCKET_PUSH = .1;
    public static final int SPIN_TICKS = 20;
    private static final double RIPTIDE_LIFT = 1.1999999284744263;

    static {
        for (int i = 0; i < SIN.length; i++) SIN[i] = (float) Math.sin(i / SCALE);
        // the quarter turns are exact in the game's table
        SIN[0] = SIN[32768] = 0;
        SIN[16384] = 1;
        SIN[49152] = -1;
    }

    private final PlayerPhysics body;
    private boolean elytra, flying, jumpHeld;
    private int spinLeft;
    /** The ticks of pull left in every rocket still burning (each is its own entity and pushes on its own). */
    private int[] rockets = new int[0];

    Gliding(PlayerPhysics body) {
        this.body = body;
    }

    // --- the game's math

    /** The nearest table entry, the same size for an angle and its opposite. */
    static float sin(double radians) {
        return radians >= 0 ? SIN[(int) (long) (radians * SCALE + .5) & 65535] : -SIN[(int) (long) (-radians * SCALE + .5) & 65535];
    }

    static float cos(double radians) {
        return SIN[(int) (long) (Math.abs(radians) * SCALE + 16384.0 + .5) & 65535];
    }

    /** {@code Entity.calculateViewVector}: the unit look direction for a yaw and pitch in degrees (yaw 0 looks along +z, positive pitch down). */
    static double[] look(double yaw, double pitch) {
        float p = (float) pitch * RADIANS;
        float y = -(float) yaw * RADIANS;
        float cp = cos(p);
        return new double[] {sin(y) * cp, -sin(p), cos(y) * cp};
    }

    /** {@code FireworkRocketEntity}: ten ticks per level of flight duration plus two rolls (0 to 5 and 0 to 6). */
    static int rocketLifetime(int flightDuration, int rollA, int rollB) {
        return 10 * (flightDuration + 1) + rollA + rollB;
    }

    // --- the state

    /** Whether an elytra is worn (and whole). */
    public void equipElytra(boolean worn) {
        elytra = worn;
        if (!worn) flying = false;
    }

    public boolean elytra() { return elytra; }

    public boolean flying() { return flying; }

    /** The flight ends (the game's {@code stopFallFlying}). */
    public void stop() {
        flying = false;
        rockets = new int[0];
    }

    /** Whether the body flies by the elytra rules this tick (a flight pauses under water, where the swim rules apply). */
    boolean active() {
        return flying && !body.inWater();
    }

    /** Ticks a rocket still pulls. */
    public int rocketTicks() { return Arrays.stream(rockets).max().orElse(0); }

    public boolean spinning() { return spinLeft > 0; }

    /** The pose name the game shows, or null when none of these hold. */
    String pose() {
        return spinLeft > 0 ? "SPIN_ATTACK" : flying ? "FALL_FLYING" : null;
    }

    // --- rockets and Riptide

    /** Fires a rocket with this many ticks of life from the hand of a flying body; false when it does not fly. */
    public boolean rocket(int lifetime) {
        if (!flying || lifetime <= 0) return false;
        rockets = Arrays.copyOf(rockets, rockets.length + 1);
        // The game pushes, counts, and only then asks whether life passed the lifetime: one push more than it.
        rockets[rockets.length - 1] = lifetime + 1;
        return true;
    }

    /**
     * Releases a Riptide trident of this enchantment level: needs water and a level. The body is thrown along its look by
     * {@code 3 * (1 + level) / 4}, spins for {@value #SPIN_TICKS} ticks, and is lifted off the floor first.
     */
    public boolean riptide(int level) {
        if (level <= 0 || !body.inWater()) return false;
        float strength = 3.0f * (1 + level) / 4.0f;
        double[] look = look(body.yaw(), body.pitch());
        float x = (float) look[0], y = (float) look[1], z = (float) look[2];
        float length = (float) Math.sqrt(x * x + y * y + z * z);
        body.vx += x / length * strength;
        body.vy += y / length * strength;
        body.vz += z / length * strength;
        spinLeft = SPIN_TICKS;
        if (body.onGround()) lift();
        return true;
    }

    /** {@code move(SELF, (0, 1.2, 0))}: a body on the floor is raised first, the motion it carries untouched. */
    private void lift() {
        double keepX = body.vx, keepY = body.vy, keepZ = body.vz, from = body.y();
        body.vx = 0;
        body.vy = RIPTIDE_LIFT;
        body.vz = 0;
        body.moveByVelocity(false);
        boolean blocked = body.y() - from < RIPTIDE_LIFT - 1e-6;
        body.vx = keepX;
        body.vy = blocked ? 0 : keepY;
        body.vz = keepZ;
    }

    // --- per tick

    /** Start of a tick: a jump pressed in the air with an elytra on begins a flight; the ground and climbing end one. */
    void watch(Controls controls) {
        boolean pressed = controls.jump() && !jumpHeld;
        jumpHeld = controls.jump();
        if (flying && (body.onGround() || body.climbing() != null)) stop();
        if (pressed && elytra && !flying && !body.onGround() && !body.inWater() && body.climbing() == null) flying = true;
    }

    /** After the tick's move ({@code aiStep}): the spin runs down, and a wall just hit ends it at once. */
    void unwind() {
        if (spinLeft == 0) return;
        spinLeft--;
        if (body.horizontalCollision()) spinLeft = 0;
    }

    /** One tick of flight ({@code travelFallFlying}). */
    void tick(Controls controls) {
        double[] look = look(body.yaw(), body.pitch());
        double before = Math.hypot(body.vx, body.vz);
        if (body.vy > STEEP) body.capFallDistance(CAPPED_FALL);
        glide(look);
        body.moveByVelocity(false);
        double after = Math.hypot(body.vx, body.vz);
        if (body.horizontalCollision()) {
            float hurt = (float) ((before - after) * WALL_FACTOR - WALL_FREE);
            if (hurt > 0) body.take(hurt);
        }
        // The rocket is its own entity and ticks after its rider: its pull shows in the velocity now and in the
        // position next tick.
        for (int left : rockets) boost();
        rockets = Arrays.stream(rockets).map(left -> left - 1).filter(left -> left > 0).toArray();
    }

    /** {@code updateFallFlyingMovement}: gravity eased by the lift of the wings, a climb that trades speed for height, then speed turned toward the look. */
    private void glide(double[] look) {
        float pitch = (float) body.pitch() * RADIANS;
        double lookH = Math.sqrt(look[0] * look[0] + look[2] * look[2]);
        double moveH = Math.sqrt(body.vx * body.vx + body.vz * body.vz);
        double lean = Math.cos(pitch); // vanilla takes the exact cosine here, not the table's
        double cosSq = lean * lean;
        double x = body.vx, y = body.vy + GRAVITY * (-1 + cosSq * .75), z = body.vz;
        if (y < 0 && lookH > 0) {
            double f = y * -LIFT * cosSq;
            x += look[0] * f / lookH;
            y += f;
            z += look[2] * f / lookH;
        }
        if (pitch < 0 && lookH > 0) {
            double f = moveH * -sin(pitch) * CLIMB_LOSS;
            x += -look[0] * f / lookH;
            y += f * 3.2;
            z += -look[2] * f / lookH;
        }
        if (lookH > 0) {
            x += (look[0] / lookH * moveH - x) * TURN;
            z += (look[2] / lookH * moveH - z) * TURN;
        }
        body.vx = x * DRAG_H;
        body.vy = y * DRAG_V;
        body.vz = z * DRAG_H;
    }

    /** {@code FireworkRocketEntity.tick}: the rider is pulled toward 1.5 times the look. */
    private void boost() {
        double[] look = look(body.yaw(), body.pitch());
        body.vx += look[0] * ROCKET_PUSH + (look[0] * ROCKET_PULL - body.vx) * ROCKET_SHARE;
        body.vy += look[1] * ROCKET_PUSH + (look[1] * ROCKET_PULL - body.vy) * ROCKET_SHARE;
        body.vz += look[2] * ROCKET_PUSH + (look[2] * ROCKET_PULL - body.vz) * ROCKET_SHARE;
    }
}
