package com.vulpine.mcb.core.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Where the ores of Minecraft 26.4.1 lie, and which height a body goes to for one. */
class OreHeightsTest {
    private static final OreHeights ORES = GamePack.vanilla().ores();
    /** On the grass of a plain, whose rock begins four under it. */
    private static final int PLAIN = 64, ROCK = 60;

    private static List<String> ore(String name) {
        return List.of("minecraft:" + name + "_ore", "minecraft:deepslate_" + name + "_ore");
    }

    /** The peaks of the game's own ranges; the bottom ones are held above the bedrock. */
    @ParameterizedTest
    @CsvSource({"iron,16", "gold,-16", "lapis,0", "redstone,-59", "diamond,-59"})
    void fromThePlainABodyGoesDownToWhereTheOreIsMostCommon(String name, int height) {
        assertEquals(OptionalInt.of(height), ORES.best(ore(name), PLAIN, ROCK));
    }

    @ParameterizedTest
    @CsvSource({"coal", "copper", "emerald"})
    void whatIsAsCommonRoundTheSurfaceIsNotDugFor(String name) {
        assertEquals(OptionalInt.of(PLAIN), ORES.best(ore(name), PLAIN, ROCK));
    }

    @Test
    void aBodyDownAMineStaysWhereThereIsHalfAsMuchAsAtTheBest() {
        assertEquals(OptionalInt.of(-40), ORES.best(ore("diamond"), -40, ROCK));
        assertEquals(OptionalInt.of(8), ORES.best(ore("iron"), 8, ROCK));
    }

    @Test
    void aBodyTooDeepForAnOreGoesUpToIt() {
        assertEquals(OptionalInt.of(16), ORES.best(ore("iron"), -50, ROCK));
    }

    @Test
    void onAMountainIronIsLookedForWhereTheBodyIs() {
        assertEquals(OptionalInt.of(150), ORES.best(ore("iron"), 150, 146));
    }

    @Test
    void copperFromAHighPlateauIsDugForAtItsPeak() {
        assertEquals(OptionalInt.of(48), ORES.best(ore("copper"), 120, 116));
    }

    @Test
    void ofHeightsThatAreAllAsGoodTheNearestIsTaken() {
        assertEquals(OptionalInt.of(60), ORES.best(List.of("minecraft:andesite"), 70, 63));
        assertEquals(OptionalInt.of(0), ORES.best(List.of("minecraft:andesite"), -30, 63));
    }

    @Test
    void noHeightAboveTheRockIsNamed() {
        assertEquals(OptionalInt.of(5), ORES.best(ore("iron"), 64, 5));
        assertEquals(OptionalInt.empty(), ORES.best(ore("diamond"), -58, -60), "the rock ends in the bedrock");
    }

    @Test
    void whatIsNoOreAndWhatOnlyTheNetherHasHaveNoHeight() {
        assertEquals(OptionalInt.empty(), ORES.best(List.of("minecraft:deepslate"), PLAIN, ROCK));
        assertEquals(OptionalInt.empty(), ORES.best(List.of("minecraft:nether_quartz_ore"), PLAIN, ROCK));
    }

    @Test
    void aPackWithoutOresNamesNoHeight() {
        assertEquals(OptionalInt.empty(), OreHeights.fromJson(null).best(ore("iron"), PLAIN, ROCK));
    }

    /** The share of the overworld's biomes with ores in the rock: all but the ice caves. */
    private static final double ROCKY = 56 / 57.0;

    /** Numbers worked out by hand from the ranges of the game: veins a chunk, times size, times the chance of the height. */
    @Test
    void theAmountIsVeinsTimesSizeTimesTheChanceOfTheHeight() {
        // 10 veins of 9, both rolls 0..40, meeting at 16; 10 of 4 spread evenly over the 137 heights of -64..72
        assertEquals(ROCKY * (10 * 9 / 41.0 + 10 * 4 / 137.0), ORES.at(ore("iron"), 16), 1e-9);
        // redstone at -59: 4 veins of 8 over -64..15, 8 of 8 with both rolls 0..32 from -96
        assertEquals(ROCKY * (4 * 8 / 80.0 + 8 * 8 * 28 / (33.0 * 33)), ORES.at(ore("redstone"), -59), 1e-9);
        assertEquals(0, ORES.at(ore("diamond"), 17), 0);
        assertEquals(0, ORES.at(ore("diamond"), -500), 0);
    }

    private static String ores(String height, String count) {
        return """
            {"min_y": 0, "max_y": 20, "ores": {"x:ore": {"biomes": ["x:here"],
              "feature": {"size": 2, "targets": [{"target": {"tag": "x:stone"}, "state": "x:ore"}]},
              "placement": [{"type": "minecraft:count", "count": %s}, {"type": "minecraft:height_range", "height": %s}]}}}
            """.formatted(count, height);
    }

    @Test
    void aFlatToppedRangeIsEvenAcrossItsTop() {
        var ores = OreHeights.fromJson(ores("""
            {"type": "minecraft:trapezoid", "plateau": 6, "min_inclusive": {"above_bottom": 5}, "max_inclusive": {"below_top": 5}}""", "3"));
        assertEquals(ores.at(List.of("x:ore"), 7), ores.at(List.of("x:ore"), 13), 1e-12);
        assertEquals(3 * 2 / 9.0, ores.at(List.of("x:ore"), 10), 1e-12);
        assertEquals(OptionalInt.of(13), ores.best(List.of("x:ore"), 20, 20));
    }

    /** A new game version that rolls heights or counts another way must be looked at, not guessed. */
    @Test
    void anUnknownWayToRollIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> OreHeights.fromJson(ores("""
            {"type": "minecraft:biased_to_bottom", "min_inclusive": {"absolute": 5}, "max_inclusive": {"absolute": 9}}""", "3")));
        assertThrows(IllegalArgumentException.class, () -> OreHeights.fromJson(ores("""
            {"type": "minecraft:uniform", "min_inclusive": {"absolute": 5}, "max_inclusive": {"absolute": 9}}""", "{\"type\": \"x:odd\"}")));
    }
}
