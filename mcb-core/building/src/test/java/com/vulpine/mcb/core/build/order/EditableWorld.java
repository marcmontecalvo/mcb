package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A golden world that the replay edits: writes sit over the recorded form and every real change is
 * reported to the listeners (the board), the way the adapter reports server changes. States are kept
 * as written, like Python's dict worlds.
 */
final class EditableWorld implements WorldView {
    private final WorldView base;
    private final Map<Cell, String> edits = new HashMap<>();
    private final List<WorldChanges> listeners = new ArrayList<>();

    EditableWorld(WorldView base) {
        this.base = base;
    }

    @Override
    public String state(Cell c) {
        return edits.containsKey(c) ? edits.get(c) : base.state(c);
    }

    void set(Cell c, String state) {
        String was = state(c);
        edits.put(c, state);
        if (!Objects.equals(was, state)) for (WorldChanges l : listeners) l.onChange(c, was, state);
    }

    EditableWorld listen(WorldChanges l) {
        listeners.add(l);
        return this;
    }
}
