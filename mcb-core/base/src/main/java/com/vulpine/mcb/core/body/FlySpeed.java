package com.vulpine.mcb.core.body;

/** How fast a creative player flies without sprinting: along the ground, and up or down with the jump and sneak keys, both at once. */
public final class FlySpeed {
    /** Blocks per tick along the ground; the game's own is .544. */
    public static final double LEVEL = .5;
    /** Blocks per tick up or down, as the game has it. */
    public static final double CLIMB = .375;

    private FlySpeed() {
    }

    /** Which part of a straight way one tick covers: 1 when it gets there. */
    public static double part(double dx, double dy, double dz) {
        double level = Math.hypot(dx, dz);
        double climb = Math.abs(dy);
        return Math.min(1, Math.min(level <= LEVEL ? 1 : LEVEL / level, climb <= CLIMB ? 1 : CLIMB / climb));
    }
}
