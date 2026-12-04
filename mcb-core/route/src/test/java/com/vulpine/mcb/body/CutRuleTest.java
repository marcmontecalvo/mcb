package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The one rule of what a walk may cut: the planner's edits and the stands the reach unit carves both ask it. */
class CutRuleTest {
    private static final String STONE = "minecraft:stone";

    private static CutRule rule(TestWorld world, Set<Long> keep) {
        return new CutRule(world, new RoutePlanner.EditPolicy(true, Map.of(STONE, 20.0), Map.of(), false, false, false, 3, 64,
                64, 0, keep, Set.of(), "minecraft:cobblestone"));
    }

    private static TestWorld rock() {
        return new TestWorld(-3, 3, -3, 3, -3, 3).fill(STONE, -3, 3, -3, 3, -3, 3);
    }

    @Test
    void aKnownDryFullCubeWithAToolIsCut() {
        assertTrue(rule(rock(), Set.of()).allows(0, 0, 0));
        assertFalse(rule(rock().fill("minecraft:bedrock", 0, 0, 0, 0, 0, 0), Set.of()).allows(0, 0, 0), "no tool for it");
        assertFalse(rule(rock().clear(0, 0, 0, 0, 0, 0), Set.of()).allows(0, 0, 0), "nothing to cut");
        assertFalse(rule(rock(), Set.of()).allows(9, 9, 9), "unknown");
        assertFalse(rule(rock().ladder(0, 0, 0, 0), Set.of()).allows(0, 0, 0), "no full cube");
    }

    @Test
    void aKeptCellIsNotCut() {
        assertFalse(rule(rock(), Set.of(RoutePlanner.key(0, 0, 0))).allows(0, 0, 0));
        assertTrue(rule(rock(), Set.of(RoutePlanner.key(1, 0, 0))).allows(0, 0, 0));
    }

    private static CutRule others(TestWorld world, RoutePlanner.EditPolicy.Kept others) {
        return new CutRule(world, new RoutePlanner.EditPolicy(true, Map.of(STONE, 20.0, "minecraft:sand", 10.0), Map.of(), false,
                false, false, 3, 64, 64, 0, Set.of(), Set.of(), "minecraft:cobblestone", List.of("minecraft:cobblestone"),
                Map.of(), 0, others));
    }

    @Test
    void aCellOfOthersIsNotCutForAsLongAsItIsTheirs() {
        boolean[] theirs = {true};
        CutRule rule = others(rock(), (x, y, z) -> theirs[0] && x == 0 && y == 0 && z == 0);
        assertFalse(rule.allows(0, 0, 0));
        assertTrue(rule.allows(1, 0, 0));
        theirs[0] = false;
        assertTrue(rule.allows(0, 0, 0));
    }

    @Test
    void sandOfOthersIsNotLoosened() {
        TestWorld world = rock().fill("minecraft:sand", 0, 0, 1, 2, 0, 0);
        assertFalse(others(world, (x, y, z) -> y == 2).allows(0, 0, 0), "it would fall out of their cell");
        assertTrue(others(world, (x, y, z) -> y == 3).allows(0, 0, 0), "the stone above it stays up");
        assertFalse(rule(world, Set.of(RoutePlanner.key(0, 2, 0))).allows(0, 0, 0), "kept for good");
    }

    @Test
    void nothingIsCutThatAFluidOrTheUnknownWouldEnter() {
        assertFalse(rule(rock().water(1, 1, 0, 0, 0, 0), Set.of()).allows(0, 0, 0), "beside it");
        assertFalse(rule(rock().water(0, 0, 1, 1, 0, 0), Set.of()).allows(0, 0, 0), "above it");
        assertTrue(rule(rock().water(0, 0, -1, -1, 0, 0), Set.of()).allows(0, 0, 0), "water never rises into a cut");
        assertFalse(rule(rock(), Set.of()).allows(3, 0, 0), "an unknown neighbour");
    }

    @Test
    void aWallWithLavaBehindIsNotCut() {
        assertFalse(rule(rock().lava(1, 1, 0, 0, 0, 0), Set.of()).allows(0, 0, 0), "lava beside it");
        assertFalse(rule(rock().lava(0, 0, 0, 0, -1, -1), Set.of()).allows(0, 0, 0), "lava on the other side");
        assertFalse(rule(rock().lava(0, 0, 1, 1, 0, 0), Set.of()).allows(0, 0, 0), "lava above it");
        assertTrue(rule(rock().lava(0, 0, -1, -1, 0, 0), Set.of()).allows(0, 0, 0), "lava never rises into a cut");
    }

    @Test
    void aPolicyWithoutToolsCutsNothing() {
        var rule = new CutRule(rock(), new RoutePlanner.EditPolicy(true, Map.of(), Map.of(), false, false, false, 3, 64, 64, 0,
                Set.of(), Set.of(), "minecraft:cobblestone"));
        assertFalse(rule.allows(0, 0, 0));
    }
}
