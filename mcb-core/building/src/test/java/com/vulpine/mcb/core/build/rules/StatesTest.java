package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;

/** Branches of the state rules the goldens do not reach. */
class StatesTest {
    private static final BlockFacts FACTS = Facts.vanilla();

    @Test
    void parseIsInterned() {
        assertSame(States.parse("minecraft:oak_slab[type=top]"), States.parse("minecraft:oak_slab[type=top]"));
    }

    @Test
    void aLidOrRedstoneOnlyShowsUse() {
        assertTrue(States.onlyInUse("minecraft:barrel[facing=up,open=false]", "minecraft:barrel[facing=up,open=true]"));
        assertTrue(States.onlyInUse("minecraft:hopper[enabled=true,facing=down]", "minecraft:hopper[enabled=false,facing=down]"));
        assertFalse(States.onlyInUse("minecraft:barrel[facing=up,open=false]", "minecraft:barrel[facing=north,open=true]"));
        assertFalse(States.onlyInUse("minecraft:oak_door[open=false]", "minecraft:oak_door[open=true]"), "a door lets a body through");
        assertFalse(States.onlyInUse("minecraft:air", "minecraft:barrel[facing=up,open=true]"));
        assertFalse(States.onlyInUse(null, "minecraft:stone"));
    }

    @Test
    void aGateSomebodyOpenedFromBehindIsOnlyShut() {
        String gate = "minecraft:oak_fence_gate[facing=north,in_wall=false,open=false,powered=false]", turned = gate.replace("north", "south");
        assertEquals(Verdict.OK, States.classify(gate, turned, false));
        assertEquals(Verdict.USE, States.classify(gate, turned.replace("open=false", "open=true"), false));
        assertEquals(Verdict.BREAK, States.classify(gate, gate.replace("north", "east"), false));
        String open = gate.replace("open=false", "open=true");
        assertEquals(Verdict.BREAK, States.classify(open, open.replace("north", "south"), false), "an open one swings to one side");
    }

    @Test
    void whatIsSetByHandIsPlacedAsNewAndThenUsed() {
        String four = "minecraft:repeater[delay=4,facing=north,locked=false,powered=false]", one = four.replace("delay=4", "delay=1");
        assertEquals("minecraft:repeater[delay=1,facing=north,powered=false]", States.placeState(four));
        assertEquals(Verdict.PLACE, States.classify(four, "minecraft:air", false));
        assertEquals(Verdict.USE, States.classify(four, one, false));
        assertNull(States.useItem(four, one).item());
        assertEquals(Verdict.BREAK, States.classify(four, one.replace("north", "south"), false), "using it does not turn it round");
        assertEquals(Verdict.OK, States.classify(four, four.replace("locked=false", "locked=true"), false));
        String lever = "minecraft:lever[face=floor,facing=north,powered=true]";
        assertEquals(Verdict.USE, States.classify(lever, lever.replace("true", "false"), false));
        assertEquals(Verdict.OK, States.classify("minecraft:cake[bites=3]", "minecraft:cake[bites=0]", false), "nobody eats it to size");
    }

    @Test
    void whatPowerDecidesIsNoBuildersBusiness() {
        assertEquals(Verdict.OK, States.classify("minecraft:redstone_lamp[lit=true]", "minecraft:redstone_lamp[lit=false]", false));
        assertEquals(Verdict.OK, States.classify("minecraft:sticky_piston[extended=true,facing=up]", "minecraft:sticky_piston[extended=false,facing=up]", false));
        String head = "minecraft:piston_head[facing=up,short=false,type=sticky]";
        assertEquals(Verdict.OK, States.classify(head, "minecraft:air", false));
        assertEquals(Verdict.OK, States.classify("minecraft:air", head, false));
        assertEquals(Verdict.UNKNOWN, States.classify("minecraft:stone", "minecraft:moving_piston[facing=up,type=sticky]", false));
        assertEquals(Verdict.BREAK, States.classify("minecraft:stone", head, false));
    }

    @Test
    void unloadedAndEmptyAreNeverAnything() {
        assertFalse(States.isWet(null));
        assertFalse(States.isWet(""));
        assertTrue(States.isWet("minecraft:kelp"));
        assertTrue(States.isWet("minecraft:oak_stairs[waterlogged=true]"));
        assertFalse(States.isSolid(null, FACTS));
        assertFalse(States.sturdyUp(null, FACTS));
        assertFalse(States.isScaffolding(null));
        assertEquals(Verdict.UNKNOWN, States.classify("minecraft:stone", null, false));
    }

