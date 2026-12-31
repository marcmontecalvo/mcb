package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.GivenUp;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.build.site.Column;
import com.vulpine.mcb.core.tend.RailBed;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * What the place rules need to know of a template and never changes, in arrays by row. A row is a template cell that
 * costs something and is no fluid (those are {@link PourRules}); rows are numbered in the plan's order (y, inside
 * corners first, x, z), so a plan
 * only has to put a layer's ground-supported rows before its others. Built once per job and only read after that.
 */
final class PlaceTable {
    static final int DETAIL = 1, DOOR = 2, GLAZING = 4, STRUCTURE = 8, CORNER = 16;
    /** Details this many layers off a pane, and in work reach, go before it. */
    /** The neighbours {@link #beside} holds for a row, and where the cell below is among them. */
    static final int SIDES = 6, BELOW = 0;
    private static final int[][] OFFSETS = {{0, -1, 0}, {0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
    private static final int GLAZING_RISE = 2;
    private static final double REACH2 = Zones.WORK_REACH * Zones.WORK_REACH;
    private static final int[] NONE = {};

    final CellFacts facts;
    final PourRules pours;
    /** The number of rows. */
    final int size;
    /** The template index of each row, and the row of each template index (-1: it costs nothing). */
    final int[] index, rowOf;
    final Cell[] cell;
    final int[] y;
    /** DETAIL, DOOR, GLAZING, STRUCTURE and CORNER (an inside corner), or-ed. */
    final byte[] kind;
    final int[] column, zone, cost;
    final int columns;
    final Zone[] zones;
    /** The first row of each layer, and {@link #size} after the last. */
    final int[] layers;

    /** The distinct costs. */
    final List<Map<String, Integer>> costs = new ArrayList<>();

    /** The panes, and for each of them the rows of the details that may have to go in before it. */
    final int[] panes;
    final int[][] paneDecor;
    /** By row: a pane that a rail is to lie on, or one of those that hang together with it. */
    final boolean[] railBed;

    /** The rows that hang on a cell or need a neighbour along their axis; {@link #support} is null for the others. */
    final int[] dependents;
    final GivenUp.Support[] support;
    /** The rows of the support's two cells, -1 when that cell is no row. */
    final int[] first, second;
    /** The dependents that wait for each row. */
    final int[][] waiting;
    /** The rows of each row's six neighbours, {@link #SIDES} per row with {@link #BELOW} first; -1 for no row. */
    final int[] beside;
    /** The template indices whose target needs a tool's Use, ascending. */
    final int[] toolCells;

    PlaceTable(BuildBoard board) {
        CellFacts f = new CellFacts(board);
        facts = f;
        pours = new PourRules(board, f);
        index = ranked(board, f);
        size = index.length;
        rowOf = new int[f.size];
        Arrays.fill(rowOf, -1);
        cell = new Cell[size];
        y = new int[size];
        kind = new byte[size];
        column = new int[size];
        zone = new int[size];
        cost = new int[size];
        Map<Column, Integer> columnIds = new HashMap<>();
        Map<Zone, Integer> zoneIds = new HashMap<>();
        // The entries as a list: two costs that name the same items in another order are not the same here.
        Map<List<Map.Entry<String, Integer>>, Integer> costIds = new HashMap<>();
        List<Zone> zoneList = new ArrayList<>();
        int[] starts = new int[size + 1];
        int layerCount = 0;
        for (int r = 0; r < size; r++) {
            int i = index[r];
            rowOf[i] = r;
            cell[r] = board.cell(i);
            y[r] = cell[r].y();
            kind[r] = (byte) ((f.detail(i) ? DETAIL : 0) | (f.door(i) ? DOOR : 0)
                | (f.glazing(i) ? GLAZING : 0) | (f.structure(i) ? STRUCTURE : 0) | (f.insideCorner(i) ? CORNER : 0));
            column[r] = columnIds.computeIfAbsent(Column.of(cell[r]), c -> columnIds.size());
            zone[r] = zoneIds.computeIfAbsent(f.zone(i), z -> {
                zoneList.add(z);
                return zoneList.size() - 1;
            });
            cost[r] = costIds.computeIfAbsent(List.copyOf(f.cost(i).entrySet()), k -> {
                costs.add(f.cost(i));
                return costs.size() - 1;
            });
            if (r == 0 || y[r] != y[r - 1]) starts[layerCount++] = r;
        }
        starts[layerCount] = size;
        layers = Arrays.copyOf(starts, layerCount + 1);
        columns = columnIds.size();
        zones = zoneList.toArray(new Zone[0]);

        panes = IntStream.range(0, size).filter(r -> is(r, GLAZING)).toArray();
        // by column: a glass tower has thousands of panes and details, and only those round a pane matter to it
        Map<Column, int[]> decor = new HashMap<>();
        if (panes.length > 0) {
            IntStream.range(0, size).filter(r -> is(r, DETAIL) && !is(r, GLAZING) && !is(r, DOOR))
                .forEach(r -> decor.merge(Column.of(cell[r]), new int[] {r}, (rows, one) -> append(rows, one[0])));
        }
        paneDecor = new int[panes.length][];
        // On a wide site bots stand in the rooms behind the glass, and what it does shut out goes in through an opening. There some small thing is always still
        // open within reach of every pane: 3,500 of a tower's last 10,000 blocks waited for that (live, December 31)
        for (int p = 0; p < panes.length; p++) paneDecor[p] = board.wide() ? NONE : decorRound(cell[panes[p]], decor);
        if (board.wide()) for (int p = 0; p < panes.length; p++) for (int r : outside(board, cell[panes[p]])) paneDecor[p] = append(paneDecor[p], r);

        support = new GivenUp.Support[size];
        first = new int[size];
        second = new int[size];
        waiting = new int[size][];
        Arrays.fill(waiting, NONE);
        beside = new int[size * SIDES];
        for (int r = 0; r < size; r++) {
            for (int s = 0; s < SIDES; s++) {
                int[] o = OFFSETS[s];
                beside[r * SIDES + s] = row(board, cell[r].offset(o[0], o[1], o[2]));
            }
            GivenUp.Support s = GivenUp.support(f.todo(index[r], cell[r]), board.facts());
            support[r] = s;
            first[r] = s == null ? -1 : row(board, s.first());
            second[r] = s == null || s.hangs() ? -1 : row(board, s.second());
            if (first[r] >= 0) waiting[first[r]] = append(waiting[first[r]], r);
            if (second[r] >= 0) waiting[second[r]] = append(waiting[second[r]], r);
        }
        dependents = IntStream.range(0, size).filter(r -> support[r] != null).toArray();
        railBed = railBed(board);
        toolCells = IntStream.range(0, f.size).filter(i -> f.toolKind(i) != null).toArray();
    }

    private boolean[] railBed(BuildBoard board) {
        boolean[] out = new boolean[size];
        ArrayDeque<Integer> todo = new ArrayDeque<>();
        for (int pane : panes) {
            if (!RailBed.rail(board.template().cells().get(cell[pane].offset(0, 1, 0)))) continue;
            out[pane] = true;
            todo.add(pane);
        }
        while (!todo.isEmpty()) {
            int r = todo.poll();
            for (int s = 0; s < SIDES; s++) {
                int next = beside[r * SIDES + s];
                if (next < 0 || out[next] || !is(next, GLAZING)) continue;
                out[next] = true;
                todo.add(next);
            }
        }
        return out;
    }

    /** The rows' template indices in the plan's order. */
    private static int[] ranked(BuildBoard board, CellFacts f) {
        BitSet rows = new BitSet(f.size);
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
        for (int i = 0; i < f.size; i++) {
            if (f.cost(i).isEmpty() || f.fluid(i)) continue;
            rows.set(i);
            Cell c = board.cell(i);
            x0 = Math.min(x0, c.x());
            y0 = Math.min(y0, c.y());
            z0 = Math.min(z0, c.z());
        }
        // y (12 bits), inside corners first (1), x and z (25 each): numbers sort many times faster than cells
        long[] keys = new long[rows.cardinality()];
        int n = 0;
        for (int i = rows.nextSetBit(0); i >= 0; i = rows.nextSetBit(i + 1)) {
            Cell c = board.cell(i);
            keys[n++] = (long) (c.y() - y0) << 51 | (f.insideCorner(i) ? 0 : 1L << 50) | (long) (c.x() - x0) << 25 | c.z() - z0;
        }
        Arrays.sort(keys);
        int[] out = new int[n];
        int low = (1 << 25) - 1;
        for (int r = 0; r < n; r++) {
            out[r] = board.index(new Cell((int) (keys[r] >> 25) & low, (int) (keys[r] >> 51), (int) keys[r] & low).offset(x0, y0, z0));
        }
        return out;
    }

    boolean is(int row, int flag) {
        return (kind[row] & flag) != 0;
    }

    private int row(BuildBoard board, Cell c) {
        int i = board.index(c);
        return i < 0 ? -1 : rowOf[i];
    }

    private static int[] append(int[] to, int value) {
        int[] out = Arrays.copyOf(to, to.length + 1);
        out[to.length] = value;
        return out;
    }

    /** The rows of the details beside a pane, ascending. */
    /**
     * The rows of what stands before the pane on the outside of the build, nothing but air after it: once the pane is in nobody gets to that any
     * more. The live tower had 3,000 blocks of its outer glass left out so, each worth a pane taken out again (December 31).
     */
    private int[] outside(BuildBoard board, Cell pane) {
        Map<Cell, String> cells = board.template().cells();
        Box all = board.template().bounds();
        int[] out = NONE;
        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            Cell before = pane.offset(d[0], 0, d[1]), behind = pane.offset(-d[0], 0, -d[1]);
            if (solid(cells, behind) || !solid(cells, before)) continue;
            boolean open = true;
            for (Cell c = before.offset(d[0], 0, d[1]); open && all.contains(c); c = c.offset(d[0], 0, d[1])) open = !solid(cells, c);
            // something of the build on the other side, or both layers of a screen would be the other's outside
            boolean inside = false;
            for (Cell c = behind; open && !inside && all.contains(c); c = c.offset(-d[0], 0, -d[1])) inside = solid(cells, c);
            int row = open && inside ? row(board, before) : -1;
            if (row >= 0) out = append(out, row);
        }
        return out;
    }

    private static boolean solid(Map<Cell, String> cells, Cell c) {
        String s = cells.get(c);
        return s != null && !BlockState.isAir(s);
    }

    private int[] decorRound(Cell pane, Map<Column, int[]> decor) {
        int far = (int) Zones.WORK_REACH;
        IntStream.Builder out = IntStream.builder();
        for (int dx = -far; dx <= far; dx++) {
            for (int dz = -far; dz <= far; dz++) {
                for (int d : decor.getOrDefault(new Column(pane.x() + dx, pane.z() + dz), NONE)) if (beside(pane, cell[d])) out.add(d);
            }
        }
        return out.build().sorted().toArray();
    }

    private static boolean beside(Cell pane, Cell decor) {
        int dx = pane.x() - decor.x(), dy = pane.y() - decor.y(), dz = pane.z() - decor.z();
        return Math.abs(dy) <= GLAZING_RISE && dx * dx + dz * dz <= REACH2;
    }
}
