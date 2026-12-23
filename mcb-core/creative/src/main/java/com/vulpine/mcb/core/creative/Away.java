package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The cells that could not be read because their chunk is not loaded. Nothing tells of a chunk that comes in, so one cell
 * of each is read again now and then.
 */
final class Away {
    private record Chunk(int x, int z) {
        static Chunk of(Cell cell) {
            return new Chunk(cell.x() >> 4, cell.z() >> 4);
        }
    }

    private final Map<Chunk, Set<Cell>> cells = new HashMap<>();

    void add(Cell cell) {
        cells.computeIfAbsent(Chunk.of(cell), c -> new HashSet<>()).add(cell);
    }

    void remove(Cell cell) {
        if (cells.isEmpty()) {
            return;
        }
        cells.computeIfPresent(Chunk.of(cell), (c, all) -> {
            all.remove(cell);
            return all.isEmpty() ? null : all;
        });
    }

    boolean isEmpty() {
        return cells.isEmpty();
    }

    List<Cell> all() {
        List<Cell> out = new ArrayList<>();
        cells.values().forEach(out::addAll);
        return out;
    }

    /** The cells of the chunks that are there now. */
    List<Cell> back(WorldView view) {
        List<Cell> out = new ArrayList<>();
        for (Set<Cell> chunk : cells.values()) {
            if (view.state(chunk.iterator().next()) != null) {
                out.addAll(chunk);
            }
        }
        return out;
    }
}
