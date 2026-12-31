package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.site.Column;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which body a part of the ground belongs to: the columns with work left, cut into one contiguous part
 * of equal work per body. A body works in its own part, so it walks inside it and its loads are for it;
 * without parts three bodies crossed each other's ways and the site took 2.2 times as fast, not three.
 * The parts stand until a member comes or goes, the phase changes, or a body has little left while the
 * others have plenty; then what is left is cut again and each body gets the part that holds most of
 * what it had, so it goes on where it is.
 */
final class Regions {
    /** A body with less than this part of a fair share left gets a new one. */
    static final double LITTLE = 0.25;
    /** Below this much work per body a new cut gains nothing: bodies help each other there anyway. */
    static final int WORTH = 6;
    /** A new cut for a body with little left comes at most this often. */
    static final long MIN_TICKS = 40;

    /** A node of the cut: a leaf ({@code body}) or a line, the columns below {@code at} on the low side. */
    private record Part(String body, boolean alongX, int at, Part low, Part high) {
        String owner(Column c) {
            if (body != null || low == null) return body;
            return ((alongX ? c.x() : c.z()) < at ? low : high).owner(c);
        }
    }

    /**
     * A body running low finishes the cells of its own that lie this near it (columns, straight across) before the
     * ground is cut again: a player does the last leaves beside him and then walks to the next part, not the other
     * way round. Site bench, three bodies: the west tree's last five leaves, five cells from the body whose they
     * were, went to the slab of a body with more work there and that body to a part 15 cells off; they stood until
     * all three had finished in the east and walked 46 ticks back for five breaks. Only in the site phase, where a cut
     * or fill is ready whenever a body gets to it: in the structure phase a body's near cells may wait on a layer
     * below (3-body structure bench 4350 -> 5109 with the cells held back from the cut).
     */
    static final double FINISH_NEAR = 8.0;

    private Part root;
    /** The cells a body running low finished instead of being cut away from, as of the last cut. */
    private Map<Column, String> finishing = Map.of();
    private Set<String> members = Set.of();
    private Phase phase;
    private long since;

    /** Whose part the column is in, also one that had no work when the cut was made; null before the first cut. */
    String owner(Column c) {
        String own = finishing.isEmpty() ? null : finishing.get(c);
        return own != null ? own : root == null ? null : root.owner(c);
    }

    /**
     * Cuts again if there is reason to; true when it did.
     *
     * @param at   the members and where they stand
     * @param left the work left per column
     */
    boolean update(Map<String, Cell> at, Map<Column, Integer> left, Phase now, long tick) {
        return update(at, left, now, tick, MIN_TICKS);
    }

    /** As the other, with a new cut for a body with little left at most every {@code every} ticks. */
    boolean update(Map<String, Cell> at, Map<Column, Integer> left, Phase now, long tick, long every) {
        if (at.isEmpty() || left.isEmpty()) return false;
        boolean same = root != null && members.equals(at.keySet()) && phase == now;
        if (same && !uneven(at.keySet(), left, tick, every)) return false;
        Map<Column, String> keep = same && now == Phase.SITE ? finishing(at, left) : Map.of();
        List<Map<Column, Integer>> parts = new ArrayList<>();
        List<Column> columns = new ArrayList<>(left.keySet());
        columns.removeAll(keep.keySet());
        columns.sort(Comparator.comparingInt(Column::x).thenComparingInt(Column::z));
        Part tree;
        if (columns.isEmpty()) {
            tree = new Part(null, false, 0, null, null);
        } else {
            Shape shape = cut(columns, left, at.size(), parts);
            tree = build(shape, give(parts, at));
        }
        root = tree;
        finishing = keep;
        members = new HashSet<>(at.keySet());
        phase = now;
        since = tick;
        return true;
    }

    private boolean uneven(Set<String> ids, Map<Column, Integer> left, long tick, long every) {
        if (ids.size() < 2 || tick - since < every) return false;
        Map<String, Integer> have = new HashMap<>();
        int total = share(left, have);
        if (total < WORTH * ids.size()) return false;
        double fair = (double) total / ids.size();
        for (String id : ids) if (have.getOrDefault(id, 0) < LITTLE * fair) return true;
        return false;
    }

    /** The work left per owner into {@code have}; the total. */
    private int share(Map<Column, Integer> left, Map<String, Integer> have) {
        int total = 0;
        for (Map.Entry<Column, Integer> e : left.entrySet()) {
            total += e.getValue();
            String o = owner(e.getKey());
            if (o != null) have.merge(o, e.getValue(), Integer::sum);
        }
        return total;
    }

