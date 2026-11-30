package com.vulpine.mcb.core.build.site;

import com.vulpine.mcb.core.build.rules.Template;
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
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Which trees are in the way of a site and in which order they come down (tree_removal.py, the pure parts: no
 * walking, stances or body calls). A tree with any log or leaf in the footprint, or rooted in its columns, loses
 * every log wherever it is rooted; any other tree is not touched. Canopy leaves decay on their own.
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
    private static final List<String> AXE_TIERS = List.of("minecraft:netherite_axe", "minecraft:diamond_axe",
        "minecraft:iron_axe", "minecraft:stone_axe", "minecraft:golden_axe", "minecraft:wooden_axe");
    /**
     * Vanilla single-trunk trees: a fancy oak is about 20-30 logs with branches, birch, spruce and jungle trees fewer.
     * More than this is a giant (mega spruce/jungle, dark oak, tall mangrove), left standing once the need is met.
     */
    public static final int HUGE_LOGS = 40;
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

    /** The best axe held, or null. */
    public static String bestAxe(Map<String, Integer> inventory) {
        for (String axe : AXE_TIERS) if (inventory.getOrDefault(axe, 0) > 0) return axe;
        return null;
    }

    /** A cell the template already holds as built (same block id): never felled. */
    public static boolean protectedLog(Template template, WorldView world, Cell pos) {
        if (template == null) return false;
        String want = template.cells().get(pos), have = world.state(pos);
        return want != null && !want.isEmpty() && have != null && !have.isEmpty() && block(want).equals(block(have));
    }

    /** True when the template wants this very block (same id) in this cell: a log of the house, not of a tree. */
    private static boolean templateBlock(Template template, WorldView world, Cell p) {
        if (template == null) return false;
        String target = template.cells().get(p);
        if (target == null) return false;
        String now = world.state(p);
        return now != null && (now.equals(target) || block(now).equals(block(target)));
    }

    /** {@link #find(WorldView, Collection, int, Template, boolean)} with the default margin of 3. */
    public static List<Tree> find(WorldView world, Collection<Cell> search, Template template, boolean leafless) {
        return find(world, search, 3, template, leafless);
    }

    /**
     * The single-log-wide trees whose logs or canopy meet the search cells (grown by {@code margin}), in the order of
     * their lowest log. With a template a log stand with no canopy is taken for a build and skipped; {@code leafless}
     * keeps it (site prep clears every non-template log anyway, and the leaves of a half-felled tree are the first
     * thing to go).
     */
    public static List<Tree> find(WorldView world, Collection<Cell> search, int margin, Template template, boolean leafless) {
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
        for (Cell p : search) if (isLog(world.state(p)) && !templateBlock(template, world, p)) candidates.add(p);
        for (int x = xMin - margin; x <= xMax + margin; x++) {
            for (int z = zMin - margin; z <= zMax + margin; z++) {
                for (int y = yMin - 1; y <= yMax + margin; y++) {
                    Cell p = new Cell(x, y, z);
                    String state = world.state(p);
                    if (isLog(state) && !templateBlock(template, world, p)) candidates.add(p);
                    else if (isLeaf(state)) addTrunksNear(world, template, p, candidates);
                }
            }
        }
        Set<Cell> seen = new HashSet<>();
        List<Tree> trees = new ArrayList<>();
        for (Cell log : candidates) {
            if (seen.contains(log)) continue;
            Tree tree = treeFrom(world, template, log, seen, leafless);
            if (tree != null) trees.add(tree);
        }
        return trees;
    }

    /** A leaf pulls in the logs within 3 sideways, 4 down and 1 up: its trunk may be outside the search box. */
    private static void addTrunksNear(WorldView world, Template template, Cell leaf, Set<Cell> candidates) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dy = -4; dy <= 1; dy++) {
                    Cell lp = new Cell(leaf.x() + dx, leaf.y() + dy, leaf.z() + dz);
                    if (isLog(world.state(lp)) && !templateBlock(template, world, lp)) candidates.add(lp);
                }
            }
        }
    }

    /** The tree a candidate log belongs to, or null when it is a house log, a branch of a seen tree or canopy-less. */
    private static Tree treeFrom(WorldView world, Template template, Cell log, Set<Cell> seen, boolean leafless) {
        int x = log.x(), z = log.z(), cy = log.y();
        while (isLog(world.state(new Cell(x, cy - 1, z))) && !templateBlock(template, world, new Cell(x, cy - 1, z))) cy--;
        Cell base = new Cell(x, cy, z);
        if (templateBlock(template, world, base)) return null;
        // the base sits at the lowest connected trunk log: a log under it that the house holds is not a trunk
        if (isLog(world.state(new Cell(x, cy - 1, z)))) return null;

        List<Cell> trunk = new ArrayList<>();
        for (int ty = cy; isLog(world.state(new Cell(x, ty, z))) && !templateBlock(template, world, new Cell(x, ty, z)); ty++) {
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
                        if (!treeLogs.contains(n) && isLog(world.state(n)) && !templateBlock(template, world, n)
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
        if (template != null && canopy.isEmpty() && !leafless) return null;
        return new Tree(base, trunk, branches, canopy);
    }

    /** The tree the log belongs to (logs and branches; canopy is not needed), or null. */
    public static Tree treeAt(WorldView world, Cell log) {
        for (Tree t : find(world, List.of(log), 0, null, true)) if (t.allLogs().contains(log)) return t;
        return null;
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

    /** Every cell of the site above the ground up to the top: what the tree search treats as the footprint. */
    public static Set<Cell> siteArea(Site site) {
        Set<Cell> area = new LinkedHashSet<>();
        for (Column col : site.columns()) {
            for (int y = site.groundY() + 1; y <= site.topY(); y++) area.add(new Cell(col.x(), y, col.z()));
        }
        return area;
    }

    /** Trees with any log or leaf in the footprint, or rooted in its columns, by base (find order). */
    public static Map<Cell, Tree> inTheWay(WorldView world, Collection<Cell> footprint, Template template, boolean leafless) {
        Set<Column> columns = new HashSet<>();
        for (Cell p : footprint) columns.add(Column.of(p));
        Set<Cell> cells = new HashSet<>(footprint);
        Map<Cell, Tree> out = new LinkedHashMap<>();
        for (Tree t : find(world, footprint, template, leafless)) {
            boolean hit = columns.contains(Column.of(t.base()))
                || t.allLogs().stream().anyMatch(cells::contains) || t.leaves().stream().anyMatch(cells::contains);
            if (hit) out.put(t.base(), t);
        }
        return out;
    }

    /** The tree to fell next from {@code from}: nearest base by squared distance, ties by the smaller base; null if none. */
    public static Tree nearest(Map<Cell, Tree> trees, Cell from) {
        Cell best = null;
        for (Cell base : trees.keySet()) {
            if (best == null || closer(base, best, from)) best = base;
        }
        return best == null ? null : trees.get(best);
    }

    /**
     * The trees nearest first from one spot. A body that walks between trees asks {@link #nearest} again after each
     * one (the Python's feller did); this is the order for a body that stays put.
     */
    public static List<Tree> fellingOrder(Map<Cell, Tree> trees, Cell from) {
        List<Cell> bases = new ArrayList<>(trees.keySet());
        bases.sort((a, b) -> closer(a, b, from) ? -1 : closer(b, a, from) ? 1 : 0);
        List<Tree> out = new ArrayList<>(bases.size());
        for (Cell b : bases) out.add(trees.get(b));
        return out;
    }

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
