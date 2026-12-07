package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.world.Cell;

/**
 * A cell fixed by a Use: a door to toggle, a pot waiting for its plant, dirt for a hoe or shovel.
 *
 * @param item        what to hold (a tool kind already resolved against the stock, a plant), null for an empty hand
 * @param missingTool the cheapest tool of the kind ("minecraft:wooden_hoe") when the stock holds none; then item is null
 */
public record UseCell(Cell cell, String item, String missingTool) {
    /** A door, gate or trapdoor to open or shut with an empty hand: nothing else waits on it. */
    public boolean toggle() {
        return item == null && missingTool == null;
    }
}
