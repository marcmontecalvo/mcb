package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.build.scaffold.ScaffoldGame;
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
import java.util.function.Predicate;

/**
 * Works out the scaffolding for a task no standing spot reaches (Python's {@code _tower}): a bridge off
 * the top of scaffolding that already stands when that is no longer than a new tower, else a tower in a
 * column beside the cell, whose top is checked with the same reach question the workers ask. The cells
 * go to {@link ScaffoldPlans} claimed by the planner. Only scaffolding is climbed: a column of dirt needs
 * the navigator's pillar steps, which stay inside the navigator.
 */
final class Scaffolder {
    /** Bridge candidates tried per plan: each searches outward from the stance for scaffolding. */
    private static final int MAX_BRIDGE_TRIES = 60;
    /** Horizontal and vertical room around a cell in which a body could stand to reach it. */
    private static final int AROUND = 4, BELOW = 6, ABOVE = 3;
    private static final double NEAR2 = (Zones.WORK_REACH + 1.5) * (Zones.WORK_REACH + 1.5);

    private Scaffolder() {}

    /**
     * True when a plan for {@code target} was registered for {@code self} (its cells claimed); {@code mine} says
     * whether the body could begin with that cell from where it is.
     */
    static boolean plan(Crew crew, String self, BuildTask target, Inventory inv, Predicate<Cell> mine, long tick) {
        Cell pos = target.cell();
        List<Cell> nodes = nodes(crew, target);
        List<Cell> bridge = bridge(crew, pos, nodes, tick);
        List<Cell> tower = bridge.size() == 1 ? List.of() : tower(crew, target, nodes, tick);
        boolean useBridge = !bridge.isEmpty() && (tower.isEmpty() || bridge.size() <= tower.size());
        List<Cell> cells = useBridge ? bridge : tower;
        if (cells.isEmpty() || !obtainable(crew, inv, cells.size()) || !mine.test(cells.getFirst())) {
            crew.scaffolding.settle(pos, self); // nothing to put up or nothing to put it up with: ask again only after a change
            return false;
        }
        return register(crew, new ScaffoldPlans.Plan(self, pos, cells, useBridge, false), tick);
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

    /** Where a body could stand in the air to do the task: room for feet and head, in reach and sight. */
    private static List<Cell> nodes(Crew crew, BuildTask target) {
        WorldView world = crew.board.world();
        BlockFacts facts = crew.board.facts();
        Set<Cell> reserved = crew.reserved();
        Cell pos = target.cell();
        List<Cell> out = new ArrayList<>();
        for (int dy = -BELOW; dy <= ABOVE; dy++) {
            for (int dx = -AROUND; dx <= AROUND; dx++) {
                for (int dz = -AROUND; dz <= AROUND; dz++) {
                    Cell feet = pos.offset(dx, dy, dz);
                    double ey = pos.y() + 0.5 - (feet.y() + 1.62);
                    if (dx * dx + dz * dz + ey * ey > NEAR2) continue;
                    if (!room(feet, world, facts, reserved) || crew.reach().check(feet, target) != null) continue;
                    out.add(feet);
                }
            }
        }
        out.sort(Comparator.comparingLong((Cell c) -> c.distanceSquared(pos)).thenComparing(Comparator.naturalOrder()));
        return out;
    }

    private static boolean room(Cell feet, WorldView world, BlockFacts facts, Set<Cell> reserved) {
        Cell head = feet.offset(0, 1, 0);
        return !reserved.contains(feet) && !reserved.contains(head) && clear(feet, world, facts) && clear(head, world, facts);
    }

    private static boolean clear(Cell c, WorldView world, BlockFacts facts) {
        String s = world.state(c);
        return s != null && !States.isSolid(s, facts) && !States.FLUIDS.contains(States.parse(s).name());
    }

    /** The shortest bridge to a stance in the air, off scaffolding that stands at the stance's floor level; empty if none. */
    private static List<Cell> bridge(Crew crew, Cell pos, List<Cell> nodes, long tick) {
        Map<Integer, List<Cell>> byLevel = new HashMap<>();
        for (Cell s : crew.board.scaffolds().keySet()) byLevel.computeIfAbsent(s.y(), y -> new ArrayList<>()).add(s);
        if (byLevel.isEmpty()) return List.of();
        WorldView world = crew.board.world();
        BlockFacts facts = crew.board.facts();
        List<Cell> best = List.of();
        Set<Cell> closed = new HashSet<>(crew.reserved());
        closed.addAll(crew.deferrals.active(tick)); // a scaffold nobody could put there: not again until something changes
        int tries = 0;
        for (Cell node : nodes) {
            Cell floor = node.offset(0, -1, 0);
            if (!standingNear(byLevel.get(floor.y()), floor) || tries++ >= MAX_BRIDGE_TRIES) continue;
            List<Cell> cells = Towers.bridgeCells(floor, world, facts, closed);
            if (!cells.isEmpty() && (best.isEmpty() || cells.size() < best.size())) {
                best = cells;
                if (best.size() == 1) break;
            }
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

    /** A column one of whose cells is set aside is no candidate: a tower on top of the wall has to be begun from the top of the wall. */
    private static List<Cell> tower(Crew crew, BuildTask target, List<Cell> nodes, long tick) {
        Cell pos = target.cell();
        boolean lift = nodes.stream().anyMatch(n -> n.y() >= pos.y());
        return Towers.towerCells(pos, crew.board.world(), crew.board.facts(), crew.reserved(), true, true,
            (foot, cells) -> cells.stream().noneMatch(c -> crew.deferrals.deferred(c, tick)) && crew.reach().check(foot, target) == null ? 2 : 0,
            lift);
    }

    /** The body carries, or the chests are known to hold, the scaffolding for {@code n} blocks (an unopened chest may hold it). */
    static boolean obtainable(Crew crew, Inventory inv, int n) {
        SupplyLedger ledger = crew.ledger();
        int have = inv.count(ScaffoldPlans.ITEM);
        if (have >= n) return true;
        boolean allSeen = ledger.containers().stream().allMatch(CrewStock.Container::known);
        return !allSeen || have + ledger.stored().getOrDefault(ScaffoldPlans.ITEM, 0) >= n;
    }
}
