package com.vulpine.mcb.core.item;

import com.vulpine.mcb.core.world.BlockState;

/** How many slots the block that opens as a box has. */
public final class BoxSlots {
    private static final int SINGLE = 27;

    private BoxSlots() {}

    /** The slots of a chest, barrel or shulker box in this state (two chests joined open as one); 0 for anything else. */
    public static int of(String state) {
        if (state == null) return 0;
        var block = BlockState.parse(state);
        String name = block.name();
        if (name.equals("minecraft:chest") || name.equals("minecraft:trapped_chest")) {
            String type = block.property("type");
            return type == null || type.equals("single") ? SINGLE : 2 * SINGLE;
        }
        return name.equals("minecraft:barrel") || name.endsWith("shulker_box") ? SINGLE : 0;
    }
}
