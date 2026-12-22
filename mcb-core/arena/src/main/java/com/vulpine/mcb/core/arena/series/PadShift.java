package com.vulpine.mcb.core.arena.series;

/**
 * Where on a side's pads a match starts its members, so the matches of one series do not all open from the
 * same cells (a win rate from bots alone is then N samples, not one). The shift comes only from the series id,
 * the match number and the side, so a match can be replayed exactly. A match with no series shifts by nothing.
 */
public final class PadShift {
    private PadShift() {}

    /** How many pads to rotate a side's seating by in this match, 0 to padCount-1. */
    public static int of(String seriesId, int match, String team, int padCount) {
        if (seriesId == null || padCount <= 1) return 0;
        int h = 17;
        h = h * 31 + seriesId.hashCode();
        h = h * 31 + (team == null ? 0 : team.hashCode());
        h ^= h >>> 15;
        h *= 0x2c1b3c6d;
        h ^= h >>> 12;
        // a start fixed by the series and the side, then one pad further each match: neighbours always differ
        return Math.floorMod(Math.floorMod(h, padCount) + Math.max(0, match - 1), padCount);
    }
}
