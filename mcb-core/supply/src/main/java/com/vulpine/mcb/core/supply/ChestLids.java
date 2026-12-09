package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** Finds and equips for a block stopping a chest (or its joined half) from opening. */
public final class ChestLids {
    /** A lid blocker above a chest or its joined half, and whether another job owns that cell. */
    public record Blocker(Cell cell, String state, boolean othersOwned) {}

    private ChestLids() {}

    /**
     * Picks the blocker above {@code chest} (or above its joined half) not in {@code skip}. Prefers a full cube
     * over partial blocks and reports another job's owned blocker rather than breaking it; returns null when none
     * can be cleared or waited on.
     */
    public static Blocker blocker(WorldView world, Cell chest, Predicate<Cell> isProtected,
                                  Predicate<Cell> others, Set<Cell> skip) {
        if (world == null) return null;
        List<Cell> candidates = new ArrayList<>(2);
        candidates.add(chest.offset(0, 1, 0));
        BoxSlots.otherHalf(chest, world::state).ifPresent(other -> candidates.add(other.offset(0, 1, 0)));
        BlockTable blocks = BlockTable.vanilla();
        Blocker fallback = null;
        for (Cell c : candidates) {
            if (skip.contains(c)) continue;
            String state = world.state(c);
            if (state == null || BlockState.isAir(state) || blocks.liquid(state)) continue;
            boolean own = others != null && others.test(c);
            if (!own && isProtected != null && isProtected.test(c)) continue;
            Blocker hit = new Blocker(c, state, own);
            if (blocks.fullCube(state)) return hit;
            if (fallback == null) fallback = hit;
        }
        return fallback;
    }

    /** Lowest adequate tool in {@code held} that harvests {@code state}, or bare hand if none is needed. */
    public static String breakTool(String state, Inventory held) {
        BlockTable blocks = BlockTable.vanilla();
        String tool = blocks.lowestTool(state, held);
        return tool == null && blocks.harvestable(state, null) ? Body.BARE_HAND : tool;
    }
}
