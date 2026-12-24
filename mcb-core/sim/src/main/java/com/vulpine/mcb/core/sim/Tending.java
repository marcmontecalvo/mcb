package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.tend.PortalFrame;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

/**
 * What a used item does to blocks that are lit, stacked or grown, as the game does it: one candle, layer or pickle at a
 * time, flint and steel for a flame, a fire and the portal in a frame, bone meal by chance. Plants grow by nothing else here.
 */
final class Tending {
    private Tending() {}

    private static final String AIR = "minecraft:air";
    private static final Map<String, Integer> OLDEST = Map.of("wheat", 7, "carrots", 7, "potatoes", 7, "melon_stem", 7, "pumpkin_stem", 7,
        "beetroots", 3, "cocoa", 2, "sweet_berry_bush", 3, "torchflower_crop", 1, "pitcher_crop", 4);
    private static final Map<String, String> TALL = Map.of("short_grass", "tall_grass", "fern", "large_fern", "seagrass", "tall_seagrass");
    private static final Map<String, Integer> MOST = Map.of("candles", 4, "pickles", 4, "eggs", 4, "layers", 8, "flower_amount", 4, "segment_amount", 4);

    /** Whether no click makes this state: three candles, a lit one, a grown crop, a piece that has no item. */
    static boolean unmade(String state) {
        Tend.Next first = Tend.next(state, AIR, true);
        if (first == null || BlockFacts.vanilla().of(BlockState.name(state)).item() == null) return first != null;
        boolean tall = "lower".equals(BlockState.property(state, "half")) && !BlockState.name(state).equals("minecraft:pitcher_crop");
        return !tall && (first.act() != Tend.Act.PUT || Tend.next(state, first.what(), false).act() != Tend.Act.DONE);
    }

    /** The pieces of a plant know their neighbours: the one that is no longer the tip becomes stalk. */
    static void joined(SimWorld world, Cell c, String placed) {
        String id = Blocks.bare(BlockState.name(placed));
        boolean hangs = id.equals("weeping_vines") || id.equals("cave_vines");
        Cell from = c.offset(0, hangs ? 1 : -1, 0);
        String there = world.state(from);
        if (id.equals("bamboo") && (there == null || !Tend.column(placed, there))) {
            world.set(c, "minecraft:bamboo_sapling");
            return;
        }
        if (there == null || !Tend.column(placed, there)) return;
        switch (id) {
            case "bamboo" -> world.set(from, "minecraft:bamboo");
            case "big_dripleaf" -> world.set(from, "minecraft:big_dripleaf_stem");
            case "kelp", "weeping_vines", "twisting_vines" -> world.set(from, "minecraft:" + id + "_plant");
            case "cave_vines" -> world.set(from, "minecraft:cave_vines_plant[berries="
                + "true".equals(BlockState.property(there, "berries")) + "]");
            default -> { }
        }
    }

    /** Flint and steel beside an open cell: a fire in it, or the portal if it is in a frame. */
    static ActionHandle strike(SimBody b, Cell c) {
        String why = b.reach(c, Goal.Purpose.PLACE, "minecraft:fire");
        if (why != null) return b.refuse(why, "cannot light " + c.text());
        SimWorld world = b.sim().world();
        for (String axis : new String[] {"x", "z"}) {
            String portal = PortalFrame.PORTAL + "[axis=" + axis + "]";
            Optional<PortalFrame> frame = PortalFrame.of(c, at -> BlockState.isAir(world.state(at)) ? portal : world.state(at));
            if (frame.isEmpty()) continue;
            frame.get().inside().forEach(cell -> world.set(cell, portal));
            return b.completed("opened a portal at " + c.text());
        }
        world.set(c, "minecraft:fire[age=0]");
        return b.completed("lit " + c.text());
    }

    /** What {@code item} makes of the block; empty when the item is not one of these or does nothing to it. */
    static Optional<ActionHandle> use(SimBody b, Cell c, String state, String item) {
        SimWorld world = b.sim().world();
        BlockState now = BlockState.parse(state);
        // ShovelItem and HoeItem pass on a click from underneath, the only face an eye below sees
        if ((item.endsWith("_shovel") || item.endsWith("_hoe")) && com.vulpine.mcb.core.reach.ReachCheck.eye(b.pose()).y() <= c.y()) return Optional.of(b.refuse(SimReasons.NO_EFFECT, item + " from below"));
        String after = item.equals(Tend.BONE_MEAL) ? grown(world, c, now, world.growth()) : turned(world, c, now, item);
        if (after == null) return item.equals(Tend.BONE_MEAL) ? Optional.of(b.refuse(SimReasons.NO_EFFECT, "bone meal on " + state)) : Optional.empty();
        world.set(c, after);
        boolean tool = item.equals(Tend.FLINT) || item.endsWith("_shovel") || item.endsWith("_hoe");
        if (!tool && !b.creative()) b.items().remove(item, 1);
        return Optional.of(b.completed("used " + item + " on " + c.text() + ": " + after));
    }

