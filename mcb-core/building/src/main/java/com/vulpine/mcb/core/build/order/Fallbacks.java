package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.rules.GateReason;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.scaffold.Columns;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Step 9 of next_actions (build_plan.py 1526-1566): what to do when nothing can be placed. */
final class Fallbacks {
    static final String FILL_ITEM = ItemIds.DIRT;
    /** Scaffolding first; then blocks any body carries or can gather. */
    static final List<String> SCAFFOLD_ITEMS =
        List.of(ItemIds.SCAFFOLDING, ItemIds.DIRT,"minecraft:cobblestone", "minecraft:netherrack");

    private Fallbacks() {}

    /**
     * The first fallback over {@code cells} in order, or null. A cell waiting on the cell below it (still
     * to place) needs nothing; one over water gets dirt filled up from the bed; a floating one, or one
     * with nothing solid under it, gets a scaffold. Only a surplus over what the build itself still needs
     * may be spent on it.
     */
    static Fallback first(Iterable<PlaceCell> cells, Predicate<Cell> pending, Set<Cell> givenUp, Stock stock,
                          Map<String, Integer> unbuilt, Set<Cell> reserved, WorldView world, BlockFacts facts) {
        return first(cells, pending, givenUp, stock, unbuilt, facts, (pos, sideways, level, scaffolding) ->
            Columns.scaffoldPos(pos, world, facts, reserved, sideways, level, scaffolding));
    }

    /** What the block stands on or hangs from; a cell of no world when it needs nothing. */
    private static Cell support(PlaceCell t, BlockFacts facts) {
        BlockState state = BlockState.parse(t.state());
        String kind = States.supportKind(state, facts);
        Cell on = kind == null ? null : States.supportCell(kind, state, t.cell());
        return on == null ? NOWHERE : on;
    }

    private static final Cell NOWHERE = new Cell(0, Integer.MIN_VALUE, 0);

    static Fallback first(Iterable<PlaceCell> cells, Predicate<Cell> pending, Set<Cell> givenUp, Stock stock,
                          Map<String, Integer> unbuilt, BlockFacts facts, Columns.Search columns) {
        for (PlaceCell t : cells) {
            Cell pos = t.cell();
            GateReason reason = t.gate();
            if (reason == null || givenUp.contains(pos)) continue;
            if (reason == GateReason.BELOW && pending.test(pos.offset(0, -1, 0))) continue;
            // wire in the air is not laid against a column either while its floor is to come: one went up beside it, helped nothing, came down and went up again
            if (reason == GateReason.FLOATING && pending.test(support(t, facts))) continue;
            if (reason == GateReason.UNFILLED) {
                // water under the block: dirt fills the column up from the bed; permanent, never cleaned up
                if (stock.count(FILL_ITEM) <= unbuilt.getOrDefault(FILL_ITEM, 0)) {
                    return new Fallback(Fallback.Kind.NEED_FILL, null, FILL_ITEM, pos);
                }
                Cell cell = columns.scaffoldPos(pos, false, false, false);
                if (cell != null) return new Fallback(Fallback.Kind.FILL, cell, FILL_ITEM, pos);
                continue;
            }
            if (reason != GateReason.FLOATING && reason != GateReason.BELOW) continue;
            String item = null;
            for (String i : SCAFFOLD_ITEMS) {
                if (stock.count(i) > unbuilt.getOrDefault(i, 0) && stock.takenBack(i)) {
                    item = i;
                    break;
                }
            }
            // the job takes standing scaffolds back first; only then is dirt (gatherable) asked for
            // a log that stands up is clicked on the block under it: a column beside it gives it nothing
            boolean floating = reason == GateReason.FLOATING && !"y".equals(BlockState.property(t.state(), "axis"));
            if (item == null) {
                return new Fallback(Fallback.Kind.NEED_SCAFFOLD_ITEM, columns.scaffoldPos(pos, floating, floating, true), FILL_ITEM, pos);
            }
            boolean scaffolding = item.equals(SCAFFOLD_ITEMS.get(0));
            // A floating block is placed against the side of a column beside it, as high as it:
            // scaffolding has no solid top to click from the ground, and its side is clicked to go up.
            Cell cell = columns.scaffoldPos(pos, floating, scaffolding && floating, scaffolding);
            if (reason == GateReason.FLOATING && !floating) {
                Cell single = columns.beside(pos);
                String block = single == null ? null : SCAFFOLD_ITEMS.stream().skip(1)
                    .filter(i -> stock.count(i) > unbuilt.getOrDefault(i, 0) && stock.takenBack(i)).findFirst().orElse(null);
                if (block != null) return new Fallback(Fallback.Kind.SCAFFOLD, single, block, pos);
            }
            if (cell == null && scaffolding && !floating && reason == GateReason.FLOATING) cell = columns.bridge(pos);
            if (cell == null) continue;
            // A column that stops short of the block holds nothing: put up and taken back, it went up again.
            int column = pos.y() - cell.y() + (floating ? 1 : 0);
            return stock.count(item) - unbuilt.getOrDefault(item, 0) >= column ? new Fallback(Fallback.Kind.SCAFFOLD, cell, item, pos)
                : new Fallback(Fallback.Kind.NEED_SCAFFOLD_ITEM, cell, FILL_ITEM, pos);
        }
        return null;
    }
}
