package com.vulpine.mcb.core.arena.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import org.junit.jupiter.api.Test;

class BlocksTest {
    @Test
    void baseNameDropsStatesAndNamespace() {
        assertEquals("lantern", Blocks.baseName("minecraft:lantern[hanging=true]"));
        assertEquals("stone", Blocks.baseName("stone"));
    }

    @Test
    void glassAndPassableClasses() {
        assertTrue(Blocks.isGlass("glass") && Blocks.isGlass("tinted_glass") && Blocks.isGlass("blue_stained_glass_pane"));
        assertFalse(Blocks.isGlass("stone"));
        assertTrue(Blocks.isPassable("air") && Blocks.isPassable("cave_air") && Blocks.isPassable("void_air"));
        assertTrue(Blocks.isPassable("red_wall_banner") && Blocks.isPassable("oak_wall_sign") && Blocks.isPassable("stone_button"));
        assertFalse(Blocks.isPassable("lantern") || Blocks.isPassable("oak_planks"));
    }

    @Test
    void bannedBlocks() {
        assertTrue(Blocks.isBanned("sand") && Blocks.isBanned("black_concrete_powder"));
        assertTrue(Blocks.isBanned("birch_leaves") && Blocks.isBanned("redstone_lamp") && Blocks.isBanned("potted_fern"));
        assertFalse(Blocks.isBanned("water") || Blocks.isBanned("sandstone") || Blocks.isBanned("stone_bricks"));
    }

    @Test
    void lobbyStationBlocks() {
        assertTrue(Blocks.isLobbyStationBlock("dark_oak_wall_sign") && Blocks.isLobbyStationBlock("stone_button"));
        assertFalse(Blocks.isLobbyStationBlock("oak_door"));
    }

    @Test
    void emission() {
        assertEquals(15, Blocks.emission("sea_lantern"));
        assertEquals(10, Blocks.emission("soul_lantern"));
        assertEquals(0, Blocks.emission("stone"));
    }

    @Test
    void blockFormat() {
        assertTrue(Blocks.isBlockFormat("minecraft:stone"));
        assertTrue(Blocks.isBlockFormat("minecraft:oak_stairs[facing=north,half=top]"));
        assertFalse(Blocks.isBlockFormat("stone"));
        assertFalse(Blocks.isBlockFormat("minecraft:Stone"));
        assertFalse(Blocks.isBlockFormat("minecraft:stone[a]"));
    }

    @Test
    void pythonStyleRepr() {
        assertEquals("'x'", Blocks.repr("x"));
        assertEquals("\"it's\"", Blocks.repr("it's"));
        assertEquals("'a\"b\\'c'", Blocks.repr("a\"b'c"));
        assertEquals("'a\\\\b\\n\\t\\r'", Blocks.repr("a\\b\n\t\r"));
        assertEquals("'\\x01'", Blocks.repr("\u0001"));
    }

    @Test
    void splitFillHalvesTheLongestAxis() {
        Plan.Fill big = new Plan.Fill(new Cell(0, 0, 0), new Cell(99, 49, 99), "minecraft:stone");
        List<Plan.Fill> parts = big.split(PlanLimits.MAX_FILL_VOLUME);
        assertEquals(16, parts.size());
        assertEquals(100L * 50 * 100, parts.stream().mapToLong(Plan.Fill::volume).sum());
        assertTrue(parts.stream().allMatch(p -> p.volume() <= PlanLimits.MAX_FILL_VOLUME));
        Plan.Fill small = new Plan.Fill(new Cell(0, 0, 0), new Cell(3, 3, 3), "minecraft:stone");
        assertEquals(List.of(small), small.split(PlanLimits.MAX_FILL_VOLUME));
    }

    @Test
    void fillCornersAreNormalisedForMinAndMax() {
        Plan.Fill f = new Plan.Fill(new Cell(5, 1, 9), new Cell(2, 3, 4), "minecraft:stone");
        assertEquals(new Cell(2, 1, 4), f.min());
        assertEquals(new Cell(5, 3, 9), f.max());
        assertEquals(4L * 3 * 6, f.volume());
        assertTrue(f.reversed());
    }
}
