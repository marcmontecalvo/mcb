package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Whether any of some bodies can break the block in a cell with what it carries, for one pass over many cells: the bags are
 * read once, when the first cell asks, and each kind of block is looked up once. With the bags read again for each of the 45,000
 * blocks that are dug out for a base in the ground, a tick took 330 ms.
 */
final class BreakCheck {
    private final WorkReach reach;
    private final Supplier<List<Inventory>> bags;
    private final Map<String, Boolean> byState = new HashMap<>();
    private List<Inventory> read;

    BreakCheck(WorkReach reach, Supplier<List<Inventory>> bags) {
        this.reach = reach;
        this.bags = bags;
    }

    boolean can(Cell c) {
        String state = reach.world().state(c);
        Boolean known = byState.get(state);
        if (known != null) return known;
        if (read == null) read = bags.get();
        List<String> tools = Tools.harvesting(reach, state);
        boolean can = read.stream().anyMatch(bag -> tools.isEmpty() || Tools.carries(bag, tools));
        byState.put(state, can);
        return can;
    }
}
