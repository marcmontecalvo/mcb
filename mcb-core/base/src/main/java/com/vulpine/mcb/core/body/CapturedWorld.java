package com.vulpine.mcb.core.body;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The blocks a recording needs to replay: the box around the body wherever it has been. A move can carry the body far
 * from its start, so the box follows it. Each cell is read once, the first time the box reaches it.
 */
public final class CapturedWorld {
    private final Function<Cell, String> state;
    private final int radius, down, up;
    private final Map<Cell, String> cells = new HashMap<>();
    private Cell covered;

    /** {@code state} gives a block's state string, or null for a cell that is not loaded. */
    public CapturedWorld(Function<Cell, String> state, int radius, int down, int up) {
        this.state = state;
        this.radius = radius;
        this.down = down;
        this.up = up;
    }

    /** Takes in the box around {@code at} (the body's feet cell). */
    public void cover(Cell at) {
        if (at.equals(covered)) return;
        boolean complete = true;
        for (int y = at.y() - down; y <= at.y() + up; y++)
            for (int z = at.z() - radius; z <= at.z() + radius; z++)
                for (int x = at.x() - radius; x <= at.x() + radius; x++) {
                    var cell = new Cell(x, y, z);
                    if (cells.containsKey(cell)) continue;
                    var found = state.apply(cell);
                    if (found == null) complete = false;
                    else cells.put(cell, found);
                }
        covered = complete ? at : null;
    }

    /** Everything seen that is not air, as runs along x. */
    public List<MoveScript.Fill> fills() {
        var solid = cells.entrySet().stream().filter(e -> !air(e.getValue()))
                .sorted(Map.Entry.comparingByKey(Comparator.comparingInt(Cell::y).thenComparingInt(Cell::z).thenComparingInt(Cell::x)))
                .toList();
        var fills = new ArrayList<MoveScript.Fill>();
        for (var e : solid) {
            var c = e.getKey();
            var last = fills.isEmpty() ? null : fills.getLast();
            if (last != null && last.y1() == c.y() && last.z1() == c.z() && last.x2() == c.x() - 1 && last.state().equals(e.getValue()))
                fills.set(fills.size() - 1, new MoveScript.Fill(last.x1(), c.y(), c.z(), c.x(), c.y(), c.z(), e.getValue()));
            else fills.add(new MoveScript.Fill(c.x(), c.y(), c.z(), c.x(), c.y(), c.z(), e.getValue()));
        }
        return fills;
    }

    private static boolean air(String state) {
        var name = BlockState.name(state);
        return name.equals("minecraft:air") || name.equals("minecraft:cave_air") || name.equals("minecraft:void_air");
    }
}
