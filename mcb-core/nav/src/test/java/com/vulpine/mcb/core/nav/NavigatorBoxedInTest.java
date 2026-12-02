package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.TerrainBlocks;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * A body shut in by what a builder, a forest or a nether fortress leaves around it walks out by breaking
 * (the break set is {@link TerrainBlocks}); containers, stations, spawners and beds stay unbreakable, and
 * protected cells forbid a break outright.
 */
class NavigatorBoxedInTest {
    /** Stone floor, the body at (0,64,0) in a ring of this block two high on all four sides, the goal outside. */
    private static NavRig boxedIn(String wall) {
        NavRig rig = NavRig.walking().floor(-4, 10, -4, 4, 64);
        for (int y = 64; y <= 65; y++) {
            for (int d = -1; d <= 1; d++) {
                rig.block(1, y, d, wall).block(-1, y, d, wall).block(d, y, 1, wall).block(d, y, -1, wall);
            }
        }
        return rig;
    }

    private static void assertWalksOutByBreaking(String wall) {
        NavRig rig = boxedIn(wall);
        GoToAction walk = rig.goTo(NavRig.standOn(6, 64, 0));
        rig.run(walk, 900);
        assertEquals(Action.Status.DONE, walk.status(), wall + ": " + walk.detail());
        assertFalse(walk.outcome().broken().isEmpty(), wall + " was not broken");
        assertTrue(walk.outcome().broken().values().stream().allMatch(wall::equals), wall + ": " + walk.outcome().broken());
    }

    @Test
    void aBodyBoxedInByPlanksOfAnyWoodBreaksOut() {
        for (String wood : List.of("oak", "pale_oak", "crimson", "warped", "bamboo", "cherry", "mangrove")) {
            assertWalksOutByBreaking("minecraft:" + wood + "_planks");
        }
    }

    @Test
    void aBodyBoxedInByLeavesLogsOrStemsBreaksOut() {
        for (String block : List.of("minecraft:oak_leaves", "minecraft:pale_oak_leaves", "minecraft:flowering_azalea_leaves",
            "minecraft:cherry_leaves", "minecraft:pale_oak_log", "minecraft:oak_wood", "minecraft:stripped_pale_oak_wood",
            "minecraft:crimson_stem", "minecraft:warped_hyphae", "minecraft:stripped_crimson_stem", "minecraft:bamboo_block")) {
            assertWalksOutByBreaking(block);
        }
    }

    @Test
    void aBodyBoxedInByOrdinaryBuildingBlocksBreaksOut() {
        for (String block : List.of("minecraft:cobbled_deepslate", "minecraft:bricks", "minecraft:deepslate_bricks",
            "minecraft:polished_deepslate", "minecraft:stone_bricks", "minecraft:polished_andesite",
            "minecraft:mossy_cobblestone", "minecraft:smooth_stone", "minecraft:white_wool", "minecraft:black_concrete",
            "minecraft:glass", "minecraft:red_stained_glass", "minecraft:mud_bricks", "minecraft:packed_mud")) {
            assertWalksOutByBreaking(block);
        }
    }

    @Test
    void scaffoldingIsInTheBreakSetAndABodyShutInByItGetsOut() {
        Abilities a = Abilities.of(ReachFixtures.blocks(), Inventory.empty(36), Map.of());
        assertTrue(a.breakCosts().containsKey(ItemIds.SCAFFOLDING));
        NavRig rig = boxedIn(ItemIds.SCAFFOLDING);
        GoToAction walk = rig.goTo(NavRig.standOn(6, 64, 0));
        rig.run(walk, 900);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
    }

    @Test
    void aWallOfContainersStationsOrSpawnersIsNeverBroken() {
        for (String block : List.of("minecraft:chest", "minecraft:trapped_chest", "minecraft:barrel", "minecraft:furnace",
            "minecraft:crafting_table", "minecraft:spawner", "minecraft:white_bed[facing=north,part=foot]")) {
            NavRig rig = boxedIn(block);
            GoToAction walk = rig.goTo(NavRig.standOn(6, 64, 0));
            rig.run(walk, 900);
            assertEquals(Action.Status.FAILED, walk.status(), block + ": " + walk.detail());
            assertTrue(walk.outcome().broken().isEmpty(), block + " was broken: " + walk.outcome().broken());
            assertTrue(rig.motor.steps.isEmpty(), block + ": " + rig.motor.steps);
        }
    }

