package com.vulpine.mcb.core.sim.physics;

import com.vulpine.mcb.body.Glide;
import java.util.Arrays;
import java.util.function.Consumer;

/**
 * Elytra flight, firework-rocket boosts and Riptide: the 26.3 game's {@code LivingEntity.updateFallFlyingMovement},
 * {@code handleFallFlyingCollisions}, {@code FireworkRocketEntity.tick} and {@code TridentItem.releaseUsing}. Hook of
 * {@link PlayerPhysics}: {@link #watch} runs at the start of each tick, {@link #tick} replaces the walk or swim while
 * {@link #active}.
 *
 * <p>The flight itself is {@link Glide}, which the motor that flies looks ahead with too.
 */
public final class Gliding {
    static final float RADIANS = Glide.RADIANS;
    /** A wall hit at more than this much lost speed hurts, ten times over ({@code handleFallFlyingCollisions}). */
    private static final double WALL_FREE = 3, WALL_FACTOR = 10;
    /** A glide that is not steep counts at most this much of its fall ({@code Entity.checkFallDistanceAccumulation}). */
    private static final double STEEP = -.5, CAPPED_FALL = 1;
    public static final int SPIN_TICKS = 20;
    private static final double RIPTIDE_LIFT = 1.1999999284744263;

    private final PlayerPhysics body;
    private boolean elytra, flying, jumpHeld;
    private int spinLeft;
    /** The ticks of pull left in every rocket still burning (each is its own entity and pushes on its own). */
    private int[] rockets = new int[0];

    Gliding(PlayerPhysics body) {
        this.body = body;
    }

    // --- the game's math (Glide)

    static float sin(double radians) { return Glide.sin(radians); }

    static float cos(double radians) { return Glide.cos(radians); }

    static double[] look(double yaw, double pitch) { return Glide.look(yaw, pitch); }

    /** {@code FireworkRocketEntity}: ten ticks per level of flight duration plus two rolls (0 to 5 and 0 to 6). */
    public static int rocketLifetime(int flightDuration, int rollA, int rollB) {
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
    public boolean riptide(int level) { return riptide(level, false); }

    /** As above, and in the rain a body need not be in water. */
    public boolean riptide(int level, boolean rain) {
        if (level <= 0 || !rain && !body.inWater()) return false;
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
        fly(g -> g.steer(look, body.pitch()));
        body.moveByVelocity(false);
        double after = Math.hypot(body.vx, body.vz);
        if (body.horizontalCollision()) {
            float hurt = (float) ((before - after) * WALL_FACTOR - WALL_FREE);
            if (hurt > 0) body.take(hurt);
        }
        // The rocket is its own entity and ticks after its rider: its pull shows in the velocity now and in the
        // position next tick.
        for (int left : rockets) fly(g -> g.pull(look));
        rockets = Arrays.stream(rockets).map(left -> left - 1).filter(left -> left > 0).toArray();
    }

    private void fly(Consumer<Glide> change) {
        var motion = new Glide(0, 0, 0, body.vx, body.vy, body.vz);
        change.accept(motion);
        body.vx = motion.vx;
        body.vy = motion.vy;
        body.vz = motion.vz;
    }
}
