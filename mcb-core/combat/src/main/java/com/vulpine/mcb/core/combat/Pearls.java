package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.body.FallDamage;

/**
 * The ender pearl as a way across ground or away from a chaser (pure). The flight is the game's: thrown at 1.5 along the
 * look; each tick it sinks .03, drags by .99, then moves (the simulator's {@code EnderPearls}, measured live).
 * What the body spends is 5 health and the use cooldown, so a pearl is taken only when it saves ticks worth that.
 */
public final class Pearls {
    public static final double POWER = 1.5;
    public static final double DRAG = 0.99;
    public static final double GRAVITY = 0.03;
    /** What the arrival costs, and it is not a fall: armor and feather falling do not soften it. */
    public static final double DAMAGE = 5;
    /** Eye height above the feet: how far below the eye level ground lies. */
    public static final double EYE = 1.62;
    /** A thrown pearl starts this far under the eye. */
    public static final double SPAWN_BELOW_EYE = 0.1;
    /** Ticks from the decision to the throw leaving the hand: the look turned and the pearl selected. */
    public static final double SETUP_TICKS = 6;
    /**
     * Ticks a pearl must save over the walk to be worth 5 health and its cooldown: 5 seconds. A fight is joined at 2.5
     * hearts less, which natural regeneration takes about 20 seconds to give back, so a hop is for a long walk, not a
     * short one (seen live: pearling a 22 to 26 block gap saved under 3 seconds and arrived hurt).
     */
    public static final double MIN_SAVED_TICKS = 100;
    /** A gap shorter than this is walked: the body's own pearl op refuses it (a landing must stand off the foe). */
    public static final double MIN_HOP = 16;
    /** Blocks of gap a pearl must gain over running to be worth the same. */
    public static final double MIN_GAIN = 8;
    /** The chaser keeps up: slower than this share of the body's pace is simply out-run. */
    public static final double KEEPS_UP = 0.75;
    private static final int MAX_TICKS = 1200;

    private Pearls() {
    }

    /**
     * One throw's arc.
     *
     * @param pitch degrees, negative looks up
     * @param distance horizontal blocks to where it lands
     * @param ticks ticks in the air
     */
    public record Flight(double pitch, double distance, int ticks) {
    }

    /**
     * A decided hop.
     *
     * @param pitch where to look for the throw
     * @param ticks ticks from the decision to the arrival
     * @param cost health spent
     * @param gap blocks between the body and a chaser at the arrival (0 when there is none)
     */
    public record Hop(double pitch, double ticks, double cost, double gap) {
    }

    /**
     * The velocity a thrown pearl leaves with: along the look at {@link #POWER}, plus the thrower's own movement (the
     * height only in the air), as the game's {@code Projectile.shootFromRotation} does. A body running away at a sprint
     * sends the pearl that much farther, so a landing predicted from the look alone is wrong.
     *
     * @param carried the thrower's movement {x, y, z} blocks per tick
     */
    public static double[] launch(double yawDeg, double pitchDeg, double[] carried, boolean onGround) {
        double yaw = Math.toRadians(yawDeg), pitch = Math.toRadians(pitchDeg);
        return new double[] {
                -Math.sin(yaw) * Math.cos(pitch) * POWER + carried[0],
                -Math.sin(pitch) * POWER + (onGround ? 0 : carried[1]),
                Math.cos(yaw) * Math.cos(pitch) * POWER + carried[2]};
    }

    /** A throw at {@code pitch} that lands {@code drop} blocks below the eye. */
    public static Flight flight(double pitch, double drop) {
        double rad = Math.toRadians(pitch);
        double vx = POWER * Math.cos(rad);
        double vy = -POWER * Math.sin(rad);
        double x = 0;
        double y = -SPAWN_BELOW_EYE;
        int ticks = 0;
        while (ticks < MAX_TICKS) {
            // the game's tick (live recordings): gravity, then drag, then the ray along the new velocity; a hit ends the
            // flight where the pearl stood before that step
            vy = (vy - GRAVITY) * DRAG;
            vx *= DRAG;
            ticks++;
            if (y + vy <= -drop && vy < 0) break;
            x += vx;
            y += vy;
        }
        return new Flight(pitch, x, ticks);
    }

    /** The throw that lands farthest from {@code drop} below the eye. */
    public static Flight farthest(double drop) {
        Flight best = flight(0, drop);
        for (double pitch = -85; pitch <= 85; pitch += 0.5) {
            Flight f = flight(pitch, drop);
            if (f.distance() > best.distance()) best = f;
        }
        return best;
    }

    /** The flattest, quickest throw that lands at least {@code distance} out, or null when none does. */
    private static Flight reaching(double distance, double drop) {
        for (double pitch = 0; pitch >= -85; pitch -= 0.5) {
            Flight f = flight(pitch, drop);
            if (f.distance() >= distance) return f;
        }
        return null;
    }

    private static boolean survives(double health) {
        return health - DAMAGE >= FallDamage.HEALTH_FLOOR;
    }

    /**
     * Crossing {@code distance} blocks of ground the body cannot or would not walk quickly: a pearl that saves enough ticks.
     *
     * @param walk blocks per tick the body covers on foot
     * @param pearls pearls held
     * @return the hop, or null to walk
     */
    public static Hop close(double distance, double walk, double health, int pearls) {
        return close(distance, walk, 0, health, pearls);
    }

    /**
     * As {@link #close(double, double, double, int)} against a foe that moves: the walk is shorter by what it closes.
     *
     * @param closing blocks per tick the foe gains toward the body (negative when it goes away)
     */
    public static Hop close(double distance, double walk, double closing, double health, int pearls) {
        if (pearls <= 0 || distance < MIN_HOP || !survives(health)) return null;
        double pace = walk + closing;
        if (pace <= 0) return null;
        Flight f = reaching(distance, EYE);
        if (f == null) return null;
        double ticks = SETUP_TICKS + f.ticks();
        if (distance / pace - ticks < MIN_SAVED_TICKS) return null;
        return new Hop(f.pitch(), ticks, DAMAGE, 0);
    }

    /**
     * Getting away from a chaser that keeps up: a pearl thrown the farthest way off lands the body well ahead of it.
     *
     * @param chaser blocks between the body and what chases it
     * @param pace blocks per tick the chaser runs
     * @return the hop, or null to run
     */
    public static Hop escape(double chaser, double pace, double walk, double health, int pearls) {
        if (pearls <= 0 || !survives(health) || pace < walk * KEEPS_UP) return null;
        Flight f = farthest(EYE);
        double ticks = SETUP_TICKS + f.ticks();
        double pearled = chaser + f.distance() - pace * ticks;
        double ran = chaser + (walk - pace) * ticks;
        if (pearled - ran < MIN_GAIN) return null;
        return new Hop(f.pitch(), ticks, DAMAGE, pearled);
    }
}
