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
import com.vulpine.mcb.core.world.FixedCells;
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
 * by the planner. With no scaffolding to be had the body goes up on a pillar of plain blocks instead ({@link Pillars}).
 */
final class Scaffolder {
    /** Bridge candidates tried per plan: each searches outward from the stance for scaffolding. */
    private static final int MAX_BRIDGE_TRIES = 60;
    /** Horizontal and vertical room around a cell in which a body could stand to reach it. */
    private static final int AROUND = 4, BELOW = 6, ABOVE = 3;
    private static final double NEAR2 = (Zones.WORK_REACH + 1.5) * (Zones.WORK_REACH + 1.5);
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /** {@link #score} of a stance that does the task from off its centre too ({@link TowerReach}). */
    private static final int SOUND = 2;

    private record Choice(List<Cell> cells, int score) {
        static final Choice NONE = new Choice(List.of(), 0);
    }

    /**
     * Columns onto one floor that are tried on a wide site: each takes searches of its own, and round a floor of the live tower
     * there were enough of them to hold the server for 89 seconds, for one block (December 30).
     */
    static final int COLUMNS = 8;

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
        this.reserved = crew.phase() == Phase.SITE ? crew.guarded() : crew.reserved();
        this.ways = reach.ways(feet);
        this.also = also;
        this.tick = tick;
    }

    /**
     * True when a plan for {@code target} was registered for {@code self} (its cells claimed); {@code mine} says
     * whether the body, with its feet in {@code feet}, could begin with that cell from where it is. One that is
     * {@code marooned} has no idle towers taken down for it: it would not get to them, nor to what falls.
     */
    static boolean plan(Crew crew, String self, Cell feet, BuildTask target, Inventory inv, Predicate<Cell> mine, boolean marooned, long tick) {
        List<Cell> cells = cells(crew, target, crew.reach(), crew.board.world(), feet, c -> true, tick);
        if (!cells.isEmpty() && mine.test(cells.getFirst())) {
            if (obtainable(crew, inv, cells.size())) {
                return register(crew, new ScaffoldPlans.Plan(self, target.cell(), cells, ScaffoldPlans.Kind.standFor(crew, target),
                    ScaffoldPlans.ITEM, target.kind() == BuildTask.Kind.FILL), tick);
            }
            if (lyingAbout(crew, feet, tick) || crew.scaffolding.reclaiming()) return false; // some of it lies about or is on its way down: that first
            if (!marooned && crew.scaffolding.reclaim(crew, cells.getFirst(), target.cell(), cells.size() - inHand(crew, feet), tick)) return true;
            if (Pillars.plan(crew, self, feet, target, inv, tick)) return true;
            lacks(crew, cells.size());
            if (crew.phase() != Phase.SITE) crew.openings.inReach(target.cell());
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

    /**
     * The shortest tower near {@code pos} that a body with its feet in {@code feet} gets up, with its top in one of
     * {@code stands}; else the shortest column onto a floor from which it walks to one, such as the ledge something fell on.
     */
    static List<Cell> beside(Crew crew, Cell feet, Cell pos, Set<Cell> stands, long tick) {
        Scaffolder s = new Scaffolder(crew, Openings.breaking(pos), crew.reach(), crew.board.world(), feet, stands::contains, tick);
        List<Cell> tower = Towers.towerCells(pos, s.world, s.facts, s.reserved, true, true,
            (foot, cells) -> stands.contains(foot) && s.open(cells) && s.ways.to(foot, cells) ? SOUND : 0, false);
        if (!tower.isEmpty()) return tower;
        List<Cell> floors = stands.stream().filter(c -> s.reach.world().standable(c)).toList();
        return floors.isEmpty() ? List.of() : s.wayOnto(s.ways.before(floors));
    }

    /**
     * The pillar of plain blocks for {@code target}: a column a body with its feet in {@code feet} walks to the foot of,
     * and does the task from the top of. Empty when there is none.
     */
    static List<Cell> solid(Crew crew, BuildTask target, Cell feet, long tick) {
        Scaffolder s = new Scaffolder(crew, target, crew.reach(), crew.board.world(), feet, c -> true, tick);
        Set<Cell> kept = crew.walkRules(tick).protectedCells(); // the walk up puts nothing there
        TowerReach up = (foot, cells) -> s.open(cells) && cells.stream().noneMatch(kept::contains) && s.ways.to(cells.getFirst(), List.of()) ? s.score(foot) : 0;
        Choice best = s.towerChoice(Towers.towerCells(s.pos, s.world, s.facts, s.reserved, true, false, up, false));
        if (best.score() < SOUND) best = better(best, s.towerChoice(Towers.farTowerCells(s.pos, s.world, s.facts, s.reserved, false, up)));
        if (best.score() < SOUND) best = better(best, s.towerChoice(Towers.highTowerCells(s.pos, s.world, s.facts, s.reserved, false, up)));
        return best.cells();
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
        crew.waysOutLeft.built(crew, plan);
        crew.ctx.hub().emit(crew.jobId, "job_tower", Map.of("body", plan.owner(), "for", plan.target().text(), "kind", plan.kind().name().toLowerCase(java.util.Locale.ROOT),
            "item", plan.item(), "foot", plan.cells().getFirst().text(), "blocks", plan.cells().size(),
            "scaffolding", most(crew), "chests_unread", crew.ledger().containers().stream().filter(c -> !c.known()).count()));
        return true;
    }

    private static Choice better(Choice a, Choice b) {
        if (a.score() == 0) return b;
        if (b.score() == 0) return a;
        if (b.score() != a.score()) return b.score() > a.score() ? b : a;
        return b.cells().size() < a.cells().size() ? b : a;
    }

    private Choice towerChoice(List<Cell> cells) {
        return cells.isEmpty() ? Choice.NONE : new Choice(cells, score(cells.getLast().offset(0, 1, 0)));
    }

    private List<Cell> cells() {
        // what hangs on scaffolding is no place to take scaffolding down from
        Choice bridge = target.kind() == BuildTask.Kind.BREAK && crew.board.scaffolds().containsKey(pos)
            ? Choice.NONE : bridge();
        if (bridge.score() == SOUND && bridge.cells().size() == 1) return bridge.cells();
        Choice best = towerChoice(Towers.towerCells(pos, world, facts, reserved, true, true, walked(), false));
        if (best.score() < SOUND) best = better(best, wayInChoice());
        if (best.score() < SOUND) best = better(best, towerChoice(Towers.farTowerCells(pos, world, facts, reserved, true, walked())));
        if (best.score() < SOUND) best = better(best, towerChoice(Towers.highTowerCells(pos, world, facts, reserved, true, walked())));
        if (best.score() < SOUND) best = better(best, towerChoice(wayUp()));
        if (crew.wide() && best.score() == 0 && bridge.score() == 0) return outrigger().cells();
        return better(bridge, best).cells();
    }

    /** 0: the task is not done from here; 1: from the centre only; {@link #SOUND}: from where a walk really ends. */
    private int score(Cell feet) {
        if (!serves(feet)) return 0;
        return reach.sound(feet, target) ? SOUND : 1;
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

    /**
     * The bridge to a stance in the air, off scaffolding that stands at the stance's floor level: to a sound stance
     * before any other, then the shortest.
     */
    private Choice bridge() {
        Map<Integer, List<Cell>> byLevel = new HashMap<>();
        for (Cell s : crew.board.scaffolds().keySet()) if (inRange(s)) byLevel.computeIfAbsent(s.y(), y -> new ArrayList<>()).add(s);
        if (byLevel.isEmpty()) return Choice.NONE;
        Choice best = Choice.NONE;
        // with the scaffolds nobody could put there: not again until something changes. No copy: a tower's drawing has 337,000 cells, and each copy
        // took the live server 30 ms (December 31)
        Set<Cell> closed = FixedCells.copyOf(reserved).but(Set.of(), crew.deferrals.active(tick));
        int tries = 0;
        for (Cell node : nodes()) {
            Cell floor = node.offset(0, -1, 0);
            if (!standingNear(byLevel.get(floor.y()), floor) || tries++ >= MAX_BRIDGE_TRIES) continue;
            List<Cell> cells = crew.wide() ? Towers.midwayBridge(floor, world, facts, closed) : Towers.bridgeCells(floor, world, facts, closed);
            if (cells.isEmpty()) continue;
            int score = score(node);
            boolean better = score > best.score() || score == best.score() && cells.size() < best.cells().size();
            if (!better || tried(cells) || !ways.to(node, cells)) continue;
            best = new Choice(cells, score);
            if (score == SOUND && cells.size() == 1) break;
        }
        return best;
    }

    /** The scaffolding out over an edge ({@link Towers#outrigger}) to a stance in the air: a sound one before any other, then the shortest. */
    private Choice outrigger() {
        Choice best = Choice.NONE;
        int walks = 0;
        for (Cell node : nodes()) {
            List<Cell> cells = Towers.outrigger(node.offset(0, -1, 0), world, facts, reserved);
            if (cells.isEmpty() || !open(cells)) continue;
            int score = score(node);
            if (score < best.score() || score == best.score() && cells.size() >= best.cells().size()) continue;
            if (walks++ >= COLUMNS) break;
            if (!ways.to(node, cells)) continue;
            best = new Choice(cells, score);
            if (score == SOUND && cells.size() == 2) break;
        }
        return best;
    }

    /** A bridge from it may end under some stance for the task. */
    private boolean inRange(Cell s) {
        int far = AROUND + ScaffoldGame.UNSTABLE;
        return s.y() >= pos.y() - BELOW - 1 && s.y() < pos.y() + ABOVE && Math.abs(s.x() - pos.x()) <= far && Math.abs(s.z() - pos.z()) <= far;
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
        return (foot, cells) -> {
            int score = open(cells) ? score(foot) : 0;
            return score > 0 && ways.to(foot, cells) ? score : 0;
        };
    }

    /** The shortest tower that serves the task: beside the cell, else just beyond; sound stands beat shorter unsound ones. */
    private List<Cell> tower(TowerReach reaches) {
        Choice near = towerChoice(Towers.towerCells(pos, world, facts, reserved, true, true, reaches, false));
        if (near.score() == SOUND) return near.cells();
        Choice best = better(near, towerChoice(Towers.farTowerCells(pos, world, facts, reserved, true, reaches)));
        if (best.score() == SOUND) return best.cells();
        return better(best, towerChoice(Towers.highTowerCells(pos, world, facts, reserved, true, reaches))).cells();
    }

    /**
     * Only a tower on a floor no walk leads to serves the task (a flat roof): the shortest column at that floor's
     * edge, from the top of which a body steps onto it, and then the tower. Empty when either is missing.
     */
    private List<Cell> wayUp() {
        List<Cell> tower = tower((foot, cells) -> open(cells) ? score(foot) : 0);
        if (tower.isEmpty()) return List.of();
        List<Cell> column = wayOnto(ways.before(List.of(tower.getFirst())));
        if (column.isEmpty() || column.stream().anyMatch(tower::contains)) return List.of();
        List<Cell> out = new ArrayList<>(column);
        out.addAll(tower);
        return !tried(out) && ways.to(tower.getLast().offset(0, 1, 0), out) ? out : List.of();
    }

    private boolean tried(List<Cell> cells) {
        return crew.scaffolding.tried(pos, cells) || crew.scaffolding.unstarted(pos, cells, crew.board.version());
    }

    /** None of the cells is set aside or already tried for this target: one nobody could put up or that failed is skipped. */
    private boolean open(List<Cell> cells) {
        return !tried(cells) && cells.stream().noneMatch(c -> crew.deferrals.deferred(c, tick));
    }

    /**
     * A column onto a floor that walks to a stand for the target: to a floor patch reaching a sound stand first,
     * else to one reaching an unsound stand (a disconnected sound patch never overrates an unsound column).
     */
    private Choice wayInChoice() {
        Set<Cell> floor = ways.into(target);
        if (floor.isEmpty()) return Choice.NONE;
        List<Cell> soundStands = new ArrayList<>();
        List<Cell> unsoundStands = new ArrayList<>();
        for (Cell c : floor) {
            int s = score(c);
            if (s == SOUND) soundStands.add(c);
            else if (s > 0) unsoundStands.add(c);
        }
        if (!soundStands.isEmpty()) {
            List<Cell> col = wayOnto(ways.before(soundStands));
            if (!col.isEmpty()) return new Choice(col, SOUND);
        }
        if (!unsoundStands.isEmpty()) {
            Set<Cell> unsoundFloor = soundStands.isEmpty() ? floor : ways.before(unsoundStands);
            List<Cell> col = wayOnto(unsoundFloor);
            if (!col.isEmpty()) return new Choice(col, 1);
        }
        return Choice.NONE;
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
        int left = columns.size();
        if (crew.wide()) { // those that stand where the crew's map leads to come first
            columns.sort(Comparator.comparing(c -> !crew.siteWalks.known(c.getFirst())));
            left = COLUMNS;
        }
        for (List<Cell> column : columns) {
            if (left-- <= 0) break;
            crew.scaffolding.columnTried();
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

    /** Blocks across the ground from which a teammate comes to put a tower up. */
    private static final int AT_HAND = 24;

    /**
     * The scaffolding there is for a tower at {@code feet}: a teammate that holds enough puts it up. On a wide site only one that is close by:
     * with 28 on one of ten bodies, floors away with work of its own, nothing was lacking for any of the others.
     */
    static int inHand(Crew crew, Cell feet) {
        if (!crew.wide()) return most(crew);
        int held = crew.members().values().stream().filter(b -> !Trips.far(feet, b.pose().cell()) && Scout.flat(feet, b.pose().cell()) <= AT_HAND)
            .mapToInt(b -> b.inventory().count(ScaffoldPlans.ITEM)).max().orElse(0);
        return held + crew.ledger().stored().getOrDefault(ScaffoldPlans.ITEM, 0);
    }

    /** Some that a body at {@code feet} will have lies about or is still falling. */
    static boolean lyingAbout(Crew crew, Cell feet, long tick) {
        return crew.wide() ? crew.fallen.scaffoldsRound(feet, tick) : crew.fallen.open(tick);
    }

    /** The most scaffolding any one of the bodies could have in hand. */
    static int most(Crew crew) {
        int held = crew.members().values().stream().mapToInt(b -> b.inventory().count(ScaffoldPlans.ITEM)).max().orElse(0);
        return held + crew.ledger().stored().getOrDefault(ScaffoldPlans.ITEM, 0);
    }
}
