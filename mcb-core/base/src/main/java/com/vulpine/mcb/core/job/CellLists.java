package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Cells as the plain data of a saved job ({@link Job#saved}): {@code [x, y, z, x, y, z, ...]}, short enough for a site of
 * thousands. Reading takes what a JSON reader gives (numbers may be doubles) and refuses anything else
 * ({@code bad_saved: <what>}).
 */
public final class CellLists {
    private CellLists() {}

    public static IllegalArgumentException bad(String what) {
        return new IllegalArgumentException("bad_saved: " + what);
    }

    public static List<Integer> flat(Collection<Cell> cells) {
        List<Integer> out = new ArrayList<>(cells.size() * 3);
        for (Cell c : cells) {
            out.add(c.x());
            out.add(c.y());
            out.add(c.z());
        }
        return out;
    }

    /** The cells in the order they were saved; none for an absent list. */
    public static List<Cell> cells(Object saved, String what) {
        if (saved == null) return List.of();
        if (!(saved instanceof List<?> flat) || flat.size() % 3 != 0) throw bad(what);
        List<Cell> out = new ArrayList<>(flat.size() / 3);
        for (int i = 0; i < flat.size(); i += 3) {
            out.add(new Cell(whole(flat.get(i), what), whole(flat.get(i + 1), what), whole(flat.get(i + 2), what)));
        }
        return out;
    }

    /** Cells with a block state each, as {@code {state: [x, y, z, ...]}}. */
    public static Map<String, Object> byState(Map<Cell, String> states) {
        Map<String, List<Cell>> cells = new TreeMap<>();
        states.forEach((c, state) -> cells.computeIfAbsent(state, s -> new ArrayList<>()).add(c));
        Map<String, Object> out = new LinkedHashMap<>();
        cells.forEach((state, list) -> out.put(state, flat(list)));
        return out;
    }

    public static Map<Cell, String> states(Object saved, String what) {
        Map<Cell, String> out = new LinkedHashMap<>();
        map(saved, what).forEach((state, list) -> cells(list, what).forEach(c -> out.put(c, state)));
        return out;
    }

    /** An object with text keys; empty for an absent one. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Object saved, String what) {
        if (saved == null) return Map.of();
        if (!(saved instanceof Map<?, ?> m) || !m.keySet().stream().allMatch(String.class::isInstance)) throw bad(what);
        return (Map<String, Object>) m;
    }

    public static List<?> list(Object saved, String what) {
        if (saved == null) return List.of();
        if (!(saved instanceof List<?> l)) throw bad(what);
        return l;
    }

    public static String text(Object saved, String what) {
        if (!(saved instanceof String s)) throw bad(what);
        return s;
    }

    public static int whole(Object saved, String what) {
        return Math.toIntExact(number(saved, what));
    }

    public static long number(Object saved, String what) {
        if (!(saved instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue())) throw bad(what);
        return n.longValue();
    }
}