    /** Earth under open air becomes farmland or a path; the rest is {@link #used}. */
    private static String turned(SimWorld world, Cell c, BlockState now, String item) {
        boolean earth = now.name().equals("minecraft:dirt") || now.name().equals("minecraft:grass_block");
        if (earth && BlockState.isAir(world.state(c.offset(0, 1, 0)))) {
            if (item.endsWith("_hoe")) return "minecraft:farmland[moisture=0]";
            if (item.endsWith("_shovel")) return "minecraft:dirt_path";
        }
        return used(now, item);
    }

    private static String used(BlockState now, String item) {
        String id = Blocks.bare(now.name());
        if (item.equals(now.name())) {
            for (Map.Entry<String, Integer> most : MOST.entrySet()) {
                String count = now.property(most.getKey());
                if (count == null) continue;
                int n = Integer.parseInt(count);
                return n < most.getValue() ? now.with(most.getKey(), String.valueOf(n + 1)).toString() : null;
            }
        }
        boolean dry = !"true".equals(now.property("waterlogged"));
        if (item.equals(Tend.FLINT) && dry && "false".equals(now.property("lit")) && (id.contains("candle") || id.endsWith("campfire"))) {
            return now.with("lit", "true").toString();
        }
        if (item.endsWith("_shovel") && id.endsWith("campfire") && "true".equals(now.property("lit"))) return now.with("lit", "false").toString();
        if (item.endsWith("candle") && id.equals("cake")) return item + "_cake[lit=false]";
        if (item.equals(Tend.ENDER_EYE) && "false".equals(now.property("eye"))) return now.with("eye", "true").toString();
        return null;
    }

    /** 45 in 100 bring it a stage on, the second one makes the tree: a trunk of five in a crown, if there is room for them. */
    private static String sapling(SimWorld world, Cell c, BlockState now, Random random) {
        if (random.nextDouble() >= .45) return now.toString();
        if (!"1".equals(now.property("stage"))) return now.with("stage", "1").toString();
        String kind = now.name().substring(0, now.name().length() - "_sapling".length());
        for (int y = 1; y <= 6; y++) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            String there = world.state(c.offset(x, y, z));
            if (!BlockState.isAir(there) && !there.contains("_leaves") && !there.contains("_log")) return now.toString();
        }
        for (int y = 2; y <= 5; y++) {
            int r = y < 4 ? 2 : 1;
            for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
                Cell leaf = c.offset(x, y, z);
                if (BlockState.isAir(world.state(leaf))) world.set(leaf, kind + "_leaves[distance=1,persistent=false,waterlogged=false]");
            }
        }
        for (int y = 1; y < 5; y++) world.set(c.offset(0, y, 0), kind + "_log[axis=y]");
        return kind + "_log[axis=y]";
    }

    private static String grown(SimWorld world, Cell c, BlockState now, Random random) {
        String id = Blocks.bare(now.name());
        if ("false".equals(now.property("berries"))) return now.with("berries", "true").toString();
        if (id.endsWith("_sapling")) return sapling(world, c, now, random);
        String tall = TALL.get(id);
        if (tall != null) {
            Cell above = c.offset(0, 1, 0);
            String over = world.state(above);
            boolean room = over != null && (id.equals("seagrass") ? Buckets.waterSource(over) : BlockState.isAir(over));
            if (!room) return null;
            world.set(above, "minecraft:" + tall + "[half=upper]");
            return "minecraft:" + tall + "[half=lower]";
        }
        Integer oldest = OLDEST.get(id);
        int age = Integer.parseInt(now.properties().getOrDefault("age", "0"));
        if (oldest == null || age >= oldest) return null;
        int more = oldest == 7 ? 2 + random.nextInt(4) : id.equals("beetroots") ? (2 + random.nextInt(4)) / 3 : 1;
        String after = now.with("age", String.valueOf(Math.min(oldest, age + more))).toString();
        if (id.equals("pitcher_crop") && age + more >= 3) {
            world.set(c.offset(0, 1, 0), BlockState.parse(after).with("half", "upper").toString());
        }
        return after;
    }
}
