package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.world.Box;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** What the live body and the game ask of a body that digs: the right tool, time, wear and food. */
class WorkRulesTest {
    private static final String WOOD = "minecraft:wooden_pickaxe", LOG = "minecraft:oak_log";

    private static void failed(Action a, String reason) {
        assertEquals(Action.Status.FAILED, a.status(), a::detail);
        assertEquals(reason, a.reason());
    }

    @Test
    void aBlockThatNeedsItsToolIsNotBrokenWithoutIt() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), T.STONE).set(c(2, 1, 1), "minecraft:iron_ore");
        SimBody b = sim.addBody("a", c(0, 1, 0));
        failed(b.breakBlock(c(2, 1, 0)), "wrong_tool");
        b.items().add(WOOD, 1);
        failed(b.breakBlock(c(2, 1, 1)), "wrong_tool");
        failed(b.breakBlock(c(2, 1, 1), WOOD), "wrong_tool");
        assertFalse(b.busy());
        Action dug = b.breakBlock(c(2, 1, 0));
        T.run(sim, dug, 100);
        assertEquals(Action.Status.DONE, dug.status());
        assertEquals(List.of(58), b.inventory().uses(WOOD));
    }

    @Test
    void theToolThatHarvestsComesBeforeTheFasterOne() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), "minecraft:iron_ore");
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:golden_pickaxe", 1, "minecraft:stone_pickaxe", 1));
        Action dug = b.breakBlock(c(2, 1, 0));
        T.run(sim, dug, 200);
        assertTrue(dug.detail().contains("stone_pickaxe"), dug.detail());
        assertEquals(1, b.items().count("minecraft:raw_iron"));
    }

    @Test
    void theInventoryTellsTheUsesOfEachTool() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(WOOD, 2, T.DIRT, 5));
        b.items().wear(WOOD);
        assertEquals(List.of(59, 58), b.inventory().uses(WOOD));
        assertEquals(List.of(), b.inventory().uses(T.DIRT));
        assertEquals(117, b.inventory().usesLeft(WOOD));
    }

    @Test
    void digsFiveTimesSlowerUnderWaterAndGivesUpAfterTwentySeconds() {
        Simulation sim = T.flat();
        SimBody dry = sim.addBody("dry", c(0, 1, 8));
        SimBody wet = sim.addBody("wet", c(0, 1, 0));
        SimBody afloat = sim.addBody("afloat", c(10, 1, 0));
        sim.world().fill(new Box(c(-2, 1, -2), c(2, 2, 2)), "minecraft:water");
        sim.world().fill(new Box(c(8, -26, -2), c(12, -26, 2)), "minecraft:stone");
        sim.world().fill(new Box(c(8, -25, -2), c(12, 8, 2)), "minecraft:water");
        sim.world().set(c(1, 1, 8), LOG).set(c(1, 1, 0), LOG).set(c(11, 5, 0), LOG);
        afloat.setFeet(c(10, 6, 0));
        // Water Breathing lets afloat test the 20 s timeout cutoff without aborting early for air.
        afloat.vitals(new Vitals(20, 20, 20, 5, List.of(new Vitals.Effect("minecraft:water_breathing", 0, 600))));
        Action one = dry.breakBlock(c(1, 1, 8));
        Action five = wet.breakBlock(c(1, 1, 0));
        Action never = afloat.breakBlock(c(11, 5, 0));
        int fast = T.run(sim, one, 100);
        int slow = fast + T.run(sim, five, 400);
        assertEquals(60 + 6, fast);
        assertTrue(slow > 250 && slow < 330, "took " + slow);
        T.run(sim, never, 500);
        failed(never, "timeout");
    }

    @Test
    void aBlockAnotherTookMeanwhileCountsAsBroken() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), LOG);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action dug = b.breakBlock(c(2, 1, 0));
        T.steps(sim, 3);
        sim.world().set(c(2, 1, 0), T.AIR);
        sim.step();
        assertEquals(Action.Status.DONE, dug.status());
        assertEquals(0, b.items().count(LOG));
    }

    @Test
    void aBodyInTheLineOfSightHoldsTheBlowBack() {
        Simulation sim = T.flat();
        sim.world().set(c(3, 1, 0), LOG);
        sim.world().fill(new Box(c(4, 1, -1), c(4, 3, 1)), T.STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        sim.world().fill(new Box(c(1, 1, -1), c(1, 2, -1)), T.STONE).fill(new Box(c(1, 1, 1), c(1, 2, 1)), T.STONE);
        sim.world().fill(new Box(c(1, 3, -1), c(1, 3, 1)), T.STONE);
        sim.addBody("other", c(1, 1, 0));
        Action dug = b.breakBlock(c(3, 1, 0));
        T.run(sim, dug, 60);
        failed(dug, "entity_in_way");
        assertEquals(LOG, sim.world().state(c(3, 1, 0)));
    }

    @Test
    void aSwordWearsTwiceOnABlock() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), LOG);
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:stone_sword", 1));
        T.run(sim, b.breakBlock(c(2, 1, 0), "minecraft:stone_sword"), 100);
        assertEquals(List.of(129), b.inventory().uses("minecraft:stone_sword"));
    }

    @Test
    void breakingBlocksMakesHungry() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0)).vitals(new Vitals(20, 20, 10, 0));
        for (int i = 0; i < 810; i++) {
            sim.world().set(c(1, 1, 0), "minecraft:short_grass");
            T.run(sim, b.breakBlock(c(1, 1, 0)), 5);
        }
        assertEquals(9, b.vitals().food());
    }

    @Test
    void gravelDropsEitherItselfOrFlint() {
        var random = new Random(1);
        int flint = 0;
        for (int i = 0; i < 400; i++) {
            Map<String, Integer> loot = PackLoot.block("minecraft:gravel", null, BlockTable.vanilla(), random);
            assertEquals(1, loot.values().stream().mapToInt(n -> n).sum());
            if (loot.containsKey("minecraft:flint")) flint++;
        }
        assertTrue(flint > 15 && flint < 60, "flint " + flint);
    }
}
