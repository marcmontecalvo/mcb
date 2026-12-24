package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldChanges;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SimWorldTest {
    private static final String AIR = "minecraft:air";
    private static final String SAND = "minecraft:sand";
    private static final String STONE = "minecraft:stone";

    private static Cell c(int x, int y, int z) {
        return new Cell(x, y, z);
    }

    /** Records "x,y,z old>new" lines in the order reported. */
    private static List<String> record(SimWorld w) {
        List<String> log = new ArrayList<>();
        w.listen((cell, was, now) -> log.add(cell.text() + " " + was + ">" + now));
        return log;
    }

    // --- loading and defaults

    @Test
    void unboundedWorldIsAirUntilSet() {
        SimWorld w = new SimWorld();
        assertEquals(AIR, w.state(c(5, 500, -9)));
        assertTrue(w.loaded().isEmpty());
        w.set(c(1, 2, 3), "stone");
        assertEquals(STONE, w.state(c(1, 2, 3)));
    }

    @Test
    void boundedWorldReadsNullOutsideAndRejectsSets() {
        Box box = new Box(c(0, 0, 0), c(2, 2, 2));
        SimWorld w = new SimWorld(box);
        assertEquals(box, w.loaded().orElseThrow());
        assertEquals(AIR, w.state(c(1, 1, 1)));
        assertNull(w.state(c(3, 1, 1)));
        assertThrows(IllegalArgumentException.class, () -> w.set(c(3, 1, 1), STONE));
        assertThrows(UnsupportedOperationException.class, () -> w.unload(c(1, 1, 1)));
    }

    @Test
    void sparseWorldKnowsOnlyWhatWasSet() {
        SimWorld w = SimWorld.sparse();
        assertNull(w.state(c(0, 0, 0)));
        w.set(c(0, 0, 0), "minecraft:oak_stairs[waterlogged=false,facing=east]");
        // Canonical: properties sorted.
        assertEquals("minecraft:oak_stairs[facing=east,waterlogged=false]", w.state(c(0, 0, 0)));
        w.unload(c(0, 0, 0));
        assertNull(w.state(c(0, 0, 0)));
        w.unload(c(9, 9, 9));
        assertNull(w.state(c(9, 9, 9)));
    }

    @Test
    void unloadOnAComputedDefaultMasksIt() {
        SimWorld w = new SimWorld(cell -> AIR);
        assertEquals(AIR, w.state(c(1, 1, 1)));
        w.unload(c(1, 1, 1));
        assertNull(w.state(c(1, 1, 1)));
        w.set(c(1, 1, 1), STONE);
        assertEquals(STONE, w.state(c(1, 1, 1)));
    }

    @Test
    void badStateTextIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new SimWorld().set(c(0, 0, 0), "stone[broken"));
    }

    @Test
    void fillSetsEveryCell() {
        SimWorld w = new SimWorld();
        w.fill(new Box(c(0, 0, 0), c(1, 1, 1)), "oak_planks");
        assertEquals("minecraft:oak_planks", w.state(c(1, 1, 1)));
        assertEquals(AIR, w.state(c(2, 1, 1)));
    }

    // --- listeners

    @Test
    void listenersGetEveryRealChangeOnceWithOldAndNew() {
        SimWorld w = new SimWorld();
        List<String> a = record(w);
        List<String> b = record(w);
        w.set(c(0, 0, 0), STONE);
        w.set(c(0, 0, 0), STONE); // no change, no report
        w.set(c(0, 0, 0), "minecraft:dirt");
        assertEquals(List.of("0,0,0 minecraft:air>minecraft:stone", "0,0,0 minecraft:stone>minecraft:dirt"), a);
        assertEquals(a, b);
    }

    @Test
    void sparseChangeFromUnknownReportsNullOld() {
        SimWorld w = SimWorld.sparse();
        List<String> log = record(w);
        w.set(c(0, 0, 0), STONE);
        assertEquals(List.of("0,0,0 null>minecraft:stone"), log);
    }

    @Test
    void unloadIsSilentAndRemovedListenerStopsHearing() {
        SimWorld w = SimWorld.sparse();
        List<String> log = new ArrayList<>();
        WorldChanges l = (cell, was, now) -> log.add(cell.text());
        w.listen(l);
        w.set(c(0, 0, 0), STONE);
        w.unload(c(0, 0, 0));
        assertEquals(1, log.size());
        assertTrue(w.removeListener(l));
        assertFalse(w.removeListener(l));
        w.set(c(1, 0, 0), STONE);
        assertEquals(1, log.size());
    }

    @Test
    void aWatchHearsItsBoxUntilClosed() {
        SimWorld w = new SimWorld();
        List<String> log = new ArrayList<>();
        var watch = w.watch(new Box(c(0, 0, 0), c(1, 1, 1)), (cell, was, now) -> log.add(cell.text()));
        w.set(c(1, 1, 1), STONE);
        w.set(c(2, 1, 1), STONE);
        assertEquals(List.of("1,1,1"), log);
        watch.close();
        w.set(c(0, 0, 0), STONE);
        assertEquals(1, log.size());
        assertSame(w, w.world());
    }

    @Test
    void settingFromAListenerIsSafe() {
        SimWorld w = new SimWorld();
        w.listen((cell, was, now) -> {
            if (cell.y() == 0 && now.equals(STONE)) w.set(cell.offset(0, 1, 0), "minecraft:dirt");
        });
        w.set(c(0, 0, 0), STONE);
        assertEquals("minecraft:dirt", w.state(c(0, 1, 0)));
    }

    // --- containers

    @Test
    void containerBlocksGetInventoriesAndLoseThemWhenReplaced() {
        SimWorld w = new SimWorld();
        for (String s : new String[] {"minecraft:chest[facing=north]", "minecraft:trapped_chest", "minecraft:barrel",
            "minecraft:shulker_box", "minecraft:red_shulker_box"}) {
            w.set(c(0, 0, 0), s);
            SimInventory inv = w.container(c(0, 0, 0)).orElseThrow();
            assertEquals(SimInventory.CHEST_SLOTS, inv.slots(), s);
            w.set(c(0, 0, 0), AIR);
            assertTrue(w.container(c(0, 0, 0)).isEmpty(), s);
        }
        w.set(c(1, 0, 0), STONE);
        assertTrue(w.container(c(1, 0, 0)).isEmpty());
    }

    @Test
    void changingOnlyPropertiesKeepsContents() {
        SimWorld w = new SimWorld();
        w.putContainer(c(0, 0, 0), "minecraft:chest[facing=north]", Map.of(STONE, 5));
        w.set(c(0, 0, 0), "minecraft:chest[facing=east]");
        assertEquals(5, w.container(c(0, 0, 0)).orElseThrow().count(STONE));
    }

    @Test
    void replacingAChestWithABarrelStartsEmpty() {
        SimWorld w = new SimWorld();
        w.putContainer(c(0, 0, 0), "minecraft:chest", Map.of(STONE, 5));
        w.set(c(0, 0, 0), "minecraft:barrel");
        assertEquals(0, w.container(c(0, 0, 0)).orElseThrow().count(STONE));
    }

    @Test
    void putContainerFillsAndRejectsBadInput() {
        SimWorld w = new SimWorld();
        w.putContainer(c(0, 0, 0), "minecraft:barrel", Map.of(STONE, 70));
        assertEquals(70, w.container(c(0, 0, 0)).orElseThrow().count(STONE));
        assertThrows(IllegalArgumentException.class, () -> w.putContainer(c(1, 0, 0), STONE, Map.of()));
        assertEquals(AIR, w.state(c(1, 0, 0)), "a rejected call leaves the world alone");
        assertThrows(IllegalArgumentException.class,
            () -> w.putContainer(c(2, 0, 0), "minecraft:chest", Map.of(STONE, 64 * 28)));
    }

    @Test
    void unloadDropsTheContainer() {
        SimWorld w = SimWorld.sparse();
        w.putContainer(c(0, 0, 0), "minecraft:chest", Map.of());
        w.unload(c(0, 0, 0));
        assertTrue(w.container(c(0, 0, 0)).isEmpty());
    }

    // --- gravity

    @Test
    void sandFallsToTheFloorAndReportsTheMove() {
        SimWorld w = new SimWorld();
        w.set(c(0, 0, 0), STONE);
        List<String> log = record(w);
        w.set(c(0, 5, 0), SAND);
        assertEquals(SAND, w.state(c(0, 5, 0)), "nothing falls before settle()");
        w.settle();
        assertEquals(AIR, w.state(c(0, 5, 0)));
        assertEquals(SAND, w.state(c(0, 1, 0)));
        assertEquals(List.of("0,5,0 minecraft:air>minecraft:sand", "0,5,0 minecraft:sand>minecraft:air",
            "0,1,0 minecraft:air>minecraft:sand"), log);
    }

    /** FallingBlock.isFree: only over air, a liquid or what can be replaced does a block begin to fall. */
    @Test
    void sandStaysOnATorchOrARail() {
        SimWorld w = new SimWorld();
        w.set(new Cell(0, 0, 0), "minecraft:stone");
        w.set(new Cell(0, 1, 0), "minecraft:torch");
        w.set(new Cell(0, 2, 0), "minecraft:sand");
        w.settle();
        assertEquals("minecraft:sand", w.state(new Cell(0, 2, 0)));
    }

    @Test
    void aColumnFallsAsAColumn() {
        SimWorld w = new SimWorld();
        w.set(c(0, 0, 0), STONE);
        w.set(c(0, 3, 0), "minecraft:gravel");
        w.set(c(0, 4, 0), SAND);
        w.set(c(0, 5, 0), "minecraft:white_concrete_powder");
        w.settle();
        assertEquals("minecraft:gravel", w.state(c(0, 1, 0)));
        assertEquals(SAND, w.state(c(0, 2, 0)));
        assertEquals("minecraft:white_concrete_powder", w.state(c(0, 3, 0)));
        assertEquals(AIR, w.state(c(0, 4, 0)));
        assertEquals(AIR, w.state(c(0, 5, 0)));
    }

    @Test
    void removingTheSupportDropsEverythingAbove() {
        SimWorld w = new SimWorld();
        w.fill(new Box(c(0, 0, 0), c(0, 0, 0)), STONE);
        w.set(c(0, 1, 0), STONE);
        w.set(c(0, 2, 0), SAND);
        w.set(c(0, 3, 0), SAND);
        w.settle();
        assertEquals(SAND, w.state(c(0, 2, 0)));
        assertEquals(SAND, w.state(c(0, 3, 0)));
        w.set(c(0, 1, 0), AIR);
        w.settle();
        assertEquals(SAND, w.state(c(0, 1, 0)));
        assertEquals(SAND, w.state(c(0, 2, 0)));
        assertEquals(AIR, w.state(c(0, 3, 0)));
    }

    @Test
    void fallingBlocksPassWaterLavaAndReplacePlants() {
        SimWorld w = new SimWorld();
        w.set(c(0, 0, 0), STONE);
        w.set(c(0, 1, 0), "minecraft:short_grass");
        w.set(c(0, 2, 0), "minecraft:water[level=0]");
        w.set(c(0, 3, 0), "minecraft:lava");
        w.set(c(0, 4, 0), "minecraft:cave_air");
        w.set(c(0, 6, 0), "minecraft:anvil[facing=east]");
        List<String> log = record(w);
        w.settle();
        assertEquals("minecraft:anvil[facing=east]", w.state(c(0, 1, 0)));
        assertTrue(log.contains("0,1,0 minecraft:short_grass>minecraft:anvil[facing=east]"), log.toString());
        assertEquals(AIR, w.state(c(0, 6, 0)));
    }

    @Test
    void aBlockFallingOntoAFlowerBreaksIntoItsItemAndTheFlowerStays() {
        for (String flower : new String[] {"minecraft:poppy", "minecraft:orange_tulip", "minecraft:torch"}) {
            for (SimWorld.DropMode mode : SimWorld.DropMode.values()) {
                SimWorld w = new SimWorld().drops(mode);
                w.set(c(0, 0, 0), STONE);
                w.set(c(0, 1, 0), flower);
                w.set(c(0, 3, 0), "minecraft:red_sand");
                w.settle();
                assertEquals(flower, w.state(c(0, 1, 0)), flower);
                assertEquals(AIR, w.state(c(0, 3, 0)));
                assertEquals(AIR, w.state(c(0, 2, 0)));
                assertEquals(mode == SimWorld.DropMode.ENTITIES ? 1 : 0, w.itemEntities().size(), flower + " " + mode);
            }
        }
    }

    @Test
    void everyPlantKindIsReplaceable() {
        for (String plant : new String[] {"short_grass", "tall_grass", "fern", "dead_bush",
            "snow[layers=1]", "fire", "vine"}) {
            SimWorld w = new SimWorld();
            w.set(c(0, 0, 0), STONE);
            w.set(c(0, 1, 0), plant);
            w.set(c(0, 2, 0), "minecraft:red_sand");
            w.settle();
            assertEquals("minecraft:red_sand", w.state(c(0, 1, 0)), plant);
        }
    }

    @Test
    void solidBlocksAndBedrockStopTheFall() {
        SimWorld w = new SimWorld();
        w.set(c(0, 0, 0), "minecraft:oak_slab");
        w.set(c(0, 1, 0), SAND);
        w.settle();
        assertEquals(SAND, w.state(c(0, 1, 0)), "already resting: no change");
        SimWorld deep = new SimWorld();
        deep.set(c(0, 10, 0), SAND);
        deep.settle();
        assertEquals(SAND, deep.state(c(0, -64, 0)), "an air-only world has a floor");
    }

    @Test
    void fallingStopsOnTopOfAnUnloadedCell() {
        SimWorld w = SimWorld.sparse();
        w.set(c(0, 5, 0), SAND);
        w.set(c(0, 3, 0), "minecraft:air");
        w.set(c(0, 4, 0), "minecraft:air");
        // (0,2,0) is unknown: the sand stops above it.
        w.settle();
        assertEquals(SAND, w.state(c(0, 3, 0)));
        assertEquals(AIR, w.state(c(0, 5, 0)));
        assertNull(w.state(c(0, 2, 0)));
    }

    @Test
    void sandWithUnknownBelowDoesNotMove() {
        SimWorld w = SimWorld.sparse();
        w.set(c(0, 5, 0), SAND);
        w.settle();
        assertEquals(SAND, w.state(c(0, 5, 0)));
    }

    @Test
    void settleIsIdempotentAndIgnoresOtherBlocks() {
        SimWorld w = new SimWorld();
        w.set(c(0, 5, 0), STONE);
        List<String> log = record(w);
        w.settle();
        w.settle();
        assertTrue(log.isEmpty());
        assertEquals(STONE, w.state(c(0, 5, 0)));
    }

    @Test
    void blockReplacedByStoneBeforeSettleDoesNotFall() {
        SimWorld w = new SimWorld();
        w.set(c(0, 0, 0), STONE);
        w.set(c(0, 5, 0), SAND);
        w.set(c(0, 5, 0), STONE);
        w.settle();
        assertEquals(STONE, w.state(c(0, 5, 0)));
        assertTrue(w.container(c(0, 5, 0)).isEmpty());
    }

    @Test
    void sidewaysNeighboursAreIndependentColumns() {
        SimWorld w = new SimWorld();
        w.set(c(0, 0, 0), STONE);
        w.set(c(1, 0, 0), STONE);
        w.set(c(1, 1, 0), STONE);
        w.set(c(0, 4, 0), SAND);
        w.set(c(1, 4, 0), SAND);
        w.settle();
        assertEquals(SAND, w.state(c(0, 1, 0)));
        assertEquals(SAND, w.state(c(1, 2, 0)));
    }

    @Test
    void theRestOfASparseWorldCanBeSaid() {
        SimWorld w = SimWorld.sparse().set(new Cell(0, 5, 0), "minecraft:stone");
        assertNull(w.state(new Cell(0, 4, 0)));
        w.rest(c -> c.y() < 5 ? "minecraft:dirt" : null);
        assertEquals("minecraft:dirt", w.state(new Cell(0, 4, 0)));
        assertEquals("minecraft:stone", w.state(new Cell(0, 5, 0)));
        assertNull(w.state(new Cell(0, 6, 0)));
    }

    @Test
    void whatHangsOnABlockGoesWithIt() {
        SimWorld w = new SimWorld();
        Cell wall = new Cell(1, 5, 0), sign = new Cell(1, 5, -1), banner = new Cell(0, 5, -1), beside = new Cell(1, 5, 1);
        w.set(wall, "minecraft:stone").set(sign, "minecraft:oak_wall_sign[facing=north]").set(banner, "minecraft:red_wall_banner[facing=west]").set(beside, "minecraft:stone");
        w.set(wall, "minecraft:air");
        w.unhang(wall);
        assertEquals("minecraft:air", w.state(sign));
        assertEquals("minecraft:air", w.state(banner));
        assertEquals("minecraft:stone", w.state(beside));
    }
}
