package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.build.scaffold.Exits;
import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * What a worker does from where it stands: every ready task it can do without moving, best first in
 * Python's sweep order (build_runner._sweep): breaks first, bottom layer first, an inside corner before
 * the walls that would close it (its faces then show only from inside the pocket, run
 * 20261102T223417173633Z), the same item as the last place, a short step along the wall from the last
 * cell, then the job-wide base rank so that every worker breaks ties alike.
 */
final class LocalOrder {
    /** Squared distance beyond which reach is not even asked for a cell itself (eye to its far corner). */
    private static final double NEAR2 = (Zones.WORK_REACH + 1.5) * (Zones.WORK_REACH + 1.5);

    private LocalOrder() {}

    static int kindRank(BuildTask t) {
        return switch (t.kind()) {
            case BREAK -> 0;
            case USE -> 1;
            case PLACE -> 2;
            case SCAFFOLD -> 3;
            case FILL -> 4;
        };
    }

    /** The order of tasks doable from one stand, given the worker's last edit. */
    static Comparator<BuildTask> order(Function<Cell, PlaceCell> cells, Cell last, String lastItem) {
        return order(cells, last, lastItem, false);
    }

    /** As {@link #order(Function, Cell, String)}, with top-down breaks when {@code topDownBreaks} is true. */
    static Comparator<BuildTask> order(Function<Cell, PlaceCell> cells, Cell last, String lastItem, boolean topDownBreaks) {
        return Comparator.comparingInt(LocalOrder::kindRank)
            .thenComparingInt(t -> topDownBreaks && t.kind() == BuildTask.Kind.BREAK ? -t.cell().y() : t.cell().y())
            .thenComparing(t -> !insideCorner(cells, t))
            .thenComparing(t -> lastItem == null || !lastItem.equals(t.item()))
            .thenComparingLong(t -> last == null ? 0 : last.distanceSquared(t.cell()))
            .thenComparingInt(BuildTask::baseRank);
    }

    private static boolean insideCorner(Function<Cell, PlaceCell> cells, BuildTask t) {
        PlaceCell c = cells.apply(t.cell());
        return c != null && c.insideCorner();
    }

    /** The best task doable from {@code at} (where the body really is) now, or null. */
    static BuildTask best(Crew crew, Crew.Work work, List<BuildTask> open, Pose at, Inventory inv, Cell last,
                          String lastItem, long tick) {
        return best(crew, work, open, at, inv, last, lastItem, tick, null);
    }

    static BuildTask best(Crew crew, Crew.Work work, List<BuildTask> open, Pose at, Inventory inv, Cell last,
                          String lastItem, long tick, Set<Deferrals.Pair> hitAvoids) {
        BuildTask best = null;
        Comparator<BuildTask> order = order(work::place,last, lastItem, crew.phase() == Phase.SITE);
        for (BuildTask t : open) {
            if (best != null && order.compare(t, best) >= 0) continue;
            if (doable(crew, work, t, at, inv, tick, hitAvoids)) best = t;
        }
        return best;
    }

    /** Everything but reach first (cheap), then reach. */
    static boolean doable(Crew crew, Crew.Work work, BuildTask t, Pose at, Inventory inv, long tick) {
        return doable(crew, work, t, at, inv, tick, null);
    }

    static boolean doable(Crew crew, Crew.Work work, BuildTask t, Pose at, Inventory inv, long tick,
                          Set<Deferrals.Pair> hitAvoids) {
        if (!fromHere(crew, work, t, at.cell(), inv, tick, hitAvoids)) return false;
        return crew.reach().check(at, t) == null;
    }

    /** The checks of {@link #doable} that need no reach question: items, bodies, traps, pairings, the layer rule. */
    static boolean fromHere(Crew crew, Crew.Work work, BuildTask t, Cell feet, Inventory inv, long tick) {
        return fromHere(crew, work, t, feet, inv, tick, null);
    }

    static boolean fromHere(Crew crew, Crew.Work work, BuildTask t, Cell feet, Inventory inv, long tick,
                            Set<Deferrals.Pair> hitAvoids) {
        Cell c = t.cell();
        if (!near(t, feet)) return false;
        if (!affordable(t, inv)) return false;
        if (crew.deferrals.avoided(c, feet, tick)) {
            if (hitAvoids != null) hitAvoids.add(new Deferrals.Pair(c, feet));
            return false;
        }
        // standing still here: its own box over the cell's edge is in the way as much as another's
        return standOk(crew, work, t, feet, null);
    }