    @Test
    void sturdyUpByShape() {
        assertTrue(States.sturdyUp("minecraft:scaffolding[distance=0]", FACTS));
        assertFalse(States.sturdyUp("minecraft:oak_leaves[distance=1]", FACTS));
        assertTrue(States.sturdyUp("minecraft:oak_slab[type=top]", FACTS));
        assertTrue(States.sturdyUp("minecraft:oak_slab[type=double]", FACTS));
        assertFalse(States.sturdyUp("minecraft:oak_slab[type=bottom]", FACTS));
        assertTrue(States.sturdyUp("minecraft:oak_stairs[half=top]", FACTS));
        assertFalse(States.sturdyUp("minecraft:oak_stairs[half=bottom]", FACTS));
        assertTrue(States.sturdyUp("minecraft:stone", FACTS));
    }

    @Test
    void supportCellsFollowTheKind() {
        Cell p = new Cell(5, 5, 5);
        var wallTorch = States.parse("minecraft:wall_torch[facing=east]");
        assertEquals(new Cell(4, 5, 5), States.supportCell("facing_opposite", wallTorch, p));
        assertEquals(new Cell(4, 5, 5), States.supportCell("any_face", wallTorch, p));
        assertEquals(new Cell(5, 4, 5), States.supportCell("any_face", States.parse("minecraft:oak_button[face=floor,facing=east]"), p));
        assertEquals(new Cell(5, 6, 5), States.supportCell("any_face", States.parse("minecraft:oak_button[face=ceiling]"), p));
        assertNull(States.supportCell("any_face", States.parse("minecraft:oak_button[face=wall]"), p));
        assertNull(States.supportCell("facing_opposite", States.parse("minecraft:stone"), p));
        assertNull(States.supportCell("unheard_of", wallTorch, p));
        assertEquals(new Cell(5, 6, 5), States.supportCell("above", wallTorch, p));
        assertEquals("above", States.supportKind(States.parse("minecraft:lantern[hanging=true]"), FACTS));
        assertEquals("below", States.supportKind(States.parse("minecraft:soul_lantern[hanging=false]"), FACTS));
    }

    @Test
    void classifyKeepExistingAndFluids() {
        assertEquals(Verdict.BREAK, States.classify("minecraft:air", "minecraft:stone", false));
        assertEquals(Verdict.OK, States.classify("minecraft:air", "minecraft:stone", true));
        assertEquals(Verdict.OK, States.classify("minecraft:air", "minecraft:water[level=0]", false));
        assertEquals(Verdict.PLACE, States.classify("minecraft:stone", "minecraft:short_grass", false));
        assertEquals(Verdict.PLACE, States.classify("minecraft:oak_slab[type=double]", "minecraft:oak_slab[type=top]", false));
        assertEquals(Verdict.BREAK, States.classify("minecraft:oak_slab[type=double]",
            "minecraft:oak_slab[type=top,waterlogged=true]", false));
    }

    @Test
    void aSourceIsPouredUnlessOneIsThere() {
        String water = "minecraft:water[level=0]", lava = "minecraft:lava[level=0]";
        assertEquals(Verdict.OK, States.classify(water, water, false));
        assertEquals(Verdict.OK, States.classify("minecraft:water", water, false), "no level is a source");
        assertEquals(Verdict.OK, States.classify(water, "minecraft:bubble_column[drag=true]", false), "a column is a source that bubbles");
        assertEquals(Verdict.POUR, States.classify(water, "minecraft:water[level=5]", false), "flowing water is no source");
        assertEquals(Verdict.POUR, States.classify(water, "minecraft:water[level=8]", false), "nor is falling water");
        assertEquals(Verdict.POUR, States.classify(water, "minecraft:air", false));
        assertEquals(Verdict.POUR, States.classify(water, "minecraft:short_grass", false));
        assertEquals(Verdict.POUR, States.classify(lava, "minecraft:cave_air", false));
        assertEquals(Verdict.POUR, States.classify(lava, water, false), "the other fluid");
        assertEquals(Verdict.OK, States.classify(lava, "minecraft:lava", false));
        assertEquals(Verdict.BREAK, States.classify(water, "minecraft:stone", false));
        assertEquals(Verdict.UNKNOWN, States.classify(water, null, false));
    }

    @Test
    void flowingWaterComesFromItsSource() {
        String flow = "minecraft:water[level=3]";
        assertEquals(Verdict.OK, States.classify(flow, "minecraft:air", false));
        assertEquals(Verdict.OK, States.classify(flow, "minecraft:water[level=0]", false));
        assertEquals(Verdict.OK, States.classify(flow, "minecraft:short_grass", false), "the flow washes it away");
        assertEquals(Verdict.BREAK, States.classify(flow, "minecraft:dirt", false));
    }

