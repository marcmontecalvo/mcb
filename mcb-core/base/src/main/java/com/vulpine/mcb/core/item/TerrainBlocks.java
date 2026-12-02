package com.vulpine.mcb.core.item;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The one list of blocks a walk may cut through, shared by the planner's break set (nav's {@code Abilities}), the
 * body's step motor (its default-tool table) and a builder breaking out through its own wall, so they cannot disagree
 * about what may be broken to get through.
 *
 * <p>A body shut in by anything it can cut must be able to cut its way out, so the list is every block a forest,
 * a quarry, a nether fortress or a builder leaves around a body: all leaves, logs, wood, stems, hyphae and planks of
 * every wood (pale oak, crimson, warped and bamboo included), scaffolding, and the ordinary building cubes (deepslate,
 * bricks, stone variants, wool, concrete, glass, mud). Protected cells already forbid a break and costly cells make one
 * expensive, so a house the caller wants kept is the caller's to protect or price, not a reason to leave the body
 * trapped. What is never on it: containers, stations, spawners, beds, doors and the other blocks
 * nav refuses as footholds, whose loss costs the owner more than a detour.
 */
public final class TerrainBlocks {
    private static final List<String> WOODS = List.of("oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove",
        "cherry", "pale_oak");
    private static final List<String> FUNGI = List.of("crimson", "warped");
    private static final List<String> COLORS = List.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink",
        "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");
    private static final Set<String> SHOVELLED = Set.of("minecraft:dirt", "minecraft:coarse_dirt", "minecraft:rooted_dirt",
        "minecraft:grass_block", "minecraft:podzol", "minecraft:mycelium", "minecraft:clay", "minecraft:mud",
        "minecraft:snow_block", "minecraft:sand", "minecraft:red_sand", "minecraft:gravel");

    /** Every block a walk may cut, natural terrain first. Blocks the world's table does not know are skipped by the caller. */
    public static final List<String> BREAKABLE = list();

    private TerrainBlocks() { }

    /**
     * The tool a body without a better one is expected to cut this block with (an iron tool names its kind: the step
     * motor takes the best tier the body carries, or the bare hand). Axe for everything grown or woven, shovel for
     * loose ground, pickaxe for the rest.
     */
    public static String defaultTool(String block) {
        if (SHOVELLED.contains(block)) return "minecraft:iron_shovel";
        boolean axe = block.endsWith("_log") || block.endsWith("_wood") || block.endsWith("_planks") || block.endsWith("_leaves")
            || block.endsWith("_stem") || block.endsWith("_hyphae") || block.endsWith("_wool") || block.startsWith("minecraft:bamboo")
            || block.startsWith("minecraft:stripped_bamboo") || block.equals(ItemIds.SCAFFOLDING);
        return axe ? "minecraft:iron_axe" : "minecraft:iron_pickaxe";
    }

    private static List<String> list() {
        Set<String> all = new LinkedHashSet<>();
        // Natural ground and stone.
        for (String c : COLORS) all.add("minecraft:" + c + "_terracotta");
        all.addAll(List.of("minecraft:terracotta", "minecraft:stone", "minecraft:cobblestone", "minecraft:andesite",
            "minecraft:diorite", "minecraft:granite", "minecraft:tuff", "minecraft:calcite", "minecraft:deepslate",
            "minecraft:sandstone", "minecraft:red_sandstone", "minecraft:coal_ore", "minecraft:iron_ore",
            "minecraft:dirt", "minecraft:coarse_dirt", "minecraft:rooted_dirt", "minecraft:grass_block",
            "minecraft:podzol", "minecraft:mycelium", "minecraft:clay", "minecraft:mud", "minecraft:snow_block",
            "minecraft:sand", "minecraft:red_sand", "minecraft:gravel"));
        // Trees and anything made of wood: logs, bark-covered wood, stripped forms, planks, leaves.
        for (String w : WOODS) {
            all.addAll(List.of("minecraft:" + w + "_log", "minecraft:" + w + "_wood", "minecraft:stripped_" + w + "_log",
                "minecraft:stripped_" + w + "_wood", "minecraft:" + w + "_planks", "minecraft:" + w + "_leaves"));
        }
        all.addAll(List.of("minecraft:azalea_leaves", "minecraft:flowering_azalea_leaves"));
        for (String f : FUNGI) {
            all.addAll(List.of("minecraft:" + f + "_stem", "minecraft:" + f + "_hyphae", "minecraft:stripped_" + f + "_stem",
                "minecraft:stripped_" + f + "_hyphae", "minecraft:" + f + "_planks"));
        }
        all.addAll(List.of("minecraft:nether_wart_block", "minecraft:warped_wart_block", "minecraft:shroomlight"));
        all.addAll(List.of("minecraft:bamboo_block", "minecraft:stripped_bamboo_block", "minecraft:bamboo_planks",
            "minecraft:bamboo_mosaic", ItemIds.SCAFFOLDING));
        // What a builder leaves around a body: stone, brick and deepslate cubes, wool, concrete, glass, mud.
        all.addAll(List.of("minecraft:stone_bricks", "minecraft:mossy_stone_bricks", "minecraft:cracked_stone_bricks",
            "minecraft:chiseled_stone_bricks", "minecraft:mossy_cobblestone", "minecraft:smooth_stone",
            "minecraft:polished_andesite", "minecraft:polished_diorite", "minecraft:polished_granite",
            "minecraft:cobbled_deepslate", "minecraft:polished_deepslate", "minecraft:deepslate_bricks",
            "minecraft:cracked_deepslate_bricks", "minecraft:deepslate_tiles", "minecraft:cracked_deepslate_tiles",
            "minecraft:chiseled_deepslate", "minecraft:bricks", "minecraft:mud_bricks", "minecraft:packed_mud",
            "minecraft:smooth_sandstone", "minecraft:cut_sandstone", "minecraft:chiseled_sandstone",
            "minecraft:smooth_red_sandstone", "minecraft:cut_red_sandstone", "minecraft:chiseled_red_sandstone",
            "minecraft:blackstone", "minecraft:polished_blackstone", "minecraft:polished_blackstone_bricks",
            "minecraft:nether_bricks", "minecraft:red_nether_bricks", "minecraft:netherrack", "minecraft:glass"));
        List<String> colored = new ArrayList<>();
        for (String c : COLORS) {
            colored.add("minecraft:" + c + "_wool");
            colored.add("minecraft:" + c + "_concrete");
            colored.add("minecraft:" + c + "_stained_glass");
        }
        all.addAll(colored);
        return List.copyOf(all);
    }
}
