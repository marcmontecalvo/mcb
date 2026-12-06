package com.vulpine.mcb.core.build.site;

import com.vulpine.mcb.core.build.rules.States;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The block lists and limits site preparation judges cells by (site_prep.py). */
public final class SiteRules {
    public static final String FILL = "minecraft:dirt";
    /**
     * Anything solid the clearing dug up fills a hole as well as dirt does: full cubes without gravity only; of an
     * item the house is built from, only what it does not place is spent. Order is the spending order.
     */
    public static final List<String> FILLERS = List.of(FILL, "minecraft:cobblestone", "minecraft:stone",
        "minecraft:andesite", "minecraft:diorite", "minecraft:granite", "minecraft:cobbled_deepslate",
        "minecraft:deepslate", "minecraft:tuff", "minecraft:coarse_dirt", "minecraft:rooted_dirt", "minecraft:mud",
        "minecraft:clay", "minecraft:netherrack");
    /** The ground layer of levelled land shows: it is soil. Below it, stone first. */
    public static final Set<String> SOILS = Set.of(FILL, "minecraft:coarse_dirt", "minecraft:rooted_dirt", "minecraft:mud");
    /** A column needing more fill than this has no usable support. */
    public static final int MAX_FILL_DEPTH = 8;
    /** Blocks above the ground a standing body cannot reach. */
    public static final int HIGH = 6;
    /** How far outside the area raised ground is cut for fill. */
    public static final int BORROW_RADIUS = 10;
    /** Cells per cut (one stack). */
    public static final int BORROW_MAX = 64;
    /** Never broken or built over unless the world says otherwise: substring of the block id. */
    public static final List<String> CONTAINERS = List.of("chest", "barrel", "shulker_box", "furnace", "smoker", "hopper",
        "dispenser", "dropper", "crafting_table");
    public static final List<String> UNBREAKABLE = List.of("bedrock", "barrier", "end_portal");
    /**
     * A flower in a ground-level hole is a hole, not support (run 20261110T024448883505Z reported the site ready with
     * every flowered hole open). A named list, not a block tag: add a plant here when a run leaves one behind.
     */
    public static final Set<String> FLOWERS = Stream.of("dandelion", "poppy", "blue_orchid", "allium", "azure_bluet",
        "red_tulip", "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy", "cornflower", "lily_of_the_valley",
        "sunflower", "lilac", "rose_bush", "peony", "fern", "large_fern", "dead_bush", "brown_mushroom", "red_mushroom",
        "sugar_cane").map(n -> "minecraft:" + n).collect(Collectors.toUnmodifiableSet());
    /**
     * Pond plants are never support, and every one in a column to fill is broken before the fill: the server clips
     * its sight rays by outline, so seagrass and lily pads hide the faces behind them, and a lily pad's thin
     * collision box read as solid ground at the ground level, with the pond still under it.
     */
    public static final Set<String> POND_PLANTS = Stream.concat(States.WATER_PLANTS.stream(),
        Stream.of("minecraft:lily_pad", "minecraft:sea_pickle")).collect(Collectors.toUnmodifiableSet());

    private SiteRules() {}

    /** The block id of a state ({@code minecraft:oak_log[axis=y]} gives {@code minecraft:oak_log}); null stays null. */
    public static String ident(String state) {
        return state == null ? null : States.parse(state).name();
    }

    /** A block placed here simply takes the cell: air, a fluid or a replaceable plant. Unknown (null) is not. */
    public static boolean placeableInto(String ident) {
        return ident != null && (States.AIR.contains(ident) || States.FLUIDS.contains(ident) || States.REPLACEABLE.contains(ident));
    }

    /** True when any of the words occurs in the id (Python's {@code any(c in ident ...)}). */
    public static boolean mentions(String ident, List<String> words) {
        for (String w : words) if (ident.contains(w)) return true;
        return false;
    }
}