    @Test
    void waterPlantsStandInWater() {
        String column = "minecraft:bubble_column[drag=false]", kelp = "minecraft:kelp[age=3]";
        assertEquals(Verdict.OK, States.classify(column, "minecraft:water[level=0]", false), "it bubbles by itself");
        assertEquals(Verdict.OK, States.classify(column, "minecraft:bubble_column[drag=true]", false));
        assertEquals(Verdict.POUR, States.classify(column, "minecraft:air", false));
        assertEquals(Verdict.BREAK, States.classify(column, "minecraft:stone", false));
        assertEquals(Verdict.POUR, States.classify("minecraft:seagrass", "minecraft:air", false), "the water goes in first");
        assertEquals(Verdict.POUR, States.classify("minecraft:seagrass", "minecraft:water[level=2]", false));
        assertEquals(Verdict.PLACE, States.classify("minecraft:seagrass", "minecraft:water[level=0]", false));
        assertEquals(Verdict.BREAK, States.classify(kelp, "minecraft:stone", false));
    }

    @Test
    void aWaterloggedTargetTakesABucketOnceTheBlockStands() {
        String wet = "minecraft:oak_stairs[facing=east,half=bottom,waterlogged=true]";
        String dry = "minecraft:oak_stairs[facing=east,half=bottom,waterlogged=false]";
        assertEquals(Verdict.POUR, States.classify(wet, dry, false));
        assertEquals(Verdict.OK, States.classify(wet, wet, false));
        assertEquals(Verdict.OK, States.classify(dry, wet, false), "a drier target is not worth a bucket");
        assertEquals(Verdict.PLACE, States.classify(wet, "minecraft:water[level=0]", false));
        assertEquals(Verdict.PLACE, States.classify(wet, "minecraft:air", false));
        assertEquals(Verdict.BREAK, States.classify(wet, "minecraft:oak_stairs[facing=west,half=bottom,waterlogged=false]", false));
        assertTrue(States.same(wet, dry), "an edit of ours is known by its block, wet or not");
        String shut = "minecraft:oak_trapdoor[facing=east,half=bottom,open=false,waterlogged=true]";
        assertEquals(Verdict.USE, States.classify(shut,
            "minecraft:oak_trapdoor[facing=east,half=bottom,open=true,waterlogged=false]", false), "toggled first, then filled");
    }
    @Test
    void upperDoorHalvesIgnoreOpenAndNeverUse() {
        String upper = "minecraft:oak_door[facing=east,half=upper,hinge=left,open=false]";
        assertEquals(Verdict.OK, States.classify(upper, "minecraft:oak_door[facing=east,half=upper,hinge=left,open=true]", false));
        String lower = "minecraft:oak_door[facing=east,half=lower,hinge=left,open=false]";
        assertEquals(Verdict.USE, States.classify(lower, "minecraft:oak_door[facing=east,half=lower,hinge=left,open=true]", false));
        assertEquals("minecraft:oak_door[facing=east,half=lower,hinge=left,open=false]",
            States.placeState("minecraft:oak_door[facing=east,half=lower,hinge=left,open=true]"));
        assertEquals("minecraft:oak_door[facing=east,half=upper,hinge=left,open=true]",
            States.placeState("minecraft:oak_door[facing=east,half=upper,hinge=left,open=true]"));
        assertFalse(States.useItem(upper, "minecraft:oak_door[facing=east,half=upper,hinge=left,open=true]").fixes());
    }

    @Test
    void howARailLiesIsNotAskedOfTheOneRail() {
        String slope = "minecraft:powered_rail[powered=true,shape=ascending_east,waterlogged=false]";
        assertEquals("minecraft:powered_rail[powered=true,waterlogged=false]", States.placeState(slope));
        assertEquals("minecraft:rail[shape=east_west,waterlogged=false]", States.placeState("minecraft:rail[shape=east_west,waterlogged=false]"));
        assertEquals(Verdict.OK, States.classify(slope, "minecraft:powered_rail[powered=false,shape=north_south,waterlogged=false]", false));
        assertEquals(Verdict.BREAK, States.classify(slope, "minecraft:rail[shape=ascending_east,waterlogged=false]", false));
    }

