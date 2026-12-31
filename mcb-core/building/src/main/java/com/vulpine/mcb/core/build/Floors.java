package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.TreeSet;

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
    /** A body with less than this left on its floors gets some of another's, of one with several times as much. */
    private static final int LITTLE = 24, MUCH = 4 * LITTLE;
    /** To move to other floors costs a body so much as climbing so many blocks, however near they are. */
    private static final int MOVE = 30;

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
     * @param all   how much is left there, what waits for something else too: by this the floors are shared out at first, or one body went up
     *              to the floors under the roof, where a block put in lets the next one in, and nine went about below for the last ones
     * @param every ticks from one look for bodies with little left to the next
     */
    boolean update(Map<String, Cell> at, NavigableMap<Integer, Integer> ready, NavigableMap<Integer, Integer> all, long tick, long every) {
        int total = ready.values().stream().mapToInt(Integer::intValue).sum();
        double floors = at.isEmpty() || total < WORTH * at.size() ? 0 : middle(ready, total) / (double) STOREY / at.size();
        if (floors < (shared() ? TO : FROM)) {
            boolean was = shared();
            from = new TreeMap<>();
            return was;
        }
        if (!shared()) {
            NavigableMap<Integer, String> cut = cut(at, all, all.values().stream().mapToInt(Integer::intValue).sum());
            since = tick;
            if (cut.equals(from)) return false;
            from = cut;
            return true;
        }
        if (tick - since < every) return false;
        since = tick;
        boolean moved = false;
        for (String id : at.keySet()) moved |= share(id, at.get(id), ready);
        return moved;
    }

    /**
     * A body with next to nothing left takes the nearer half of the floors of one that has much, the others keep theirs. With all the floors
     * cut anew each time one was done, ten bots spent their days on the stairs, two thousand ticks for each move (live tower, December 31).
     */
    private boolean share(String id, Cell at, NavigableMap<Integer, Integer> ready) {
        if (left(id, ready).values().stream().mapToInt(Integer::intValue).sum() >= LITTLE) return false;
        String most = null;
        int cut = 0;
        boolean low = false;
        double best = 0;
        for (String other : new TreeSet<>(from.values())) {
            NavigableMap<Integer, Integer> work = left(other, ready);
            int all = work.values().stream().mapToInt(Integer::intValue).sum();
            if (other.equals(id) || all < MUCH) continue;
            int half = work.firstKey(), below = 0;
            for (Map.Entry<Integer, Integer> e : work.entrySet()) {
                if (below >= all / 2.) {
                    half = e.getKey();
                    break;
                }
                below += e.getValue();
            }
            if (half == work.firstKey()) continue; // all of it at one height
            boolean under = at.y() < half;
            int far = under ? Math.max(0, work.firstKey() - at.y()) : Math.max(0, at.y() - work.lastKey());
            double worth = (double) (under ? below : all - below) / (MOVE + far);
            if (worth <= best) continue;
            best = worth;
            most = other;
            cut = half;
            low = under;
        }
        if (most == null) return false;
        String kept = most;
        int start = from.entrySet().stream().filter(e -> e.getValue().equals(kept)).findFirst().orElseThrow().getKey();
        NavigableMap<Integer, String> next = new TreeMap<>(from);
        next.values().removeIf(id::equals); // what little it leaves is for the one on the floors below
        next.put(start, low ? id : kept);
        next.put(cut, low ? kept : id);
        from = next;
        return true;
    }

    /** What is ready on the floors of a body. */
    private NavigableMap<Integer, Integer> left(String id, NavigableMap<Integer, Integer> ready) {
        NavigableMap<Integer, Integer> out = new TreeMap<>();
        ready.forEach((y, n) -> {
            if (id.equals(owner(y))) out.put(y, n);
        });
        return out;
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
