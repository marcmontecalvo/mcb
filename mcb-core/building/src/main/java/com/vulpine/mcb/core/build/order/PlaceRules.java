package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.Gate;
import com.vulpine.mcb.core.build.rules.GateReason;
import com.vulpine.mcb.core.build.rules.GivenUp;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The rules of build_plan.next_actions (zones order, build_plan.py 1131-1566) evaluated over the whole
 * board: instead of one bot's batch, every cell still to place gets its readiness. What only made sense
 * for one bot standing somewhere (the in-reach test, body-distance sorting, the active zone, the batch
 * limit and running inventory budget, fetch_first's starved rule) is left to the caller; the layer rule's
 * "unless it is in reach" becomes {@link PlaceStatus#ABOVE_LAYER} plus {@link PlaceCell#pendingBelow()}.
 * Python's {@code skipped} is the deferred set; the storeys order (an A/B variant) is not ported.
 */
public final class PlaceRules {
    private static final double REACH2 = Zones.WORK_REACH * Zones.WORK_REACH;
    /** Details this many layers off a pane, and in work reach, go before it. */
    private static final int GLAZING_RISE = 2;

    private final BuildBoard board;
    private final CellFacts facts;

    public PlaceRules(BuildBoard board) {
        this.board = board;
        this.facts = new CellFacts(board);
    }

    /** One cell still to place while the rules run; frozen into a {@link PlaceCell} at the end. */
    private static final class Row {
        final int i;
        final Cell cell;
        GateReason gate;
        boolean ground, shortOfStock, deferred, sealedBlocker, glazingHeld;

        Row(int i, Cell cell) {
            this.i = i;
            this.cell = cell;
        }
    }

    /** The plan at the board's current version for a job that can obtain {@code stock}. */
    public Plan plan(Stock stock, Set<Cell> deferred, Set<Cell> scaffolds) {
        WorldView world = board.world();
        CellFacts f = facts;
        BreakRules.Breaks br = BreakRules.breaks(board, f, deferred, scaffolds);
        List<UseCell> uses = BreakRules.uses(board, deferred, stock);

        List<Row> rows = new ArrayList<>();
        BitSet places = board.indices(Verdict.PLACE);
        for (int i = places.nextSetBit(0); i >= 0; i = places.nextSetBit(i + 1)) {
            if (f.cost[i].isEmpty()) continue; // an upper half: the lower one carries it
            Row r = new Row(i, board.cell(i));
            r.gate = Gate.check(r.cell, f.placeState[i], world, board.facts());
            r.ground = States.isSolid(world.state(r.cell.offset(0, -1, 0)), board.facts());
            r.shortOfStock = !stock.covers(f.cost[i]);
            r.deferred = deferred.contains(r.cell);
            r.sealedBlocker = br.sealedBlockers().contains(r.cell);
            rows.add(r);
        }
        rows.sort(Comparator.comparing((Row r) -> f.fluid[r.i]).thenComparingInt(r -> r.cell.y())
            .thenComparing(r -> !r.ground).thenComparing(r -> !f.insideCorner[r.i])
            .thenComparingInt(r -> r.cell.x()).thenComparingInt(r -> r.cell.z()));

        markGlazing(rows);
        // Details wait while a structure cell is placeable now, and do not hold the structure's layer
        // (run 20261117T184243178083Z: with no structure to place, the details it carries go in).
        Set<Zone> structureZones = new HashSet<>();
        for (Row r : rows) {
            if (!r.glazingHeld && !f.detail[r.i] && !f.door[r.i] && readyNow(r)) structureZones.add(f.zone[r.i]);
        }
        boolean structureLeft = !structureZones.isEmpty();

        // Bottom up: nothing above the lowest layer with a placeable cell (run 20261102T212736219778Z: a
        // missed floor corner got its wall on top). Cells waiting on another cell, or short of items, do
        // not hold their layer.
        Integer lowest = null;
        Map<Zone, Integer> zoneLowest = new HashMap<>();
        for (Row r : rows) {
            if (r.glazingHeld || f.fluid[r.i] || (structureLeft && f.detail[r.i]) || r.shortOfStock || f.door[r.i]
                || r.deferred || r.gate != null) {
                continue;
            }
            int y = r.cell.y();
            if (lowest == null || y < lowest) lowest = y;
            zoneLowest.merge(f.zone[r.i], y, Math::min);
        }

        // A deferred cell, and whatever hangs on it, keeps no door out (run 20261118T070135016043Z) and
        // holds no column (run 20261118T094938114426Z).
        List<GivenUp.Todo> todo = new ArrayList<>(rows.size());
        for (Row r : rows) todo.add(f.todo[r.i]);
        Set<Cell> givenUp = GivenUp.of(todo, deferred, board.facts(), world);
        boolean othersLeft = false;
        for (Row r : rows) othersLeft |= !f.door[r.i] && !givenUp.contains(r.cell);

        Map<Long, Integer> belowTodo = new HashMap<>();
        Map<Long, Integer> shortBelow = new HashMap<>();
        for (Row r : rows) {
            if (r.glazingHeld || f.fluid[r.i]) continue;
            long col = column(r.cell);
            // a window gap does not hold up the wall above it
            if (!r.deferred && !(structureLeft && f.detail[r.i])) belowTodo.merge(col, r.cell.y(), Math::min);
            // A structure cell short of its item gives up its layer but not its column (run
            // 20261121T154048852669Z: planks went in over two missing foundation cells). Only one whose
            // support is in place, and never a detail (a lantern never handed over would hold it for good).
            if (!f.detail[r.i] && !f.door[r.i] && !givenUp.contains(r.cell) && r.shortOfStock && r.gate == null) {
                shortBelow.merge(col, r.cell.y(), Math::min);
            }
        }

        List<PlaceCell> out = new ArrayList<>(rows.size());
        for (Row r : rows) {
            int y = r.cell.y();
            long col = column(r.cell);
            boolean pendingBelow = belowTodo.getOrDefault(col, y) < y;
            PlaceStatus status = status(r, structureLeft, othersLeft, shortBelow.getOrDefault(col, y) < y,
                zoneLowest.get(f.zone[r.i]));
            out.add(new PlaceCell(r.cell, f.placeState[r.i], board.target(r.i), f.cost[r.i], f.item[r.i], f.zone[r.i],
                r.gate, status, f.structure[r.i], f.detail[r.i], f.door[r.i], f.glazing[r.i], f.fluid[r.i], r.ground,
                f.insideCorner[r.i], r.shortOfStock, r.deferred, r.glazingHeld, r.sealedBlocker, pendingBelow));
        }

        LinkedHashMap<String, Integer> remaining = remaining(out, givenUp, stock);
        Map<String, Integer> unbuilt = new HashMap<>(remaining);
        for (PlaceCell c : out) if (givenUp.contains(c.cell())) c.cost().forEach((item, n) -> unbuilt.merge(item, n, Integer::sum));
        LinkedHashMap<String, Integer> shortfall = new LinkedHashMap<>();
        remaining.forEach((item, n) -> {
            int have = stock.count(item);
            if (n > have) shortfall.put(item, n - have);
        });
        Set<Cell> pending = new HashSet<>();
        for (PlaceCell c : out) pending.add(c.cell());
        Fallback fallback = Fallbacks.first(out, pending, givenUp, stock, unbuilt, f.reserved, world, board.facts());
        Map<Zone, Fallback> zoneFallbacks = zoneFallbacks(out, pending, givenUp, stock, unbuilt);
        return new Plan(board.version(), br.breaks(), uses, out, lowest, zoneLowest, givenUp, br.sealedBlockers(),
            othersLeft, structureLeft, structureZones, remaining, unbuilt, shortfall, fallback, zoneFallbacks);
    }

    /** Placeable this tick, the layer and reach rules aside (Python's ready_now). */
    private boolean readyNow(Row r) {
        return !r.deferred && !facts.fluid[r.i] && !r.sealedBlocker && !r.shortOfStock && r.gate == null;
    }

    /**
     * Glazing goes in after the details round it, the way a person finishes a window (run
     * 20261120T141244368734Z: the balcony's low panes went in first and its flower pots, out of sight,
     * were then reached by way of a tree). Only a detail ready now holds a pane.
     */
    private void markGlazing(List<Row> rows) {
        List<Cell> decor = new ArrayList<>();
        for (Row r : rows) {
            if (facts.detail[r.i] && !facts.glazing[r.i] && !facts.door[r.i] && readyNow(r)) decor.add(r.cell);
        }
        if (decor.isEmpty()) return;
        for (Row r : rows) {
            if (!facts.glazing[r.i]) continue;
            for (Cell q : decor) {
                int dx = r.cell.x() - q.x(), dy = r.cell.y() - q.y(), dz = r.cell.z() - q.z();
                if (Math.abs(dy) <= GLAZING_RISE && dx * dx + dz * dz <= REACH2) {
                    r.glazingHeld = true;
                    break;
                }
            }
        }
    }

    /**
     * The first rule that refuses the cell, in Python's offerable order; the layer rule last, because a
     * worker standing in reach may still take a cell above the layer.
     */
    private PlaceStatus status(Row r, boolean structureLeft, boolean othersLeft, boolean shortBelow, Integer low) {
        int i = r.i;
        if (facts.fluid[i]) return PlaceStatus.FLUID;
        if (r.glazingHeld) return PlaceStatus.GLAZING_HELD;
        if (r.deferred) return PlaceStatus.DEFERRED;
        if (shortBelow) return PlaceStatus.SHORT_BELOW;
        // The doorway is the body's way in and out: a door placed early shut the body inside (it cannot
        // open doors; run 20261102T225803126737Z).
        if (facts.door[i] && othersLeft) return PlaceStatus.DOOR_HELD;
        if (structureLeft && facts.detail[i]) return PlaceStatus.DETAIL_HELD;
        if (r.sealedBlocker) return PlaceStatus.SEALED_BLOCKER;
        if (r.shortOfStock) return PlaceStatus.SHORT;
        if (r.gate != null) return PlaceStatus.GATED;
        if (low != null && r.cell.y() > low && !facts.detail[i]) return PlaceStatus.ABOVE_LAYER;
        return PlaceStatus.READY;
    }

    /**
     * What every cell not given up still costs, in Python's Counter order, plus the cheapest tool of each
     * kind a tool Use needs and the stock lacks: one refill then fetches everything.
     */
    private LinkedHashMap<String, Integer> remaining(List<PlaceCell> cells, Set<Cell> givenUp, Stock stock) {
        LinkedHashMap<String, Integer> out = new LinkedHashMap<>();
        for (PlaceCell c : cells) {
            if (!givenUp.contains(c.cell())) c.cost().forEach((item, n) -> out.merge(item, n, Integer::sum));
        }
        BitSet places = board.indices(Verdict.PLACE);
        for (int i = places.nextSetBit(0); i >= 0; i = places.nextSetBit(i + 1)) {
            String kind = facts.toolKind[i];
            if (kind != null && !givenUp.contains(board.cell(i)) && stock.tool(kind) == null) {
                out.put("minecraft:wooden_" + kind, 1);
            }
        }
        return out;
    }

    /** Step 9 per zone, for each zone that has no READY cell: what a worker sent there could do. */
    private Map<Zone, Fallback> zoneFallbacks(List<PlaceCell> cells, Set<Cell> pending, Set<Cell> givenUp, Stock stock,
                                              Map<String, Integer> unbuilt) {
        Map<Zone, List<PlaceCell>> byZone = new LinkedHashMap<>();
        Set<Zone> ready = new HashSet<>();
        for (PlaceCell c : cells) {
            byZone.computeIfAbsent(c.zone(), z -> new ArrayList<>()).add(c);
            if (c.status() == PlaceStatus.READY) ready.add(c.zone());
        }
        Set<Cell> placeable = new HashSet<>();
        for (PlaceCell c : cells) if (c.open()) placeable.add(c.cell());
        Map<Zone, Fallback> out = new HashMap<>();
        byZone.forEach((zone, list) -> {
            if (ready.contains(zone)) return;
            // A cell next to one that can be placed now gets its support from it (the eaves another zone
            // is laying): a scaffold for it would only be taken down again. Python's step 9 had no such
            // case, it ran only when nothing at all could be placed.
            List<PlaceCell> stuck = new ArrayList<>(list.size());
            for (PlaceCell c : list) if (!besidePlaceable(c.cell(), placeable)) stuck.add(c);
            Fallback fb = Fallbacks.first(stuck, pending, givenUp, stock, unbuilt, facts.reserved, board.world(), board.facts());
            if (fb != null) out.put(zone, fb);
        });
        return out;
    }

    private static boolean besidePlaceable(Cell c, Set<Cell> placeable) {
        for (int[] v : new int[][] {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
            if (placeable.contains(c.offset(v[0], v[1], v[2]))) return true;
        }
        return false;
    }

    private static long column(Cell c) {
        return ((long) c.x() << 32) ^ (c.z() & 0xffffffffL);
    }
}
