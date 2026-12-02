package com.vulpine.mcb.core.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BlockStateTest {
    @Test
    void parseReadsNameAndProperties() {
        BlockState s = BlockState.parse("minecraft:oak_stairs[half=bottom,facing=east]");
        assertEquals("minecraft:oak_stairs", s.name());
        assertEquals(Map.of("facing", "east", "half", "bottom"), s.properties());
        assertEquals("east", s.property("facing"));
        assertNull(s.property("shape"));
    }

    @Test
    void canonicalSortsPropertiesByName() {
        assertEquals("minecraft:oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]",
            BlockState.canonical("minecraft:oak_stairs[waterlogged=false,shape=straight,half=bottom,facing=east]"));
        assertEquals(List.of("a", "b", "c"), List.copyOf(BlockState.parse("x:y[c=1,a=2,b=3]").properties().keySet()));
    }

    @Test
    void bareNamesGetTheMinecraftNamespace() {
        assertEquals("minecraft:stone", BlockState.canonical("stone"));
        assertEquals("mod:thing", BlockState.canonical("mod:thing"));
        assertEquals("minecraft:stone", BlockState.canonical("stone[]"));
    }

    @Test
    void whitespaceAroundPartsIsIgnored() {
        assertEquals("minecraft:lever[face=wall,powered=true]", BlockState.canonical(" lever[ powered = true , face=wall ] "));
    }

    @Test
    void propertyOfAStringWithoutBuildingARecord() {
        assertEquals("bottom", BlockState.property("minecraft:oak_slab[type=bottom]", "type"));
        assertNull(BlockState.property("minecraft:stone", "type"));
    }

    @Test
    void nameOfAString() {
        assertEquals("minecraft:oak_slab", BlockState.name("oak_slab[type=bottom]"));
    }

    @Test
    void withReplacesOrAddsAProperty() {
        BlockState s = BlockState.parse("oak_slab[type=bottom]");
        assertEquals("minecraft:oak_slab[type=top]", s.with("type", "top").toString());
        assertEquals("minecraft:oak_slab[type=bottom,waterlogged=true]", s.with("waterlogged", "true").toString());
        assertEquals("minecraft:oak_slab[type=bottom]", s.toString());
    }

    @Test
    void airKinds() {
        assertTrue(BlockState.isAir("minecraft:air"));
        assertTrue(BlockState.isAir("cave_air"));
        assertTrue(BlockState.isAir("minecraft:void_air"));
        assertFalse(BlockState.isAir("minecraft:stone"));
        assertFalse(BlockState.isAir(null));
    }

    @Test
    void recordIsImmutableAndComparedByValue() {
        BlockState s = BlockState.parse("a:b[k=v]");
        assertThrows(UnsupportedOperationException.class, () -> s.properties().put("x", "y"));
        assertEquals(BlockState.parse("a:b[k=v]"), s);
        assertEquals(s, new BlockState("a:b", Map.of("k", "v")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "stone[", "stone]", "stone[a]", "stone[=b]", "stone[a=]", "stone[a=1,a=2]",
        "stone[a=1]x", "[a=1]", "stone[a=1,,b=2]", "minecraft:", ":stone", "sto ne"})
    void malformedStatesAreRejected(String text) {
        assertThrows(IllegalArgumentException.class, () -> BlockState.parse(text));
    }

    @Test
    void nullIsRejected() {
        assertThrows(NullPointerException.class, () -> BlockState.parse(null));
    }

    /** Planning asks about the same few hundred states millions of times: one parse each. */
    @Test
    void aCanonicalTextIsParsedOnce() {
        String text = "minecraft:oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]";
        assertSame(BlockState.parse(text), BlockState.parse(new String(text.toCharArray())));
        assertSame(text, BlockState.canonical(text));
        assertEquals(BlockState.parse(text), BlockState.parse("oak_stairs[ half=bottom, facing=east,shape=straight,waterlogged=false ]"));
        assertEquals("minecraft:oak_stairs", BlockState.name(text));
        assertEquals("east", BlockState.property(text, "facing"));
        for (int i = 0; i < 2; i++) assertThrows(IllegalArgumentException.class, () -> BlockState.parse("minecraft:oak_stairs[facing]"));
    }
}
