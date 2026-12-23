package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.tend.HangingVines;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import java.util.Map;
import java.util.Set;

/** Whether the block in the world is the one the plan asks for. */
public final class BlockMatch {
    /** Values the server works out itself, or that only using the block changes. */
    private static final Set<String> EVERYWHERE = Set.of("distance", "persistent", "power", "powered", "waterlogged",
            "snowy", "in_wall", "occupied", "enabled", "triggered", "slot_0_occupied", "slot_1_occupied",
            "slot_2_occupied", "slot_3_occupied", "slot_4_occupied", "slot_5_occupied");
    private static final Set<String> SIDES = Set.of("north", "east", "south", "west", "up");

    private BlockMatch() {}

    /** What {@code want} does not mention does not count; a plant, candle or fire is right when {@link Tend} says so. */
    public static boolean matches(String want, String have) {
        if (have == null) return false;
        BlockState wanted = BlockState.parse(want);
        BlockState there = BlockState.parse(have);
        if (BlockState.isAir(want)) {
            return BlockState.isAir(have) || there.name().equals("minecraft:water") || HangingVines.grewHere(wanted, there);
        }
        Tend.Next tended = Tend.next(want, have, false);
        if (tended != null) return tended.act() == Tend.Act.DONE;
        if (!wanted.name().equals(there.name())) return false;
        for (Map.Entry<String, String> property : wanted.properties().entrySet()) {
            if (!derived(wanted, property.getKey()) && !property.getValue().equals(there.property(property.getKey())))
                return false;
        }
        return true;
    }

    private static boolean derived(BlockState block, String property) {
        if (EVERYWHERE.contains(property)) return true;
        String name = block.name();
        return switch (property) {
            case "level" -> name.equals("minecraft:water") || name.equals("minecraft:lava");
            case "moisture" -> name.equals("minecraft:farmland");
            case "shape" -> name.endsWith("_stairs");
            case "type" -> name.endsWith("chest");
            case "open" -> name.endsWith("_door") && "upper".equals(block.property("half"));
            default -> SIDES.contains(property) && (name.endsWith("_fence") || name.endsWith("_wall")
                    || name.endsWith("_pane") || name.endsWith("_bars"));
        };
    }
}
