package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.tend.HangingVines;
import com.vulpine.mcb.core.tend.Dials;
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
    private static final Set<String> FLUIDS = Set.of(Step.WATER, Step.LAVA);
    private static final String BUBBLES = "minecraft:bubble_column";
    private static final Set<String> SIDES = Set.of("north", "east", "south", "west", "up");

    private BlockMatch() {}

    /** What {@code want} does not mention does not count; a plant, candle or fire is right when {@link Tend} says so. */
    public static boolean matches(String want, String have) {
        return dry(want, have) && (!wet(BlockState.parse(want)) || wet(BlockState.parse(have)));
    }

    /** The same, whether the water that belongs in the block is in it or not. */
    static boolean dry(String want, String have) {
        if (have == null) return false;
        BlockState wanted = BlockState.parse(want);
        BlockState there = BlockState.parse(have);
        if (Dials.arm(want, have)) return true;
        if (BlockState.isAir(want)) {
            return BlockState.isAir(have) || there.name().equals("minecraft:water") || HangingVines.grewHere(wanted, there);
        }
        if (FLUIDS.contains(wanted.name())) {
            // What flows comes from its source: it is right as long as it has room.
            return level(wanted) == 0 ? source(wanted.name(), there) : BlockState.isAir(have) || FLUIDS.contains(there.name());
        }
        if (wanted.name().equals(BUBBLES)) return source(Step.WATER, there);
        Tend.Next tended = Tend.next(want, have, false);
        if (tended != null) return tended.act() == Tend.Act.DONE;
        if (!wanted.name().equals(there.name())) return false;
        for (Map.Entry<String, String> property : wanted.properties().entrySet()) {
            if (!derived(wanted, property.getKey()) && !property.getValue().equals(there.property(property.getKey())))
                return false;
        }
        return true;
    }

    private static boolean wet(BlockState block) {
        return "true".equals(block.property("waterlogged"));
    }

    /** Still water or lava, the kind a bucket pours; water over soul sand or magma bubbles by itself. */
    static boolean source(String fluid, BlockState there) {
        return there.name().equals(fluid) ? level(there) == 0 : fluid.equals(Step.WATER) && there.name().equals(BUBBLES);
    }

    private static int level(BlockState fluid) {
        return Integer.parseInt(fluid.properties().getOrDefault("level", "0"));
    }

    private static boolean derived(BlockState block, String property) {
        String name = block.name();
        if (Dials.dialled(name, property)) return false;
        if (EVERYWHERE.contains(property) || Dials.driven(name, property)) return true;
        return switch (property) {
            // what a block shows of being filled or used
            case "lit" -> name.endsWith("furnace") || name.equals("minecraft:smoker");
            case "has_record", "has_book", "has_bottle_0", "has_bottle_1", "has_bottle_2", "crafting" -> true;
            case "moisture" -> name.equals("minecraft:farmland");
            case "shape" -> name.endsWith("_stairs");
            case "type" -> name.endsWith("chest");
            case "open" -> name.equals("minecraft:barrel") || name.endsWith("_door") && "upper".equals(block.property("half"));
            default -> SIDES.contains(property) && (name.endsWith("_fence") || name.endsWith("_wall")
                    || name.endsWith("_pane") || name.endsWith("_bars"));
        };
    }
}