    @Test
    void aBodyWithNothingToStandOnIsBoxedInAtZeroExpansions() {
        NavRig rig = NavRig.walking().floor(3, 10, -4, 4, 64);
        rig.body.at(0.5, 64, 0.5).onGround(true);
        GoToAction walk = rig.goTo(NavRig.standOn(6, 64, 0));
        rig.run(walk, 200);
        assertEquals(Action.Status.FAILED, walk.status(), walk.detail());
        assertEquals(0, rig.expanded(), "the plan died at its start");
        assertTrue(walk.outcome().boxedIn(), walk.detail());
        assertTrue(walk.detail().contains("boxed_in"), walk.detail());
        assertTrue(walk.boxedIn());
    }

    @Test
    void aBodyWalledInByWhatItMayNotBreakIsBoxedIn() {
        NavRig rig = boxedIn("minecraft:chest");
        GoToAction walk = rig.goTo(NavRig.standOn(6, 64, 0));
        rig.run(walk, 900);
        assertEquals(Action.Status.FAILED, walk.status(), walk.detail());
        assertTrue(walk.boxedIn(), walk.detail());
    }

    /** Shut in is a question about the ground, not about how few nodes the search opened: a big room is no way out. */
    @Test
    void aBodyInABigRoomItCannotLeaveIsBoxedInThoughTheSearchWentFar() {
        NavRig rig = NavRig.walking().floor(-8, 16, -8, 8, 64);
        for (int y = 64; y <= 65; y++) {
            for (int d = -4; d <= 4; d++) {
                rig.block(4, y, d, "minecraft:chest").block(-4, y, d, "minecraft:chest")
                    .block(d, y, 4, "minecraft:chest").block(d, y, -4, "minecraft:chest");
            }
        }
        GoToAction walk = rig.goTo(NavRig.standOn(12, 64, 0));
        rig.run(walk, 900);
        assertEquals(Action.Status.FAILED, walk.status(), walk.detail());
        assertTrue(rig.expanded() > 5, "the search saw the whole room: " + rig.expanded());
        assertTrue(walk.boxedIn(), walk.detail());
    }

    /** A pocket of two cells on open ground with a way out of it is no pocket at all, however short the search. */
    @Test
    void aWalkThatFailsAtOnceBesideOpenGroundIsNotBoxedIn() {
        NavRig rig = NavRig.walking().floor(-4, 20, -4, 4, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(16, 90, 0));
        rig.run(walk, 900);
        assertEquals(Action.Status.FAILED, walk.status(), walk.detail());
        assertFalse(walk.boxedIn(), walk.detail());
    }

    @Test
    void aWalkThatFailsFarFromTheBodyIsNotBoxedIn() {
        NavRig rig = NavRig.walking().floor(-4, 10, -4, 4, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(6, 80, 0)); // nothing there to stand on
        rig.run(walk, 900);
        assertEquals(Action.Status.FAILED, walk.status(), walk.detail());
        assertFalse(walk.boxedIn(), walk.detail());
    }

    @Test
    void protectedCellsForbidABreakWhateverTheyAreMadeOfAndCostlyOnesOnlyPriceIt() {
        Set<Cell> ring = new java.util.HashSet<>();
        for (int y = 64; y <= 65; y++) {
            for (int d = -1; d <= 1; d++) {
                ring.addAll(List.of(new Cell(1, y, d), new Cell(-1, y, d), new Cell(d, y, 1), new Cell(d, y, -1)));
            }
        }
        NavRig sealed = boxedIn("minecraft:oak_planks");
        GoToAction stuck = sealed.goTo(NavRig.standOn(6, 64, 0), WalkRules.OPEN.withProtected(ring));
        sealed.run(stuck, 900);
        assertEquals(Action.Status.FAILED, stuck.status());
        assertTrue(stuck.outcome().broken().isEmpty());

        // Costly is a price, not a wall: the same ring with every cell dear is still the only way out.
        NavRig dear = boxedIn("minecraft:oak_planks");
        Map<Cell, Double> prices = new java.util.HashMap<>();
        ring.forEach(c -> prices.put(c, 40.0));
        GoToAction out = dear.goTo(NavRig.standOn(6, 64, 0), WalkRules.OPEN.withCostly(prices));
        dear.run(out, 900);
        assertEquals(Action.Status.DONE, out.status(), out.detail());
        assertFalse(out.outcome().broken().isEmpty());
    }
}
