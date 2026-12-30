package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

/**
 * The order in which the rails of a drawing go down so that each comes to lie as it is drawn. The game turns a rail by those that are there already, so
 * tracks side by side join each other when they are laid criss-cross. And it lets a rail climb only towards a higher one: where a slope is drawn with
 * something else at its upper end, a rail stands there for a moment, the {@link #helper}, and what belongs there waits. That rail is one of the drawing's
 * own, which goes down last of all, so that none is needed beyond the drawing's.
 */
public final class Rails {
    /** Rails that are further from each other than this do not turn each other. */
    private static final int FAR = 2;
    /** Orders that are looked at for rails that lie close together, and for a great many of them. */
    private static final int ORDERS = 80, FEW = 6, MANY = 400;
    /** Places along a track where it may be closed last. */
    private static final int CUTS = 12;

    /** A slope with no rail at its upper end: {@code top} is where one stands while it is laid, {@code spare} the rail that is used for it, or null. */
    private record Slope(Cell rail, Cell top, Cell spare) {}

    private final Map<Cell, String> plan;
    private final WorldView world;
    private final Map<Cell, Integer> rank = new LinkedHashMap<>();
    private final Map<Cell, Slope> slopes = new LinkedHashMap<>(), tops = new LinkedHashMap<>();
    private final List<List<Cell>> beds = new ArrayList<>();
    /** The rails that no order lays as they are drawn. */
    private final Set<Cell> never = new TreeSet<>();
    private final Set<Cell> parts = new TreeSet<>();
    /** To be taken out before any goes down again. */
    private final Set<Cell> lifting = new TreeSet<>();

    public Rails(Map<Cell, String> plan, WorldView world) {
        this.plan = plan;
        this.world = world;
        Set<Cell> all = new TreeSet<>();
        plan.forEach((cell, state) -> {
            if (RailBed.rail(state) && BlockState.property(state, "shape") != null) all.add(cell);
        });
        while (!all.isEmpty()) arrange(bed(all));
        parts.addAll(rank.keySet());
        tops.keySet().stream().filter(plan::containsKey).forEach(parts::add);
    }

    public boolean none() {
        return rank.isEmpty();
    }

    /** All rails, and what waits for a slope. */
    public Set<Cell> parts() {
        return Collections.unmodifiableSet(parts);
    }

    /** The rails in an order in which they can be laid one by one. */
    public List<Cell> order() {
        return beds.stream().flatMap(List::stream).toList();
    }

    /** The rails that no order that was looked at lays as they are drawn: the drawing has them in a way nobody can lay them. */
    public Set<Cell> never() {
        return Collections.unmodifiableSet(never);
    }

    /** Where a rail has to stand for a while. */
    public Set<Cell> tops() {
        return Collections.unmodifiableSet(tops.keySet());
    }

    /** What belongs in the cell would turn a rail the wrong way, or be turned, if it went in now. */
    public boolean early(Cell cell) {
        Slope over = tops.get(cell);
        // while the slope is to come out the old one still stands there
        if (over != null && (!settled(over) || lifting(over.rail))) return true;
        Integer mine = rank.get(cell);
        if (mine == null) return false;
        if (lifting(cell)) return true;
        Slope slope = slopes.get(cell);
        if (slope != null && !stands(slope.top)) return true;
        for (Cell c : round(cell)) {
            Integer other = rank.get(c);
            if (other != null && other < mine && !stands(c)) return true;
        }
        // nothing joins the helper but its slope, and the rail that helps is needed there first
        for (Slope s : slopes.values()) {
            if (!s.rail.equals(cell) && (near(s.top, cell) && rank.get(s.rail) < mine || cell.equals(s.spare)) && !settled(s)) return true;
        }
        return false;
    }

    /** The rail that has to stand there now for a slope that is to be laid next to it, or being laid; null for none. */
    public String helper(Cell cell) {
        Slope slope = tops.get(cell);
        if (slope == null || stands(slope.rail) || occupied(slope)) return null;
        if (lifting(slope.rail)) return null;
        int mine = rank.get(slope.rail);
        for (Cell at : List.of(slope.rail, cell)) {
            for (Cell c : round(at)) {
                Integer other = rank.get(c);
                if (other != null && other < mine && !stands(c)) return null;
            }
        }
        return BlockState.name(plan.get(slope.spare == null ? slope.rail : slope.spare)) + "[shape=" + along(plan.get(slope.rail)) + ",waterlogged=false]";
    }

