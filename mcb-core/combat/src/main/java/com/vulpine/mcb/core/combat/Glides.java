package com.vulpine.mcb.core.combat;

/**
 * Pricing of the glide boost as an escape (pure): a bot hurt below its health floor, with a threat in melee range,
 * takes off on wind charges and glides away. Every number is a named constant, so the rule is easy to change.
 *
 * <p>Escape only: the boost is not offered for a chase. A pearl hop ({@link Pearls}) costs 5 health, which a bot at or
 * below its floor cannot pay, so when both are held a hurt bot glides and a healthy one keeps the pearl rule.
 */
public final class Glides {
    /** A threat this close (blocks) is in melee range: a run or a pearl setup would be hit on the way. */
    public static final double MELEE = 3.0;
    /** Open blocks needed over the head for the climb and the wings to open. */
    public static final double SKY_ROOM = 24.0;
    /** Wind charges held for a takeoff and one more throw to keep the speed. */
    public static final int MIN_CHARGES = 2;
    /** Rockets held: the takeoff climbs on one, because the wings alone reach about a metre over flat ground and the throws need 12. */
    public static final int MIN_ROCKETS = 1;

    private Glides() {}

    /**
     * What the body carries that the choice does not read from the inventory.
     *
     * @param winged an elytra is worn
     * @param room open blocks over the body's head, counted up to {@link #SKY_ROOM}
     */
    public record Setup(boolean winged, double room) {
        /** No elytra, no room: never glides. */
        public static final Setup NONE = new Setup(false, 0);

        public Setup {
            if (room < 0) throw new IllegalArgumentException("room is not negative: " + room);
        }
    }

    /**
     * Whether to take off: a threat within {@link #MELEE}, health at or below {@code floor}, wings, open sky and
     * {@link #MIN_CHARGES} wind charges and {@link #MIN_ROCKETS} rocket.
     */
    public static boolean escape(double distance, double health, double floor, Setup setup, int charges, int rockets) {
        return distance <= MELEE && health <= floor && setup.winged() && setup.room() >= SKY_ROOM && charges >= MIN_CHARGES
                && rockets >= MIN_ROCKETS;
    }
}
