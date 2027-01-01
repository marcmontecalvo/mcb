package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * Edit-free walks from a cell (Dijkstra in steps): level moves 1, a step up 2, drops up to
 * {@code maxDrop}, wooden doors and gates, scaffolding climbs 3 and descents 2. Spots rank by the cost so
 * the body does not walk out of the door and round a wall to a spot a crow's distance away; the route is
 * the walk that cost is made of.
 */
public final class WalkFlood {
    /** Cells settled at most: bounds the flood around one decision. */
    public static final int LIMIT = 2500;
    /** Shared enclosure radius with the route planner: a pocket within this distance on every axis counts as shut in. */
    public static final int ENCLOSED_BLOCKS = RoutePlanner.ENCLOSED_BLOCKS;

    /** Goes nowhere in particular: such a flood can go on where its limit stopped it. */
    private static final Predicate<Cell> NOWHERE = c -> false;

    private static final String HONEY = "minecraft:honey_block";
    /** What a body walks up without a jump. */
    private static final double STEP = 0.6;
    static final int[][] STEPS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    static final int STEP_UP = 2, STEP_LEVEL = 1, CLIMB = 3, DESCEND = 2;
    static final int SWIM_UP = 1, SWIM_SURFACE = 1, SWIM_EXIT = 2, SWIM_LEVEL = 3, SWIM_DOWN = 4;

    private final ReachWorld world;
    private final Cell from;
    private final int maxDrop;
    private int limit;
    private final Predicate<Cell> until;
    private final Map<Cell, Integer> cost;
    /** The cell each cell was reached from; the start has none. */
    private final Map<Cell, Cell> parents;
    private final PriorityQueue<Node> heap = new PriorityQueue<>(Comparator.comparingInt(Node::rank).thenComparing(Node::cell));
    /** At least this many steps are left from a cell; 0 for a flood that goes nowhere in particular. */
    private final ToIntFunction<Cell> left;
    /** Cells it does not walk into: where they lead is known, or does not matter. */
    private final Predicate<Cell> known;
    private Map<Cell, Integer> costs;
    /** Cells walked on from: their cost is final. */
    private final Set<Cell> settled;
    private boolean over;
    private boolean limited;
    private Cell found;

    private WalkFlood(ReachWorld world, Cell from, int maxDrop, int limit, Predicate<Cell> until, ToIntFunction<Cell> left,
                      Predicate<Cell> known) {
        this.left = left;
        this.known = known;
        this.world = world;
        this.from = from;
        this.maxDrop = maxDrop;
        this.limit = limit;
        this.until = until;
        this.cost = new HashMap<>();
        this.parents = new HashMap<>();
        this.settled = new HashSet<>();
        cost.put(from, 0);
        heap.add(new Node(0, left.applyAsInt(from), from));
    }

