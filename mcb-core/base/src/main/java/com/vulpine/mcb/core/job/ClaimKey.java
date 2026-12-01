package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.world.Cell;

/** What a claim holds: a kind (cell, stand, container, station, tree, zone) and its value; ordered by text. */
public record ClaimKey(String kind, String value) implements Comparable<ClaimKey> {
    public ClaimKey {
        if (kind.isEmpty() || value.isEmpty()) throw new IllegalArgumentException("claim key needs a kind and a value");
    }

    /** The kinds, as {@link ClaimTable#ofKind} takes them; all but a zone name a cell ({@code Cell.parse(value())}). */
    public static final String CELL = "cell", STAND = "stand", CONTAINER = "container", STATION = "station", TREE = "tree", ZONE = "zone";

    /** A cell being edited (broken, placed, used). */
    public static ClaimKey cell(Cell c) { return new ClaimKey(CELL, c.text()); }

    /** A standing cell a body is heading to or working from. */
    public static ClaimKey stand(Cell c) { return new ClaimKey(STAND, c.text()); }

    public static ClaimKey container(Cell c) { return new ClaimKey(CONTAINER, c.text()); }

    /** The placement spot of a shared crafting station. */
    public static ClaimKey station(Cell c) { return new ClaimKey(STATION, c.text()); }

    /** A whole tree, by the log it stands on: the body that takes it down. */
    public static ClaimKey tree(Cell base) { return new ClaimKey(TREE, base.text()); }

    public static ClaimKey zone(String name) { return new ClaimKey(ZONE, name); }

    @Override
    public String toString() {
        return kind + ":" + value;
    }

    @Override
    public int compareTo(ClaimKey o) {
        return toString().compareTo(o.toString());
    }
}
