package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.world.Cell;
import java.util.Map;

/** Cells listed one by one, anywhere: a template made by hand. */
final class ListedCells extends TemplateCells {
    private final Cell[] cells;
    private final int[] kind;
    private final CellIndex index;

    ListedCells(Cell[] cells, int[] kind, String[] states) {
        super(states);
        this.cells = cells;
        this.kind = kind;
        index = new CellIndex(cells);
    }

    private ListedCells(ListedCells of, int[] kind, String[] states) {
        super(states);
        cells = of.cells;
        index = of.index;
        this.kind = kind;
    }

    @Override
    TemplateCells with(Map<Cell, String> changed) {
        int[] now = kind.clone();
        return new ListedCells(this, now, withStates(changed, (i, k) -> now[i] = k));
    }

    @Override
    public int size() {
        return cells.length;
    }

    @Override
    public Cell cell(int i) {
        return cells[i];
    }

    @Override
    public int index(int x, int y, int z) {
        return index.of(x, y, z);
    }

    @Override
    public int kind(int i) {
        return kind[i];
    }
}
