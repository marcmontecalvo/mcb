package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.CellData;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What is still to go into the containers of a template. A slot that was seen to hold its items is done for the job:
 * hoppers move what they get and furnaces burn it, so what a slot holds later says nothing about the build.
 */
public final class Contents {
    private static final class Box {
        /** The block was put there empty, or somebody looked into it. */
        private boolean known;
        private final List<SlotItem> left;

        private Box(List<SlotItem> all) {
            left = new ArrayList<>(all);
        }
    }

    private final Map<Cell, CellData> data;
    /** The containers with something still to do, in cell order. */
    private final Map<Cell, Box> open = new TreeMap<>();

    Contents(Map<Cell, CellData> data) {
        this.data = data;
        data.forEach((c, d) -> {
            if (!d.slots().isEmpty()) open.put(c, new Box(d.slots()));
        });
    }

    /** The containers something is still to go into, or that nobody has looked into yet. */
    public Set<Cell> open() {
        return Collections.unmodifiableSet(open.keySet());
    }

    /** Everything the template puts there is, or was, in it. */
    public boolean done(Cell c) {
        return !open.containsKey(c);
    }

    /** What it holds now is known; until then a body looks before anybody fetches anything for it. */
    public boolean known(Cell c) {
        Box box = open.get(c);
        return box == null || box.known;
    }

    /** What still has to go in, by slot. */
    public List<SlotItem> left(Cell c) {
        Box box = open.get(c);
        return box == null ? List.of() : Collections.unmodifiableList(box.left);
    }

    /** The block was put there just now, or is gone: whatever was in it is not any more. */
    void emptied(Cell c) {
        CellData d = data.get(c);
        if (d == null || d.slots().isEmpty()) return;
        Box box = new Box(d.slots());
        box.known = true;
        open.put(c, box);
    }

    /** A body saw this in its slots. True when that changes what is to do. */
    boolean saw(Cell c, Collection<SlotItem> inside) {
        Box box = open.get(c);
        if (box == null) return false;
        boolean changed = !box.known | box.left.removeIf(s -> s.in(inside));
        box.known = true;
        if (box.left.isEmpty()) open.remove(c);
        return changed;
    }
}
