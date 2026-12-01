package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Tools that wear out under the work, on the simulator. */
class ToolWearTest {
    private static final String COBBLE = "minecraft:cobblestone", PICKAXE = "minecraft:stone_pickaxe",
        TABLE = "minecraft:crafting_table", LOG = "minecraft:oak_log";

    /** A body with a stone pickaxe that has {@code left} uses, a table and logs, on stone. */
    private static Wilds worn(int left) {
        var wilds = new Wilds();
        var body = wilds.body("a", 0, 0, PICKAXE, 1, TABLE, 1, LOG, 8);
        for (int i = 0; i < 131 - left; i++) body.items().wear(PICKAXE);
        return wilds;
    }

    private static boolean failedForTool(Wilds wilds) {
        return String.valueOf(wilds.metrics("a").get("failed")).contains("missing_tool");
    }

    @Test
    void aPickaxeThatBreaksMidTaskEndsItCleanlyAndIsMadeAgainFromWhatWasMined() {
        var wilds = worn(20);
        wilds.gather(COBBLE, 200).run(12_000).print("wear stone");
        assertTrue(wilds.held(COBBLE) >= 200, wilds::report);
        assertFalse(failedForTool(wilds), "the break is no failure: " + wilds.report());
    }

    @Test
    void aPickaxeThatLastsTheWorkIsNotMadeAgain() {
        var wilds = worn(131);
        wilds.gather(COBBLE, 100).run(6_000).print("wear within");
        assertTrue(wilds.held(COBBLE) >= 100, wilds::report);
        assertEquals(1, wilds.held(PICKAXE), wilds::report);
        assertFalse(failedForTool(wilds), wilds::report);
    }
}
