package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.order.Fallback;
import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.order.Plan;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.build.scaffold.Cleanup;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A new tower is short of scaffolding: idle towers that have it come down first (Python's {@code _reclaim}), so that one
 * stack goes round the house with the work instead of standing where it was first put up. Only as many as the new tower
 * lacks, the cheapest first, and only when they do make up what it lacks; whole structures, since what hangs on a
 * broken foot falls with it.
 */
final class Reclaim {
    /** A climb goes at the scaffolding limit, 0.12 blocks a tick up and 0.15 down, against 0.28 sprinting. */
    private static final double CLIMB_COST = 2.5;
    /** A foot this far above the floor is broken from the floor. */
    private static final int REACH_UP = 3;
    /** A structure in a zone still being built is wanted again: putting it back up costs a place per block and the walk there. */
    private static final double REBUILD_COST = 4;
    private static final Comparator<Structure> CHEAPEST =
        Comparator.comparingDouble(Structure::cost).thenComparing(s -> s.cells().stream().min(Comparator.naturalOrder()).orElseThrow());

    private record Structure(Set<Cell> cells, double cost) {}

    /** Idle blocks from which on {@link #AT_ONCE} of them come down together. */
    private static final int MANY = 512, AT_ONCE = 192;

    /** Nothing came down for so long: nobody gets to it. */
    private static final int GIVE_UP = 600;

    /** What is on its way down. */
    private final Set<Cell> coming = new HashSet<>();
    private long lastDown;

    boolean live() {
        return !coming.isEmpty();
    }

    /**
     * Takes down what makes up {@code n} blocks for a tower that starts at {@code base} for {@code target}; false when
     * what is idle does not, or when none are lacking: a teammate holds enough and puts the tower up.
     */
    boolean begin(Crew crew, Cell base, Cell target, int n, long tick) {
        if (live()) return true;
        if (n <= 0) return false;
        List<Structure> idle = new ArrayList<>();
        Set<Zone> open = openZones(crew);
        Set<Cell> held = new HashSet<>(crew.heldScaffolds(tick));
        held.addAll(rising(crew, tick));
        Set<Cell> ropes = new HashSet<>();
        for (Cell c : crew.board.scaffolds().keySet()) if (States.isScaffolding(crew.board.world().state(c))) ropes.add(c);
        for (Set<Cell> part : CleanupTasks.components(ropes)) {
            // beside the cell the new tower is for it may be half the way there
            if (part.stream().anyMatch(c -> held.contains(c) || Math.abs(c.x() - target.x()) <= 1 && Math.abs(c.z() - target.z()) <= 1)) continue;
            List<Cell> roots = roots(crew, part);
            if (roots.isEmpty() || roots.stream().anyMatch(r -> crew.deferrals.deferred(r, tick) || crew.scaffoldBusy(r, null))) continue;
            idle.add(new Structure(part, cost(crew, base, roots, part.size(), open)));
        }
        idle.sort(crew.wide() ? Comparator.comparing((Structure s) -> s.cells().stream().allMatch(c -> Trips.far(base, c))).thenComparing(CHEAPEST) : CHEAPEST);
        // On a wide site hundreds of towers stand idle by the time there is none left to build with, and each tower that
        // goes up lacks a few again: a good part of a bag comes down at once.
        int standing = idle.stream().mapToInt(s -> s.cells().size()).sum();
        int enough = standing >= MANY ? Math.max(n, AT_ONCE) : n;
        Set<Cell> picked = new HashSet<>();
        for (Structure s : idle) {
            // more than is lacking only from the floor the tower goes up on
            if (picked.size() >= enough || picked.size() >= n && crew.wide() && s.cells().stream().allMatch(c -> Trips.far(base, c))) break;
            picked.addAll(s.cells());
        }
        if (picked.size() < n) return false;
        coming.addAll(picked);
        lastDown = tick;
        return true;
    }

    /** The feet still to break. What nobody gets to, or somebody needs by now, stays. */
    List<BuildTask> tasks(Crew crew, Set<Cell> held, long tick) {
        if (coming.isEmpty()) return List.of();
        if (coming.removeIf(c -> !crew.board.scaffolds().containsKey(c) || held.contains(c))) lastDown = tick;
        List<BuildTask> out = new ArrayList<>();
        int rank = 0;
        for (Cell c : roots(crew, coming)) {
            if (tick - lastDown > GIVE_UP) crew.deferrals.noStance(c, tick);
            if (crew.deferrals.deferred(c, tick)) continue;
            out.add(new BuildTask(BuildTask.Kind.BREAK, c, null, null, Map.of(), null, false, rank++, false, false, false, false));
        }
        // with its feet gone the rest is falling
        if (out.isEmpty()) coming.clear();
        return out;
    }

    private static List<Cell> roots(Crew crew, Set<Cell> cells) {
        return Cleanup.actions(crew.board.template(), crew.board.world(), cells);
    }

    /** Blocks of walking for each block got back. */
    private static double cost(Crew crew, Cell base, List<Cell> roots, int got, Set<Zone> open) {
        double walk = 0;
        Cell from = base;
        List<Cell> left = new ArrayList<>(roots);
        while (!left.isEmpty()) {
            Cell at = from;
            Cell next = left.stream().min(Comparator.comparingDouble((Cell c) -> Scout.flat(at, c)).thenComparing(Comparator.naturalOrder())).orElseThrow();
            walk += Scout.flat(at, next) + climb(base, next, crew.wide());
            left.remove(next);
            from = next;
        }
        boolean again = roots.stream().anyMatch(r -> open.contains(Zones.zoneOf(crew.board.template(), r)));
        return walk / got + (again ? REBUILD_COST : 0);
    }

    /**
     * What the height of a foot at {@code c} adds to the walk from a tower that starts at {@code base}. On a site of several
     * {@code floors} it is as far down as up: for the tower on an upper floor the stacks of the first came down, since the ground
     * under it was the nearest, and ten bodies had 26 scaffolds between them with 2,057 standing (live, December 30).
     */
    static double climb(Cell base, Cell c, boolean floors) {
        int off = c.y() - base.y();
        return CLIMB_COST * Math.max(0, (floors ? Math.abs(off) : off) - REACH_UP);
    }

    /** The tops of the columns that are going up beside cells with nothing to go against, block by block. */
    private static Set<Cell> rising(Crew crew, long tick) {
        Plan plan = crew.work(tick).plan();
        List<Fallback> all = new ArrayList<>(plan.zoneFallbacks().values());
        if (plan.fallback() != null) all.add(plan.fallback());
        Set<Cell> out = new HashSet<>();
        for (Fallback f : all) if (f.kind() == Fallback.Kind.SCAFFOLD) out.add(f.cell().offset(0, -1, 0));
        return out;
    }

    private static Set<Zone> openZones(Crew crew) {
        Set<Zone> out = new HashSet<>();
        for (PlaceCell c : crew.whole().places()) out.add(Zones.zoneOf(crew.board.template(), c.cell()));
        return out;
    }
}
