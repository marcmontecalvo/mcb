package com.vulpine.mcb.core.trees;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What is a tree: the logs that belong together, and which of them are in the way of a place (tree_removal.py, the
 * pure parts: no walking, stances or body calls). Canopy leaves decay on their own.
 */
public final class Trees {
    private static final List<String> WOODS = List.of("oak", "birch", "spruce", "jungle", "acacia", "dark_oak", "mangrove",
        "cherry", "pale_oak");
    private static final Set<String> LOG_NAMES = WOODS.stream()
        .flatMap(w -> Stream.of("minecraft:" + w + "_log", "minecraft:" + w + "_wood")).collect(Collectors.toUnmodifiableSet());
    private static final Set<String> LEAF_NAMES = Stream.concat(WOODS.stream(), Stream.of("azalea", "flowering_azalea"))
        .map(w -> "minecraft:" + w + "_leaves").collect(Collectors.toUnmodifiableSet());
    private static final Set<String> SOFT_NAMES = Stream.of("vine", "short_grass", "tall_grass", "fern", "large_fern",
        "dead_bush", "glow_lichen", "snow", "sugar_cane", "brown_mushroom", "red_mushroom", "blue_orchid", "dandelion",
        "poppy", "cocoa", "moss_carpet", "lily_pad").map(n -> "minecraft:" + n).collect(Collectors.toUnmodifiableSet());
    /**
     * Vanilla single-trunk trees: a fancy oak is about 20-30 logs with branches, birch, spruce and jungle trees fewer.
     * More than this is a giant (mega spruce/jungle, dark oak, tall mangrove), left standing once the need is met.
     */
    public static final int HUGE_LOGS = 40;
    /** How far round the cells searched a tree is still met. */
    public static final int MARGIN = 3;
    private static final Comparator<Cell> BOTTOM_UP =
        Comparator.comparingInt(Cell::y).thenComparingInt(Cell::x).thenComparingInt(Cell::z);

    private Trees() {}

    private static String block(String state) {
        int open = state.indexOf('[');
        return open < 0 ? state : state.substring(0, open);
    }

    /** True for a log or wood block of any tree species (stripped logs are not trees). */
    public static boolean isLog(String state) {
        return state != null && LOG_NAMES.contains(block(state));
    }

    /** True for a leaf block. */
    public static boolean isLeaf(String state) {
        return state != null && LEAF_NAMES.contains(block(state));
    }

    /** Foliage, vines, small plants and logs: what may be cut to see a log. */
    public static boolean isSoft(String state) {
        if (state == null) return false;
        String b = block(state);
        return SOFT_NAMES.contains(b) || LEAF_NAMES.contains(b) || LOG_NAMES.contains(b);
    }

    /**
     * The single-log-wide trees whose logs or canopy meet the search cells (grown by {@code margin}), in the order of
     * their lowest log. {@code kept} cells are no part of any tree: logs of a house, cells to be left alone. A log stand
     * with no canopy is taken for a build and skipped, unless {@code leafless} (a half-felled tree loses its leaves
     * first; a caller who knows what its logs are keeps it).
     */
    public static List<Tree> find(WorldView world, Collection<Cell> search, int margin, Predicate<Cell> kept, boolean leafless) {
        if (search.isEmpty()) return List.of();
        int xMin = Integer.MAX_VALUE, xMax = Integer.MIN_VALUE, yMin = Integer.MAX_VALUE, yMax = Integer.MIN_VALUE;
        int zMin = Integer.MAX_VALUE, zMax = Integer.MIN_VALUE;
        for (Cell p : search) {
            xMin = Math.min(xMin, p.x());
            xMax = Math.max(xMax, p.x());
            yMin = Math.min(yMin, p.y());
            yMax = Math.max(yMax, p.y());
            zMin = Math.min(zMin, p.z());
            zMax = Math.max(zMax, p.z());
        }
        Set<Cell> candidates = new TreeSet<>(BOTTOM_UP);
        for (Cell p : search) if (isLog(world.state(p)) && !kept.test(p)) candidates.add(p);
        for (int x = xMin - margin; x <= xMax + margin; x++) {
            for (int z = zMin - margin; z <= zMax + margin; z++) {
                for (int y = yMin - 1; y <= yMax + margin; y++) {
                    Cell p = new Cell(x, y, z);
                    String state = world.state(p);
                    if (isLog(state) && !kept.test(p)) candidates.add(p);
                    else if (isLeaf(state)) addTrunksNear(world, kept, p, candidates);
                }
            }
        }
        Set<Cell> seen = new HashSet<>();
        List<Tree> trees = new ArrayList<>();
        for (Cell log : candidates) {
            if (seen.contains(log)) continue;
            Tree tree = treeFrom(world, kept, log, seen, leafless);
            if (tree != null) trees.add(tree);
        }
        return trees;
    }

