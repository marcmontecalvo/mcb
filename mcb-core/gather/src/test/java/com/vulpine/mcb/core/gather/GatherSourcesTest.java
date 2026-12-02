package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.SourceFacts.DepositKind;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Every block a want can come from says what kind of deposit it forms. */
class GatherSourcesTest {
    private static final GatherSources SOURCES = new GatherSources(GamePack.vanilla(), Set.of("minecraft:glowstone"));

    private static List<GatherSources.Block> from(String item, String block) {
        var found = SOURCES.blocks.getOrDefault("minecraft:" + item, List.of()).stream()
            .filter(b -> b.block().equals("minecraft:" + block)).toList();
        assertFalse(found.isEmpty(), block + " gives " + item);
        return found;
    }

    private static void assertKind(DepositKind kind, String item, String block) {
        for (var b : from(item, block)) assertEquals(kind, b.deposit(), block);
    }

    @Test
    void oreBlocksFormVeins() {
        assertKind(DepositKind.VEIN, "raw_iron", "iron_ore");
        assertKind(DepositKind.VEIN, "raw_iron", "deepslate_iron_ore");
        assertKind(DepositKind.VEIN, "coal", "coal_ore");
    }

    @Test
    void logsFormTrees() {
        assertKind(DepositKind.TREE, "oak_log", "oak_log");
    }

    @Test
    void aBlockThatNeedsAToolKeepsTheKindOfItsSource() {
        assertKind(DepositKind.TREE, "vine", "vine");
    }

    @Test
    void whatIsDugAnywhereIsBulk() {
        assertKind(DepositKind.BULK, "cobblestone", "stone");
        assertKind(DepositKind.BULK, "sand", "sand");
        assertKind(DepositKind.BULK, "clay_ball", "clay");
        assertKind(DepositKind.BULK, "sugar_cane", "sugar_cane");
    }

    @Test
    void aBlockOnlySeenWithNoSourceIsBulk() {
        assertKind(DepositKind.BULK, "glowstone_dust", "glowstone");
    }
}
