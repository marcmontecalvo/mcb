package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Which floors of a tall site a body works on, when what can be done lies on many more of them than there are bodies: each has a few that
 * lie on one another, with as much to do as the others have on theirs. By the ground ({@link Regions}) each had a shaft through all of the 40
 * floors of a tower with some twenty blocks to do on each, and climbed for them: 100 blocks in 1,000 ticks for ten bodies (live, December 31).
 */
final class Floors {
    /** Blocks from one floor to the next, about. */
    private static final int STOREY = 8;
    /** So many floors a body there have to be to share them out, and fewer than so many ends it. */
    private static final double FROM = 1.5, TO = 1;
    /** What lies on the few highest and lowest floors does not make a site tall: they are left out until so much of the work is. */
    private static final double MIDDLE = 0.8;
    /** Below this much for each body there is nothing to share out. */
    private static final int WORTH = 24;
    /** A body with less than this part of a fair share left gets other floors. */
    private static final double LITTLE = 0.25;

    /** The lowest height of each body's floors; empty while the site is shared out by its ground. */
    private NavigableMap<Integer, String> from = new TreeMap<>();
    private long since;

    boolean shared() {
        return !from.isEmpty();
    }

    /** Whose floors the height is on; null while nothing is shared out. */
    String owner(int y) {
        if (from.isEmpty()) return null;
        Map.Entry<Integer, String> e = from.floorEntry(y);
        return (e == null ? from.firstEntry() : e).getValue();
    }

    /** The heights of the body's floors, in words; null when it has none. */
    String words(String id) {
        for (Map.Entry<Integer, String> e : from.entrySet()) {
            if (!e.getValue().equals(id)) continue;
            Integer next = from.higherKey(e.getKey());
            return next == null ? "from height " + e.getKey() + " up" : "heights " + e.getKey() + " to " + (next - 1);
        }
        return null;
    }

    /**
     * Shares the floors out again if there is reason to; true when anything is another's now.
     *
     * @param at    the bodies and where they stand
     * @param ready how much can be done at each height
     * @param every ticks before a body with little left is given other floors
     */
    boolean update(Map<String, Cell> at, NavigableMap<Integer, Integer> ready, long tick, long every) {
        int total = ready.values().stream().mapToInt(Integer::intValue).sum();
        double floors = at.isEmpty() || total < WORTH * at.size() ? 0 : middle(ready, total) / (double) STOREY / at.size();
        if (floors < (shared() ? TO : FROM)) {
            boolean was = shared();
            from = new TreeMap<>();
            return was;
        }
        boolean same = shared() && from.size() <= at.size() && at.keySet().containsAll(from.values()) && from.size() == at.size();
        if (same && (tick - since < every || !uneven(ready, total))) return false;
        since = tick;
        NavigableMap<Integer, String> cut = cut(at, ready, total);
        if (cut.equals(from)) return false;
        from = cut;
        return true;
    }

    /** The bodies from the lowest to the highest get the floors from the lowest to the highest: nobody passes another on the stairs. */
    private static NavigableMap<Integer, String> cut(Map<String, Cell> at, NavigableMap<Integer, Integer> ready, int total) {
        List<String> bodies = at.keySet().stream().sorted(Comparator.comparingInt((String id) -> at.get(id).y()).thenComparing(Comparator.naturalOrder())).toList();
        NavigableMap<Integer, String> out = new TreeMap<>();
        int below = 0;
        for (Map.Entry<Integer, Integer> e : ready.entrySet()) {
            int next = out.size();
            if (next < bodies.size() && below >= (double) next * total / bodies.size()) out.put(e.getKey(), bodies.get(next));
            below += e.getValue();
        }
        return out;
    }

    private boolean uneven(NavigableMap<Integer, Integer> ready, int total) {
        Map<String, Integer> have = new HashMap<>();
        ready.forEach((y, n) -> have.merge(owner(y), n, Integer::sum));
        double fair = total / (double) from.size();
        return from.values().stream().anyMatch(id -> have.getOrDefault(id, 0) < LITTLE * fair);
    }

    /** Blocks of height the middle part of the work takes. */
    private static int middle(NavigableMap<Integer, Integer> ready, int total) {
        double off = (1 - MIDDLE) / 2 * total;
        int below = 0, low = ready.firstKey(), high = ready.lastKey();
        for (Map.Entry<Integer, Integer> e : ready.entrySet()) {
            if (below <= off) low = e.getKey();
            below += e.getValue();
            if (below >= total - off) {
                high = e.getKey();
                break;
            }
        }
        return high - low + 1;
    }
}
