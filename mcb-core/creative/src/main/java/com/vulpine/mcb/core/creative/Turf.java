package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.world.BlockState;
import java.util.Set;

/**
 * Grass changes by itself: it turns to dirt under a block that lets no light through, and it grows over dirt that lies
 * open. A cell where that has happened is right, for putting it back would only start it again.
 */
final class Turf {
    private static final String DIRT = "minecraft:dirt", GRASS = "minecraft:grass_block";
    private static final Set<String> SPREADS = Set.of(GRASS, "minecraft:mycelium");
    /** Full at the bottom, and light still passes. */
    private static final Set<String> CLEAR = Set.of("minecraft:ice", "minecraft:frosted_ice", "minecraft:beacon", "minecraft:spawner",
            "minecraft:slime_block", "minecraft:honey_block", "minecraft:mangrove_roots", "minecraft:barrier", "minecraft:scaffolding");

    private Turf() {}

    /** Bare or overgrown: one becomes the other by itself. */
    static boolean soil(String state) {
        return state != null && (SPREADS.contains(BlockState.name(state)) || BlockState.name(state).equals(DIRT));
    }

    /** Whether {@code have} is what {@code want} becomes by itself with {@code above} on top of it. */
    static boolean settled(String want, String have, String above, BlockShapes shapes) {
        if (have == null) return false;
        String wanted = BlockState.name(want), there = BlockState.name(have);
        if (wanted.equals(DIRT)) return there.equals(GRASS);
        return SPREADS.contains(wanted) && there.equals(DIRT) && above != null && dark(above, shapes);
    }

    static boolean eaten(String want, String have) {
        return BlockState.name(want).equals(GRASS) && have != null && BlockState.name(have).equals(DIRT);
    }

    private static boolean dark(String above, BlockShapes shapes) {
        BlockState block = BlockState.parse(above);
        String name = block.name();
        if (name.equals(Step.WATER) || name.equals(Step.LAVA)) return "0".equals(block.properties().getOrDefault("level", "0"));
        if ("true".equals(block.property("waterlogged"))) return true;
        if (CLEAR.contains(name) || name.endsWith("glass") || name.endsWith("_leaves") || name.endsWith("carpet")
                || name.endsWith("_grate") || name.endsWith("_trapdoor")) return false;
        return shapes.sturdy(above, Face.DOWN, BlockShapes.Support.FULL);
    }
}
