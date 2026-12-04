package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.GamePack;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Why an item cannot be had is told in the planner's own words. */
class CostModelReasonTest {
    @Test
    void anItemMinedOnlyWithABetterToolSaysWhichTierItNeeds() {
        var model = new CostModel(GamePack.vanilla(), new Inventory(Map.of(), 30), GatherPlanner.Options.DEFAULT);
        var reason = model.reason("minecraft:diamond");
        assertTrue(reason.contains("needs tier"), reason);
    }
}
