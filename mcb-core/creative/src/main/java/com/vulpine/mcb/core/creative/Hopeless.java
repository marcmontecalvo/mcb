package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Cells no body in the open can work as things are: what one has looked for, no other looks for again, until something
 * changes near the cell. On a large site something always changes somewhere, and looking at them all again each time took
 * up all the planning there is.
 */
final class Hopeless {
    /** Wider than a body reaches: what is further off than the next region changes nothing about a stand. */
    private static final int REGION = Spaces.SIZE;

    private final Map<Cell, Set<Cell>> cells = new HashMap<>();

    private static Cell region(Cell cell) {
        return new Cell(Math.floorDiv(cell.x(), REGION), Math.floorDiv(cell.y(), REGION), Math.floorDiv(cell.z(), REGION));
    }

    void add(Cell cell) {
        cells.computeIfAbsent(region(cell), r -> new HashSet<>()).add(cell);
    }

    boolean contains(Cell cell) {
        return !cells.isEmpty() && cells.getOrDefault(region(cell), Set.of()).contains(cell);
    }

    void remove(Cell cell) {
        cells.getOrDefault(region(cell), new HashSet<>()).remove(cell);
    }

    void clear() {
        cells.clear();
    }

    /** A block has changed: the cells round it may have a stand now. */
    void changed(Cell cell) {
        if (cells.isEmpty()) {
            return;
        }
        Cell at = region(cell);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    cells.remove(at.offset(dx, dy, dz));
                }
            }
        }
    }

    /** Those in one section of the site ({@link Spaces#sectionOf}). */
    Set<Cell> section(Cell section) {
        return cells.getOrDefault(section, Set.of());
    }

    List<Cell> all() {
        List<Cell> out = new ArrayList<>();
        cells.values().forEach(out::addAll);
        return out;
    }
}
