package com.vulpine.mcb.body;

import com.vulpine.mcb.core.combat.Pearls;

/**
 * The pearl gap-closer (pure, checked by PearlCloseLogicTest): an ender pearl thrown at a foe too far to walk to, landing
 * the body a standoff short of it. The throw costs {@link Pearls#DAMAGE} on arrival, so it is refused unless the body can
 * spare it ({@link FallDamage#HEALTH_FLOOR}); a foe near enough to walk to, or past the farthest throw, is not worth one.
 */
final class PearlCloseLogic {
    private PearlCloseLogic() {}

    /** Blocks short of the foe the landing is wanted: a melee or a spear lunge from there. */
    static final double STANDOFF = 4;
    /** A foe nearer than this is walked to: the throw's set-up and flight save too little. */
    static final double MIN_DISTANCE = 16;
    /** Blocks a landing must take off the gap to count. */
    static final double MIN_GAIN = Pearls.MIN_GAIN;
    /** A body that moves this far in one tick was carried by the pearl, not walked. */
    static final double JUMP = 4;

    /** Why not to throw, or null: {@code distance} is the flat gap to the foe, {@code health} the body's, {@code pearls} held. */
    static String refuse(double distance, double health, int pearls, boolean cooling) {
        if (pearls <= 0) return "no_pearl";
        if (cooling) return "cooldown";
        if (health - Pearls.DAMAGE < FallDamage.HEALTH_FLOOR) return "low_health";
        if (distance < MIN_DISTANCE) return "too_close";
        if (distance > Pearls.farthest(Pearls.EYE).distance() + STANDOFF) return "too_far";
        return null;
    }

    /** A landing {@code gap} blocks from the foe takes enough off the {@code distance} to be worth the pearl. */
    static boolean gains(double distance, double gap) {
        return distance - gap >= MIN_GAIN;
    }

    /** Whether a landing {@code gap} from the foe beats the best one so far ({@code best}, infinity for none): the nearest to the standoff. */
    static boolean better(double distance, double gap, double best) {
        return gains(distance, gap) && Math.abs(gap - STANDOFF) < Math.abs(best - STANDOFF);
    }

    /** The pearl has landed the body: it moved farther in one tick than any walk. */
    static boolean arrived(double x0, double z0, double x1, double z1) {
        return Math.hypot(x1 - x0, z1 - z0) >= JUMP;
    }
}
