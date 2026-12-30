package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.world.Cell;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import java.util.function.ToIntFunction;

/**
 * The cells still to place in the plan's order, immutable, that also answers by cell and by zone. From one plan to
 * the next a cell, and a zone's group, nothing changed about stays the same object, so a reader that keeps something
 * per cell or per zone can keep it until the object is another one.
 */
public final class PlaceList extends AbstractList<PlaceCell> implements RandomAccess {
    /**
     * One zone's cells still to place, in the plan's order. The group is another object as soon as any of its
     * cells is, or is given up or no longer given up.
     */
    public static final class Group {
        private final Zone zone;
        private final List<PlaceCell> cells;

        Group(Zone zone, List<PlaceCell> cells) {
            this.zone = zone;
            this.cells = List.copyOf(cells);
        }

        public Zone zone() {
            return zone;
        }

        public List<PlaceCell> cells() {
            return cells;
        }
    }

    private final PlaceCell[] cells;
    private final int[] rowAt;
    private final PlaceCell[] byRow;
    private final ToIntFunction<Cell> row;
    private final Map<Zone, Group> groups;
    private final int[] open;
    private final int structure;
    private final int far, farStructure;

    /**
     * The arrays and the map are handed over: nobody else writes to them afterwards.
     *
     * @param rowAt the row of the cell at each rank
     * @param byRow the cell still to place in each row, null where nothing is
     * @param row the row of a cell, -1 when it has none
     * @param far how many cells further up are still to place and not in the list, and how many of them are structure
     */
    PlaceList(PlaceCell[] cells, int[] rowAt, PlaceCell[] byRow, ToIntFunction<Cell> row, Map<Zone, Group> groups,
        int[] open, int structure, int far, int farStructure) {
        this.far = far;
        this.farStructure = farStructure;
        this.cells = cells;
        this.rowAt = rowAt;
        this.byRow = byRow;
        this.row = row;
        this.groups = groups;
        this.open = open;
        this.structure = structure;
    }

    /** The list itself when it is one already; otherwise a copy, indexed. */
    public static PlaceList of(List<PlaceCell> places) {
        if (places instanceof PlaceList list) return list;
        PlaceCell[] cells = places.toArray(new PlaceCell[0]);
        Map<Cell, Integer> rankOf = new HashMap<>();
        int[] rowAt = new int[cells.length];
        Map<Zone, List<PlaceCell>> byZone = new LinkedHashMap<>();
        int[] open = new int[cells.length];
        int n = 0, structure = 0;
        for (int rank = 0; rank < cells.length; rank++) {
            PlaceCell c = cells[rank];
            rankOf.put(c.cell(), rank);
            rowAt[rank] = rank;
            byZone.computeIfAbsent(c.zone(), z -> new ArrayList<>()).add(c);
            if (c.open()) open[n++] = rank;
            if (c.structure()) structure++;
        }
        Map<Zone, Group> groups = new HashMap<>();
        byZone.forEach((zone, list) -> groups.put(zone, new Group(zone, list)));
        return new PlaceList(cells, rowAt, cells, c -> rankOf.getOrDefault(c, -1), groups, Arrays.copyOf(open, n), structure, 0, 0);
    }

    @Override
    public PlaceCell get(int rank) {
        return cells[rank];
    }

    @Override
    public int size() {
        return cells.length;
    }

    /** The cell still to place there; null when nothing is. */
    public PlaceCell at(Cell cell) {
        int r = row(cell);
        return r < 0 ? null : byRow[r];
    }

    /**
     * The number of a cell that stays the same from plan to plan of the same rules, so a reader can keep arrays by it.
     * -1 when the cell has none; a cell that is no longer to place may still have its row.
     */
    public int row(Cell cell) {
        return row.applyAsInt(cell);
    }

    /** The row of the cell at a rank. */
    public int rowAt(int rank) {
        return rowAt[rank];
    }

    /** One more than the highest row there can be. */
    public int rowCount() {
        return byRow.length;
    }

    /** Every zone with something to place. */
    public Map<Zone, Group> groups() {
        return groups;
    }

    /** How many cells can be placed now, above the layer or not. */
    public int openCount() {
        return open.length;
    }

    /** The rank in this list of the n-th cell that can be placed now, counted from 0. */
    public int openRank(int n) {
        return open[n];
    }

    /** How many more cells are still to place, too far above the others to be in the list yet. */
    public int far() {
        return far;
    }

    /** How many of {@link #far} are structure. */
    public int farStructure() {
        return farStructure;
    }

    /** How many of the cells are structure. */
    public int structureCount() {
        return structure;
    }
}
