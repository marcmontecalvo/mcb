package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.order.PlaceList;
import com.vulpine.mcb.core.build.order.Plan;
import com.vulpine.mcb.core.build.order.Pool;
import com.vulpine.mcb.core.build.site.Column;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What is left to do, in build order, that a load is needed for, and how much of it each column has. A cell of the
 * plan is looked at once and its want kept by its row in the plan, so the next plan costs one pass over arrays.
 */
final class WantKeeper {
    /**
     * @param wants the pool's work first, then the plan's cells, then the uses; a cell is there once
     * @param left  what shapes the regions: the work per column, without what is not due yet
     */
    record Profile(WantList wants, Map<Column, Integer> left) {}

    private final Map<Map<String, Integer>, Bill> bills = new HashMap<>();
    private final Map<Column, Integer> numbers = new HashMap<>();
    private final List<Column> columns = new ArrayList<>();
    private Assignment.Want[] now = new Assignment.Want[0];
    private Assignment.Want[] later = new Assignment.Want[0];
    private int[] column = new int[0];
    private int[] givenUp = new int[0];
    private int round;

    Profile of(Plan plan, Pool pool, Phase phase) {
        PlaceList places = plan.placeList();
        grow(places.rowCount());
        Making m = new Making(places, pool.tasks().size() + places.size() + plan.uses().size());
        for (BuildTask task : pool.tasks()) {
            int r = task.kind() == BuildTask.Kind.PLACE ? places.row(task.cell()) : -1;
            if (r >= 0 && m.byRow[r] < 0 && !task.cost().isEmpty()) {
                m.put(r, want(r, task.cell(), task.cost(), false));
                m.count(column[r]);
                continue;
            }
            m.count(number(task.cell()));
            if (task.kind() != BuildTask.Kind.SCAFFOLD && !task.cost().isEmpty()) {
                m.put(new Assignment.Want(task.cell(), bill(task.cost()), false));
            }
        }
        if (phase != Phase.SITE) {
            places(plan, phase, m);
            for (var use : plan.uses()) {
                String item = use.item();
                if (item != null && m.position(use.cell()) < 0 && !item.endsWith("_hoe") && !item.endsWith("_shovel")) {
                    m.put(new Assignment.Want(use.cell(), bill(Map.of(item, 1)), false));
                }
            }
        }
        return m.done();
    }

    private void places(Plan plan, Phase phase, Making m) {
        PlaceList places = plan.placeList();
        round++;
        Set<Cell> dropped = plan.givenUp();
        for (Cell c : dropped) {
            int r = places.row(c);
            if (r >= 0) givenUp[r] = round;
        }
        for (int rank = 0; rank < places.size(); rank++) {
            PlaceCell cell = places.get(rank);
            int r = places.rowAt(rank);
            if (cell.fluid() || givenUp[r] == round || m.byRow[r] >= 0) continue;
            boolean notYet = phase == Phase.STRUCTURE && !cell.structure();
            m.put(r, want(r, cell.cell(), cell.cost(), notYet));
            if (!notYet) m.count(column[r]);
        }
    }

    /** The row's want, made the first time it is asked for; the rows of other rules hold other cells. */
    private Assignment.Want want(int r, Cell cell, Map<String, Integer> cost, boolean notYet) {
        Assignment.Want[] kept = notYet ? later : now;
        Assignment.Want want = kept[r];
        if (want == null || !want.cell().equals(cell)) {
            want = new Assignment.Want(cell, bill(cost), notYet);
            kept[r] = want;
            // Only what is due is counted, so the column goes with the want in `now`.
            if (!notYet) column[r] = number(cell);
        }
        return want;
    }

    private void grow(int rows) {
        if (rows <= now.length) return;
        now = Arrays.copyOf(now, rows);
        later = Arrays.copyOf(later, rows);
        column = Arrays.copyOf(column, rows);
        givenUp = Arrays.copyOf(givenUp, rows);
    }

    private Bill bill(Map<String, Integer> cost) {
        Bill bill = bills.get(cost);
        if (bill == null) {
            bill = Bill.of(cost);
            bills.put(Map.copyOf(cost), bill);
        }
        return bill;
    }

    private int number(Cell c) {
        return numbers.computeIfAbsent(Column.of(c), at -> {
            columns.add(at);
            return columns.size() - 1;
        });
    }

    /** One list in the making. */
    private final class Making {
        final PlaceList places;
        final int[] byRow;
        final Map<Cell, Integer> rowless = new HashMap<>();
        final Assignment.Want[] wants;
        int size;
        int[] left = new int[columns.size()];

        Making(PlaceList places, int most) {
            this.places = places;
            byRow = new int[places.rowCount()];
            Arrays.fill(byRow, -1);
            wants = new Assignment.Want[most];
        }

        int position(Cell c) {
            int r = places.row(c);
            return r >= 0 ? byRow[r] : rowless.getOrDefault(c, -1);
        }

        /** The last want for a cell counts, at the place of the first. */
        void put(Assignment.Want want) {
            int at = position(want.cell());
            if (at >= 0) {
                wants[at] = want;
                return;
            }
            int r = places.row(want.cell());
            if (r >= 0) {
                put(r, want);
            } else {
                rowless.put(want.cell(), size);
                wants[size++] = want;
            }
        }

        void put(int r, Assignment.Want want) {
            byRow[r] = size;
            wants[size++] = want;
        }

        void count(int column) {
            if (column >= left.length) left = Arrays.copyOf(left, Math.max(columns.size(), 2 * left.length));
            left[column]++;
        }

        Profile done() {
            Map<Column, Integer> byColumn = new HashMap<>();
            for (int i = 0; i < left.length; i++) if (left[i] > 0) byColumn.put(columns.get(i), left[i]);
            return new Profile(new WantList(Arrays.copyOf(wants, size), this::position), byColumn);
        }
    }
}
