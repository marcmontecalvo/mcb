package com.vulpine.mcb.core.body;

/**
 * How a fight ended.
 *
 * @param kills how many things died in it
 * @param killed the target the order named is dead
 * @param where it died, to look for what it dropped; null when nothing died or nobody saw where
 */
public record FightReport(int kills, boolean killed, At where) {
    /** A point in the world. */
    public record At(double x, double y, double z) {}
}
