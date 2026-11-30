package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

class BasicRulesTest {
    private final BasicRules rules = new BasicRules(4.5);

    private static Cell c(int x, int y, int z) {
        return new Cell(x, y, z);
    }

    /** Stone floor at y=0, air above, 21x21 around the origin. */
    private static SimWorld flat() {
        SimWorld w = new SimWorld(new Box(c(-10, 0, -10), c(10, 10, 10)));
        w.fill(new Box(c(-10, 0, -10), c(10, 0, 10)), "minecraft:stone");
        return w;
    }

    @Test
    void airAndNonCollidingBlocksArePassable() {
        for (String s : new String[] {"minecraft:air", "minecraft:cave_air", "minecraft:short_grass",
            "minecraft:tall_grass", "minecraft:fern", "minecraft:large_fern", "minecraft:dead_bush",
            "minecraft:dandelion", "minecraft:poppy", "minecraft:blue_orchid", "minecraft:allium",
            "minecraft:azure_bluet", "minecraft:red_tulip", "minecraft:oxeye_daisy", "minecraft:cornflower",
            "minecraft:lily_of_the_valley", "minecraft:oak_sapling", "minecraft:torch", "minecraft:wall_torch",
            "minecraft:soul_torch", "minecraft:redstone_wire", "minecraft:stone_button", "minecraft:oak_button",
            "minecraft:stone_pressure_plate", "minecraft:rail", "minecraft:powered_rail", "minecraft:vine",
            "minecraft:ladder", "minecraft:snow[layers=1]", "minecraft:white_carpet", "minecraft:oak_sign",
            "minecraft:oak_wall_sign", "minecraft:white_banner", "minecraft:oak_door[open=true]",
            "minecraft:oak_trapdoor[open=true]", "minecraft:oak_fence_gate[open=true]", "minecraft:scaffolding"}) {
            SimWorld w = new SimWorld().set(c(0, 0, 0), s);
            assertTrue(rules.passable(w, c(0, 0, 0)), s);
        }
    }

    @Test
    void collidingBlocksFluidsFireAndUnknownAreNot() {
        for (String s : new String[] {"minecraft:stone", "minecraft:oak_planks", "minecraft:oak_stairs",
            "minecraft:oak_slab", "minecraft:water", "minecraft:lava", "minecraft:fire", "minecraft:snow[layers=2]",
            "minecraft:oak_door[open=false]", "minecraft:oak_trapdoor[open=false]", "minecraft:oak_fence_gate[open=false]",
            "minecraft:wither_rose", "minecraft:chest"}) {
            SimWorld w = new SimWorld().set(c(0, 0, 0), s);
            assertFalse(rules.passable(w, c(0, 0, 0)), s);
        }
        assertFalse(rules.passable(SimWorld.sparse(), c(0, 0, 0)));
    }

    @Test
    void standingNeedsSupportAndTwoPassableCells() {
        SimWorld w = flat();
        assertTrue(rules.standable(w, c(0, 1, 0)));
        assertFalse(rules.standable(w, c(0, 2, 0)), "no support");
        assertFalse(rules.standable(w, c(0, 0, 0)), "feet inside stone");
        w.set(c(0, 2, 0), "minecraft:stone");
        assertFalse(rules.standable(w, c(0, 1, 0)), "head blocked");
    }

    @Test
    void standingInTallGrassIsFine() {
        SimWorld w = flat().set(c(0, 1, 0), "minecraft:short_grass").set(c(0, 2, 0), "minecraft:tall_grass");
        assertTrue(rules.standable(w, c(0, 1, 0)));
    }

    @Test
    void scaffoldingIsSupportAndPassable() {
        SimWorld w = flat().set(c(0, 1, 0), "minecraft:scaffolding");
        assertTrue(rules.standable(w, c(0, 2, 0)), "on top of scaffolding");
        assertTrue(rules.standable(w, c(0, 1, 0)), "inside scaffolding, on the floor");
    }

    @Test
    void passableSupportIsNotSupport() {
        SimWorld w = flat().set(c(0, 1, 0), "minecraft:white_carpet");
        assertFalse(rules.standable(w, c(0, 2, 0)));
        assertFalse(rules.standable(flat().set(c(0, 1, 0), "minecraft:torch"), c(0, 2, 0)));
    }

    @Test
    void hazardsAndFluidsAreNotSupport() {
        for (String s : new String[] {"minecraft:lava", "minecraft:fire", "minecraft:magma_block",
            "minecraft:campfire", "minecraft:cactus", "minecraft:sweet_berry_bush", "minecraft:powder_snow",
            "minecraft:water"}) {
            SimWorld w = flat().set(c(0, 1, 0), s);
            assertFalse(rules.standable(w, c(0, 2, 0)), s);
        }
    }

    @Test
    void hazardAtFeetIsNotStandable() {
        assertFalse(rules.standable(flat().set(c(0, 1, 0), "minecraft:fire"), c(0, 1, 0)));
    }