    /** The cell is no further than an arm reaches from there, whatever is between. */
    static boolean near(BuildTask t, Cell feet) {
        Cell c = t.cell();
        double dx = c.x() - feet.x(), dy = c.y() + 0.5 - (feet.y() + 1.62), dz = c.z() - feet.z();
        // scaffolding is put on a column by a click anywhere on it: its cell may be far above the eye
        return t.kind() == BuildTask.Kind.SCAFFOLD || dx * dx + dy * dy + dz * dz <= NEAR2;
    }

    /**
     * The task may be done by a body standing in {@code stand} (reach aside). {@code mover} is the id of the asking body
     * when it is leaving for {@code stand}: where it stands now does not block a cell once it has gone (null: it stays).
     */
    static boolean standOk(Crew crew, Crew.Work work, BuildTask t, Cell stand, String mover) {
        boolean places = t.kind() == BuildTask.Kind.PLACE || t.kind() == BuildTask.Kind.SCAFFOLD;
        Cell half = places ? otherHalf(t) : null;
        return !(places && crew.bodyIn(t.cell(), mover) && !through(crew, t)) && !(half != null && crew.bodyIn(half, mover)) && standFits(crew, t, stand) && layerOk(work, t);
    }

    /**
     * Scaffolding goes in where a body stands, as in the game. Made use of for a way out of a hole that is full: whoever is in the cell has none to
     * step into (three bots in a hole for two, live tower, December 31).
     */
    private static boolean through(Crew crew, BuildTask t) {
        if (t.kind() != BuildTask.Kind.SCAFFOLD || !crew.scaffolding.way(t.cell())) return false;
        Set<Cell> stood = new HashSet<>();
        for (Body b : crew.members().values()) stood.add(b.pose().cell());
        for (Body b : crew.members().values()) {
            if (!Crew.bodyCells(b.pose()).contains(t.cell())) continue;
            Set<Cell> hole = new Egress(crew).pocket(b.pose().cell());
            // what is up of the column already is no room to step aside into, nor is what only the column leads to
            int level = b.pose().cell().y();
            if (hole == null || !hole.stream().allMatch(c -> Math.abs(c.y() - level) > 1 || stood.contains(c) || crew.scaffolding.way(c)
                || crew.scaffolding.way(c.offset(0, -1, 0)))) return false;
        }
        return true;
    }

    /** Where the other half of a bed comes down with the one that is placed, whoever is there: the game asks nobody. Null for anything else. */
    private static Cell otherHalf(BuildTask t) {
        if (t.kind() != BuildTask.Kind.PLACE || t.state() == null) return null;
        var bed = com.vulpine.mcb.core.world.BlockState.parse(t.state());
        int[] to = bed.name().endsWith("_bed") ? com.vulpine.mcb.core.build.rules.States.VEC.get(bed.properties().getOrDefault("facing", "")) : null;
        if (to == null) return null;
        int way = "head".equals(bed.property("part")) ? -1 : 1;
        return t.cell().offset(way * to[0], way * to[1], way * to[2]);
    }

    /** The task leaves a body in {@code stand} where it is, and a way off: whoever it is, and whatever others do. */
    static boolean standFits(Crew crew, BuildTask t, Cell stand) {
        Cell c = t.cell();
        switch (t.kind()) {
            case PLACE, SCAFFOLD -> {
                if (c.equals(stand) || c.equals(stand.offset(0, 1, 0)) || stand.equals(otherHalf(t))) return false;
                // never close the last way off the body's own spot (Python's would_trap); scaffolding closes none: it is the way up out of a shaft
                if (!com.vulpine.mcb.core.build.rules.States.isScaffolding(t.state()) && Exits.traps(crew.board.world(), stand, c)) return false;
            }
            case BREAK -> {
                if (c.equals(stand.offset(0, -1, 0))) return false; // the body would drop into the hole
            }
            case USE -> {
                // nobody lights the fire it stands in, or the portal
                if (t.strikes() && (crew.burns(stand) || crew.burns(stand.offset(0, 1, 0)))) return false;
            }
            case FILL -> { }
        }
        return true;
    }

    /** Above the zone's layer only with nothing pending below in its column (Python's layer rule). */
    static boolean layerOk(Crew.Work work, BuildTask t) {
        if (!t.reachOnly()) return true;
        PlaceCell pc = work.place(t.cell());
        return pc != null && !pc.pendingBelow();
    }

    static boolean affordable(BuildTask t, Inventory inv) {
        for (Map.Entry<String, Integer> e : t.cost().entrySet()) if (!inv.has(e.getKey(), e.getValue())) return false;
        return true;
    }
}