    /** Something near the cell is still to come out. */
    private boolean lifting(Cell cell) {
        lifting.removeIf(c -> tops.containsKey(c) ? !occupied(tops.get(c)) : !stands(c));
        return lifting.stream().anyMatch(c -> near(c, cell));
    }

    /** The slope that a rail in that cell helps. */
    public Cell helped(Cell top) {
        Slope slope = tops.get(top);
        return slope == null ? null : slope.rail;
    }

    /**
     * What has to come out and go in again where all rails stand and one of them lies the wrong way: that one and those that were laid after it,
     * and what the drawing has at the upper end of a slope among them. Where something else has come to stand there the slope stays as it is.
     */
    public List<Cell> wrong() {
        Set<Cell> out = new TreeSet<>();
        for (List<Cell> bed : beds) {
            if (!bed.stream().allMatch(this::stands)) continue;
            int first = -1;
            for (int i = 0; i < bed.size() && first < 0; i++) if (bent(bed.get(i)) && !shut(bed.get(i))) first = i;
            if (first < 0) continue;
            for (Cell c : bed.subList(first, bed.size())) {
                if (shut(c)) continue;
                out.add(c);
                if (slopes.containsKey(c) && occupied(slopes.get(c))) out.add(slopes.get(c).top);
            }
        }
        lifting.addAll(out);
        return List.copyOf(out);
    }

    /** The rails that stand and do not lie as they are drawn. */
    public List<Cell> bent() {
        return rank.keySet().stream().filter(c -> stands(c) && !lies(c)).sorted().toList();
    }

    /** Those of them that can be laid as they are drawn. */
    public List<Cell> amiss() {
        return bent().stream().filter(this::bent).toList();
    }

    private boolean bent(Cell c) {
        return !lies(c) && !never.contains(c);
    }

    /** It is a slope that cannot be laid any more. */
    private boolean shut(Cell c) {
        Slope slope = slopes.get(c);
        return slope != null && occupied(slope) && BlockState.isAir(plan.getOrDefault(slope.top, BlockState.AIR));
    }

    private boolean occupied(Slope slope) {
        String is = world.state(slope.top);
        return is == null || !BlockState.isAir(is) && !RailBed.rail(is);
    }

    /** It lies as drawn, and the rail over it is gone again; or it stands and nothing can be done about it. */
    private boolean settled(Slope s) {
        return stands(s.rail) && !stands(s.top);
    }

    private boolean lies(Cell c) {
        return String.valueOf(BlockState.property(plan.get(c), "shape")).equals(BlockState.property(String.valueOf(world.state(c)), "shape"));
    }

    private boolean stands(Cell c) {
        return RailBed.rail(world.state(c));
    }

    // ---- the order

    /** Takes the rails out of {@code all} that lie close to one another. */
    private static List<Cell> bed(Set<Cell> all) {
        List<Cell> out = new ArrayList<>();
        Cell any = all.iterator().next();
        all.remove(any);
        Deque<Cell> next = new ArrayDeque<>(List.of(any));
        while (!next.isEmpty()) {
            Cell c = next.poll();
            out.add(c);
            for (Cell near : round(c)) if (all.remove(near)) next.add(near);
        }
        Collections.sort(out);
        return out;
    }

    private static List<Cell> round(Cell c) {
        List<Cell> out = new ArrayList<>();
        for (int x = -FAR; x <= FAR; x++) for (int z = -FAR; z <= FAR; z++) for (int y = -FAR; y <= FAR; y++) {
            if ((x != 0 || y != 0 || z != 0) && Math.abs(x) + Math.abs(z) <= FAR) out.add(c.offset(x, y, z));
        }
        return out;
    }

