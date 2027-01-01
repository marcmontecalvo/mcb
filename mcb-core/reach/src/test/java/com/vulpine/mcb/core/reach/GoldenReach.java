package com.vulpine.mcb.core.reach;

import com.google.gson.Gson;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Reading the recorded Python outputs and tallying where Java differs, by named category. */
final class GoldenReach {
    private GoldenReach() {}

    @SuppressWarnings("unchecked")
    static Map<String, Object> file(String relative) {
        return new Gson().fromJson(Golden.files().text(relative), Map.class);
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> cases(Map<String, Object> file) {
        return (List<Map<String, Object>>) file.get("cases");
    }

    @SuppressWarnings("unchecked")
    static Cell cell(Object o) {
        var l = (List<Object>) o;
        return new Cell(((Number) l.get(0)).intValue(), ((Number) l.get(1)).intValue(), ((Number) l.get(2)).intValue());
    }

    @SuppressWarnings("unchecked")
    static Vec vec(Object o) {
        var l = (List<Object>) o;
        return new Vec(((Number) l.get(0)).doubleValue(), ((Number) l.get(1)).doubleValue(), ((Number) l.get(2)).doubleValue());
    }

    /** A {@code required} / {@code sources} field: null, one cell or a list of cells. */
    @SuppressWarnings("unchecked")
    static Set<Cell> cellSet(Object o) {
        var out = new HashSet<Cell>();
        if (o == null) return out;
        var l = (List<Object>) o;
        if (!l.isEmpty() && l.get(0) instanceof Number) {
            out.add(cell(l));
            return out;
        }
        for (Object c : l) out.add(cell(c));
        return out;
    }

    /** Disagreements by category: the case indexes in each. A case in no category agrees. */
    static final class Tally {
        final String name;
        final int total;
        final Map<String, Set<Integer>> found = new TreeMap<>();
        final Map<Integer, String> detail = new LinkedHashMap<>();

        Tally(String name, int total) {
            this.name = name;
            this.total = total;
        }

        void differ(String category, int index, String why) {
            found.computeIfAbsent(category, k -> new TreeSet<>()).add(index);
            detail.put(index, category + ": " + why);
        }

        int differing() {
            int n = 0;
            for (var s : found.values()) n += s.size();
            return n;
        }

        /** Writes build/golden-report/&lt;name&gt;.txt for whoever wants to read the cases. */
        void write() {
            try {
                Path dir = Path.of("build", "golden-report");
                Files.createDirectories(dir);
                var lines = new ArrayList<String>();
                lines.add(name + ": " + (total - differing()) + "/" + total + " agree");
                found.forEach((k, v) -> lines.add(k + " (" + v.size() + "): " + v));
                detail.forEach((i, d) -> lines.add("#" + i + " " + d));
                Files.write(dir.resolve(name + ".txt"), lines);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
    }

    /** "1,5,9" as the set {1, 5, 9}: how a test pins the cases of one category. */
    static Set<Integer> ids(String list) {
        var out = new TreeSet<Integer>();
        if (list.isBlank()) return out;
        for (String s : list.split(",")) out.add(Integer.parseInt(s.trim()));
        return out;
    }

    /** The click is on one of the four points Python's grid of 19 did not have: near a side edge, a quarter up or down. */
    static boolean onASideEdge(Click click) {
        Vec at = click.hit();
        Cell block = click.source();
        boolean flat = click.face() == Face.UP || click.face() == Face.DOWN;
        double across = Math.abs((click.face() == Face.EAST || click.face() == Face.WEST ? at.z() - block.z() : at.x() - block.x()) - 0.5);
        double along = Math.abs((flat ? at.z() - block.z() : at.y() - block.y()) - 0.5);
        return Math.abs(across - 0.44) < 0.005 && Math.abs(along - 0.25) < 0.005;
    }
}
