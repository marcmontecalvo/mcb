package com.vulpine.mcb.core.reach;

import static com.vulpine.mcb.core.reach.Box3.px;

import com.vulpine.mcb.core.world.BlockState;
import java.util.ArrayList;
import java.util.Set;

/**
 * Walk-through blocks that only a click ray sees: plants, crops, vines, webs. Outlines follow
 * vanilla's per-block offsets loosely (vanilla jitters grass and flowers by a position hash that
 * a cell-local table cannot know), which is why they are the plain unjittered boxes.
 */
final class PlantShapes {
    private static final Box3 SMALL_FLOWER = px(5, 0, 5, 11, 10, 11);
    private static final Box3 BUSH = px(2, 0, 2, 14, 12, 14);
    private static final Box3 TALL = px(2, 0, 2, 14, 16, 14);

    private static final Set<String> SMALL_FLOWERS = Set.of("dandelion", "poppy", "blue_orchid", "allium", "azure_bluet", "red_tulip",
            "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy", "cornflower", "lily_of_the_valley", "torchflower",
            "open_eyeblossom", "closed_eyeblossom", "wither_rose");
    private static final Set<String> BUSHES = Set.of("short_grass", "grass", "fern", "dead_bush", "bush", "short_dry_grass", "tall_dry_grass",
            "seagrass", "crimson_roots", "warped_roots", "nether_sprouts", "red_shrub");
    private static final Set<String> TALL_PLANTS = Set.of("tall_grass", "large_fern", "sunflower", "lilac", "rose_bush", "peony",
            "pitcher_plant", "tall_seagrass", "kelp_plant", "torchflower_crop", "pitcher_crop");
    private static final Set<String> FACE_HUGGERS = Set.of("vine", "glow_lichen", "sculk_vein", "resin_clump");
    private static final Set<String> EMPTY = Set.of("air", "cave_air", "void_air", "water", "lava", "bubble_column", "light", "fire",
            "soul_fire", "structure_void");
    // heights in sixteenths: wheat and beetroots gain 2 per age, carrots and potatoes 1, nether wart as tabulated
    private static final double[] NETHER_WART = {5, 8, 11, 14};

    private PlantShapes() {}

