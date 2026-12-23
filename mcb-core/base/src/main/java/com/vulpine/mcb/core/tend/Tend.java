package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Blocks that no single click makes, and how a player gets them: candles are stacked and lit, crops and tall grass are
 * grown with bone meal, a portal and a fire are struck with flint and steel. Also what counts as such a block being
 * right: what nobody sees of it (a cactus's age, which piece of a vine is its tip) does not matter, and a plant that
 * bone meal does nothing for is right once it is planted.
 */
public final class Tend {
    public static final String BONE_MEAL = "minecraft:bone_meal", FLINT = "minecraft:flint_and_steel", ENDER_EYE = "minecraft:ender_eye";
    /** Any shovel. */
    public static final String SHOVEL = "#shovel";

    /** DONE: right as it is. PUT: put this state down. USE: use this item on it. WAIT: comes with another cell. WRONG: take out what is there. */
    public enum Act { DONE, PUT, USE, WAIT, WRONG }

    /** {@code what}: the state to put down or the item to use; null for the others. */
    public record Next(Act act, String what) {}

    private static final Next DONE = new Next(Act.DONE, null), WAIT = new Next(Act.WAIT, null), WRONG = new Next(Act.WRONG, null);

    /** Grown from {@code first} with bone meal, two blocks high. */
    private static final Map<String, String> TALL = Map.of("tall_grass", "short_grass", "large_fern", "fern", "tall_seagrass", "seagrass");
    /** Property that says how many are in the cell. */
    private static final Map<String, String> COUNT = Map.of("sea_pickle", "pickles", "turtle_egg", "eggs", "snow", "layers",
        "pink_petals", "flower_amount", "wildflowers", "flower_amount", "leaf_litter", "segment_amount");
    /** Crops, and about how many ages one bone meal is worth (a half: two for one age). */
    private static final Map<String, Double> CROPS = Map.of("wheat", 2.0, "carrots", 2.0, "potatoes", 2.0, "beetroots", 0.5,
        "melon_stem", 2.0, "pumpkin_stem", 2.0, "cocoa", 1.0, "sweet_berry_bush", 1.0, "torchflower_crop", 1.0, "pitcher_crop", 1.0);
    private static final int STEM_GROWN = 7;
    /** The same plant by another name, for the piece of it that is not its tip. */
    private static final Map<String, String> PIECES = Map.of("kelp_plant", "kelp", "weeping_vines_plant", "weeping_vines",
        "twisting_vines_plant", "twisting_vines", "cave_vines_plant", "cave_vines", "bamboo_sapling", "bamboo",
        "big_dripleaf_stem", "big_dripleaf");
    private static final Set<String> COLUMNS = Set.of("kelp", "weeping_vines", "twisting_vines", "cave_vines", "bamboo", "big_dripleaf",
        "sugar_cane", "cactus", "pale_hanging_moss");
    private static final Set<String> SIDES = Set.of("north", "east", "south", "west", "up", "down");
    private static final Set<String> AGE = Set.of("age");
    /** What of a block cannot be seen, or comes from what is beside it. */
    private static final Map<String, Set<String>> UNSEEN = Map.ofEntries(
        Map.entry("kelp", AGE), Map.entry("weeping_vines", AGE), Map.entry("twisting_vines", AGE), Map.entry("cave_vines", AGE),
        Map.entry("cactus", AGE), Map.entry("sugar_cane", AGE), Map.entry("chorus_flower", AGE), Map.entry("nether_wart", AGE),
        Map.entry("bamboo", Set.of("age", "leaves", "stage")), Map.entry("big_dripleaf", Set.of("tilt")),
        Map.entry("chorus_plant", SIDES), Map.entry("red_mushroom_block", SIDES), Map.entry("brown_mushroom_block", SIDES),
        Map.entry("mushroom_stem", SIDES), Map.entry("turtle_egg", Set.of("hatch")), Map.entry("pale_hanging_moss", Set.of("tip")),
        Map.entry("campfire", Set.of("signal_fire")), Map.entry("soul_campfire", Set.of("signal_fire")));
    /** Sheets on the faces of a cell: one that is asked for is enough. */
    private static final Set<String> SHEETS = Set.of("vine", "glow_lichen", "sculk_vein", "resin_clump");
    /** On a sapling that a tree is asked for: {@code oak_sapling[grown=true]}, which is right as any tree of that kind. */
    public static final String GROWN = "grown";
    /** Two stages, each of which a bone meal brings on with 45 in 100, and some to spare. */
    private static final int TREE_MEALS = 6;
    public static final Set<String> FIRES = Set.of("minecraft:fire", "minecraft:soul_fire");
    private static final String PORTAL = "nether_portal", END_PORTAL = "end_portal", END_FRAME = "end_portal_frame";

    private Tend() {}

    /** What comes next where {@code want} is asked for and {@code have} stands; {@code free}: a placed block replaces that. Null: not a block of this kind. */
    public static Next next(String want, String have, boolean free) {
        return next(BlockState.parse(want), BlockState.parse(have), free);
    }

    /** The same for states that are parsed already. */
    public static Next next(BlockState w, BlockState h, boolean free) {
        String id = id(w);
        if (!tended(w, id)) return null;
        String there = id(h);
        if (isTrue(w, GROWN)) {
            if (there.equals(id.replace("_sapling", "_log"))) return DONE;
            return there.equals(id) ? use(BONE_MEAL) : free ? new Next(Act.PUT, "minecraft:" + id) : WRONG;
        }
        if (FIRES.contains(w.name())) return FIRES.contains(h.name()) ? DONE : strike(h);
        if (id.equals(PORTAL)) return there.equals(PORTAL) ? DONE : strike(h);
        if (id.equals(END_PORTAL)) return there.equals(id) ? DONE : free ? WAIT : WRONG;
        if ("upper".equals(w.property("half"))) return there.equals(id) ? DONE : free ? WAIT : WRONG;
        String small = TALL.get(id);
        if (small != null) return there.equals(id) ? DONE : there.equals(small) ? use(BONE_MEAL) : free ? put(small) : WRONG;
        if (id.startsWith("attached_")) {
            String stem = id.substring("attached_".length());
            if (there.equals(id)) return DONE;
            if (there.equals(stem)) return age(h) >= STEM_GROWN ? DONE : use(BONE_MEAL);
            return free ? put(stem + "[age=0]") : WRONG;
        }
        if (id.endsWith("candle_cake") && !there.equals(id)) {
            if (there.equals("cake")) return "0".equals(h.properties().getOrDefault("bites", "0")) ? use(candleOf(id)) : WRONG;
            return free ? put("cake[bites=0]") : WRONG;
        }
        if (family(id).equals(family(there))) return onward(w, h, family(id));
        return free ? new Next(Act.PUT, start(w, family(id))) : WRONG;
    }

    /** The right block stands there: what is left to do to it. */
    private static Next onward(BlockState w, BlockState h, String id) {
        if (SHEETS.contains(id)) return sheet(w, h) ? DONE : WRONG;
        String count = countOf(id);
        for (Map.Entry<String, String> e : w.properties().entrySet()) {
            String key = e.getKey();
            if (key.equals(count) || worked(key, id) || unseen(id, key)) continue;
            if (!e.getValue().equals(h.properties().getOrDefault(key, e.getValue()))) return WRONG;
        }
        if (count != null) {
            int missing = number(w, count) - number(h, count);
            if (missing != 0) return missing > 0 ? use(id) : WRONG;
        }
        if (CROPS.containsKey(id) && age(h) < age(w)) return use(BONE_MEAL);
        if (isTrue(w, "berries") && !isTrue(h, "berries")) return use(BONE_MEAL);
        if (isTrue(w, "eye") && !isTrue(h, "eye")) return new Next(Act.USE, ENDER_EYE);
        String lit = w.property("lit");
        if (lit == null || isTrue(w, "waterlogged") || lit.equals(h.properties().getOrDefault("lit", lit))) return DONE;
        if (lit.equals("true")) return new Next(Act.USE, FLINT);
        return id.endsWith("campfire") ? new Next(Act.USE, SHOVEL) : WRONG;
    }

    /** Properties that are worked on after the block is there, or that the water beside it decides. */
    private static boolean worked(String key, String id) {
        return switch (key) {
            case "waterlogged", "lit", "berries", "eye" -> true;
            case "age" -> CROPS.containsKey(id);
            default -> false;
        };
    }

    private static boolean unseen(String id, String key) {
        return UNSEEN.getOrDefault(id, Set.of()).contains(key) || id.endsWith("_sapling") && key.equals("stage");
    }

    private static String start(BlockState w, String id) {
        String count = countOf(id);
        Map<String, String> first = new TreeMap<>();
        w.properties().forEach((key, value) -> {
            if (key.equals("waterlogged") || unseen(id, key)) return;
            if (key.equals(count)) first.put(key, "1");
            else if (key.equals("age") && CROPS.containsKey(id)) first.put(key, "0");
            else if (key.equals("lit")) first.put(key, String.valueOf(id.endsWith("campfire")));
            else first.put(key, key.equals("berries") || key.equals("eye") ? "false" : value);
        });
        return new BlockState("minecraft:" + id, first).toString();
    }

    /** What is used up on the block after the first of it is put down. */
    public static Map<String, Integer> extra(String want) {
        Next first = next(want, BlockState.AIR, true);
        return first == null || first.act() != Act.PUT ? Map.of() : left(want, first.what());
    }

    /** What is still used up on the block that stands there, about as much as it takes for a plant. */
    public static Map<String, Integer> left(String want, String have) {
        BlockState w = BlockState.parse(want), h = BlockState.parse(have);
        Next next = next(w, h, false);
        if (next == null || next.act() != Act.USE) return Map.of();
        String id = id(w), family = family(id);
        Map<String, Integer> out = new LinkedHashMap<>();
        if (next.what().equals(BONE_MEAL)) {
            Double each = CROPS.get(id);
            out.put(BONE_MEAL, isTrue(w, GROWN) ? TREE_MEALS : id.startsWith("attached_") ? meals(STEM_GROWN - age(h), 2)
                : each != null ? meals(age(w) - age(h), each) : 1);
        }
        if (id.endsWith("candle_cake") && id(h).equals("cake")) out.put("minecraft:" + candleOf(id), 1);
        if (isTrue(w, "eye")) out.put(ENDER_EYE, 1);
        String count = countOf(family);
        if (count != null && number(w, count) > number(h, count)) out.put("minecraft:" + family, number(w, count) - number(h, count));
        return out;
    }

    /** What a body needs in hand for it, and keeps: flint and steel, or any {@link #SHOVEL}; null for the others. */
    public static String tool(String want) {
        BlockState w = BlockState.parse(want);
        String id = id(w), lit = w.property("lit");
        if (!tended(w, id)) return null;
        if (struck(w)) return FLINT;
        if (lit == null || isTrue(w, "waterlogged")) return null;
        return id.endsWith("campfire") ? lit.equals("true") ? null : SHOVEL : lit.equals("true") ? FLINT : null;
    }

    /** There is something for this fire to stand on or hang from: the block below, or what the side it burns on is beside. */
    public static boolean burns(String fire, String below) {
        BlockState w = BlockState.parse(fire);
        return !BlockState.isAir(below) || SIDES.stream().anyMatch(side -> isTrue(w, side));
    }

    private static int meals(int ages, double each) {
        return (int) Math.ceil(ages / each);
    }

    /** {@code state} goes on from {@code there}: a piece of the same plant, which holds it and is clicked though a body walks through it. */
    public static boolean column(String state, String there) {
        String family = family(id(BlockState.parse(state)));
        return COLUMNS.contains(family) && family.equals(family(id(BlockState.parse(there))));
    }

    /** A block a body strikes a light for rather than putting it down. */
    public static boolean struck(BlockState state) {
        String id = id(state);
        return FIRES.contains("minecraft:" + id) || id.equals(PORTAL);
    }

    private static Next strike(BlockState have) {
        return BlockState.isAir(have.name()) ? new Next(Act.USE, FLINT) : WRONG;
    }

    /** A block these rules are for. */
    public static boolean tended(BlockState want) {
        return tended(want, id(want));
    }

    private static boolean tended(BlockState w, String id) {
        if (SHEETS.contains(id)) return w.properties().containsValue("true");
        return CROPS.containsKey(id) || TALL.containsKey(id) || COUNT.containsKey(id) || PIECES.containsKey(id) || UNSEEN.containsKey(id)
            || FIRES.contains(w.name()) || id.equals(PORTAL) || id.equals(END_PORTAL) || id.equals(END_FRAME) || id.startsWith("attached_")
            || id.endsWith("candle") || id.endsWith("candle_cake") || id.endsWith("_sapling") && !id.startsWith("potted_");
    }

    private static boolean sheet(BlockState w, BlockState h) {
        for (String side : SIDES) if (isTrue(w, side) && isTrue(h, side)) return true;
        return false;
    }

    private static String countOf(String id) {
        return id.endsWith("candle") ? "candles" : COUNT.get(id);
    }

    private static String candleOf(String cake) {
        return cake.substring(0, cake.length() - "_cake".length());
    }

    private static String family(String id) {
        return PIECES.getOrDefault(id, id);
    }

    private static Next use(String id) {
        return new Next(Act.USE, id.indexOf(':') < 0 ? "minecraft:" + id : id);
    }

    private static Next put(String state) {
        return new Next(Act.PUT, "minecraft:" + state);
    }

    private static boolean isTrue(BlockState s, String key) {
        return "true".equals(s.property(key));
    }

    private static int age(BlockState s) {
        return Integer.parseInt(s.properties().getOrDefault("age", "0"));
    }

    private static int number(BlockState s, String key) {
        return Integer.parseInt(s.properties().getOrDefault(key, "1"));
    }

    private static String id(BlockState s) {
        return s.name().startsWith("minecraft:") ? s.name().substring("minecraft:".length()) : s.name();
    }
}
