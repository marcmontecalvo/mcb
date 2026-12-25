package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.world.Cell;

/**
 * What to do when no cell can be placed (build_plan.next_actions step 9): put up a scaffold under or
 * beside a floating cell, fill water under one with dirt, or ask for the block to do either with.
 *
 * @param cell    where the scaffold or fill block goes (NEED_SCAFFOLD_ITEM: would go, null if nowhere; null for NEED_FILL)
 * @param item    the block to put there; "minecraft:dirt" for the NEED kinds
 * @param forCell the template cell this serves
 */
public record Fallback(Kind kind, Cell cell, String item, Cell forCell) {
    public enum Kind {
        /** A temporary block; it joins the board's scaffolds and cleanup takes it back. */
        SCAFFOLD,
        /** Dirt filling water up from the bed under a block; it stays in the build. */
        FILL,
        /** No spare dirt to fill water with: ask for one more. */
        NEED_FILL,
        /** No spare scaffold item at all: take standing scaffolds back first, then ask for dirt. */
        NEED_SCAFFOLD_ITEM
    }

    /** The blocks from {@link #cell} up to the height of the cell it is for. */
    public int column() {
        return Math.abs(forCell.y() - cell.y()) + 1;
    }
}
