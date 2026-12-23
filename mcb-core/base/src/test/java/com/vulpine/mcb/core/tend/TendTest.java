package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.tend.Tend.Act;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What comes next to a block that is not finished by putting it down. */
class TendTest {
    private static final String AIR = "minecraft:air";

    private static void next(String want, String have, boolean free, Act act, String what) {
        assertEquals(new Tend.Next(act, what), Tend.next("minecraft:" + want, "minecraft:" + have, free));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
        "red_candle[candles=3,lit=true] | red_candle[candles=1,lit=false] | USE | minecraft:red_candle",
        "red_candle[candles=3,lit=true] | red_candle[candles=3,lit=false] | USE | minecraft:flint_and_steel",
        "red_candle[candles=3,lit=true] | red_candle[candles=3,lit=true] | DONE | -",
        "red_candle[candles=3,lit=true,waterlogged=true] | red_candle[candles=3,lit=false,waterlogged=true] | DONE | -",
        "red_candle[candles=1,lit=false] | red_candle[candles=2,lit=false] | WRONG | -",
        "red_candle[candles=1,lit=false] | red_candle[candles=1,lit=true] | WRONG | -",
        "red_candle[candles=1,lit=false] | blue_candle[candles=1,lit=false] | WRONG | -",
        "red_candle_cake[lit=true] | cake[bites=0] | USE | minecraft:red_candle",
        "red_candle_cake[lit=true] | red_candle_cake[lit=false] | USE | minecraft:flint_and_steel",
        "sea_pickle[pickles=4] | sea_pickle[pickles=2,waterlogged=true] | USE | minecraft:sea_pickle",
        "turtle_egg[eggs=2,hatch=1] | turtle_egg[eggs=2,hatch=0] | DONE | -",
        "snow[layers=4] | snow[layers=3] | USE | minecraft:snow",
        "pink_petals[facing=east,flower_amount=4] | pink_petals[facing=east,flower_amount=1] | USE | minecraft:pink_petals",
        "leaf_litter[facing=east,segment_amount=2] | leaf_litter[facing=north,segment_amount=1] | WRONG | -",
        "campfire[facing=east,lit=false] | campfire[facing=east,lit=true] | USE | #shovel",
        "campfire[facing=east,lit=true] | campfire[facing=east,lit=false,signal_fire=true] | USE | minecraft:flint_and_steel",
        "end_portal_frame[eye=true,facing=east] | end_portal_frame[eye=false,facing=east] | USE | minecraft:ender_eye",
        "wheat[age=7] | wheat[age=3] | USE | minecraft:bone_meal",
        "wheat[age=3] | wheat[age=7] | DONE | -",
        "beetroots[age=3] | beetroots[age=2] | USE | minecraft:bone_meal",
        "cocoa[age=2,facing=north] | cocoa[age=0,facing=north] | USE | minecraft:bone_meal",
        "cocoa[age=2,facing=north] | cocoa[age=2,facing=south] | WRONG | -",
        "nether_wart[age=3] | nether_wart[age=0] | DONE | -",
        "attached_melon_stem[facing=east] | melon_stem[age=4] | USE | minecraft:bone_meal",
        "attached_melon_stem[facing=east] | melon_stem[age=7] | DONE | -",
        "attached_melon_stem[facing=east] | attached_melon_stem[facing=west] | DONE | -",
        "tall_grass[half=lower] | short_grass | USE | minecraft:bone_meal",
        "tall_grass[half=upper] | tall_grass[half=upper] | DONE | -",
        "large_fern[half=lower] | fern | USE | minecraft:bone_meal",
        "tall_seagrass[half=lower] | seagrass | USE | minecraft:bone_meal",
        "cave_vines_plant[berries=true] | cave_vines[age=3,berries=false] | USE | minecraft:bone_meal",
        "cave_vines[age=1,berries=false] | cave_vines_plant[berries=true] | DONE | -",
        "kelp_plant | kelp[age=12] | DONE | -",
        "weeping_vines_plant | weeping_vines[age=2] | DONE | -",
        "twisting_vines[age=25] | twisting_vines_plant | DONE | -",
        "bamboo_sapling | bamboo[age=0,leaves=small,stage=0] | DONE | -",
        "bamboo[age=1,leaves=large,stage=1] | bamboo_sapling | DONE | -",
        "big_dripleaf_stem[facing=east] | big_dripleaf[facing=east,tilt=full] | DONE | -",
        "cactus[age=9] | cactus[age=0] | DONE | -",
        "sugar_cane[age=3] | sugar_cane[age=0] | DONE | -",
        "chorus_flower[age=5] | chorus_flower[age=0] | DONE | -",
        "chorus_plant[down=true,up=true] | chorus_plant[down=true,up=false] | DONE | -",
        "red_mushroom_block[up=true,down=false] | red_mushroom_block[up=true,down=true] | DONE | -",
        "oak_sapling[stage=1] | oak_sapling[stage=0] | DONE | -",
        "vine[north=true,east=true] | vine[north=true,east=false] | DONE | -",
        "vine[north=true,east=false] | vine[north=false,east=true] | WRONG | -",
        "glow_lichen[down=true] | glow_lichen[down=true,up=true] | DONE | -",
        "fire[age=15] | fire[age=3,north=true] | DONE | -",
        "soul_fire | fire[age=3] | DONE | -",
        "fire[age=15] | stone | WRONG | -",
        "nether_portal[axis=z] | nether_portal[axis=z] | DONE | -",
        "nether_portal[axis=z] | fire[age=0] | WRONG | -",
        "end_portal | end_portal | DONE | -",
        "wheat[age=7] | stone | WRONG | -",
    })
    void afterItIsPutDown(String want, String have, Act act, String what) {
        next(want, have, false, act, what);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
        "red_candle[candles=3,lit=true,waterlogged=false] | PUT | minecraft:red_candle[candles=1,lit=false]",
        "red_candle_cake[lit=true] | PUT | minecraft:cake[bites=0]",
        "snow[layers=4] | PUT | minecraft:snow[layers=1]",
        "campfire[facing=east,lit=false,signal_fire=false] | PUT | minecraft:campfire[facing=east,lit=true]",
        "end_portal_frame[eye=true,facing=east] | PUT | minecraft:end_portal_frame[eye=false,facing=east]",
        "wheat[age=7] | PUT | minecraft:wheat[age=0]",
        "pitcher_crop[age=4,half=lower] | PUT | minecraft:pitcher_crop[age=0,half=lower]",
        "pitcher_crop[age=4,half=upper] | WAIT | -",
        "nether_wart[age=3] | PUT | minecraft:nether_wart",
        "attached_pumpkin_stem[facing=east] | PUT | minecraft:pumpkin_stem[age=0]",
        "tall_grass[half=lower] | PUT | minecraft:short_grass",
        "tall_grass[half=upper] | WAIT | -",
        "large_fern[half=lower] | PUT | minecraft:fern",
        "tall_seagrass[half=lower] | PUT | minecraft:seagrass",
        "cave_vines_plant[berries=true] | PUT | minecraft:cave_vines[berries=false]",
        "kelp_plant | PUT | minecraft:kelp",
        "bamboo_sapling | PUT | minecraft:bamboo",
        "bamboo[age=1,leaves=large,stage=1] | PUT | minecraft:bamboo",
        "big_dripleaf_stem[facing=east,waterlogged=false] | PUT | minecraft:big_dripleaf[facing=east]",
        "chorus_flower[age=5] | PUT | minecraft:chorus_flower",
        "vine[east=false,north=true,south=false,up=false,west=false] | PUT | minecraft:vine[east=false,north=true,south=false,up=false,west=false]",
        "fire[age=15] | USE | minecraft:flint_and_steel",
        "soul_fire | USE | minecraft:flint_and_steel",
        "nether_portal[axis=z] | USE | minecraft:flint_and_steel",
        "end_portal | WAIT | -",
    })
    void intoAnEmptyCell(String want, Act act, String what) {
        next(want, "air", true, act, what);
    }

    /** Fire takes the place of nothing but air. */
    @Test
    void aFireNeedsTheCellCleared() {
        next("fire[age=0]", "short_grass", true, Act.WRONG, null);
    }

    /** One layer of snow is replaced by any other block, yet more snow goes on it. */
    @Test
    void aStageThatIsReplaceableIsKept() {
        next("snow[layers=2]", "snow[layers=1]", true, Act.USE, "minecraft:snow");
        next("tall_seagrass[half=upper]", "water[level=0]", true, Act.WAIT, null);
        next("vine[north=true]", "vine[north=false,east=true]", true, Act.WRONG, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"minecraft:stone", "minecraft:air", "minecraft:oak_log[axis=y]", "minecraft:poppy", "minecraft:potted_cactus",
        "minecraft:furnace[facing=north,lit=true]", "minecraft:redstone_lamp[lit=true]", "minecraft:sunflower[half=lower]", "minecraft:vine"})
    void theRestIsNotTended(String want) {
        assertNull(Tend.next(want, AIR, true));
    }

    @Test
    void whatItTakesBesidesTheFirstBlock() {
        assertEquals(Map.of("minecraft:red_candle", 2), Tend.extra("minecraft:red_candle[candles=3,lit=true]"));
        assertEquals(Map.of(), Tend.extra("minecraft:nether_portal[axis=x]"));
        assertEquals(Map.of("minecraft:bone_meal", 4), Tend.extra("minecraft:wheat[age=7]"));
        assertEquals(Map.of("minecraft:bone_meal", 1), Tend.extra("minecraft:tall_seagrass[half=lower]"));
        assertEquals(Map.of(), Tend.extra("minecraft:tall_seagrass[half=upper]"));
        assertEquals(Map.of("minecraft:bone_meal", 1), Tend.extra("minecraft:cave_vines[berries=true]"));
        assertEquals(Map.of("minecraft:ender_eye", 1), Tend.extra("minecraft:end_portal_frame[eye=true,facing=north]"));
        assertEquals(Map.of("minecraft:red_candle", 1), Tend.extra("minecraft:red_candle_cake[lit=false]"));
        assertEquals(Map.of("minecraft:bone_meal", 4), Tend.extra("minecraft:attached_melon_stem[facing=north]"));
        assertEquals(Map.of(), Tend.extra("minecraft:kelp_plant"));
        assertEquals(Map.of(), Tend.extra("minecraft:stone"));
    }

    @Test
    void whatIsLeftToUse() {
        assertEquals(Map.of("minecraft:bone_meal", 2), Tend.left("minecraft:wheat[age=7]", "minecraft:wheat[age=4]"));
        assertEquals(Map.of("minecraft:red_candle", 1), Tend.left("minecraft:red_candle[candles=3]", "minecraft:red_candle[candles=2]"));
        assertEquals(Map.of(), Tend.left("minecraft:wheat[age=7]", AIR));
        assertEquals(Map.of(), Tend.left("minecraft:wheat[age=3]", "minecraft:wheat[age=3]"));
        assertEquals(Map.of(), Tend.left("minecraft:stone", AIR));
    }

    @Test
    void theToolItTakes() {
        assertEquals(Tend.FLINT, Tend.tool("minecraft:soul_fire"));
        assertEquals(Tend.FLINT, Tend.tool("minecraft:red_candle[candles=1,lit=true]"));
        assertEquals(Tend.SHOVEL, Tend.tool("minecraft:campfire[lit=false]"));
        assertNull(Tend.tool("minecraft:campfire[lit=true]"));
        assertNull(Tend.tool("minecraft:furnace[lit=true]"));
        assertNull(Tend.tool("minecraft:wheat[age=7]"));
    }

    @Test
    void aGrownTreeIsRightAsAnyTreeOfItsKind() {
        String tree = "oak_sapling[grown=true]";
        next(tree, "air", true, Act.PUT, "minecraft:oak_sapling");
        next(tree, "oak_sapling[stage=1]", false, Act.USE, Tend.BONE_MEAL);
        next(tree, "oak_log[axis=y]", false, Act.DONE, null);
        next(tree, "birch_log[axis=y]", false, Act.WRONG, null);
        assertEquals(Map.of("minecraft:bone_meal", 6), Tend.extra("minecraft:" + tree));
    }

    @Test
    void aFireNeedsSomethingToBurnOn() {
        assertTrue(Tend.burns("minecraft:fire[age=0]", "minecraft:netherrack"));
        assertFalse(Tend.burns("minecraft:fire[age=0,north=false]", AIR));
        assertTrue(Tend.burns("minecraft:fire[age=0,north=true]", AIR));
    }

    /** A plant goes on by a click on the piece of it that is there already. */
    @Test
    void aColumnGoesOnFromItsOwnKind() {
        assertEquals(true, Tend.column("minecraft:kelp", "minecraft:kelp_plant"));
        assertEquals(true, Tend.column("minecraft:sugar_cane", "minecraft:sugar_cane[age=3]"));
        assertEquals(true, Tend.column("minecraft:weeping_vines", "minecraft:weeping_vines[age=1]"));
        assertEquals(true, Tend.column("minecraft:big_dripleaf[facing=north]", "minecraft:big_dripleaf_stem[facing=north]"));
        assertEquals(false, Tend.column("minecraft:kelp", "minecraft:seagrass"));
        assertEquals(false, Tend.column("minecraft:vine[north=true]", "minecraft:vine[north=true]"));
        assertEquals(false, Tend.column("minecraft:stone", "minecraft:stone"));
    }
}
