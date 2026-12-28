package com.vulpine.mcb.core.combat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * How several bots run one enemy down: from all sides instead of in a line behind it. No bot leads. Each reads where the
 * others stand and works out the same ring of places round the quarry, one per bot, so every one of them knows its own
 * without a word. Pure, and asked by the fight motor every tick.
 *
 * <p>Nobody waits for the ring to close. A bot runs at the quarry all the while and only bends its way towards its own
 * side of it, so the hunt loses little pace; the nearest bot does not bend at all and keeps the quarry running.
 */
public final class Pack {
    /** This near the quarry a bot goes straight at it. */
    public static final double CLOSE = 4.5;
    /** From here out a bot bends its way as far as it ever does. */
    static final double WIDE = 12;
    /** The most a bot turns off the straight way in: it still closes at well over half its pace. */
    static final double MAX_BEND = Math.toRadians(55);
    /** How much of the angle to its place a bot tries to make up at once. */
    static final double GAIN = 0.8;
    /** How far ahead of a running quarry a bot aims, in ticks at most. */
    static final double LEAD_TICKS = 30;
    /** How far ahead the ring is drawn round a running quarry, in ticks. */
    static final double SOON_TICKS = 15;
    /** Blocks a tick a sprinting bot covers. */
    static final double PACE = 0.28;
    /** One bot in this many may shoot at a quarry that keeps its distance, one at least; the others go on running it down. */
    static final int SHOOTERS = 3;

    /** From farther off each bot first walks to its own side of the quarry, to a place this far from it. */
    public static final double RING = 16;
    /** The most of the way round it is walked at once: past this the straight walk there would lead by the quarry. */
    static final double MAX_ROUND = Math.toRadians(75);
    /** A bot this near its own bearing walks straight in. */
    static final double ON_PLACE = Math.toRadians(12);

    private Pack() {}

    /** A bot of the pack, the asking one included. */
    public record Member(String id, double x, double z) {}

    /** The one hunted, and how far it moves in a tick. */
    public record Quarry(double x, double z, double vx, double vz) {}

    /**
     * The way {@code me} runs now, as a unit {x, z}; null when it should go straight at the quarry (it is alone, the
     * nearest, already close, or not in the pack).
     */
    public static double[] way(String me, List<Member> pack, Quarry quarry) {
        if (pack.size() < 2) return null;
        Member self = null;
        for (Member m : pack) if (m.id().equals(me)) self = m;
        if (self == null || self == byDistance(pack, quarry).getFirst()) return null;
        double gap = gap(self, quarry);
        if (gap <= CLOSE) return null;
        double turn = wrap(place(self, pack, quarry) - bearing(self, quarry));
        double reach = Math.min(1, (gap - CLOSE) / (WIDE - CLOSE));
        double bend = Math.clamp(turn * GAIN, -MAX_BEND, MAX_BEND) * reach;
        double ahead = Math.min(LEAD_TICKS, gap / PACE);
        double dx = quarry.x() + quarry.vx() * ahead - self.x();
        double dz = quarry.z() + quarry.vz() * ahead - self.z();
        double in = Math.hypot(dx, dz) < 1e-6 ? bearing(self, quarry) + Math.PI : Math.atan2(dz, dx);
        // walking in, a bearing that grows is a turn to the right of the way in
        return new double[] {Math.cos(in - bend), Math.sin(in - bend)};
    }

    /**
     * Where {@code me}, still far off, walks to first: {x, z} on its own side of the quarry; null when it walks straight at
     * it, as {@link #way}. {@code share} (0 to 1) takes only that much of the way round, for ground that is not there.
     */
    public static double[] stand(String me, List<Member> pack, Quarry quarry, double share) {
        if (pack.size() < 2) return null;
        Member self = null;
        for (Member m : pack) if (m.id().equals(me)) self = m;
        if (self == null || self == byDistance(pack, quarry).getFirst() || gap(self, quarry) <= RING) return null;
        double turn = Math.clamp(wrap(place(self, pack, quarry) - bearing(self, quarry)), -MAX_ROUND, MAX_ROUND) * share;
        if (Math.abs(turn) < ON_PLACE) return null;
        double at = bearing(self, quarry) + turn;
        return new double[] {quarry.x() + Math.cos(at) * RING, quarry.z() + Math.sin(at) * RING};
    }

    /** Whether {@code me} is one of the few that shoot at a quarry the pack cannot close on: the farthest off do. */
    public static boolean shoots(String me, List<Member> pack, Quarry quarry) {
        if (pack.size() < 2) return true;
        int shooters = Math.max(1, pack.size() / SHOOTERS);
        List<Member> far = byDistance(pack, quarry);
        for (Member m : far.subList(far.size() - shooters, far.size())) if (m.id().equals(me)) return true;
        return false;
    }

    /**
     * The bearing round the quarry that is {@code self}'s place: the bots keep the order they stand in round it, so no two
     * cross, on places evenly apart, the whole ring turned to where the bots have least to go.
     */
    static double place(Member self, List<Member> pack, Quarry quarry) {
        int n = pack.size();
        double step = 2 * Math.PI / n;
        List<Member> round = new ArrayList<>(pack);
        round.sort(Comparator.comparingDouble((Member m) -> bearing(m, quarry)).thenComparing(Member::id));
        double least = Double.POSITIVE_INFINITY;
        double mine = 0;
        for (int first = 0; first < n; first++) {
            double sum = 0;
            double squares = 0;
            int at = 0;
            for (int i = 0; i < n; i++) {
                Member m = round.get((first + i) % n);
                double off = bearing(m, quarry) + (first + i >= n ? 2 * Math.PI : 0) - i * step;
                sum += off;
                squares += off * off;
                if (m == self) at = i;
            }
            double spread = squares - sum * sum / n;
            if (spread < least - 1e-9) {
                least = spread;
                mine = sum / n + at * step;
            }
        }
        return mine;
    }

    private static List<Member> byDistance(List<Member> pack, Quarry quarry) {
        List<Member> out = new ArrayList<>(pack);
        out.sort(Comparator.comparingDouble((Member m) -> gap(m, quarry)).thenComparing(Member::id));
        return out;
    }

    private static double gap(Member m, Quarry quarry) {
        return Math.hypot(m.x() - quarry.x(), m.z() - quarry.z());
    }

    /** Read round where the quarry will be in a moment: of two bots behind it, the one on the side it runs to goes ahead of it. */
    private static double bearing(Member m, Quarry quarry) {
        return Math.atan2(m.z() - quarry.z() - quarry.vz() * SOON_TICKS, m.x() - quarry.x() - quarry.vx() * SOON_TICKS);
    }

    private static double wrap(double angle) {
        return Math.IEEEremainder(angle, 2 * Math.PI);
    }
}
