package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.Gate;
import com.vulpine.mcb.core.build.rules.GateReason;
import com.vulpine.mcb.core.build.rules.GivenUp;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.BitSet;
import java.util.Set;

/**
 * What the place rules read from the world, kept per row and read again only round the cells the board says have
 * changed. A row's facts come from its own cell and its six neighbours, so a changed cell touches at most seven rows.
 *
 * <p>A chunk that loads changes no block the board hears of. A row with an unloaded neighbour is therefore read again
 * at every refresh until all of them are known; one whose neighbour unloads keeps what was last seen there.
 */
final class LiveRows {
    private static final int[][] SIDES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private final BuildBoard board;
    private final PlaceTable table;
    /** The cell is still to place. The other facts of a row are only kept up while it is. */
    final boolean[] present;
    final GateReason[] gate;
    /** The cell below is solid. */
    final boolean[] ground;
    /** The support's first, or second, cell is solid in the world. */
    final boolean[] firstSolid, secondSolid;
    /** The rows still to place, in the plan's order: the first {@link #count} are valid. */
    final int[] order;
    int count;

    private final BitSet unsure = new BitSet();
    private Set<Cell> leftOut = Set.of();
    private long seen = -1;
    private boolean reorder;

    LiveRows(BuildBoard board, PlaceTable table) {
        this.board = board;
        this.table = table;
        present = new boolean[table.size];
        gate = new GateReason[table.size];
        ground = new boolean[table.size];
        firstSolid = new boolean[table.size];
        secondSolid = new boolean[table.size];
        order = new int[table.size];
    }

    /** These cells are not to be placed, whatever the board says: they are no rows of the plan while they are named here. */
    void leaveOut(Set<Cell> cells) {
        if (cells.equals(leftOut)) return;
        Set<Cell> before = leftOut;
        leftOut = Set.copyOf(cells);
        if (seen < 0) return; // every row is read at the first refresh
        before.forEach(this::readAt);
        leftOut.forEach(this::readAt);
    }

    /** Brings the rows up to the board's version. */
    void refresh() {
        if (seen < 0 || !board.changedSince(seen, this::readRound)) {
            for (int r = 0; r < table.size; r++) read(r);
        } else {
            for (int r = unsure.nextSetBit(0); r >= 0; r = unsure.nextSetBit(r + 1)) read(r);
        }
        seen = board.version();
        if (reorder) order();
    }

    private void readRound(Cell c) {
        readAt(c);
        for (int[] s : SIDES) readAt(c.offset(s[0], s[1], s[2]));
    }

    private void readAt(Cell c) {
        int i = board.index(c);
        if (i >= 0 && table.rowOf[i] >= 0) read(table.rowOf[i]);
    }

    /** The template wants the fluid under a cell: it is no hole to fill. */
    private boolean wetBelow(Cell c) {
        int below = board.index(c.offset(0, -1, 0));
        return below >= 0 && States.isWet(board.target(below));
    }

    private void read(int r) {
        boolean was = present[r];
        present[r] = board.verdictAt(table.index[r]) == Verdict.PLACE && !leftOut.contains(table.cell[r]);
        if (was != present[r]) reorder = true;
        if (!present[r]) {
            unsure.clear(r);
            return;
        }
        WorldView world = board.world();
        Cell c = table.cell[r];
        gate[r] = Gate.check(c, table.facts.placeState(table.index[r]), world, board.facts(), wetBelow(c));
        boolean below = solid(c.offset(0, -1, 0));
        if (below != ground[r]) reorder = true;
        ground[r] = below;
        GivenUp.Support s = table.support[r];
        if (s != null && !s.hangs()) {
            firstSolid[r] = solid(s.first());
            secondSolid[r] = solid(s.second());
        }
        boolean unknown = false;
        for (int[] v : SIDES) unknown |= world.state(c.offset(v[0], v[1], v[2])) == null;
        unsure.set(r, unknown);
    }

    private boolean solid(Cell c) {
        return States.isSolid(board.world().state(c), board.facts());
    }

    /** Layer by layer: what stands on something solid first, each half in row order. */
    private void order() {
        count = 0;
        for (int layer = 0; layer + 1 < table.layers.length; layer++) {
            int from = table.layers[layer], to = table.layers[layer + 1];
            for (int r = from; r < to; r++) if (present[r] && ground[r]) order[count++] = r;
            for (int r = from; r < to; r++) if (present[r] && !ground[r]) order[count++] = r;
        }
        reorder = false;
    }
}
