package com.vulpine.mcb.body;

import com.vulpine.mcb.core.combat.Pearls;

/**
 * An escape's pearl (pure): when the nearest foe is close enough to throw, and the look that sends the pearl the farthest
 * way off it ({@link Pearls#farthest}). The Guard decided a pearl is worth it ({@link Pearls#escape}); this only times it.
 */
final class PearlThrow {
    private PearlThrow() {}

    /** Blocks to the nearest foe at which the throw is made: close enough that it chases, far enough to be unhurt. */
    static final double TRIGGER = 8;

    record Shot(float yaw, float pitch) {}

    /** Whether to throw now. */
    static boolean due(double nearest, int pearls, boolean cooling) {
        return pearls > 0 && !cooling && nearest <= TRIGGER;
    }

    /** The look away from a foe at (fx, fz) seen from (x, z), or null when they share a column. */
    static Shot aim(double x, double z, double fx, double fz) {
        double dx = x - fx, dz = z - fz;
        if (Math.abs(dx) < 1e-9 && Math.abs(dz) < 1e-9) return null;
        return new Shot(FightLogic.yaw(dx, dz), (float) Pearls.farthest(Pearls.EYE).pitch());
    }
}
