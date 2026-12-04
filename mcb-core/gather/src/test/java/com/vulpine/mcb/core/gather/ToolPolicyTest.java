package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.GamePack;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The tool to break with is the lowest tier that harvests the block; among equals the most worn goes first. */
class ToolPolicyTest {
    private static final ToolPolicy POLICY = new ToolPolicy(GamePack.vanilla());
    private static final String STONE = "minecraft:stone_pickaxe", COPPER = "minecraft:copper_pickaxe",
        IRON = "minecraft:iron_pickaxe", WOOD = "minecraft:wooden_pickaxe", GOLD = "minecraft:golden_pickaxe",
        STONE_AXE = "minecraft:stone_axe";

    private static Inventory held(Map<String, Integer> counts, Map<String, List<Integer>> uses) {
        return new Inventory(counts, 30, uses);
    }

    @Test
    void theLowestTierThatHarvestsIsChosenOverABetterOne() {
        assertEquals(STONE, POLICY.lowest("pickaxe", 2, held(Map.of(STONE, 1, IRON, 1), Map.of())));
        assertEquals(WOOD, POLICY.lowest("pickaxe", 1, held(Map.of(WOOD, 1, STONE, 1), Map.of())));
    }

    @Test
    void aToolBelowTheTierOrOfAnotherKindIsNotChosen() {
        assertNull(POLICY.lowest("pickaxe", 2, held(Map.of(WOOD, 1, STONE_AXE, 1), Map.of())));
        assertNull(POLICY.lowest(null, 0, held(Map.of(STONE, 1), Map.of())));
        assertEquals(STONE_AXE, POLICY.lowest("axe", 0, held(Map.of(STONE, 1, STONE_AXE, 1), Map.of())));
    }

    @Test
    void ofTwoToolsOfOneTierTheMoreWornIsUsedFirstWhateverTheirNames() {
        // copper sorts before stone by name; the worn stone pickaxe must still go first.
        var inv = held(Map.of(STONE, 1, COPPER, 1), Map.of(STONE, List.of(20)));
        assertEquals(STONE, POLICY.lowest("pickaxe", 2, inv));
        var other = held(Map.of(STONE, 1, COPPER, 1), Map.of(COPPER, List.of(20)));
        assertEquals(COPPER, POLICY.lowest("pickaxe", 2, other));
    }

    @Test
    void wearIsJudgedByTheFractionLeftAndByTheMostWornPieceOfAStack() {
        // stone: pieces 100 and 10 of 131 (0.08 left); copper: 50 of 190 (0.26 left)
        var inv = held(Map.of(STONE, 2, COPPER, 1), Map.of(STONE, List.of(100, 10), COPPER, List.of(50)));
        assertEquals(STONE, POLICY.lowest("pickaxe", 2, inv));
        // stone: 100 of 131 (0.76 left); copper: 50 of 190 (0.26 left)
        var worse = held(Map.of(STONE, 1, COPPER, 1), Map.of(STONE, List.of(100), COPPER, List.of(50)));
        assertEquals(COPPER, POLICY.lowest("pickaxe", 2, worse));
    }

    @Test
    void aToolWhoseWearIsUnknownCountsAsNewAndNamesBreakTiesDeterministically() {
        assertEquals(COPPER, POLICY.lowest("pickaxe", 2, held(Map.of(STONE, 1, COPPER, 1), Map.of())));
        assertEquals(GOLD, POLICY.lowest("pickaxe", 1, held(Map.of(WOOD, 1, GOLD, 1), Map.of())));
        // an unknown piece is new, so a known worn one goes before it
        assertEquals(WOOD, POLICY.lowest("pickaxe", 1, held(Map.of(WOOD, 1, GOLD, 1), Map.of(WOOD, List.of(5)))));
    }

    @Test
    void theHuntTakesTheWeaponThatKillsInFewestStrikes() {
        // a cow has 10 health: the iron axe's opening crit (13.5) kills in one strike, the iron sword needs two
        var inv = held(Map.of("minecraft:iron_sword", 1, "minecraft:iron_axe", 1), Map.of());
        assertEquals("minecraft:iron_axe", POLICY.huntingWeapon(inv));
    }

    @Test
    void aWeaponTheKillWouldBreakIsSpared() {
        // the axe wears 2 per strike; one use left would break it
        var both = held(Map.of("minecraft:iron_axe", 1, "minecraft:iron_sword", 1), Map.of("minecraft:iron_axe", List.of(1)));
        assertEquals("minecraft:iron_sword", POLICY.huntingWeapon(both));
        var alone = held(Map.of("minecraft:iron_axe", 1), Map.of("minecraft:iron_axe", List.of(1)));
        assertNull(POLICY.huntingWeapon(alone));
    }

    @Test
    void aWornPieceNeverBeatsALowerTier() {
        var inv = held(Map.of(WOOD, 1, STONE, 1), Map.of(STONE, List.of(1)));
        assertEquals(WOOD, POLICY.lowest("pickaxe", 1, inv));
    }
}