    private static boolean near(Cell a, Cell b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z()) <= FAR && Math.abs(a.y() - b.y()) <= FAR;
    }

    private void arrange(List<Cell> bed) {
        List<List<Cell>> tracks = tracks(bed);
        Map<Cell, Cell> climbs = new HashMap<>();
        for (Cell c : bed) {
            String shape = shape(c);
            if (!shape.startsWith(RailBed.UP)) continue;
            Cell top = RailBed.beside(c, shape.substring(RailBed.UP.length())).offset(0, 1, 0);
            if (!RailBed.rail(plan.get(top))) climbs.put(c, top);
        }
        Random chance = new Random(bed.size());
        List<Cell> best = null;
        Set<Cell> amiss = Set.of();
        boolean lends = false;
        int orders = bed.size() > MANY ? FEW : ORDERS;
        for (int i = 0; i < orders && (best == null || !amiss.isEmpty() || !lends); i++) {
            List<Cell> order = new ArrayList<>();
            List<List<Cell>> all = new ArrayList<>(tracks);
            if (i > 0) Collections.shuffle(all, chance);
            for (List<Cell> track : all) order.addAll(closing(track, climbs, i));
            Set<Cell> not = amiss(order, climbs);
            // the last one is lent to the slopes, so it had better not be one of them
            boolean can = climbs.isEmpty() || !climbs.containsKey(order.getLast());
            if (best != null && (not.size() > amiss.size() || not.size() == amiss.size() && (lends || !can))) continue;
            best = order;
            amiss = not;
            lends = can;
        }
        never.addAll(amiss);
        for (Cell c : best) rank.put(c, rank.size());
        beds.add(best);
        climbs.forEach((c, top) -> {
            Slope slope = new Slope(c, top, spare(c));
            slopes.put(c, slope);
            tops.put(top, slope);
        });
    }

    /** The last of the bed, when that comes after the slope. */
    private Cell spare(Cell slope) {
        Cell last = beds.getLast().getLast();
        return last.equals(slope) ? null : last;
    }

    /** From where the track is closed in the end to its one end, and then to the other: a slope at its end has the rest of its track by then. */
    private static List<Cell> closing(List<Cell> track, Map<Cell, Cell> climbs, int turn) {
        List<Cell> way = new ArrayList<>(track);
        if (turn % 2 == 1) Collections.reverse(way);
        if (way.stream().noneMatch(climbs::containsKey) || way.size() < 2) return way;
        int step = Math.max(1, way.size() / CUTS), cut = (way.size() / 2 + turn / 2 * step) % way.size();
        for (int i = 0; i < way.size() && climbs.containsKey(way.get(cut)); i++) cut = (cut + 1) % way.size();
        List<Cell> out = new ArrayList<>(way.subList(cut + 1, way.size()));
        out.addAll(way.subList(0, cut).reversed());
        out.add(way.get(cut));
        return out;
    }

    /** Lays them all in that order without a world, and tells which come to lie another way than drawn, however they come from the hand. */
    private Set<Cell> amiss(List<Cell> order, Map<Cell, Cell> climbs) {
        Set<Cell> out = new LinkedHashSet<>();
        for (String hand : List.of(RailBed.NS, RailBed.EW)) {
            RailBed bed = new RailBed();
            for (Cell c : order) {
                Cell top = climbs.get(c);
                if (top != null) bed.lay(top, plan.get(order.getLast()), hand);
                String shape = shape(c);
                bed.lay(c, plan.get(c), shape.equals(RailBed.NS) || shape.equals(RailBed.EW) ? shape : hand);
                if (top != null) bed.lift(top);
            }
            for (Cell c : order) if (!shape(c).equals(bed.shape(c))) out.add(c);
        }
        return out;
    }

    /** The tracks as they are drawn, each from one end to the other. */
    private List<List<Cell>> tracks(Collection<Cell> bed) {
        Map<Cell, List<Cell>> joined = new LinkedHashMap<>();
        for (Cell c : bed) {
            List<Cell> ends = new ArrayList<>();
            for (Cell end : RailBed.ends(c, shape(c))) {
                for (int up : new int[] {0, 1, -1}) {
                    Cell other = end.offset(0, up, 0);
                    if (!RailBed.rail(plan.get(other))) continue;
                    if (RailBed.ends(other, shape(other)).stream().anyMatch(e -> e.x() == c.x() && e.z() == c.z())) ends.add(other);
                    break;
                }
            }
            joined.put(c, ends);
        }
        Set<Cell> left = new LinkedHashSet<>();
        joined.forEach((c, ends) -> {
            if (ends.size() < 2) left.add(c);
        });
        left.addAll(joined.keySet()); // what is left after the open tracks runs in a ring
        List<List<Cell>> out = new ArrayList<>();
        while (!left.isEmpty()) {
            List<Cell> track = new ArrayList<>();
            for (Cell c = left.iterator().next(); c != null;) {
                track.add(c);
                left.remove(c);
                c = joined.getOrDefault(c, List.of()).stream().filter(left::contains).findFirst().orElse(null);
            }
            out.add(track);
        }
        return out;
    }

    private String shape(Cell c) {
        return String.valueOf(BlockState.property(plan.get(c), "shape"));
    }

    /** The way a straight rail or a slope runs. */
    private static String along(String state) {
        String shape = String.valueOf(BlockState.property(state, "shape"));
        return shape.contains("east") || shape.contains("west") ? RailBed.EW : RailBed.NS;
    }
}
