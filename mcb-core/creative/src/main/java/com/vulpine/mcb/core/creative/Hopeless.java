package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.Face;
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
    /** Those of them that are only left because they would shut something in, which work on that can change. */
    private final Set<Cell> shutting = new HashSet<>();

    private static Cell region(Cell cell) {
        return new Cell(Math.floorDiv(cell.x(), REGION), Math.floorDiv(cell.y(), REGION), Math.floorDiv(cell.z(), REGION));
    }

    void add(Cell cell) {
        cells.computeIfAbsent(region(cell), r -> new HashSet<>()).add(cell);
    }

    /** One that has a stand, but would shut in a body or what is still to be done. */
    void addShutting(Cell cell) {
        add(cell);
        shutting.add(cell);
    }

    boolean contains(Cell cell) {
        return !cells.isEmpty() && cells.getOrDefault(region(cell), Set.of()).contains(cell);
    }

    void remove(Cell cell) {
        cells.getOrDefault(region(cell), new HashSet<>()).remove(cell);
    }

    void clear() {
        cells.clear();
        shutting.clear();
    }

    /** A block was put where nothing was: it hides more than before, and only what it touches can be placed against it. */
    void filled(Cell cell) {
        if (cells.isEmpty()) {
            return;
        }
        remove(cell);
        for (Face face : Face.values()) {
            remove(face.step(cell));
        }
        Cell at = region(cell);
        shutting.removeIf(c -> {
            boolean near = beside(at, region(c));
            if (near) {
                remove(c);
            }
            return near;
        });
    }

    private static boolean beside(Cell a, Cell b) {
        return Math.abs(a.x() - b.x()) <= 1 && Math.abs(a.y() - b.y()) <= 1 && Math.abs(a.z() - b.z()) <= 1;
    }

    /** A block is gone or another one: the cells round it may have a stand now. */
    void changed(Cell cell) {
        if (cells.isEmpty()) {
            return;
        }
        Cell at = region(cell);
        shutting.removeIf(c -> beside(at, region(c)));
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
