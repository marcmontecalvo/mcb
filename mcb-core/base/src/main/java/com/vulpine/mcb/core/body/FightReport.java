package com.vulpine.mcb.core.body;

/**
 * How a fight ended; a failed fight carries what it counted up to the failure and why it ended.
 *
 * @param kills how many things died in it
 * @param killed the target the order named is dead
 * @param where it died, to look for what it dropped; null when nothing died or nobody saw where
 * @param hits blows that landed
 * @param crits of those, the critical ones
 * @param damage what they dealt, in health points
 * @param shots arrows loosed or things thrown
 * @param ticks how long the fight ran
 * @param closest the nearest a target came, in blocks; {@link #NONE} when none was seen
 * @param reason why a failed fight ended (a short code such as {@code low_health}); empty for one that finished
 */
public record FightReport(int kills, boolean killed, At where, int hits, int crits, double damage, int shots, int ticks,
        double closest, String reason) {
    /** {@code closest} of a fight that never saw a target. */
    public static final double NONE = -1;

    /** A point in the world. */
    public record At(double x, double y, double z) {}

    public FightReport {
        reason = reason == null ? "" : reason;
    }

    /** A report that counts only the kills. */
    public FightReport(int kills, boolean killed, At where) {
        this(kills, killed, where, 0, 0, 0, 0, 0, NONE, "");
    }
}
