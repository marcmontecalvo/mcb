package com.vulpine.mcb.body;

/**
 * The cushion a smash that did not land puts under itself (pure, checked by CushionTest). A mace blow forgives the fall;
 * a miss from the height of a dive or a Riptide rise does not, so a player with a water bucket pours it on the ground
 * just before the landing. The decision takes the whole drop (fallen so far plus what lies below) to the caller to judge.
 */
final class Cushion {
    private Cushion() {}

    static final String BUCKET = "minecraft:water_bucket";
    /** How far below the feet the ground may lie for the pour to reach it (the block interaction range, less a margin). */
    static final double REACH = 4.0;

    /** Blocks of fall the landing would count: fallen so far plus the clear drop below. */
    static double unsurvivableFall(double fallen, double clear) {
        return fallen + clear;
    }

    /**
     * True when the water goes down this tick. While the blow is still {@code coming} it waits: water under the body ends the
     * fall the blow lives on, and takes the mace out of its hand.
     */
    static boolean place(boolean struck, boolean coming, boolean haveBucket, double vy, double clear, boolean unsurvivable) {
        return !struck && !coming && haveBucket && unsurvivable && vy < 0 && clear <= REACH;
    }
}
