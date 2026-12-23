package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

/** Cuts the cells of a layer into one compact piece for each body, all about as large, each on the side its body is on. */
final class Shares {
    private Shares() {
    }

    static Map<String, List<Cell>> split(Collection<Cell> cells, Map<String, Cell> bodies) {
        Map<String, List<Cell>> out = new LinkedHashMap<>();
        cut(new ArrayList<>(cells), new ArrayList<>(bodies.keySet()), bodies, out);
        return out;
    }

    private static void cut(List<Cell> cells, List<String> ids, Map<String, Cell> bodies, Map<String, List<Cell>> out) {
        if (ids.size() <= 1) {
            ids.forEach(id -> out.put(id, cells));
            return;
        }
        boolean wide = extent(cells, Cell::x) >= extent(cells, Cell::z);
        Comparator<Cell> along = wide ? Comparator.comparingInt(Cell::x).thenComparingInt(Cell::z)
                : Comparator.comparingInt(Cell::z).thenComparingInt(Cell::x);
        cells.sort(along.thenComparingInt(Cell::y));
        ids.sort(Comparator.comparing((String id) -> bodies.get(id), along).thenComparing(Comparator.naturalOrder()));
        int half = ids.size() / 2;
        int at = Math.round((float) cells.size() * half / ids.size());
        cut(new ArrayList<>(cells.subList(0, at)), new ArrayList<>(ids.subList(0, half)), bodies, out);
        cut(new ArrayList<>(cells.subList(at, cells.size())), new ArrayList<>(ids.subList(half, ids.size())), bodies,
                out);
    }

    private static int extent(List<Cell> cells, ToIntFunction<Cell> axis) {
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (Cell cell : cells) {
            min = Math.min(min, axis.applyAsInt(cell));
            max = Math.max(max, axis.applyAsInt(cell));
        }
        return cells.isEmpty() ? 0 : max - min;
    }
}
