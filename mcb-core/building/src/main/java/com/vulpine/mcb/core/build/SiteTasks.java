package com.vulpine.mcb.core.build;

import static com.vulpine.mcb.core.build.site.SiteRules.POND_PLANTS;
import static com.vulpine.mcb.core.build.site.SiteRules.ident;
import static com.vulpine.mcb.core.build.site.SiteRules.placeableInto;

import com.vulpine.mcb.core.build.order.Pool;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.build.site.Clearing;
import com.vulpine.mcb.core.build.site.Column;
import com.vulpine.mcb.core.build.site.Fill;
import com.vulpine.mcb.core.build.site.RoundPlan;
import com.vulpine.mcb.core.build.site.Site;
import com.vulpine.mcb.core.build.site.SiteKeeper;
import com.vulpine.mcb.core.build.site.SitePlan;
import com.vulpine.mcb.core.build.site.SiteRules;
import com.vulpine.mcb.core.trees.Tree;
import com.vulpine.mcb.core.trees.Trees;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * The site phase as ready work (site_prep.prepare_site, reshaped for any number of bodies): which cells of
 * the site are to be broken or filled right now, read from the live world and nothing else, so every worker
 * and every body sees the same list and the cell claims alone keep them apart. Python ran one round loop in
 * one body; here the loop's order is a pure function of the world:
 * <ol>
 * <li>trees first, each felled whole by one body ({@link Felling}); a log that is no tree's is work of its own,
 *     and so are the logs of a tree somebody could not finish (lowest first);</li>
 * <li>then cuts (ground, plants, stumps), the low leaves roofing a hole and the pond plants of the fill columns:
 *     away from the trees still standing for bodies that have none, everywhere once they are down;</li>
 * <li>then fills, once nothing is left to cut anywhere: lowest cell first, the perimeter of a hole
 *     before its inside, a deep column's top waiting for its neighbours' bottoms ({@link Fill#workable});</li>
 * <li>hill dirt (one mound, at most a stack) only while the job's whole stock is short of the fills left;</li>
 * <li>last the remaining leaves.</li>
 * </ol>
 * Stages are global (every tree and cut before any fill), as in Python. "Never wall a body into its
 * own level" is the worker's trap check at place time ({@link LocalOrder#standOk}); a line-of-sight blocker is
 * handled by the spot search (a stand without sight of the cell is not a stand), and cells too high for any
 * stand go to the scaffold planner like any other.
 */
final class SiteTasks {
    /** Leaves this close to the ground in a column to fill roof the hole: cut before filling (site_prep._round_plan). */
    static final int LOW_LEAVES = 2;

    /** What the finished (or unfinished) site audit says: ready to build on, stuck, or cells not loaded. */
    enum Stop { READY, BLOCKED, UNKNOWN }

    /** {@code blocked}: cells that stay wrong and why; {@code open}: breaks and fills the plan still lists. */
    record Audit(Stop stop, Map<Cell, String> blocked, int open, int unknown) {
        boolean ready() {
            return stop == Stop.READY;
        }
    }

    /**
     * {@code need}: the filler the pool's fills use, by item, for the ledger to bring from the chests;
     * {@code trees}: the trees to fell that still stand, those nearest the site's middle first;
     * {@code borrowing}: the crew is currently cutting a bounded hill-dirt batch;
     * {@code collectDrops}: usable filler drops are lying on the site and should be collected before digging more.
     */
    record Result(Pool pool, Audit audit, Map<String, Integer> need, SitePlan plan, List<Tree> trees,
                  boolean borrowing, boolean collectDrops) {}

    private final Site site;
    private final Template template;
    private final Set<Cell> protectedCells;
    private final SiteKeeper keeper;
    private final SiteKeeper.Changes changes;
    private final Cell center;
    /** A body felling a tree stands this close to a log of it: nobody cuts the ground there meanwhile. */
    private static final int ROOM = 3;
    /** No tree reaches further than this from any log of it: trees are looked for this far round the logs in the site. */
    private static final int TREE_ROOM = 24;
    /** The trees being felled, by base: half of one may no longer look like a tree. */
    private final Map<Cell, Tree> felling = new LinkedHashMap<>();
    /** The fill columns whose hole has had its inside offered: the rim does not hold those back again ({@link #fills}). */
    private final Set<Column> released = new HashSet<>();
    /** Hysteresis: keep cutting the current hill-dirt batch even if a body picks up a few drops mid-dig. */
    private boolean borrowing;

    /** Without {@code changes} every plan reads the whole site again. */
    SiteTasks(Template template, int margin, Set<Cell> protectedCells) {
        this(template, margin, protectedCells, (version, out) -> false);
    }

    /** @param changes the board's, whose version {@link #evaluate} is given */
    SiteTasks(Template template, int margin, Set<Cell> protectedCells, SiteKeeper.Changes changes) {
        this.template = template;
        this.site = Site.of(template, margin);
        this.protectedCells = protectedCells;
        this.changes = changes;
        this.keeper = new SiteKeeper(site, template);
        this.center = new Cell((site.x0() + site.x1()) / 2, site.groundY() + 1, (site.z0() + site.z1()) / 2);
    }

    /** The protected cells are others now. */
    void protectedChanged() {
        keeper.forget();
    }

    Site site() {
        return site;
    }

    /**
     * @param deferred the cells the job has set aside for now (reported blocked, never planned)
     * @param keep     the job's own standing scaffolds, as good as empty here
     * @param carried  everything the members carry, by item
     * @param stock    {@code carried} plus what the chests hold
     * @param givenUp  a body could not finish the tree as it stands
     */
    Result evaluate(WorldView world, Set<Cell> deferred, Set<Cell> keep, Map<String, Integer> carried,
                    Map<String, Integer> stock, Predicate<Tree> givenUp, long version) {
        return evaluate(world, deferred, keep, carried, stock, Map.of(), 1,
            Fill.stock(carried, template).isEmpty(), givenUp, version);
    }

    /**
     * @param lying    collectible filler drops currently lying on the site, by item
     * @param members  number of active bodies in the crew
     * @param anyEmpty true when at least one member carries no usable filler (or there are no members)
     */
    Result evaluate(WorldView world, Set<Cell> deferred, Set<Cell> keep, Map<String, Integer> carried,
                    Map<String, Integer> stock, Map<String, Integer> lying, int members, boolean anyEmpty,
                    Predicate<Tree> givenUp, long version) {
        return evaluate(world, deferred, keep, carried, stock, lying, members, anyEmpty, Map.of(), givenUp, version);
    }

    /**
     * @param craftingReserve what the crew must keep to craft and smelt what the house needs (cobblestone for its
     *                        furnaces): withheld from the filler, whether in a chest, in hand or lying on the site
     */
    Result evaluate(WorldView world, Set<Cell> deferred, Set<Cell> keep, Map<String, Integer> carried,
                    Map<String, Integer> stock, Map<String, Integer> lying, int members, boolean anyEmpty,
                    Map<String, Integer> craftingReserve, Predicate<Tree> givenUp, long version) {
        SitePlan plan = RoundPlan.of(site, keeper.plan(world, protectedCells, keep, version, changes), deferred);
        Map<String, Integer> filler = Fill.stock(minus(stock, craftingReserve), template);
        List<Cell> order = new ArrayList<>();
        List<BuildTask> tasks = new ArrayList<>();
        Map<String, Integer> need = new LinkedHashMap<>();

        Clearing.Phases ph = Clearing.phases(plan.breaks(), world);
        // A tree comes down whole: once chosen, its logs above the site count until they are gone (the low
        // ones go first, and the trunk left hanging over the site would never be a break of it).
        felling.values().removeIf(t -> t.logsBottomUp(world).isEmpty());
        if (!ph.logs().isEmpty()) choose(world, ph.logs());
        List<Tree> trees = List.copyOf(felling.values());
        Set<Cell> logs = new HashSet<>();
        for (Tree t : trees) logs.addAll(t.logsBottomUp(world));
        for (Cell c : ph.logs()) if (!logs.contains(c)) order.add(c); // a stump or a log the tree search did not group
        for (Tree t : trees) if (givenUp.test(t)) order.addAll(t.logsBottomUp(world));
        boolean collectDrops = false;
        if (order.isEmpty()) {
            work(world, plan, ph, order);
            order.removeIf(c -> near(logs, c));
            if (order.isEmpty() && trees.isEmpty()) {
                collectDrops = fills(world, plan, filler, carried, stock, lying, members, anyEmpty, craftingReserve, deferred,
                    tasks, need);
                if (tasks.isEmpty() && plan.fills().isEmpty()) order.addAll(ph.leaves()); // leaves last, once nothing fills
            } else {
                borrowing = false;
            }
        } else {
            borrowing = false;
        }
        if (!order.isEmpty()) order.addAll(occluders(world, deferred, order));
        int rank = 0;
        for (Cell c : order) tasks.add(breakTask(c, rank++));
        Audit audit = audit(plan);
        if (audit.ready() && !logs.isEmpty()) audit = new Audit(Stop.BLOCKED, audit.blocked(), logs.size(), 0);
        return new Result(new Pool(version, tasks, new LinkedHashMap<>(), false), audit, need, plan, trees,
            borrowing, collectDrops);
    }

    /** Ready when nothing is left to break or fill, nothing is blocked or set aside, and every cell is loaded. */
    static Audit audit(SitePlan plan) {
        int open = plan.breaks().size() + plan.fills().size();
        Stop stop = open > 0 || !plan.blocked().isEmpty() ? Stop.BLOCKED : !plan.unknown().isEmpty() ? Stop.UNKNOWN : Stop.READY;
        return new Audit(stop, new LinkedHashMap<>(plan.blocked()), open, plan.unknown().size());
    }

    /**
     * Cuts, the low leaves of the fill columns and whatever sits in a fill cell that a placed block would not
     * replace: what must go before a column is filled. A flower in a ground-level hole is a hole, but no block
     * goes into its cell until it is picked (run 20261206T211308640465Z: an orange tulip left every stance
     * "occupied" and the site blocked). Pond plants go too, replaceable or not: they hide the faces behind them.
     */
    private void work(WorldView world, SitePlan plan, Clearing.Phases ph, List<Cell> out) {
        Set<Column> fillColumns = new HashSet<>();
        for (Cell f : plan.fills()) fillColumns.add(Column.of(f));
        out.addAll(ph.cuts());
        for (Cell l : ph.leaves()) {
            if (l.y() <= site.groundY() + LOW_LEAVES && fillColumns.contains(Column.of(l))) out.add(l);
        }
        for (Cell f : plan.fills()) {
            String id = ident(world.state(f));
            if (POND_PLANTS.contains(id) || !placeableInto(id)) out.add(f);
        }
    }

    /**
     * A cell to break that the job has set aside (no stand sees it) is usually hidden: a trunk inside its
     * canopy. The leaves within two cells of it go first (Python: a no_line_of_sight naming a leaf breaks the
     * leaf first); breaking one clears the set-aside cell, and it is tried again from the new opening.
     */
    private List<Cell> occluders(WorldView world, Set<Cell> deferred, List<Cell> already) {
        Set<Cell> out = new LinkedHashSet<>();
        Set<Cell> have = new HashSet<>(already);
        for (Cell d : deferred) {
            String state = world.state(d);
            if (!site.contains(d) || state == null || !Trees.isLog(state) && !Trees.isLeaf(state)) continue;
            for (int dx = -2; dx <= 2; dx++) {
                for (int dy = -2; dy <= 2; dy++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        Cell c = d.offset(dx, dy, dz);
                        if (!have.contains(c) && !deferred.contains(c) && Trees.isLeaf(world.state(c))) out.add(c);
                    }
                }
            }
        }
        return new ArrayList<>(out);
    }

    /** Takes on each tree that has a log in the site, those nearest the site's middle first. */
    private void choose(WorldView world, List<Cell> siteLogs) {
        Set<Cell> open = new HashSet<>(siteLogs);
        for (Tree t : felling.values()) open.removeAll(t.allLogs());
        if (open.isEmpty()) return;
        Map<Cell, Tree> found = new LinkedHashMap<>();
        Trees.inTheWay(world, site.around(open, TREE_ROOM), c -> standsAsWanted(world, c), true).forEach((base, t) -> {
            if (t.allLogs().stream().anyMatch(open::contains)) found.put(base, t);
        });
        for (Tree t : Trees.fellingOrder(found, center)) felling.putIfAbsent(t.base(), t);
    }

    /** The template wants this very block (same id) in this cell: a log of the house, not of a tree. */
    private boolean standsAsWanted(WorldView world, Cell c) {
        String target = template.cells().get(c), now = world.state(c);
        return target != null && now != null && BlockState.name(now).equals(BlockState.name(target));
    }

    private static boolean near(Set<Cell> logs, Cell c) {
        for (Cell l : logs) if (Math.abs(l.x() - c.x()) <= ROOM && Math.abs(l.z() - c.z()) <= ROOM) return true;
        return false;
    }

    private boolean fills(WorldView world, SitePlan plan, Map<String, Integer> filler, Map<String, Integer> carried,
                          Map<String, Integer> stock, Map<String, Integer> lying, int members, boolean anyEmpty,
                          Map<String, Integer> reserve, Set<Cell> deferred, List<BuildTask> tasks, Map<String, Integer> need) {
        List<Cell> todo = plan.fills();
        if (todo.isEmpty()) {
            borrowing = false;
            return false;
        }
        int have = filler.values().stream().mapToInt(Integer::intValue).sum();
        Map<String, Integer> totalStock = new LinkedHashMap<>(stock);
        lying.forEach((item, n) -> totalStock.merge(item, n, Integer::sum));
        int available = Fill.stock(minus(totalStock, reserve), template).values().stream().mapToInt(Integer::intValue).sum();
        int lyingFiller = Math.max(0, available - have);
        int batchCap = Math.min(todo.size(), SiteRules.BORROW_MAX * Math.max(1, members));
        int batchNeed = Math.max(0, batchCap - available);
        if (batchNeed == 0) {
            borrowing = false;
        } else if (!borrowing && anyEmpty) {
            borrowing = true;
        }
        if (borrowing) {
            Set<Cell> skip = deferred.isEmpty() ? protectedCells : union(protectedCells, deferred);
            int rank = 0;
            for (Cell c : Fill.hillDirt(site, world, skip, center, batchNeed)) {
                tasks.add(breakTask(c, rank++));
            }
            if (rank == 0) borrowing = false;
        }
        boolean collectDrops = !borrowing && have < todo.size() && lyingFiller > 0;
        Set<Column> columns = new HashSet<>();
        for (Cell c : todo) columns.add(Column.of(c));
        Map<Column, Integer> ring = Fill.rings(columns);
        List<Cell> next = Fill.workable(new HashSet<>(todo), site.groundY());
        Set<Column> open = new HashSet<>();
        for (Cell c : next) open.add(Column.of(c));
        Map<Column, Integer> floor = holeFloor(columns, ring, open);
        // The rim goes first, once: a hole whose rim has nothing open to work has its inside offered, and what has
        // been offered is not held back again. The rim and the rings change with every cell placed (a column done
        // makes its neighbours the rim; a top opens beside the deep cells it waited for), so the hold-back read afresh
        // each tick flipped the pool between the rim's last tops and the inside, over the bodies on their way to it.
        for (Column col : columns) {
            int low = floor.get(col);
            if (low > 1 && low != Integer.MAX_VALUE) released.add(col);
        }
        // What the bodies hold goes in first, whatever the layer: the cobblestone a chest had for the lower
        // layer was fetched by one body while three stood round the hole with the hill's dirt in hand.
        Map<String, Integer> held = new LinkedHashMap<>();
        filler.forEach((item, n) -> held.put(item, Math.min(n, carried.getOrDefault(item, 0))));
        int rank = 0;
        for (Cell c : next) {
            Column col = Column.of(c);
            if (!released.contains(col) && !ring.get(col).equals(floor.get(col))) continue; // the perimeter first
            String item = Fill.item(held, c.y(), site.groundY());
            if (item != null) held.merge(item, -1, Integer::sum);
            else item = Fill.item(filler, c.y(), site.groundY());
            if (item == null) continue;
            tasks.add(new BuildTask(BuildTask.Kind.PLACE, c, item, item, Map.of(item, 1), Zones.zoneOf(template, c),
                false, rank++, false, false, false, false));
            need.merge(item, 1, Integer::sum);
        }
        return collectDrops;
    }

    /** {@code items} less {@code held} back, an item never below none. */
    static Map<String, Integer> minus(Map<String, Integer> items, Map<String, Integer> held) {
        if (held.isEmpty()) return items;
        Map<String, Integer> out = new LinkedHashMap<>(items);
        held.forEach((item, n) -> out.computeIfPresent(item, (k, have) -> Math.max(0, have - n)));
        return out;
    }

    private static Set<Cell> union(Set<Cell> a, Set<Cell> b) {
        return new AbstractSet<>() { // a view: one of them is every block of the template
            @Override
            public boolean contains(Object o) {
                return a.contains(o) || b.contains(o);
            }

            @Override
            public Iterator<Cell> iterator() {
                return Stream.concat(a.stream(), b.stream().filter(c -> !a.contains(c))).iterator();
            }

            @Override
            public int size() {
                return a.size() + (int) b.stream().filter(c -> !a.contains(c)).count();
            }
        };
    }

    /**
     * For each fill column, the lowest ring number among the columns of its connected hole that can be worked now
     * ({@code open}): its hole's perimeter as far as it is workable. A perimeter column whose top waits for the
     * deeper cells inside must not hold the inside back, or neither would ever go.
     */
    private static Map<Column, Integer> holeFloor(Set<Column> columns, Map<Column, Integer> ring, Set<Column> open) {
        Map<Column, Integer> out = new HashMap<>();
        for (Column start : columns) {
            if (out.containsKey(start)) continue;
            List<Column> hole = new ArrayList<>();
            List<Column> stack = new ArrayList<>(List.of(start));
            Set<Column> seen = new HashSet<>(stack);
            int low = Integer.MAX_VALUE;
            while (!stack.isEmpty()) {
                Column c = stack.remove(stack.size() - 1);
                hole.add(c);
                if (open.contains(c)) low = Math.min(low, ring.get(c));
                for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    Column n = new Column(c.x() + d[0], c.z() + d[1]);
                    if (columns.contains(n) && seen.add(n)) stack.add(n);
                }
            }
            for (Column c : hole) out.put(c, low);
        }
        return out;
    }

    private BuildTask breakTask(Cell c, int rank) {
        return new BuildTask(BuildTask.Kind.BREAK, c, null, null, Map.of(), Zones.zoneOf(template, c), false, rank,
            false, false, false, false);
    }

    /** Site break cells (and logs of trees given up by felling) currently set aside as stanceless. */
    List<BuildTask> stancelessBreaks(WorldView world, Set<Cell> keep, Collection<Cell> candidates,
                                     Predicate<Tree> givenUp) {
        Set<Cell> treeLogs = new HashSet<>();
        for (Tree t : felling.values()) {
            if (givenUp.test(t)) treeLogs.addAll(t.logsBottomUp(world));
        }
        List<BuildTask> out = new ArrayList<>();
        int rank = 0;
        for (Cell c : candidates) {
            if (treeLogs.contains(c) || SitePlan.needsBreak(site, template, world, protectedCells, keep, c)) {
                out.add(breakTask(c, rank++));
            }
        }
        return out;
    }
}
