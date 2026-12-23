package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.CellData;
import com.vulpine.mcb.core.item.SignText;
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
 * What is still to go into the containers of a template and onto its signs. A slot that was seen to hold its items is
 * done for the job: hoppers move what they get and furnaces burn it, so what a slot holds later says nothing about the
 * build.
 */
public final class Contents {
    private static final class Box {
        /** The block was put there empty, or somebody looked at what it holds or says. */
        private boolean known;
        private final List<SlotItem> left;
        private SignText says = SignText.BLANK;

        private Box(List<SlotItem> all) {
            left = new ArrayList<>(all);
        }
    }

    private final Map<Cell, CellData> data;
    /** The containers and signs with something still to do, in cell order. */
    private final Map<Cell, Box> open = new TreeMap<>();

    Contents(Map<Cell, CellData> data) {
        this.data = data;
        data.forEach((c, d) -> {
            if (asks(d)) open.put(c, new Box(d.slots()));
        });
    }

    private static boolean asks(CellData d) {
        return !d.slots().isEmpty() || d.sign() != null;
    }

    /** The containers and signs something is still to go into or onto, or that nobody has looked at yet. */
    public Set<Cell> open() {
        return Collections.unmodifiableSet(open.keySet());
    }

    /** Everything the template puts in or on it is, or was, there. */
    public boolean done(Cell c) {
        return !open.containsKey(c);
    }

    /** What it holds or says now is known; until then a body looks before anybody fetches anything for it. */
    public boolean known(Cell c) {
        Box box = open.get(c);
        return box == null || box.known;
    }

    /** What still has to go in, by slot. */
    public List<SlotItem> left(Cell c) {
        Box box = open.get(c);
        return box == null ? List.of() : Collections.unmodifiableList(box.left);
    }

    /** What the sign is to say when it does not yet; null for one that does and for anything else. */
    public SignText sign(Cell c) {
        return open.containsKey(c) ? data.get(c).sign() : null;
    }

    /** What it says now, as far as anybody knows. */
    public SignText says(Cell c) {
        Box box = open.get(c);
        return box == null ? SignText.BLANK : box.says;
    }

    /** The items all that is left takes: what goes in, and a sign's dyes, ink and wax. */
    public Map<String, Integer> cost(Cell c) {
        SignText sign = sign(c);
        return sign == null ? SlotItem.cost(left(c)) : sign.cost(says(c));
    }

    /** The block was put there just now, or is gone: whatever was in it or on it is not any more. */
    void emptied(Cell c) {
        CellData d = data.get(c);
        if (d == null || !asks(d)) return;
        Box box = new Box(d.slots());
        box.known = true;
        open.put(c, box);
    }

    /** A body saw this in its slots. True when that changes what is to do. */
    boolean saw(Cell c, Collection<SlotItem> inside) {
        Box box = open.get(c);
        if (box == null || sign(c) != null) return false;
        boolean changed = !box.known | box.left.removeIf(s -> s.in(inside));
        box.known = true;
        if (box.left.isEmpty()) open.remove(c);
        return changed;
    }

    /** A body read this on the sign. True when that changes what is to do. */
    boolean read(Cell c, SignText now) {
        SignText wanted = sign(c);
        if (wanted == null) return false;
        Box box = open.get(c);
        boolean changed = !box.known || !box.says.equals(now);
        box.known = true;
        box.says = now;
        if (wanted.in(now)) open.remove(c);
        return changed;
    }
}
