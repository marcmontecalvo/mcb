package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** How far a build is, counted as its cells change: a large plan is far too big to count over again every tick. */
final class Progress {
    enum Mark { MISSING, WRONG, UNKNOWN }

    private final Map<Cell, String> targets;
    /** The cells that are not as they should be; at first that is all of them. */
    private final Map<Cell, Mark> open = new HashMap<>();
    private final int[] counts = new int[Mark.values().length];
    private final int blocks;
    private int blocksOpen;

    Progress(Map<Cell, String> targets) {
        this.targets = targets;
        targets.keySet().forEach(cell -> mark(cell, Mark.MISSING));
        blocks = blocksOpen;
    }

    /** What the cell is now; null when it is as it should be. Cells outside the plan are not counted. */
    void mark(Cell cell, Mark now) {
        String want = targets.get(cell);
        if (want == null) {
            return;
        }
        Mark before = now == null ? open.remove(cell) : open.put(cell, now);
        if (before != null) {
            counts[before.ordinal()]--;
        }
        if (now != null) {
            counts[now.ordinal()]++;
        }
        if ((before == null) != (now == null) && !BlockState.isAir(want)) {
            blocksOpen += now == null ? -1 : 1;
        }
    }

    /** The cell has changed and has not been looked at yet. */
    void changed(Cell cell) {
        if (!open.containsKey(cell)) {
            mark(cell, Mark.MISSING);
        }
    }

    /** {@code done} of {@code total} blocks, and how many cells are not as they should be. */
    Map<String, Object> report() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("done", blocks - blocksOpen);
        out.put("total", blocks);
        out.put("counts", Map.of("correct", targets.size() - open.size(), "wrong", counts[Mark.WRONG.ordinal()],
                "unknown", counts[Mark.UNKNOWN.ordinal()], "missing", counts[Mark.MISSING.ordinal()]));
        return out;
    }
}
