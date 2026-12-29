package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.site.Column;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Who was asked to take which part of the build ("you take the roof"), and what to call the part a body has. A part is a
 * wish, not a fence: its body does what is left of it before anything else and nobody else is given it meanwhile, but a body
 * with nothing to do helps there, and a person builds where they like.
 */
final class Parts {
    /** What a player can ask for by name. */
    enum Part {
        NORTH, SOUTH, EAST, WEST, UPSTAIRS, DOWNSTAIRS, ROOF;

        static Part of(String name) {
            try {
                return valueOf(name.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                throw new IllegalArgumentException("bad_request: part: one of " + String.join(", ", names()));
            }
        }

        static List<String> names() {
            return java.util.Arrays.stream(values()).map(p -> p.name().toLowerCase(Locale.ROOT)).toList();
        }

        String words() {
            return switch (this) {
                case NORTH, SOUTH, EAST, WEST -> "the " + name().toLowerCase(Locale.ROOT) + " side";
                case UPSTAIRS, DOWNSTAIRS -> name().toLowerCase(Locale.ROOT);
                case ROOF -> "the roof";
            };
        }
    }

    /** This far from the middle, as a share of the half width, work is on a side. */
    private static final double ASIDE = 0.25;

    private final Box bounds;
    /** The highest block of each column of the drawing. */
    private final Map<Column, Integer> tops = new HashMap<>();
    private final Map<String, Part> wishes = new TreeMap<>();

    Parts(Template template) {
        bounds = template.bounds();
        template.cells().forEach((c, state) -> {
            if (!BlockState.isAir(state)) tops.merge(Column.of(c), c.y(), Math::max);
        });
    }

    /** {@code part} null: the body has no wish any more. */
    void wish(String body, Part part) {
        if (part == null) wishes.remove(body);
        else wishes.put(body, part);
    }

    Map<String, Part> wishes() {
        return Map.copyOf(wishes);
    }

    boolean contains(Part part, Cell c) {
        double x = c.x() + 0.5 - (bounds.min().x() + bounds.max().x() + 1) / 2.0, z = c.z() + 0.5 - (bounds.min().z() + bounds.max().z() + 1) / 2.0;
        // the ground floor and what lies under it are downstairs
        boolean up = c.y() > (bounds.min().y() + bounds.max().y()) / 2;
        return switch (part) {
            case NORTH -> z < 0;
            case SOUTH -> z > 0;
            case WEST -> x < 0;
            case EAST -> x > 0;
            case UPSTAIRS -> up;
            case DOWNSTAIRS -> !up;
            // what has the sky over it, but not the path in the garden
            case ROOF -> up && c.y() == tops.getOrDefault(Column.of(c), Integer.MIN_VALUE);
        };
    }

    /**
     * The wishes with something to do among the {@code ready} cells, of the bodies at work: who has the roof helps with the walls
     * until there is a roof to build.
     */
    Map<String, Part> live(Collection<Cell> ready, Set<String> atWork) {
        if (wishes.isEmpty()) return Map.of();
        Map<String, Part> out = new LinkedHashMap<>();
        wishes.forEach((body, part) -> {
            if (atWork.contains(body) && ready.stream().anyMatch(c -> contains(part, c))) out.put(body, part);
        });
        return out;
    }

    /**
     * Whose the cell is: of those who asked for it the one whose ground it is on, or one of them for each stretch of eight
     * blocks; nobody's while the body whose ground it is on is busy with a part elsewhere.
     */
    String owner(Cell c, String ground, Map<String, Part> live) {
        if (live.isEmpty()) return ground;
        List<String> asked = new ArrayList<>();
        live.forEach((body, part) -> {
            if (contains(part, c)) asked.add(body);
        });
        if (asked.contains(ground)) return ground;
        if (!asked.isEmpty()) return asked.get(Math.floorMod(Math.floorDiv(c.x(), 8) + Math.floorDiv(c.z(), 8), asked.size()));
        return live.containsKey(ground) ? null : ground;
    }

    /** What to call the ground these columns are on: "the north side", "the south-east corner", "the middle". */
    String words(Map<Column, Integer> work) {
        double x = 0, z = 0, n = 0;
        for (Map.Entry<Column, Integer> e : work.entrySet()) {
            x += (e.getKey().x() + 0.5) * e.getValue();
            z += (e.getKey().z() + 0.5) * e.getValue();
            n += e.getValue();
        }
        if (n == 0) return null;
        double east = aside(x / n, bounds.min().x(), bounds.max().x() + 1), south = aside(z / n, bounds.min().z(), bounds.max().z() + 1);
        String ns = south <= -ASIDE ? "north" : south >= ASIDE ? "south" : "", ew = east <= -ASIDE ? "west" : east >= ASIDE ? "east" : "";
        if (ns.isEmpty() && ew.isEmpty()) return "the middle";
        return ns.isEmpty() || ew.isEmpty() ? "the " + ns + ew + " side" : "the " + ns + "-" + ew + " corner";
    }

    private static double aside(double at, int low, int high) {
        return (at - (low + high) / 2.0) / ((high - low) / 2.0);
    }
}