    @Test
    void potsAndTools() {
        assertEquals(new UseFix(true, "minecraft:cactus"), States.useItem("minecraft:potted_cactus", Materials.POT));
        assertEquals("minecraft:flower_pot", States.placeState("minecraft:potted_cactus"));
        assertEquals(new UseFix(true, "#hoe"), States.useItem("minecraft:farmland[moisture=0]", "minecraft:grass_block[snowy=false]"));
        assertEquals("minecraft:dirt", States.placeState("minecraft:dirt_path"));
        assertEquals(UseFix.NO, States.useItem("minecraft:stone", "minecraft:dirt"));
    }

    @Test
    void halfADoubleChestStandsAsASingleOneUntilTheOtherHalfIsThere() {
        String left = "minecraft:chest[facing=south,type=left]";
        assertEquals(Verdict.OK, States.classify(left, "minecraft:chest[facing=south,type=single]", false));
        assertEquals(Verdict.OK, States.classify(left, left, false));
        assertEquals(Verdict.BREAK, States.classify(left, "minecraft:chest[facing=south,type=right]", false));
        assertEquals(Verdict.BREAK, States.classify(left, "minecraft:chest[facing=east,type=single]", false));
        assertEquals(Verdict.BREAK, States.classify("minecraft:chest[facing=south,type=single]", left, false));
        assertEquals(Verdict.BREAK, States.classify("minecraft:oak_slab[type=left]", "minecraft:oak_slab[type=single]", false));
    }

    @Test
    void whatUsingABlockChangesDoesNotMakeItWrong() {
        for (String[] pair : new String[][] {
            {"minecraft:jukebox[has_record=true]", "minecraft:jukebox[has_record=false]"},
            {"minecraft:lectern[facing=south,has_book=true]", "minecraft:lectern[facing=south,has_book=false]"},
            {"minecraft:brewing_stand[has_bottle_0=true,has_bottle_1=false]", "minecraft:brewing_stand[has_bottle_0=false,has_bottle_1=true]"},
            {"minecraft:hopper[enabled=false,facing=down]", "minecraft:hopper[enabled=true,facing=down]"},
            {"minecraft:dropper[facing=up,triggered=true]", "minecraft:dropper[facing=up,triggered=false]"},
            {"minecraft:blast_furnace[facing=south,lit=false]", "minecraft:blast_furnace[facing=south,lit=true]"},
            {"minecraft:smoker[facing=south,lit=false]", "minecraft:smoker[facing=south,lit=true]"},
            {"minecraft:barrel[facing=up,open=false]", "minecraft:barrel[facing=up,open=true]"}}) {
            assertTrue(States.same(pair[0], pair[1]), pair[0]);
            assertTrue(States.same(pair[1], pair[0]), pair[1]);
        }
        assertFalse(States.same("minecraft:hopper[enabled=false,facing=down]", "minecraft:hopper[enabled=true,facing=north]"));
        assertFalse(States.same("minecraft:candle[lit=true]", "minecraft:candle[lit=false]"));
        assertFalse(States.same("minecraft:oak_trapdoor[open=true]", "minecraft:oak_trapdoor[open=false]"));
    }

    @Test
    void ignoredAndStructureWords() {
        assertTrue(States.ignored("minecraft:oak_fence").contains("north"));
        assertTrue(States.ignoredFor("minecraft:oak_door[half=upper]").contains("open"));
        assertTrue(States.isGlazing("minecraft:iron_bars"));
        assertTrue(States.isStructure("minecraft:oak_planks"));
        assertFalse(States.isStructure("minecraft:oak_door[half=lower]"));
        assertFalse(States.isStructure("minecraft:air"));
    }

    @Test
    void clickFaceRejectsAnUnknownFace() {
        assertThrows(IllegalArgumentException.class, () -> ClickFace.gives("minecraft:stone", "sideways", 0));
        assertTrue(ClickFace.gives(null, "up", 0));
        assertTrue(ClickFace.gives("", "up", 0));
        assertFalse(ClickFace.gives("minecraft:oak_slab[type=top]", "north", 0.5), "the middle promises neither half");
    }

    @Test
    void gateOnAHandBuiltWorld() {
        MemoryWorld w = new MemoryWorld();
        w.set(new Cell(0, 0, 0), "minecraft:stone");
        assertNull(Gate.check(new Cell(0, 1, 0), "minecraft:stone", w, FACTS));
        assertEquals(GateReason.FLOATING, Gate.check(new Cell(0, 5, 0), "minecraft:stone", w, FACTS));
        assertEquals(GateReason.SUPPORT, Gate.check(new Cell(1, 0, 0), "minecraft:wall_torch[facing=west]", w, FACTS));
        w.unload(new Cell(0, 2, 0));
        assertEquals(GateReason.UNKNOWN, Gate.check(new Cell(0, 1, 0), "minecraft:stone", w, FACTS));
    }

