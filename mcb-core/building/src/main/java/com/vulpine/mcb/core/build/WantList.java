package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.AbstractList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import java.util.function.ToIntFunction;

/** The cells still to do, in build order, each at a known place in the list. Never changes. */
final class WantList extends AbstractList<Assignment.Want> implements RandomAccess {
    private final Assignment.Want[] wants;
    private final ToIntFunction<Cell> position;

    /** @param position where a cell is in {@code wants}, -1 when it is not; both are kept, not copied */
    WantList(Assignment.Want[] wants, ToIntFunction<Cell> position) {
        this.wants = wants;
        this.position = position;
    }

    static WantList of(List<Assignment.Want> wants) {
        if (wants instanceof WantList list) return list;
        Map<Cell, Integer> at = new HashMap<>();
        for (Assignment.Want w : wants) at.put(w.cell(), at.size());
        if (at.size() != wants.size()) throw new IllegalArgumentException("a cell is wanted twice");
        return new WantList(wants.toArray(new Assignment.Want[0]), c -> at.getOrDefault(c, -1));
    }

    @Override
    public Assignment.Want get(int i) {
        return wants[i];
    }

    @Override
    public int size() {
        return wants.length;
    }

    int position(Cell c) {
        return position.applyAsInt(c);
    }
}
