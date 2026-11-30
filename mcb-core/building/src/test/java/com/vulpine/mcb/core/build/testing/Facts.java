package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.rules.BlockFacts;
import java.util.Map;

/** Block facts for tests: the whole vanilla pack as the goldens recorded it, loaded once. */
public final class Facts {
    private static BlockFacts vanilla;

    private Facts() {}

    /** golden/blocks/block_facts.json (the same facts the shipped resource carries). */
    public static synchronized BlockFacts vanilla() {
        if (vanilla == null) vanilla = BlockFacts.fromJson(Golden.files().text("blocks/block_facts.json"));
        return vanilla;
    }

    /**
     * The small table of tests/test_build_plan.py (the goldens' "test" base): the Python tests' own
     * hand-written pack, where only a few blocks carry facts.
     */
    public static BlockFacts smallPack() {
        String planks = "minecraft:oak_planks";
        return BlockFacts.of(Map.ofEntries(
            Map.entry(planks, new BlockFacts.Fact(planks, false, null, true)),
            Map.entry("minecraft:cobblestone", new BlockFacts.Fact("minecraft:cobblestone", false, null, true)),
            Map.entry("minecraft:stone", new BlockFacts.Fact("minecraft:stone", false, null, true)),
            Map.entry("minecraft:dirt", new BlockFacts.Fact("minecraft:dirt", false, null, true)),
            Map.entry("minecraft:oak_stairs", new BlockFacts.Fact("minecraft:oak_stairs", false, null, true)),
            Map.entry("minecraft:oak_slab", new BlockFacts.Fact("minecraft:oak_slab", false, null, true)),
            Map.entry("minecraft:glass_pane", new BlockFacts.Fact("minecraft:glass_pane", false, null, true)),
            Map.entry("minecraft:oak_door", new BlockFacts.Fact("minecraft:oak_door", false, "below", true)),
            Map.entry("minecraft:wall_torch",
                new BlockFacts.Fact("minecraft:torch", false, "facing_opposite", true)),
            Map.entry("minecraft:sand", new BlockFacts.Fact("minecraft:sand", true, null, true))));
    }
}