    /**
     * A stair full of water was taken out to get at something behind it. Its water stayed and ran down, and over that water the stair did not go
     * back in: five bots took turns clearing the cell below (live base, January 1).
     */
    @Test
    void whatRunsDownFromItsOwnCellDoesNotKeepAWetBlockOut() {
        MemoryWorld w = new MemoryWorld();
        Cell c = new Cell(0, 2, 0);
        w.set(new Cell(1, 2, 0), "minecraft:stone").set(c, "minecraft:water[level=0]").set(c.offset(0, -1, 0), "minecraft:water[level=8]");
        String stair = "minecraft:cobblestone_stairs[facing=south,half=bottom,shape=straight,waterlogged=true]";
        assertNull(Gate.check(c, stair, w, FACTS));
        assertEquals(GateReason.UNFILLED, Gate.check(c, stair.replace("waterlogged=true", "waterlogged=false"), w, FACTS), "the water has to go first");
        w.set(c, "minecraft:air");
        assertEquals(GateReason.UNFILLED, Gate.check(c, stair, w, FACTS), "a pond below");
    }

    /** Running water washes dust and torches away as often as they are put down: two bots did that for an hour (live base, January 1). */
    @Test
    void whatWaterWashesAwayWaitsUntilItIsGone() {
        MemoryWorld w = new MemoryWorld();
        w.set(new Cell(0, 0, 0), "minecraft:stone").set(new Cell(0, 1, 0), "minecraft:water[level=3]");
        for (String s : new String[] {"minecraft:redstone_wire[east=none,north=none,power=0,south=none,west=none]", "minecraft:torch",
            "minecraft:repeater[delay=1,facing=west,locked=false,powered=false]"}) {
            assertEquals(GateReason.FLOODED, Gate.check(new Cell(0, 1, 0), s, w, FACTS), s);
        }
        for (String s : new String[] {"minecraft:stone", "minecraft:seagrass", "minecraft:rail[shape=north_south,waterlogged=false]"}) {
            assertNull(Gate.check(new Cell(0, 1, 0), s, w, FACTS), s);
        }
        w.set(new Cell(0, 1, 0), "minecraft:air");
        assertNull(Gate.check(new Cell(0, 1, 0), "minecraft:torch", w, FACTS));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "red_candle[candles=3,lit=true] | air | PLACE",
        "red_candle[candles=3,lit=true] | red_candle[candles=1,lit=false] | TEND",
        "red_candle[candles=3,lit=true] | red_candle[candles=3,lit=true] | OK",
        "red_candle[candles=1,lit=false] | red_candle[candles=3,lit=false] | BREAK",
        "wheat[age=7] | wheat[age=0] | TEND",
        "nether_portal[axis=x] | air | TEND",
        "fire[age=0] | stone | BREAK",
        "kelp_plant | air | POUR",
        "kelp_plant | water[level=0] | PLACE",
        "kelp_plant | kelp[age=3] | OK",
        "tall_seagrass[half=lower] | seagrass | TEND",
        "tall_seagrass[half=upper] | water[level=0] | PLACE",
        "sea_pickle[pickles=1,waterlogged=true] | sea_pickle[pickles=1,waterlogged=false] | POUR",
        "snow[layers=4] | snow[layers=1] | TEND",
        "oak_sapling[grown=true] | oak_log[axis=y] | OK",
    })
    void whatIsStackedLitAndGrown(String want, String have, Verdict verdict) {
        assertEquals(verdict, States.classify("minecraft:" + want, "minecraft:" + have, false));
    }

    @Test
    void onlyTheFirstOfItIsPutDown() {
        assertEquals("minecraft:red_candle[candles=1,lit=false]", States.placeState("minecraft:red_candle[candles=3,lit=true,waterlogged=false]"));
        assertEquals("minecraft:wheat[age=0]", States.placeState("minecraft:wheat[age=7]"));
        assertEquals("minecraft:kelp", States.placeState("minecraft:kelp_plant"));
        assertEquals("minecraft:fire[age=0]", States.placeState("minecraft:fire[age=0]"));
    }

    @Test
    void grassThatSpreadOverDirtIsNoMistake() {
        assertEquals(Verdict.OK, States.classify("minecraft:dirt", "minecraft:grass_block[snowy=false]", false));
        assertEquals(Verdict.BREAK, States.classify("minecraft:grass_block[snowy=false]", "minecraft:dirt", false));
    }
}