    @Test
    void unknownCellsAreNeverStandable() {
        SimWorld w = SimWorld.sparse().set(c(0, 1, 0), "minecraft:air").set(c(0, 2, 0), "minecraft:air");
        assertFalse(rules.standable(w, c(0, 1, 0)), "support unknown");
        w.set(c(0, 0, 0), "minecraft:stone");
        assertTrue(rules.standable(w, c(0, 1, 0)));
        w.unload(c(0, 2, 0));
        assertFalse(rules.standable(w, c(0, 1, 0)), "head unknown");
    }

    @Test
    void reachIsMeasuredFromTheEye() {
        SimWorld w = flat();
        // Eye (0.5, 2.62, 0.5); the stone at (0,0,0) centre (0.5,0.5,0.5) is 2.12 below.
        assertNull(rules.reach(w, c(0, 1, 0), c(0, 0, 0), Goal.Purpose.BREAK));
        assertNull(rules.reach(w, c(0, 1, 0), c(0, 1, 4), Goal.Purpose.USE));
        assertEquals(SimReasons.OUT_OF_REACH, rules.reach(w, c(0, 1, 0), c(0, 1, 5), Goal.Purpose.BREAK));
        // Within range but through the floor: that is line of sight, not distance.
        assertEquals(SimReasons.NO_LINE_OF_SIGHT, rules.reach(w, c(0, 1, 0), c(0, 0, 3), Goal.Purpose.BREAK));
        assertEquals(SimReasons.OUT_OF_REACH, rules.reach(w, c(0, 1, 0), c(8, 1, 0), Goal.Purpose.PLACE));
    }

    @Test
    void anAskedDistanceShortensTheReachButNeverLengthensIt() {
        SimWorld w = flat();
        assertNull(rules.reach(w, c(0, 1, 0), c(0, 1, 4), Goal.Purpose.USE, 4.5));
        assertEquals(SimReasons.OUT_OF_REACH, rules.reach(w, c(0, 1, 0), c(0, 1, 4), Goal.Purpose.USE, 3));
        assertEquals(SimReasons.OUT_OF_REACH, rules.reach(w, c(0, 1, 0), c(0, 1, 5), Goal.Purpose.USE, 9));
    }

    @Test
    void reachWithoutObstructionToAnAirCell() {
        SimWorld w = flat();
        assertNull(rules.reach(w, c(0, 1, 0), c(2, 1, 0), Goal.Purpose.PLACE));
        assertNull(rules.reach(w, c(0, 1, 0), c(1, 2, 1), Goal.Purpose.USE));
    }

    @Test
    void ownCellsAndTheTargetDoNotBlock() {
        SimWorld w = flat();
        // Target adjacent and itself solid, feet and head cells irrelevant to the ray.
        assertNull(rules.reach(w, c(0, 1, 0), c(1, 1, 0), Goal.Purpose.BREAK));
        assertNull(rules.reach(w, c(0, 1, 0), c(0, 2, 0), Goal.Purpose.BREAK));
    }

    @Test
    void aWallBlocksTheLineOfSight() {
        SimWorld w = flat();
        w.set(c(1, 1, 0), "minecraft:stone").set(c(1, 2, 0), "minecraft:stone");
        assertEquals(SimReasons.NO_LINE_OF_SIGHT, rules.reach(w, c(0, 1, 0), c(3, 1, 0), Goal.Purpose.BREAK));
        assertEquals(SimReasons.NO_LINE_OF_SIGHT, rules.reach(w, c(0, 1, 0), c(3, 2, 0), Goal.Purpose.PLACE));
        assertNull(rules.reach(w, c(0, 1, 0), c(1, 2, 0), Goal.Purpose.BREAK), "the wall itself is the target");
    }

    @Test
    void plantsAndUnknownCellsOnTheRay() {
        SimWorld w = flat().set(c(1, 1, 0), "minecraft:short_grass").set(c(1, 2, 0), "minecraft:short_grass");
        assertNull(rules.reach(w, c(0, 1, 0), c(3, 1, 0), Goal.Purpose.BREAK));
        SimWorld sparse = SimWorld.sparse();
        sparse.set(c(0, 1, 0), "minecraft:air").set(c(0, 2, 0), "minecraft:air").set(c(2, 1, 0), "minecraft:stone");
        assertEquals(SimReasons.NO_LINE_OF_SIGHT, rules.reach(sparse, c(0, 1, 0), c(2, 1, 0), Goal.Purpose.BREAK));
    }

    @Test
    void measuredRulesUseTheCalibratedReach() {
        BasicRules measured = BasicRules.measured();
        SimWorld w = flat();
        assertNull(measured.reach(w, c(0, 1, 0), c(0, 0, 0), Goal.Purpose.BREAK));
        assertEquals(SimReasons.OUT_OF_REACH, measured.reach(w, c(0, 1, 0), c(9, 0, 0), Goal.Purpose.BREAK));
    }
}