    /** A leaf pulls in the logs within 3 sideways, 4 down and 1 up: its trunk may be outside the search box. */
    private static void addTrunksNear(WorldView world, Predicate<Cell> kept, Cell leaf, Set<Cell> candidates) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dy = -4; dy <= 1; dy++) {
                    Cell lp = new Cell(leaf.x() + dx, leaf.y() + dy, leaf.z() + dz);
                    if (isLog(world.state(lp)) && !kept.test(lp)) candidates.add(lp);
                }
            }
        }
    }

    /** The tree a candidate log belongs to, or null when it is a house log, a branch of a seen tree or canopy-less. */
    private static Tree treeFrom(WorldView world, Predicate<Cell> kept, Cell log, Set<Cell> seen, boolean leafless) {
        int x = log.x(), z = log.z(), cy = log.y();
        while (isLog(world.state(new Cell(x, cy - 1, z))) && !kept.test(new Cell(x, cy - 1, z))) cy--;
        Cell base = new Cell(x, cy, z);
        if (kept.test(base)) return null;
        // the base sits at the lowest connected trunk log: a log under it that the house holds is not a trunk
        if (isLog(world.state(new Cell(x, cy - 1, z)))) return null;

        List<Cell> trunk = new ArrayList<>();
        for (int ty = cy; isLog(world.state(new Cell(x, ty, z))) && !kept.test(new Cell(x, ty, z)); ty++) {
            Cell p = new Cell(x, ty, z);
            trunk.add(p);
            seen.add(p);
        }
        if (trunk.isEmpty()) return null;

        // connected branch logs (Chebyshev distance 1), kept within 5 columns of the trunk
        List<Cell> branches = new ArrayList<>();
        Set<Cell> treeLogs = new LinkedHashSet<>(trunk);
        Deque<Cell> queue = new ArrayDeque<>(trunk);
        while (!queue.isEmpty()) {
            Cell c = queue.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        Cell n = new Cell(c.x() + dx, c.y() + dy, c.z() + dz);
                        if (!treeLogs.contains(n) && isLog(world.state(n)) && !kept.test(n)
                            && Math.abs(n.x() - x) <= 5 && Math.abs(n.z() - z) <= 5) {
                            treeLogs.add(n);
                            seen.add(n);
                            branches.add(n);
                            queue.add(n);
                        }
                    }
                }
            }
        }

        // Diagonal trunks (e.g. acacia) searched from an upper branch have a lower connected log on the ground:
        // re-anchor on the lowest log.
        Cell lowest = treeLogs.stream().min(BOTTOM_UP).orElseThrow();
        if (lowest.y() < base.y()) {
            base = lowest;
            trunk = new ArrayList<>();
            for (int ty = base.y(); treeLogs.contains(new Cell(base.x(), ty, base.z())); ty++) trunk.add(new Cell(base.x(), ty, base.z()));
            Set<Cell> trunkSet = new HashSet<>(trunk);
            branches = treeLogs.stream().filter(p -> !trunkSet.contains(p)).sorted(BOTTOM_UP).collect(Collectors.toList());
        }

        // canopy leaves: within 4 blocks (Manhattan 5) of any log
        Set<Cell> canopy = new LinkedHashSet<>();
        for (Cell l : treeLogs) {
            for (int dx = -4; dx <= 4; dx++) {
                for (int dy = -4; dy <= 4; dy++) {
                    for (int dz = -4; dz <= 4; dz++) {
                        if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) > 5) continue;
                        Cell leaf = new Cell(l.x() + dx, l.y() + dy, l.z() + dz);
                        if (isLeaf(world.state(leaf))) canopy.add(leaf);
                    }
                }
            }
        }
        if (canopy.isEmpty() && !leafless) return null;
        return new Tree(base, trunk, branches, canopy);
    }

    /** The tree the log belongs to, with or without a canopy; null for a kept log or one standing on a kept log. */
    public static Tree treeAt(WorldView world, Cell log, Predicate<Cell> kept) {
        for (Tree t : find(world, List.of(log), 0, kept, true)) if (t.allLogs().contains(log)) return t;
        return null;
    }

    /** Leaves that grew: a player puts them down persistent. What has none may be a build, or a tree felled in part. */
    public static boolean grown(WorldView world, Tree tree) {
        return tree.leaves().stream().map(world::state).anyMatch(s -> isLeaf(s) && !"true".equals(BlockState.parse(s).property("persistent")));
    }

    /** A 2x2 (or wider) trunk, which {@code find} sees as a trunk plus branches, or more than {@link #HUGE_LOGS} logs. */
    public static boolean isHuge(Tree tree) {
        Set<Cell> logs = tree.allLogs();
        if (logs.size() > HUGE_LOGS) return true;
        for (Cell c : logs) {
            if (logs.contains(new Cell(c.x() + 1, c.y(), c.z())) && logs.contains(new Cell(c.x(), c.y(), c.z() + 1))
                && logs.contains(new Cell(c.x() + 1, c.y(), c.z() + 1))) {
                return true;
            }
        }
        return false;
    }

    /** Trees with any log or leaf in the footprint, or rooted in its columns, by base (find order). */
    public static Map<Cell, Tree> inTheWay(WorldView world, Collection<Cell> footprint, Predicate<Cell> kept, boolean leafless) {
        Set<Cell> columns = new HashSet<>();
        for (Cell p : footprint) columns.add(column(p));
        Set<Cell> cells = new HashSet<>(footprint);
        Map<Cell, Tree> out = new LinkedHashMap<>();
        for (Tree t : find(world, footprint, MARGIN, kept, leafless)) {
            boolean hit = columns.contains(column(t.base()))
                || t.allLogs().stream().anyMatch(cells::contains) || t.leaves().stream().anyMatch(cells::contains);
            if (hit) out.put(t.base(), t);
        }
        return out;
    }

    /**
     * The trees nearest first from one spot, ties by the smaller base.
     */
    public static List<Tree> fellingOrder(Map<Cell, Tree> trees, Cell from) {
        List<Cell> bases = new ArrayList<>(trees.keySet());
        bases.sort((a, b) -> closer(a, b, from) ? -1 : closer(b, a, from) ? 1 : 0);
        List<Tree> out = new ArrayList<>(bases.size());
        for (Cell b : bases) out.add(trees.get(b));
        return out;
    }

    private static Cell column(Cell c) { return new Cell(c.x(), 0, c.z()); }

    private static boolean closer(Cell a, Cell b, Cell from) {
        long da = dist2(a, from), db = dist2(b, from);
        if (da != db) return da < db;
        return Comparator.comparingInt(Cell::x).thenComparingInt(Cell::y).thenComparingInt(Cell::z).compare(a, b) < 0;
    }

    private static long dist2(Cell a, Cell b) {
        long dx = a.x() - b.x(), dy = a.y() - b.y(), dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }
}