    /**
     * The cells left out of a new cut: those of a body with little left that lie within {@link #FINISH_NEAR} of where
     * it stands. They stay its own; it does them, then goes on to the part it is given.
     */
    private Map<Column, String> finishing(Map<String, Cell> at, Map<Column, Integer> left) {
        Map<String, Integer> have = new HashMap<>();
        double fair = (double) share(left, have) / at.size();
        Map<Column, String> out = new HashMap<>();
        for (Column c : left.keySet()) {
            String o = owner(c);
            Cell stands = o == null ? null : at.get(o);
            if (stands == null || have.getOrDefault(o, 0) >= LITTLE * fair) continue;
            if (Math.hypot(c.x() - stands.x(), c.z() - stands.z()) <= FINISH_NEAR) out.put(c, o);
        }
        return out;
    }

    /** The cut before bodies are given their parts: {@code leaf} is the part's number. */
    private record Shape(int leaf, boolean alongX, int at, Shape low, Shape high) {}

    /** Halves the work (as evenly as the number of bodies on each side asks) across the longer side, down to one body. */
    private static Shape cut(List<Column> columns, Map<Column, Integer> left, int bodies, List<Map<Column, Integer>> parts) {
        boolean alongX = span(columns, true) >= span(columns, false);
        Integer at = bodies == 1 ? null : line(columns, left, alongX, (double) (bodies / 2) / bodies);
        if (at == null) {
            Map<Column, Integer> part = new LinkedHashMap<>();
            for (Column c : columns) part.put(c, left.get(c));
            parts.add(part);
            return new Shape(parts.size() - 1, false, 0, null, null);
        }
        List<Column> low = new ArrayList<>(), high = new ArrayList<>();
        for (Column c : columns) ((alongX ? c.x() : c.z()) < at ? low : high).add(c);
        Shape a = cut(low, left, bodies / 2, parts);
        Shape b = cut(high, left, bodies - bodies / 2, parts);
        return new Shape(-1, alongX, at, a, b);
    }

    private static int span(List<Column> columns, boolean alongX) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (Column c : columns) {
            int v = alongX ? c.x() : c.z();
            lo = Math.min(lo, v);
            hi = Math.max(hi, v);
        }
        return hi - lo;
    }

    /** The line with nearest to {@code share} of the work below it; null when all columns are in one line. */
    private static Integer line(List<Column> columns, Map<Column, Integer> left, boolean alongX, double share) {
        Map<Integer, Integer> byLine = new java.util.TreeMap<>();
        int total = 0;
        for (Column c : columns) {
            byLine.merge(alongX ? c.x() : c.z(), left.get(c), Integer::sum);
            total += left.get(c);
        }
        if (byLine.size() < 2) return null;
        Integer best = null;
        double off = Double.MAX_VALUE;
        int below = 0;
        Integer first = byLine.keySet().iterator().next();
        for (Map.Entry<Integer, Integer> e : byLine.entrySet()) {
            if (!e.getKey().equals(first) && Math.abs(below - share * total) < off) {
                off = Math.abs(below - share * total);
                best = e.getKey();
            }
            below += e.getValue();
        }
        return best;
    }

    /** Each part to the body that had most of its work, then to the body nearest its middle. */
    private Map<Integer, String> give(List<Map<Column, Integer>> parts, Map<String, Cell> at) {
        record Offer(int part, String body, int had, double far) {}
        List<Offer> offers = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            for (Map.Entry<String, Cell> b : at.entrySet()) {
                int had = 0;
                double x = 0, z = 0, n = 0;
                for (Map.Entry<Column, Integer> e : parts.get(i).entrySet()) {
                    if (b.getKey().equals(owner(e.getKey()))) had += e.getValue();
                    x += e.getKey().x() * (double) e.getValue();
                    z += e.getKey().z() * (double) e.getValue();
                    n += e.getValue();
                }
                offers.add(new Offer(i, b.getKey(), had, Math.hypot(x / n - b.getValue().x(), z / n - b.getValue().z())));
            }
        }
        offers.sort(Comparator.comparingInt((Offer o) -> -o.had()).thenComparingDouble(Offer::far)
            .thenComparing(Offer::body).thenComparingInt(Offer::part));
        Map<Integer, String> given = new HashMap<>();
        Set<String> served = new HashSet<>();
        for (Offer o : offers) {
            if (given.containsKey(o.part()) || served.contains(o.body())) continue;
            given.put(o.part(), o.body());
            served.add(o.body());
        }
        return given;
    }

    private static Part build(Shape s, Map<Integer, String> given) {
        if (s.low() == null) return new Part(given.get(s.leaf()), false, 0, null, null);
        return new Part(null, s.alongX(), s.at(), build(s.low(), given), build(s.high(), given));
    }
}
