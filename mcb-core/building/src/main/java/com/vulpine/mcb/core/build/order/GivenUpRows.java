package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.GivenUp;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Set;
import java.util.TreeSet;

/**
 * {@link GivenUp} over the rows of a plan. Only a cell that hangs on another, or stands along an axis, can be given up
 * without being deferred itself, and those are few: the fixpoint runs over them alone. The set stays the same object
 * while nothing in it changes.
 */
final class GivenUpRows {
    private final BuildBoard board;
    private final PlaceTable table;
    private final LiveRows rows;
    /** The row's cell is deferred, still to place or not. */
    final boolean[] deferred;
    /** The row's cell is given up, by itself or by what it depends on. */
    final boolean[] givenUp;
    Set<Cell> cells = Set.of();

    private final boolean[] live;
    private final int[] work;
    private Set<Cell> deferredCells = Set.of();

    GivenUpRows(BuildBoard board, PlaceTable table, LiveRows rows) {
        this.board = board;
        this.table = table;
        this.rows = rows;
        deferred = new boolean[table.size];
        givenUp = new boolean[table.size];
        live = new boolean[table.size];
        work = new int[table.size];
    }

    /** Takes the deferred set; the rest of a plan's rules read {@link #deferred} before {@link #update()}. */
    boolean defer(Set<Cell> now) {
        if (now.equals(deferredCells)) return false;
        for (Cell c : deferredCells) mark(c, false);
        deferredCells = Set.copyOf(now);
        for (Cell c : deferredCells) mark(c, true);
        return true;
    }

    private void mark(Cell c, boolean on) {
        int i = board.index(c);
        if (i < 0 || table.rowOf[i] < 0) return;
        deferred[table.rowOf[i]] = on;
        givenUp[table.rowOf[i]] = on;
    }

    /** Works out {@link #givenUp} and {@link #cells} for the rows as they are now. */
    void update(boolean deferredChanged) {
        int n = 0;
        for (int r : table.dependents) {
            live[r] = buildable(r) && canLive(r);
            if (live[r]) work[n++] = r;
        }
        while (n > 0) {
            for (int r : table.waiting[work[--n]]) {
                if (live[r] || !buildable(r) || !canLive(r)) continue;
                live[r] = true;
                work[n++] = r;
            }
        }
        boolean changed = deferredChanged;
        for (int r : table.dependents) {
            boolean now = deferred[r] || (rows.present[r] && !live[r]);
            changed |= now != givenUp[r];
            givenUp[r] = now;
        }
        if (!changed) return;
        Set<Cell> out = new TreeSet<>(deferredCells);
        for (int r : table.dependents) if (givenUp[r]) out.add(table.cell[r]);
        cells = Set.copyOf(out);
    }

    private boolean buildable(int r) {
        return rows.present[r] && !deferred[r];
    }

    private boolean canLive(int r) {
        GivenUp.Support s = table.support[r];
        if (s.hangs()) return lives(table.first[r]) || free(table.first[r], s.first());
        return lives(table.first[r]) || lives(table.second[r])
            || (rows.firstSolid[r] && free(table.first[r], s.first()))
            || (rows.secondSolid[r] && free(table.second[r], s.second()))
            || hangsFree(r, s);
    }

    /** A log that stands up over nothing at all gets a column under it, as any other floating block gets one beside it. */
    private boolean hangsFree(int r, GivenUp.Support s) {
        return s.first().y() < s.second().y() && free(table.first[r], s.first()) && BlockState.isAir(board.world().state(s.first()));
    }

    private boolean lives(int r) {
        return r >= 0 && buildable(r) && (table.support[r] == null || live[r]);
    }

    /** The cell is neither still to place nor deferred. */
    private boolean free(int r, Cell c) {
        return r >= 0 ? !rows.present[r] && !deferred[r] : !deferredCells.contains(c);
    }
}