    /** The shape of a plant-like block, or null when {@code id} is none. */
    static Shape of(String id, BlockState s) {
        if (EMPTY.contains(id)) return Shape.EMPTY;
        if (SMALL_FLOWERS.contains(id)) return Shape.ghost(SMALL_FLOWER);
        if (BUSHES.contains(id) || id.endsWith("_sapling") || id.equals("mangrove_propagule")) return Shape.ghost(BUSH);
        if (TALL_PLANTS.contains(id)) return Shape.ghost(TALL);
        if (FACE_HUGGERS.contains(id)) return Shape.ghost(faces(s, id.equals("vine")));
        return switch (id) {
            case "kelp" -> Shape.ghost(px(0, 0, 0, 16, 9, 16));
            case "weeping_vines" -> Shape.ghost(px(4, 9, 4, 12, 16, 12));
            case "cave_vines", "cave_vines_plant", "weeping_vines_plant", "pale_hanging_moss" -> Shape.ghost(px(1, 0, 1, 15, 16, 15));
            case "twisting_vines", "twisting_vines_plant" -> Shape.ghost(px(4, 0, 4, 12, 16, 12));
            case "bamboo_sapling" -> Shape.ghost(px(4, 0, 4, 12, 12, 12));
            case "cactus_flower" -> Shape.ghost(px(1, 0, 1, 15, 12, 15));
            case "pink_petals", "wildflowers" -> Shape.ghost(px(0, 0, 0, 16, 3, 16));
            case "sea_pickle" -> Shape.solid(px(6, 0, 6, 10, 6, 10));
            case "turtle_egg" -> Shape.solid(px(3, 0, 3, 12, 7, 12));
            case "small_dripleaf" -> Shape.ghost(px(2, 0, 2, 14, 13, 14));
            case "big_dripleaf" -> new Shape(java.util.List.of(px(0, 11, 0, 16, 15, 16)), java.util.List.of(px(0, 11, 0, 16, 15, 16), px(5, 0, 5, 11, 13, 11)));
            case "big_dripleaf_stem" -> Shape.ghost(px(5, 0, 5, 11, 16, 11));
            case "cocoa" -> Shape.solid(pod(s));
            case "nether_portal" -> Shape.ghost("z".equals(s.property("axis")) ? px(6, 0, 0, 10, 16, 16) : px(0, 0, 6, 16, 16, 10));
            case "end_portal" -> Shape.ghost(px(0, 6, 0, 16, 12, 16));
            case "sugar_cane" -> Shape.ghost(px(3, 0, 3, 13, 16, 13));
            case "red_mushroom", "brown_mushroom" -> Shape.ghost(px(5, 0, 5, 11, 6, 11));
            case "crimson_fungus", "warped_fungus" -> Shape.ghost(px(4, 0, 4, 12, 9, 12));
            case "hanging_roots" -> Shape.ghost(px(2, 10, 2, 14, 16, 14));
            case "spore_blossom" -> Shape.ghost(px(2, 13, 2, 14, 16, 14));
            case "wheat", "beetroots" -> Shape.ghost(crop(2.0 * (age(s, 7) + 1)));
            case "carrots", "potatoes" -> Shape.ghost(crop(2.0 + age(s, 7)));
            case "nether_wart" -> Shape.ghost(crop(NETHER_WART[age(s, 3)]));
            case "melon_stem", "pumpkin_stem" -> Shape.ghost(px(7, 0, 7, 9, 2 * (age(s, 7) + 1), 9));
            case "attached_melon_stem", "attached_pumpkin_stem" -> Shape.ghost(px(6, 0, 6, 10, 10, 10));
            case "sweet_berry_bush" -> Shape.ghost(age(s, 3) == 0 ? px(3, 0, 3, 13, 8, 13) : px(1, 0, 1, 15, 16, 15));
            case "cobweb", "powder_snow" -> Shape.ghost(Box3.FULL);
            case "tripwire" -> Shape.ghost("true".equals(s.property("attached")) ? px(0, 1, 0, 16, 2.5, 16) : px(0, 0, 0, 16, 8, 16));
            case "redstone_wire" -> Shape.ghost(px(0, 0, 0, 16, 1, 16));
            case "leaf_litter" -> Shape.ghost(px(0, 0, 0, 16, 1, 16));
            default -> null;
        };
    }

    private static Box3 crop(double heightPx) {
        return px(0, 0, 0, 16, heightPx, 16);
    }

    /** A cocoa pod hangs one sixteenth off the log it faces and grows downward and outward. */
    private static Box3 pod(BlockState s) {
        int age = age(s, 2), half = 2 + age, deep = 4 + 2 * age;
        double low = 7 - 2 * age;
        return switch (String.valueOf(s.property("facing"))) {
            case "north" -> px(8 - half, low, 1, 8 + half, 12, 1 + deep);
            case "west" -> px(1, low, 8 - half, 1 + deep, 12, 8 + half);
            case "east" -> px(15 - deep, low, 8 - half, 15, 12, 8 + half);
            default -> px(8 - half, low, 15 - deep, 8 + half, 12, 15);
        };
    }

    private static int age(BlockState s, int max) {
        String v = s.property("age");
        if (v == null) return 0;
        return Math.min(max, Integer.parseInt(v));
    }

    /** Vine and lichen-likes: a 1/16 sheet on each face that is set; a vine with none set shows its top. */
    private static java.util.List<Box3> faces(BlockState s, boolean vine) {
        var out = new ArrayList<Box3>();
        if (flag(s, "up")) out.add(px(0, 15, 0, 16, 16, 16));
        if (!vine && flag(s, "down")) out.add(px(0, 0, 0, 16, 1, 16));
        if (flag(s, "north")) out.add(px(0, 0, 0, 16, 16, 1));
        if (flag(s, "south")) out.add(px(0, 0, 15, 16, 16, 16));
        if (flag(s, "east")) out.add(px(15, 0, 0, 16, 16, 16));
        if (flag(s, "west")) out.add(px(0, 0, 0, 1, 16, 16));
        if (out.isEmpty()) out.add(vine ? px(0, 15, 0, 16, 16, 16) : px(0, 0, 0, 16, 1, 16));
        return out;
    }

    private static boolean flag(BlockState s, String key) {
        return "true".equals(s.property(key));
    }
}
