package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Copper that has aged since it was put there. */
class PatinaTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "minecraft:lightning_rod[facing=west,powered=false] | minecraft:exposed_lightning_rod[facing=west,powered=true] | true",
        "minecraft:lightning_rod[facing=west] | minecraft:oxidized_lightning_rod[facing=west] | true",
        "minecraft:copper_block | minecraft:exposed_copper | true",
        "minecraft:exposed_copper | minecraft:weathered_copper | true",
        "minecraft:cut_copper | minecraft:oxidized_cut_copper | true",
        "minecraft:lightning_rod[facing=west] | minecraft:exposed_lightning_rod[facing=east] | false",
        "minecraft:weathered_copper | minecraft:exposed_copper | false",
        "minecraft:exposed_copper | minecraft:copper_block | false",
        "minecraft:copper_block | minecraft:copper_block | false",
        "minecraft:copper_block | minecraft:exposed_cut_copper | false",
        "minecraft:copper_block | minecraft:waxed_exposed_copper | false",
        "minecraft:waxed_copper_block | minecraft:waxed_exposed_copper | false",
        "minecraft:waxed_copper_block | minecraft:exposed_copper | false",
        "minecraft:lightning_rod[facing=west] | minecraft:air | false",
        "minecraft:stone | minecraft:exposed_copper | false"})
    void copperOnlyGrowsOlder(String want, String have, boolean aged) {
        assertEquals(aged, Patina.aged(want, have));
    }

    @ParameterizedTest
    @CsvSource({"minecraft:copper_block", "minecraft:lightning_rod"})
    void whatIsNotThereHasNotAged(String want) {
        assertEquals(false, Patina.aged(want, null));
    }
}
