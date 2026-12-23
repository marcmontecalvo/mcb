package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

/** useBlock with a bucket: pouring, waterlogging and scooping, and the water that forms by itself. */
class BucketsTest {
    private static final String WATER = "minecraft:water_bucket", LAVA = "minecraft:lava_bucket", EMPTY = "minecraft:bucket";
    private static final String SOURCE = "minecraft:water[level=0]";
    private static final String STAIRS = "minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]";

    private static void failed(Action a, String reason) {
        assertEquals(Action.Status.FAILED, a.status());
        assertEquals(reason, a.reason());
    }

    private static void done(Action a) {
        assertEquals(Action.Status.DONE, a.status(), a.reason() + " " + a.detail());
    }

    private static String logged(Simulation sim, Cell cell) {
        return BlockState.property(sim.world().state(cell), "waterlogged");
    }

    @Test
    void aWaterBucketPoursASourceAndComesBackEmpty() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(WATER, 1));
        done(b.useBlock(c(2, 1, 0), WATER));
        assertEquals(SOURCE, sim.world().state(c(2, 1, 0)));
        assertEquals(0, b.items().count(WATER));
        assertEquals(1, b.items().count(EMPTY));
        failed(b.useBlock(c(2, 1, 1), WATER), "missing_item");
    }

    @Test
    void aBucketNeedsRoomAndSomethingToPourAgainst() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(WATER, 1));
        sim.world().set(c(2, 1, 0), T.STONE);
        failed(b.useBlock(c(2, 1, 0), WATER), "not_usable");
        failed(b.useBlock(c(1, 3, 1), WATER), "no_support_face");
        failed(b.useBlock(c(30, 1, 0), WATER), "out_of_reach");
        sim.world().set(c(2, 1, 1), SOURCE);
        failed(b.useBlock(c(2, 1, 1), WATER), "no_effect");
        assertEquals(1, b.items().count(WATER));
    }

    @Test
    void flowingWaterBecomesASourceWhenPouredInto() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(WATER, 1));
        sim.world().set(c(2, 1, 0), "minecraft:water[level=3]");
        done(b.useBlock(c(2, 1, 0), WATER));
        assertEquals(SOURCE, sim.world().state(c(2, 1, 0)));
    }

    @Test
    void waterGoesIntoABlockThatHoldsItAndLavaDoesNot() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(WATER, 1, LAVA, 1));
        sim.world().set(c(2, 1, 0), STAIRS);
        failed(b.useBlock(c(2, 1, 0), LAVA), "not_usable");
        done(b.useBlock(c(2, 1, 0), WATER));
        assertEquals("true", logged(sim, c(2, 1, 0)));
        done(b.useBlock(c(2, 1, 1), LAVA));
        assertEquals("minecraft:lava[level=0]", sim.world().state(c(2, 1, 1)));
    }

    @Test
    void anEmptyBucketScoopsASourceOrDriesABlock() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(EMPTY, 2));
        sim.world().set(c(2, 1, 0), SOURCE);
        sim.world().set(c(2, 1, 1), "minecraft:water[level=3]");
        sim.world().set(c(2, 1, -1), BlockState.parse(STAIRS).with("waterlogged", "true").toString());
        failed(b.useBlock(c(2, 1, 1), EMPTY), "not_usable");
        done(b.useBlock(c(2, 1, 0), EMPTY));
        done(b.useBlock(c(2, 1, -1), EMPTY));
        assertEquals("minecraft:air", sim.world().state(c(2, 1, 0)));
        assertEquals("false", logged(sim, c(2, 1, -1)));
        assertEquals(2, b.items().count(WATER));
        assertEquals(0, b.items().count(EMPTY));
    }

    /** Water that flows over a hole becomes a source once the hole is full. */
    @Test
    void aCellBetweenTwoSourcesFillsWhenTheOneBelowItDoes() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(WATER, 1));
        for (int x = 1; x <= 3; x++) for (int z = 1; z <= 3; z++) sim.world().set(c(x, 1, z), T.STONE);
        sim.world().set(c(2, 1, 2), "minecraft:air");
        sim.world().set(c(1, 2, 2), SOURCE);
        sim.world().set(c(3, 2, 2), SOURCE);
        done(b.useBlock(c(2, 1, 2), WATER));
        for (int i = 0; i < 5; i++) sim.step();
        assertEquals(SOURCE, sim.world().state(c(2, 2, 2)));
    }

    @Test
    void waterPlantsCountAsSources() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(WATER, 1));
        sim.world().set(c(2, 1, 1), "minecraft:kelp_plant");
        sim.world().set(c(3, 2, 1), "minecraft:seagrass");
        sim.world().set(c(1, 1, 1), T.STONE);
        done(b.useBlock(c(1, 2, 1), WATER));
        for (int i = 0; i < 5; i++) sim.step();
        assertEquals(SOURCE, sim.world().state(c(2, 2, 1)));
    }

    @Test
    void twoSourcesOverAFloorFillTheCellBetweenThemAndNeverRunOut() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(WATER, 2, EMPTY, 1));
        for (int x = 1; x <= 5; x++) for (int z = 1; z <= 3; z++) sim.world().set(c(x, 1, z), T.STONE);
        for (int x = 2; x <= 4; x++) sim.world().set(c(x, 1, 2), "minecraft:air");
        done(b.useBlock(c(2, 1, 2), WATER));
        assertEquals("minecraft:air", sim.world().state(c(3, 1, 2)));
        done(b.useBlock(c(4, 1, 2), WATER));
        for (int i = 0; i < 4; i++) sim.step();
        assertEquals("minecraft:air", sim.world().state(c(3, 1, 2)));
        sim.step(); // water moves every fifth tick
        assertEquals(SOURCE, sim.world().state(c(3, 1, 2)));
        done(b.useBlock(c(3, 1, 2), EMPTY));
        assertEquals("minecraft:air", sim.world().state(c(3, 1, 2)));
        for (int i = 0; i < 5; i++) sim.step();
        assertEquals(SOURCE, sim.world().state(c(3, 1, 2)));
    }

    @Test
    void aBlockPutIntoASourceIsWaterloggedAndADryOneIsNot() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:oak_stairs", 2));
        String wet = BlockState.parse(STAIRS).with("waterlogged", "true").toString();
        sim.world().set(c(2, 1, 0), SOURCE);
        done(b.placeBlock(c(2, 1, 0), STAIRS));
        assertEquals("true", logged(sim, c(2, 1, 0)));
        done(b.placeBlock(c(2, 1, 1), wet));
        assertEquals("false", logged(sim, c(2, 1, 1)));
    }
}
