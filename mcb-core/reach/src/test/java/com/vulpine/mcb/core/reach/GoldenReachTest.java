package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * The Python outputs recorded in golden/reach, against the Java port. Where Java differs for a
 * reason (the executor's own rule, a vanilla tag where Python kept a hand list) the case indexes
 * are pinned per category below with the reason; any other difference fails.
 */
class GoldenReachTest {
    private static final String STONE = "minecraft:stone";
    private static final String SCAFFOLD = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";

    private static void expect(GoldenReach.Tally tally, Map<String, Set<Integer>> pinned) {
        tally.write();
        var actual = new TreeMap<String, Set<Integer>>(tally.found);
        assertEquals(new TreeMap<>(pinned), actual, () -> tally.name + " differences changed; see build/golden-report/" + tally.name + ".txt");
    }

    @Test
    @SuppressWarnings("unchecked")
    void clickGivesAgreesOnEveryRow() {
        var rows = (List<List<Object>>) GoldenReach.cases(GoldenReach.file("reach/click_gives.json")).get(0).get("rows");
        var tally = new GoldenReach.Tally("click_gives", rows.size());
        for (int i = 0; i < rows.size(); i++) {
            var r = rows.get(i);
            boolean java = ClickRules.gives((String) r.get(0), Face.of((String) r.get(1)), ((Number) r.get(2)).doubleValue());
            if (java != (Boolean) r.get(3)) tally.differ("click_gives", i, r + " java=" + java);
        }
        expect(tally, Map.of());
    }

    @Test
    @SuppressWarnings("unchecked")
    void takesBlockAgainstTheBlockTable() {
        var rows = (List<List<Object>>) GoldenReach.cases(GoldenReach.file("reach/takes_block.json")).get(0).get("rows");
        var tally = new GoldenReach.Tally("takes_block", rows.size());
        var blocks = ReachFixtures.blocks();
        for (int i = 0; i < rows.size(); i++) {
            var r = rows.get(i);
            String state = (String) r.get(0);
            // a row with a sensor flag measures Python's sensor rule, which has no Java twin
            if (r.get(1) != null) continue;
            // unknown: Python says the server decides; Java's placeFrom says "unknown"
            boolean java = state == null || blocks.replaceable(state);
            if (java != (Boolean) r.get(2)) tally.differ("table", i, r + " java=" + java);
        }
        expect(tally, Map.of());
    }
}
