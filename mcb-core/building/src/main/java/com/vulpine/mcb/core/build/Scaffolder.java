package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.build.scaffold.ScaffoldGame;
import com.vulpine.mcb.core.build.scaffold.TowerReach;
import com.vulpine.mcb.core.build.scaffold.Towers;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Works out the scaffolding for a task no standing spot reaches (Python's {@code _tower}): a bridge off
 * the top of scaffolding that already stands when that is no longer than a new tower, else a tower in a
 * column within 3 blocks of the cell, whose top is checked with the same reach question the workers ask, else a
 * column at the edge of the floor the cell is worked from, else a tower 4 blocks out (a chimney whose near columns
 * are all roof), else a column up onto the floor a tower stands on and the tower above it (a chain over an annex
 * roof: run 20261207T102309873028Z). All of it must be
 * where a body can walk to: the shortest tower for a chimney stands on the roof ridge, and nobody gets up there
 * without the column. The cells go to {@link ScaffoldPlans} claimed
 * by the planner. Only scaffolding is climbed: a column of dirt needs the navigator's pillar steps, which stay
 * inside the navigator.
 */
final class Scaffolder {
    /** Bridge candidates tried per plan: each searches outward from the stance for scaffolding. */
    private static final int MAX_BRIDGE_TRIES = 60;
    /** Horizontal and vertical room around a cell in which a body could stand to reach it. */
    private static final int AROUND = 4, BELOW = 6, ABOVE = 3;
    private static final double NEAR2 = (Zones.WORK_REACH + 1.5) * (Zones.WORK_REACH + 1.5);
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private final Crew crew;
    private final BuildTask target;
    private final Cell pos;
    private final WorkReach reach;
    private final WorldView world;
    private final BlockFacts facts;
    private final Set<Cell> reserved;
    private final WorkReach.Ways ways;
    private final Predicate<Cell> also;
    private final long tick;

    private Scaffolder(Crew crew, BuildTask target, WorkReach reach, WorldView world, Cell feet, Predicate<Cell> also, long tick) {
        this.crew = crew;
        this.target = target;
        this.pos = target.cell();
        this.reach = reach;
        this.world = world;
        this.facts = crew.board.facts();
        this.reserved = crew.reserved();
        this.ways = reach.ways(feet);
        this.also = also;
        this.tick = tick;
    }

    /**
     * True when a plan for {@code target} was registered for {@code self} (its cells claimed); {@code mine} says
     * whether the body, with its feet in {@code feet}, could begin with that cell from where it is.
     */
    static boolean plan(Crew crew, String self, Cell feet, BuildTask target, Inventory inv, Predicate<Cell> mine, long tick) {
        List<Cell> cells = cells(crew, target, crew.reach(), crew.board.world(), feet, c -> true, tick);
        if (!cells.isEmpty() && mine.test(cells.getFirst())) {
            boolean down = target.kind() == BuildTask.Kind.BREAK;
            if (obtainable(crew, inv, cells.size())) {
                return register(crew, down ? ScaffoldPlans.Plan.down(self, target.cell(), cells) : ScaffoldPlans.Plan.reach(self, target.cell(), cells), tick);
            }
            lacks(crew, cells.size());
            crew.openings.inReach(target.cell());
        }
        crew.scaffolding.settle(target.cell(), self); // nothing to put up or nothing to put it up with: ask again only after a change
        return false;
    }

    /**
     * The scaffolding for {@code target} by these answers, from the top of which {@code also} holds too; empty when
     * there is none.
     */
    static List<Cell> cells(Crew crew, BuildTask target, WorkReach reach, WorldView world, Cell feet, Predicate<Cell> also, long tick) {
        return new Scaffolder(crew, target, reach, world, feet, also, tick).cells();
    }

    /** {@code n} blocks of scaffolding would do, and nobody can get hold of as many. */
    static void lacks(Crew crew, int n) {
        crew.scaffolding.lacks(ScaffoldPlans.ITEM, n - most(crew));
    }

    /** Claims the plan's cells for its owner and takes it on; false when somebody else holds one of them. */
    static boolean register(Crew crew, ScaffoldPlans.Plan plan, long tick) {
        List<ClaimKey> got = new ArrayList<>();
        for (Cell c : plan.cells()) {
            ClaimKey k = ClaimKey.cell(c);
            if (crew.claims().claim(k, plan.owner(), tick)) {
                got.add(k);
            } else {
                for (ClaimKey g : got) crew.claims().release(g, plan.owner()); // someone holds a cell of it
                return false;
            }
        }
        crew.scaffolding.add(plan);
        return true;
    }

    private List<Cell> cells() {
        // what hangs on scaffolding is no place to take scaffolding down from
        List<Cell> bridge = target.kind() == BuildTask.Kind.BREAK ? List.of() : bridge();
        if (bridge.size() == 1) return bridge;
        List<Cell> tower = Towers.towerCells(pos, world, facts, reserved, true, true, walked(), false);
        if (tower.isEmpty()) tower = wayIn();
        if (tower.isEmpty()) tower = Towers.farTowerCells(pos, world, facts, reserved, true, walked());
        if (tower.isEmpty()) tower = wayUp();
        return !bridge.isEmpty() && (tower.isEmpty() || bridge.size() <= tower.size()) ? bridge : tower;
    }

    /** Where a body could stand in the air to do the task: room for feet and head, in reach and sight. */
    private List<Cell> nodes() {
        List<Cell> out = new ArrayList<>();
        for (int dy = -BELOW; dy <= ABOVE; dy++) {
            for (int dx = -AROUND; dx <= AROUND; dx++) {
                for (int dz = -AROUND; dz <= AROUND; dz++) {
                    Cell feet = pos.offset(dx, dy, dz);
                    double ey = pos.y() + 0.5 - (feet.y() + 1.62);
                    if (dx * dx + dz * dz + ey * ey > NEAR2) continue;
                    if (!room(feet) || !serves(feet)) continue;
                    out.add(feet);
                }
            }
        }
        out.sort(Comparator.comparingLong((Cell c) -> c.distanceSquared(pos)).thenComparing(Comparator.naturalOrder()));
        return out;
    }

    private boolean serves(Cell feet) {
        return reach.check(feet, target) == null && also.test(feet);
    }

    private boolean room(Cell feet) {
        Cell head = feet.offset(0, 1, 0);
        return !reserved.contains(feet) && !reserved.contains(head) && clear(feet) && clear(head);
    }

    private boolean clear(Cell c) {
        String s = world.state(c);
        return s != null && !States.isSolid(s, facts) && !States.FLUIDS.contains(States.parse(s).name());
    }

    /** The shortest bridge to a stance in the air, off scaffolding that stands at the stance's floor level; empty if none. */
    private List<Cell> bridge() {
        Map<Integer, List<Cell>> byLevel = new HashMap<>();
        for (Cell s : crew.board.scaffolds().keySet()) byLevel.computeIfAbsent(s.y(), y -> new ArrayList<>()).add(s);
        if (byLevel.isEmpty()) return List.of();
        List<Cell> best = List.of();
        Set<Cell> closed = new HashSet<>(reserved);
        closed.addAll(crew.deferrals.active(tick)); // a scaffold nobody could put there: not again until something changes
        int tries = 0;
        for (Cell node : nodes()) {
            Cell floor = node.offset(0, -1, 0);
            if (!standingNear(byLevel.get(floor.y()), floor) || tries++ >= MAX_BRIDGE_TRIES) continue;
            List<Cell> cells = Towers.bridgeCells(floor, world, facts, closed);
            if (cells.isEmpty() || !best.isEmpty() && cells.size() >= best.size() || !ways.to(node, cells)) continue;
            best = cells;
            if (best.size() == 1) break;
        }
        return best;
    }

    /** A bridge runs at most six cells out from scaffolding at its own level. */
    private static boolean standingNear(List<Cell> level, Cell floor) {
        if (level == null) return false;
        for (Cell s : level) {
            if (Math.abs(s.x() - floor.x()) + Math.abs(s.z() - floor.z()) <= ScaffoldGame.UNSTABLE) return true;
        }
        return false;
    }

    /** A tower a body walks to the top of that serves the task. */
    private TowerReach walked() {
        return (foot, cells) -> open(cells) && serves(foot) && ways.to(foot, cells) ? 2 : 0;
    }

    /** The shortest tower that serves the task: beside the cell, else just beyond. */
    private List<Cell> tower(TowerReach reaches) {
        List<Cell> near = Towers.towerCells(pos, world, facts, reserved, true, true, reaches, false);
        return near.isEmpty() ? Towers.farTowerCells(pos, world, facts, reserved, true, reaches) : near;
    }

    /**
     * Only a tower on a floor no walk leads to serves the task (a flat roof): the shortest column at that floor's
     * edge, from the top of which a body steps onto it, and then the tower. Empty when either is missing.
     */
    private List<Cell> wayUp() {
        List<Cell> tower = tower((foot, cells) -> open(cells) && serves(foot) ? 2 : 0);
        if (tower.isEmpty()) return List.of();
        List<Cell> column = wayOnto(ways.before(List.of(tower.getFirst())));
        if (column.isEmpty() || column.stream().anyMatch(tower::contains)) return List.of();
        List<Cell> out = new ArrayList<>(column);
        out.addAll(tower);
        return ways.to(tower.getLast().offset(0, 1, 0), out) ? out : List.of();
    }

    /** None of the cells is set aside: one nobody could put a scaffold in is no candidate until something changes. */
    private boolean open(List<Cell> cells) {
        return cells.stream().noneMatch(c -> crew.deferrals.deferred(c, tick));
    }

    /**
     * There is a floor the cell can be worked from and no walk leads to it (a roof ridge): the shortest column at its
     * edge, from the top of which a body steps onto it.
     */
    private List<Cell> wayIn() {
        return wayOnto(ways.into(target));
    }

    /** The shortest column at the edge of {@code floor} from the top of which a body steps onto it; empty if none. */
    private List<Cell> wayOnto(Set<Cell> floor) {
        Set<Cell> tops = new TreeSet<>();
        for (Cell c : floor) {
            for (int[] d : SIDES) for (int dy = -1; dy <= ReachWork.MAX_DROP; dy++) tops.add(c.offset(d[0], dy, d[1]));
        }
        tops.removeAll(floor);
        List<List<Cell>> columns = new ArrayList<>();
        for (Cell top : tops) {
            List<Cell> column = Towers.column(top, world, facts, reserved);
            if (!column.isEmpty() && open(column)) columns.add(column);
        }
        columns.sort(Comparator.<List<Cell>>comparingInt(List::size).thenComparingLong(c -> c.getLast().distanceSquared(pos))
            .thenComparing(List::getFirst));
        for (List<Cell> column : columns) {
            Cell top = column.getLast().offset(0, 1, 0);
            if (ways.to(top, column) && floor.stream().anyMatch(c -> beside(top, c) && ways.to(c, column))) return column;
        }
        return List.of();
    }

    private static boolean beside(Cell top, Cell c) {
        return Math.abs(top.x() - c.x()) + Math.abs(top.z() - c.z()) == 1 && top.y() >= c.y() - 1 && top.y() <= c.y() + ReachWork.MAX_DROP;
    }

    /** The body carries, or the chests are known to hold, the scaffolding for {@code n} blocks (an unopened chest may hold it). */
    static boolean obtainable(Crew crew, Inventory inv, int n) {
        return has(crew, inv, ScaffoldPlans.ITEM, n);
    }

    static boolean has(Crew crew, Inventory inv, String item, int n) {
        SupplyLedger ledger = crew.ledger();
        int have = inv.count(item);
        if (have >= n) return true;
        boolean allSeen = ledger.containers().stream().allMatch(CrewStock.Container::known);
        return !allSeen || have + ledger.stored().getOrDefault(item, 0) >= n;
    }

    /** The most scaffolding any one of the bodies could have in hand. */
    private static int most(Crew crew) {
        int held = crew.members().values().stream().mapToInt(b -> b.inventory().count(ScaffoldPlans.ITEM)).max().orElse(0);
        return held + crew.ledger().stored().getOrDefault(ScaffoldPlans.ITEM, 0);
    }
}
