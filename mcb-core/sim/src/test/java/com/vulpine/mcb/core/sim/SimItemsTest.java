package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SimItemsTest {
    @Test
    void toolClassFromSuffix() {
        assertEquals("pickaxe", SimItems.toolClass("minecraft:iron_pickaxe"));
        assertEquals("axe", SimItems.toolClass("minecraft:netherite_axe"));
        assertEquals("shovel", SimItems.toolClass("minecraft:wooden_shovel"));
        assertEquals("hoe", SimItems.toolClass("minecraft:stone_hoe"));
        assertEquals("sword", SimItems.toolClass("minecraft:diamond_sword"));
        assertEquals("shears", SimItems.toolClass("minecraft:shears"));
        assertEquals("shears", SimItems.toolClass("shears"));
        assertEquals("hand", SimItems.toolClass(null));
        assertEquals("hand", SimItems.toolClass("minecraft:stick"));
        assertEquals("hand", SimItems.toolClass("minecraft:axe_head"));
    }

    @Test
    void toolTierFromPrefix() {
        assertEquals("wooden", SimItems.toolTier("minecraft:wooden_axe"));
        assertEquals("stone", SimItems.toolTier("minecraft:stone_pickaxe"));
        assertEquals("iron", SimItems.toolTier("iron_shovel"));
        assertEquals("golden", SimItems.toolTier("minecraft:golden_hoe"));
        assertEquals("diamond", SimItems.toolTier("minecraft:diamond_sword"));
        assertEquals("netherite", SimItems.toolTier("minecraft:netherite_pickaxe"));
        assertEquals("hand", SimItems.toolTier("minecraft:stone_bricks"));
        assertEquals("hand", SimItems.toolTier("minecraft:shears"));
        assertEquals("hand", SimItems.toolTier(null));
        assertEquals("hand", SimItems.toolTier("minecraft:copper_pickaxe"));
    }

    @Test
    void toolForBlocks() {
        for (String b : new String[] {"dirt", "coarse_dirt", "grass_block", "podzol", "sand", "red_sand", "gravel",
            "clay", "snow", "white_concrete_powder", "farmland", "mud"}) {
            assertEquals("shovel", SimItems.toolFor("minecraft:" + b), b);
        }
        for (String b : new String[] {"oak_log", "stripped_birch_log", "dark_oak_wood", "spruce_planks",
            "oak_stairs", "birch_slab", "acacia_fence", "jungle_fence_gate", "cherry_door", "bamboo_trapdoor",
            "crimson_stem", "warped_planks", "mangrove_log", "pale_oak_planks", "chest", "barrel", "crafting_table",
            "ladder", "bookshelf", "campfire"}) {
            assertEquals("axe", SimItems.toolFor("minecraft:" + b), b);
        }
        for (String b : new String[] {"oak_leaves", "hay_block", "moss_block", "sculk"}) {
            assertEquals("hoe", SimItems.toolFor("minecraft:" + b), b);
        }
        for (String b : new String[] {"stone", "cobblestone", "andesite", "diorite", "granite", "deepslate",
            "iron_ore", "stone_bricks", "bricks", "stone_stairs", "cobblestone_slab", "brick_wall", "furnace",
            "lantern", "obsidian", "terracotta", "red_terracotta", "white_concrete", "iron_block"}) {
            assertEquals("pickaxe", SimItems.toolFor("minecraft:" + b), b);
        }
        assertEquals("shears", SimItems.toolFor("minecraft:vine"));
        assertEquals("shears", SimItems.toolFor("minecraft:cobweb"));
        assertEquals("hand", SimItems.toolFor("minecraft:glass"));
        assertEquals("hand", SimItems.toolFor("torch"));
    }

    @Test
    void needsToolOnlyForPickaxeGroup() {
        assertTrue(SimItems.needsTool("minecraft:stone"));
        assertTrue(SimItems.needsTool("minecraft:diamond_ore"));
        assertTrue(SimItems.needsTool("minecraft:stone_bricks"));
        assertFalse(SimItems.needsTool("minecraft:dirt"));
        assertFalse(SimItems.needsTool("minecraft:oak_stairs"));
        assertFalse(SimItems.needsTool("minecraft:glass"));
    }

    @Test
    void itemForPlacedStates() {
        assertEquals("minecraft:oak_stairs", SimItems.itemFor("minecraft:oak_stairs[facing=east,half=top]"));
        assertEquals("minecraft:torch", SimItems.itemFor("minecraft:wall_torch[facing=north]"));
        assertEquals("minecraft:soul_torch", SimItems.itemFor("minecraft:soul_wall_torch"));
        assertEquals("minecraft:redstone_torch", SimItems.itemFor("minecraft:redstone_wall_torch"));
        assertEquals("minecraft:redstone", SimItems.itemFor("minecraft:redstone_wire[power=3]"));
        assertEquals("minecraft:oak_sign", SimItems.itemFor("minecraft:oak_wall_sign[facing=south]"));
        assertEquals("minecraft:white_banner", SimItems.itemFor("minecraft:white_wall_banner"));
        assertEquals("minecraft:flower_pot", SimItems.itemFor("minecraft:potted_poppy"));
        assertEquals("minecraft:string", SimItems.itemFor("minecraft:tripwire"));
        assertEquals("minecraft:stone", SimItems.itemFor("stone"));
        assertEquals("minecraft:oak_sign", SimItems.itemFor("oak_sign[rotation=3]"));
    }

    @Test
    void dropsNothingForAirFluidsPlantsGlass() {
        for (String s : new String[] {"minecraft:air", "minecraft:cave_air", "minecraft:void_air", "minecraft:water",
            "minecraft:lava", "minecraft:short_grass", "minecraft:tall_grass", "minecraft:fern", "minecraft:glass",
            "minecraft:glass_pane", "minecraft:blue_stained_glass"}) {
            assertNull(SimItems.dropOf(s, "minecraft:iron_pickaxe"), s);
        }
        assertNull(SimItems.dropOf(null, null));
    }

    @Test
    void leavesAndVineDropOnlyToShears() {
        assertNull(SimItems.dropOf("minecraft:oak_leaves[persistent=true]", null));
        assertEquals("minecraft:oak_leaves", SimItems.dropOf("minecraft:oak_leaves", "minecraft:shears"));
        assertNull(SimItems.dropOf("minecraft:vine", "minecraft:iron_axe"));
        assertEquals("minecraft:vine", SimItems.dropOf("minecraft:vine", "minecraft:shears"));
    }

    @Test
    void stoneFamilyNeedsPickaxe() {
        assertNull(SimItems.dropOf("minecraft:stone", null));
        assertNull(SimItems.dropOf("minecraft:stone", "minecraft:iron_shovel"));
        assertEquals("minecraft:cobblestone", SimItems.dropOf("minecraft:stone", "minecraft:wooden_pickaxe"));
        assertEquals("minecraft:cobbled_deepslate", SimItems.dropOf("minecraft:deepslate", "minecraft:iron_pickaxe"));
        assertEquals("minecraft:coal", SimItems.dropOf("minecraft:coal_ore", "minecraft:iron_pickaxe"));
        assertEquals("minecraft:diamond", SimItems.dropOf("minecraft:diamond_ore", "minecraft:iron_pickaxe"));
        assertEquals("minecraft:stone_bricks", SimItems.dropOf("minecraft:stone_bricks", "minecraft:iron_pickaxe"));
    }

    @Test
    void otherBlocksDropThemselvesOrTheirItem() {
        assertEquals("minecraft:dirt", SimItems.dropOf("minecraft:grass_block[snowy=false]", null));
        assertEquals("minecraft:dirt", SimItems.dropOf("minecraft:podzol", null));
        assertEquals("minecraft:dirt", SimItems.dropOf("minecraft:mycelium", null));
        assertEquals("minecraft:oak_planks", SimItems.dropOf("minecraft:oak_planks", null));
        assertEquals("minecraft:torch", SimItems.dropOf("minecraft:wall_torch[facing=east]", null));
        assertEquals("minecraft:oak_slab", SimItems.dropOf("minecraft:oak_slab[type=double]", "minecraft:iron_axe"));
    }

    @Test
    void onlyTheLowerDoorHalfDrops() {
        assertEquals("minecraft:oak_door", SimItems.dropOf("minecraft:oak_door[half=lower]", null));
        assertNull(SimItems.dropOf("minecraft:oak_door[half=upper]", null));
    }

    @Test
    void stackSizes() {
        for (String i : new String[] {"iron_pickaxe", "diamond_axe", "wooden_shovel", "golden_hoe", "iron_sword",
            "shears", "shulker_box", "red_shulker_box", "white_bed", "water_bucket", "lava_bucket", "milk_bucket",
            "potion", "iron_helmet", "iron_chestplate", "iron_leggings", "iron_boots"}) {
            assertEquals(1, SimItems.stackSize("minecraft:" + i), i);
        }
        for (String i : new String[] {"ender_pearl", "snowball", "egg", "bucket", "oak_sign", "white_banner",
            "honey_bottle"}) {
            assertEquals(16, SimItems.stackSize("minecraft:" + i), i);
        }
        assertEquals(64, SimItems.stackSize("minecraft:cobblestone"));
        assertEquals(64, SimItems.stackSize("dirt"));
    }

    @Test
    void food() {
        assertTrue(SimItems.isFood("minecraft:cooked_beef"));
        assertTrue(SimItems.isFood("bread"));
        assertTrue(SimItems.isFood("minecraft:dried_kelp"));
        assertFalse(SimItems.isFood("minecraft:stone"));
        assertFalse(SimItems.isFood("minecraft:rotten_flesh"));
    }
}