    /** {@code old} in the world as it is {@code now}, going on from the cells round what has changed. */
    private WalkFlood(WalkFlood old, ReachWorld now, Collection<Cell> changed, int limit) {
        this.left = old.left;
        this.known = old.known;
        this.world = now;
        this.from = old.from;
        this.maxDrop = old.maxDrop;
        this.limit = limit;
        this.until = old.until;
        this.cost = old.cost;
        this.parents = old.parents;
        this.settled = old.settled;
        Set<Cell> round = new HashSet<>();
        for (Cell c : changed) {
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -3; dy <= maxDrop + 2; dy++) {
                Cell n = c.offset(dx, dy, dz);
                Integer sofar = cost.get(n);
                if (sofar != null && round.add(n)) heap.add(new Node(sofar, sofar + left.applyAsInt(n), n));
            }
        }
    }

    /**
     * This flood with the ways that these changed blocks have opened; {@code this} is not to be asked any more. What they have closed stays in
     * it. For a map of a whole site, which costs seconds to make: a new floor adds a few cells to it at a time.
     */
    public WalkFlood grown(ReachWorld now, Collection<Cell> changed, int limit) {
        WalkFlood out = new WalkFlood(this, now, changed, limit);
        out.walk(null);
        return out;
    }

    /** How many cells it has come to. */
    public int size() {
        return cost.size();
    }

    /**
     * Walks on until the cost of {@code wanted} is final (null: as far as the flood goes). A flood is only walked as far
     * as it is asked about: on the open ground of a large site the stands beside a body are known after a few dozen
     * cells, and each of a decision's floods went on to its limit.
     */
    private void walk(Cell wanted) {
        if (over || wanted != null && settled.contains(wanted)) return;
        Cell at = null;
        while (!heap.isEmpty() && cost.size() < limit) {
            Node top = heap.poll();
            if (top.cost() > cost.get(top.cell())) continue; // a cheaper way here was found after this entry was queued
            if (until.test(top.cell())) {
                at = top.cell();
                break;
            }
            settled.add(top.cell());
            expand(top);
            if (top.cell().equals(wanted)) return;
        }
        this.over = true;
        this.limited = !heap.isEmpty();
        if (until == NOWHERE) return;
        while (at == null && !heap.isEmpty()) { // the limit: the cells known but not walked on from
            Node top = heap.poll();
            if (top.cost() == cost.get(top.cell()) && until.test(top.cell())) at = top.cell();
        }
        this.found = at;
        heap.clear();
    }

    /**
     * The walks to every cell the body can reach from {@code from} (itself at 0, standable or not).
     * The flood stops once {@code limit} cells are known. It is walked as it is asked about, so it belongs to one tick
     * as its world does.
     */
    public static WalkFlood from(ReachWorld world, Cell from, int maxDrop, int limit) {
        return new WalkFlood(world, from, maxDrop, limit, NOWHERE, c -> 0, c -> false);
    }

    /**
     * The walks outward from {@code from} as far as the nearest cell {@code until} accepts ({@link #found}): cells are
     * asked about in order of cost, then in cell order, each once, and nothing beyond the first accepted is walked.
     */
    public static WalkFlood until(ReachWorld world, Cell from, int maxDrop, int limit, Predicate<Cell> until) {
        return toward(world, from, maxDrop, limit, until, c -> 0);
    }

    /**
     * As {@link #until}, for one who knows which way it lies: {@code left} is a number of steps that a walk from the cell
     * takes at least. From the middle of a large site the limit is reached long before its edge without it.
     */
    public static WalkFlood toward(ReachWorld world, Cell from, int maxDrop, int limit, Predicate<Cell> until, ToIntFunction<Cell> left) {
        return toward(world, from, maxDrop, limit, until, left, Set.of());
    }

    /** As the other, not walking into {@code known} cells: those lead to nothing that would be accepted. */
    public static WalkFlood toward(ReachWorld world, Cell from, int maxDrop, int limit, Predicate<Cell> until, ToIntFunction<Cell> left,
                                   Set<Cell> known) {
        WalkFlood flood = new WalkFlood(world, from, maxDrop, limit, until, left, known::contains);
        flood.walk(null);
        return flood;
    }

    /**
     * The nearest cell {@code until} accepts that a walk from one of {@code starts} gets to through cells not {@code known}
     * already; null when there is none, or none within {@code limit} cells. For one who has followed every walk from the
     * known cells to its end and asks what a changed block has added.
     */
    public static Cell beyond(ReachWorld world, Collection<Cell> starts, Set<Cell> known, int maxDrop, int limit, Predicate<Cell> until) {
        if (starts.isEmpty()) return null;
        WalkFlood flood = new WalkFlood(world, starts.iterator().next(), maxDrop, limit, until, c -> 0, known::contains);
        for (Cell s : starts) if (flood.cost.putIfAbsent(s, 0) == null) flood.heap.add(new Node(0, 0, s));
        flood.walk(null);
        return flood.found;
    }

    /**
     * The longest fall a walk may plan for a body of this health: the deepest that leaves it the health a planned fall
     * must ({@link FallDamage#HEALTH_FLOOR}), and never less than a walk takes anyway ({@link SpotRequest#DEFAULT_DROP}).
     * For the one who asks whether there is any way down at all; ordinary work walks the default.
     */
    public static int survivableDrop(double health) {
        FallDamage.Body body = FallDamage.Body.HEALTHY.withHealth(health);
        return Math.max(SpotRequest.DEFAULT_DROP, FallDamage.deepestDrop(body, false, RoutePlanner.LANDING_MAX));
    }

    /** Box extending {@link #ENCLOSED_BLOCKS} around {@code from} on every axis. */
    public static Box enclosure(Cell from) {
        return new Box(from, from).grow(ENCLOSED_BLOCKS);
    }

    /** True when a walk from {@code from} reaching {@code cell} has stepped past the {@link #ENCLOSED_BLOCKS} radius. */
    public static boolean pastEnclosure(Cell from, Cell cell) {
        return RoutePlanner.pastEnclosure(from.x(), from.y(), from.z(), cell.x(), cell.y(), cell.z(), ENCLOSED_BLOCKS);
    }

    /** True when no edit-free walk from {@code from} leaves {@link #enclosure(Cell)} (matches {@link RoutePlanner#enclosed()}). */
    public static boolean enclosed(ReachWorld world, Cell from, int maxDrop) {
        return until(world, from, maxDrop, LIMIT, c -> pastEnclosure(from, c)).found() == null;
    }

    /** The cell the flood stopped at; null when none was accepted. */
    public Cell found() { return found; }

    public Cell from() { return from; }

    /** The cost of every cell walked to, in cell order. */
    public Map<Cell, Integer> costs() {
        walk(null);
        if (costs == null) costs = Collections.unmodifiableMap(new TreeMap<>(cost));
        return costs;
    }

    /** The walks from {@code from} to every cell inside {@code within} they come to; null when those are more than {@code limit}. */
    public static WalkFlood inside(ReachWorld world, Cell from, Box within, int maxDrop, int limit) {
        WalkFlood flood = new WalkFlood(world, from, maxDrop, limit, NOWHERE, c -> 0, c -> !within.contains(c));
        return flood.limited() ? null : flood;
    }

    /** The cost of the walk to a cell; -1 when the flood did not reach it. */
    public int cost(Cell cell) {
        walk(cell);
        return cost.getOrDefault(cell, -1);
    }

    /** The cells the feet pass, the start and {@code cell} included; null when the flood did not reach it. */
    public List<Cell> route(Cell cell) {
        if (cost(cell) < 0) return null;
        var route = new LinkedList<Cell>();
        for (Cell at = cell; at != null; at = parents.get(at)) route.addFirst(at);
        return List.copyOf(route);
    }

    /** What it costs to go from one cell back to where the walks to the two part, and from there to the other; -1 when the flood did not reach both. */
    public int joined(Cell a, Cell b) {
        if (cost(a) < 0 || cost(b) < 0) return -1;
        Cell p = a, q = b;
        while (!p.equals(q)) {
            if (cost.get(p) >= cost.get(q)) p = parents.get(p);
            else q = parents.get(q);
            if (p == null || q == null) return -1;
        }
        return cost.get(a) + cost.get(b) - 2 * cost.get(p);
    }

    /**
     * A short walk from one cell of the flood to another, both included, over cells of the flood only; null when one of them is
     * none of its cells or no walk leads there. The world is read only where a step goes up or down, so that on a flood of a
     * whole site this takes a few milliseconds where a search through the world takes a second.
     */
    public List<Cell> between(Cell a, Cell b) {
        walk(null);
        if (!cost.containsKey(a) || !cost.containsKey(b)) return null;
        Map<Cell, Integer> sofar = new HashMap<>(Map.of(a, 0));
        Map<Cell, Cell> back = new HashMap<>();
        Set<Cell> done = new HashSet<>();
        var open = new PriorityQueue<Node>(Comparator.comparingInt(Node::rank).thenComparing(Node::cell));
        open.add(new Node(0, apart(a, b), a));
        while (!open.isEmpty()) {
            Node top = open.poll();
            Cell at = top.cell();
            if (at.equals(b)) {
                var route = new LinkedList<Cell>();
                for (Cell c = b; c != null; c = back.get(c)) route.addFirst(c);
                return List.copyOf(route);
            }
            if (!done.add(at)) continue;
            for (int[] step : STEPS) {
                for (int dy = 1; dy >= -maxDrop; dy--) {
                    Cell node = at.offset(step[0], dy, step[1]);
                    if (!cost.containsKey(node) || dy > 0 && !stepsUp(world, at, node) || dy == 0 && !room(world, at, node)) continue;
                    if (dy < 0 && !(falls(world, node, at.y()) && room(world, at, node))) break;
                    reach(at, node, top.cost() + (dy > 0 ? STEP_UP : STEP_LEVEL), b, sofar, back, open);
                    break;
                }
            }
            // two stands one over the other: in scaffolding, or in water
            Cell up = at.offset(0, 1, 0), down = at.offset(0, -1, 0);
            if (cost.containsKey(up)) reach(at, up, top.cost() + CLIMB, b, sofar, back, open);
            if (cost.containsKey(down)) reach(at, down, top.cost() + DESCEND, b, sofar, back, open);
        }
        return null;
    }

    private static void reach(Cell from, Cell to, int cost, Cell goal, Map<Cell, Integer> sofar, Map<Cell, Cell> back, PriorityQueue<Node> open) {
        Integer before = sofar.get(to);
        if (before != null && before <= cost) return;
        sofar.put(to, cost);
        back.put(to, from);
        open.add(new Node(cost, cost + apart(to, goal), to));
    }

    private static int apart(Cell a, Cell b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z());
    }

    /**
     * Goes on from where its limit stopped it, up to {@code cells} known in all, and again only as far as it is asked
     * about. On a large site one flood that goes on is cheaper than a search back from each far stand: a decision asks
     * for a dozen of them, and each of those searches crossed the same ground.
     */
    void further(int cells) {
        walk(null);
        if (!limited || cells <= limit || until != NOWHERE) return;
        limit = cells;
        over = false;
        limited = false;
        costs = null;
    }

    /** The limit stopped the flood before it ran out of cells: one it did not reach may still be walkable. */
    public boolean limited() {
        walk(null);
        return limited;
    }

    private void expand(Node top) {
        Cell at = top.cell();
        for (int[] step : STEPS) {
            // The first passable cell going down from one up: a body steps onto the nearest floor, not past it.
            for (int dy = 1; dy >= -maxDrop; dy--) {
                Cell node = at.offset(step[0], dy, step[1]);
                if (!passable(world, node)) continue;
                if (dy > 0 && !stepsUp(world, at, node) || dy == 0 && !(leaps(world, at, node) && room(world, at, node))) continue;
                if (dy < 0 && !(falls(world, node, at.y()) && room(world, at, node))) break;
                relax(at, node, top.cost() + (dy > 0 ? STEP_UP : STEP_LEVEL));
                break;
            }
        }
        if (world.isFlying()) flyMoves(at, top.cost());
        scaffoldMoves(at, top.cost());
        swimMoves(at, top.cost());
    }

    /** A flyer moves one cell along any axis through open air, as a step on level ground costs. */
    private void flyMoves(Cell at, int sofar) {
        for (int[] d : new int[][] {{0, 1, 0}, {0, -1, 0}}) {
            Cell node = at.offset(d[0], d[1], d[2]);
            if (world.standable(node)) relax(at, node, sofar + STEP_LEVEL);
        }
        for (int[] step : STEPS) {
            Cell node = at.offset(step[0], 0, step[1]);
            if (world.standable(node)) relax(at, node, sofar + STEP_LEVEL);
        }
    }

    /** Only already-wet cells swim outward; a dry flood never enters water or wastes budget in ponds. */
    private void swimMoves(Cell at, int sofar) {
        if (passable(world, at) || !world.swimmable(at)) return;
        Cell up = at.offset(0, 1, 0), down = at.offset(0, -1, 0);
        String state = world.state(at);
        boolean onSurface = state != null && world.blocks().fluid(state) == BlockTable.Fluid.NONE;
        if (world.swimmable(up) || passable(world, up)) relax(at, up, sofar + SWIM_UP);
        int sideCost = onSurface ? SWIM_SURFACE : SWIM_LEVEL;
        for (int[] step : STEPS) {
            Cell side = at.offset(step[0], 0, step[1]);
            if (world.swimmable(side)) {
                relax(at, side, sofar + sideCost);
            } else if (passable(world, side)) {
                relax(at, side, sofar + SWIM_EXIT);
            }
            if (!onSurface && world.clear(at, at.y() + 1.0, at.y() + 2.0)) {
                Cell bank = at.offset(step[0], 1, step[1]);
                if (passable(world, bank)) relax(at, bank, sofar + SWIM_EXIT);
            }
        }
        if (world.swimmable(down)) relax(at, down, sofar + SWIM_DOWN);
    }

    /** Up and down inside a scaffolding column; the cell over its top is a stance of its own. */
    private void scaffoldMoves(Cell at, int sofar) {
        Cell up = at.offset(0, 1, 0), down = at.offset(0, -1, 0);
        boolean inside = Stands.isScaffolding(world.state(at));
        if (inside && passable(world, up)) relax(at, up, sofar + CLIMB);
        // not out of the bottom of a hanging one: its plate holds a sneaking body too (ScaffoldingBlock.getCollisionShape)
        if (Stands.isScaffolding(world.state(down)) && passable(world, down)) relax(at, down, sofar + DESCEND);
    }

    /** Where the feet are in {@code at}: its floor, or the bottom of the cell for a start that has none (in scaffolding, in water). */
    static double feet(ReachWorld world, Cell at) {
        double floor = world.floor(at);
        return Double.isFinite(floor) ? floor : at.y();
    }

    /** A step up from {@code at} onto {@code node}: the jump clears and the new floor is at most a block over the old. */
    static boolean stepsUp(ReachWorld world, Cell at, Cell node) {
        return open(world, at, node) && rises(world, at, node) && rim(world, node) <= feet(world, at) + 1 + 1e-6 && leaps(world, at, node);
    }

    /** What the feet have to get over to stand in {@code node}: its floor, or the rim round it where that is higher (a hopper). */
    private static double rim(ReachWorld world, Cell node) {
        double floor = world.floor(node), rim = floor;
        if (floor > node.y()) for (Box3 b : world.collision(node)) rim = Math.max(rim, node.y() + b.maxY());
        return rim;
    }

    /** On honey a jump lifts the body a quarter of a block: from there it gets up no more than a walk does (RoutePlanner.stepClear). */
    static boolean leaps(ReachWorld world, Cell at, Cell node) {
        double feet = feet(world, at);
        if (!(world.floor(node) - feet > STEP)) return true;
        return !HONEY.equals(name(world, at)) && !HONEY.equals(name(world, new Cell(at.x(), (int) Math.floor(feet - 0.5), at.z())));
    }

    /**
     * The room over the head that a step between floors of another height takes, a slab's and a full block's say: up, over where the body steps
     * from; down, over where it goes, which it gets to with its head still as high as it was.
     */
    static boolean room(ReachWorld world, Cell at, Cell node) {
        if (!open(world, at, node) || !overTheRim(world, at, node)) return false;
        double feet = feet(world, at), to = feet(world, node);
        if (to > node.y() && !overTheRim(world, node, at)) return false; // no route goes into a bowl there is none out of (RoutePlanner.trap)
        if (to > feet) return node.y() > at.y() || world.clear(at, feet + 1.8, to + 1.8);
        double over = Math.max(to, at.y());
        return !(feet > over) || world.clear(node, over + 1.8, feet + 1.8);
    }

    /** Out of a cauldron or a composter a body jumps onto the rim, a block up, and goes down from there: it takes that much room on both sides. */
    private static boolean overTheRim(ReachWorld world, Cell at, Cell node) {
        if (!bowl(name(world, at))) return true;
        return world.clear(at, at.y() + 1.8, at.y() + 2.8) && world.clear(node, at.y() + 1, at.y() + 2.8);
    }

    private static boolean bowl(String name) {
        return name != null && (name.endsWith("cauldron") || name.equals("minecraft:composter"));
    }

    /** No open trapdoor stands upright between the two cells: that is thin enough to leave room to stand on either side of it. */
    private static boolean open(ReachWorld world, Cell at, Cell node) {
        double bottom = Math.max(feet(world, at), feet(world, node));
        for (int y = (int) Math.floor(bottom); y < bottom + 1.8; y++) {
            if (upright(world, new Cell(at.x(), y, at.z())) || upright(world, new Cell(node.x(), y, node.z()))) {
                return world.clear((at.x() + node.x() + 1) / 2.0, (at.z() + node.z() + 1) / 2.0, bottom, bottom + 1.8);
            }
        }
        return true;
    }

    private static boolean upright(ReachWorld world, Cell c) {
        String state = world.state(c);
        return state != null && state.contains("_trapdoor[") && state.contains("open=true");
    }

    private static String name(ReachWorld world, Cell c) {
        String state = world.state(c);
        return state == null ? null : BlockState.name(state);
    }

    /** A body that steps off a floor at {@code fromY} gets down to {@code node}: nothing in the column between stops it. */
    static boolean falls(ReachWorld world, Cell node, int fromY) {
        return world.clear(node, node.y() + 1, fromY + 1.8);
    }

    /** A body goes from {@code at} up onto {@code node}: a jump lifts its head 1.2, a climb in scaffolding 1 (RoutePlanner.stepClear). */
    static boolean rises(ReachWorld world, Cell at, Cell node) {
        double top = at.y() + (Stands.isScaffolding(world.state(at)) ? 2.8 : 3.0);
        return world.clear(at, at.y() + 1.8, top) && world.clear(node, at.y() + 2.8, top);
    }

    private void relax(Cell parent, Cell node, int sofar) {
        if (known.test(node)) return;
        Integer before = cost.get(node);
        if (before != null && sofar > before) return;
        if (before != null && sofar == before) {
            // Of two walks that cost the same, the one up its own column: the body climbs where it already is
            // instead of crossing from a column beside it.
            if (rank(parent, node) < rank(parents.get(node), node)) parents.put(node, parent);
            return;
        }
        cost.put(node, sofar);
        parents.put(node, parent);
        heap.add(new Node(sofar, sofar + left.applyAsInt(node), node));
    }

    /** A climb, then a descent, then a step from the side. */
    private static int rank(Cell parent, Cell node) {
        if (parent.x() != node.x() || parent.z() != node.z()) return 2;
        return parent.y() < node.y() ? 0 : 1;
    }

    /** The feet may be in {@code node}: a stand, a floor partway up the cell (a roof of slabs), or a door opened on the way. */
    static boolean passable(ReachWorld world, Cell node) {
        if (DoorSwitches.shut(world.state(node))) return opened(world, node);
        return world.walkable(node) || doorOverAFloor(world, node);
    }

    /**
     * Only a redstone signal opens an iron door: it is a way through where the body has a switch for it. Its panel is
     * thin enough to stand beside, so the geometry alone would offer the cell and walk through the panel.
     */
    private static boolean opened(ReachWorld world, Cell node) {
        return "lower".equals(BlockState.property(world.state(node), "half")) && !world.collision(node.offset(0, -1, 0)).isEmpty()
            && !DoorSwitches.of(world, node).isEmpty();
    }

    /**
     * A wooden door or fence gate is opened on the way; one over no floor is a hole, and the upper half of a door
     * stands over a door. Iron doors need a redstone signal.
     */
    private static boolean doorOverAFloor(ReachWorld world, Cell node) {
        String state = world.state(node);
        if (state == null) return false;
        String name = BlockState.name(state);
        boolean door = (name.endsWith("_door") && !name.endsWith("iron_door")) || name.endsWith("_fence_gate");
        if (!door) return false;
        String head = name(world, node.offset(0, 1, 0)); // a door is as high as the body; over a gate there has to be room
        if (name.endsWith("_fence_gate") && !(head != null && head.endsWith("_fence_gate")) && !world.clear(node, node.y() + 1, node.y() + 1.8)) return false;
        Cell under = node.offset(0, -1, 0);
        String below = world.state(under);
        return below != null && !BlockState.name(below).equals(name) && (!world.collision(under).isEmpty() || Stands.isScaffolding(below));
    }

    private record Node(int cost, int rank, Cell cell) {}
}
