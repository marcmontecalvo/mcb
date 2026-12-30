package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The questions the step and gap motors ask about a cell's route facts (null facts = not loaded: every answer is no). */
final class CellFacts {
    /** The mod's two plant lists: a cell of neither blocks an edit, so a plant missing there must block here too. */
    private static final Set<String> COVER = Set.of("minecraft:short_grass", "minecraft:tall_grass", "minecraft:fern",
        "minecraft:large_fern", "minecraft:dead_bush", "minecraft:vine", "minecraft:glow_lichen", "minecraft:bush",
        "minecraft:firefly_bush", "minecraft:leaf_litter", "minecraft:wildflowers", "minecraft:pink_petals");
    private static final Set<String> PLANTS = Set.of("minecraft:dandelion", "minecraft:poppy", "minecraft:blue_orchid",
        "minecraft:allium", "minecraft:azure_bluet", "minecraft:red_tulip", "minecraft:orange_tulip", "minecraft:white_tulip",
        "minecraft:pink_tulip", "minecraft:oxeye_daisy", "minecraft:cornflower", "minecraft:lily_of_the_valley",
        "minecraft:lilac", "minecraft:rose_bush", "minecraft:peony", "minecraft:sunflower", "minecraft:sweet_berry_bush");
    private static final Set<String> FALLING = Set.of("minecraft:gravel", "minecraft:red_sand", "minecraft:sand",
        "minecraft:suspicious_gravel", "minecraft:suspicious_sand");

    private CellFacts() { }

    static boolean falling(Map<String, Object> c) {
        return FALLING.contains(block(c));
    }

    static Map<String, Object> read(RouteGeometry.Reader reader, Cell c) {
        return reader.cell(c.x(), c.y(), c.z());
    }

    static String block(Map<String, Object> c) {
        return c == null ? "" : String.valueOf(c.get("block"));
    }

    static boolean dry(Map<String, Object> c) {
        return c != null && "minecraft:empty".equals(c.getOrDefault("fluid", "minecraft:empty"));
    }

    private static List<?> boxes(Map<String, Object> c) {
        return (List<?>) c.get("collision_boxes");
    }

    private static boolean air(Map<String, Object> c) {
        return BlockState.isAir(block(c));
    }

    static boolean empty(Map<String, Object> c) {
        return dry(c) && boxes(c).isEmpty() && air(c);
    }

    /** Ground cover a placed block simply replaces. */
    static boolean cover(Map<String, Object> c) {
        return dry(c) && boxes(c).isEmpty() && COVER.contains(block(c));
    }

    /** Lava, which a block placed into it replaces; the look goes through it to the face behind. */
    static boolean lava(Map<String, Object> c) {
        return c != null && String.valueOf(c.get("fluid")).contains("lava") && boxes(c).isEmpty();
    }

    /** A plant a placed block does not replace: it is punched out first. */
    static boolean flower(Map<String, Object> c) {
        return dry(c) && boxes(c).isEmpty() && PLANTS.contains(block(c)) && !cover(c);
    }

    static boolean scaffolding(Map<String, Object> c) {
        return c != null && ItemIds.SCAFFOLDING.equals(c.get("block"));
    }

    /** Scaffolding whose hold has settled: it will not come down. */
    static boolean settledScaffold(Map<String, Object> c) {
        return scaffolding(c) && !(c.get("properties") instanceof Map<?, ?> m && "7".equals(String.valueOf(m.get("distance"))));
    }

    static boolean cube(Map<String, Object> c) {
        if (!dry(c) || boxes(c).size() != 1) return false;
        var b = (List<?>) boxes(c).get(0);
        for (int i = 0; i < 6; i++) if (number(b, i) != (i < 3 ? 0 : 1)) return false;
        return true;
    }

    /** Something to click a block onto. */
    static boolean sturdy(Map<String, Object> c) {
        return cube(c) || scaffolding(c);
    }

    /** The whole top face is covered (a cube, a top slab, a top stair), sampled on a 5x5 grid. */
    static boolean fullTop(Map<String, Object> c) {
        if (!dry(c) || boxes(c).isEmpty()) return false;
        for (int i = 0; i < 25; i++) {
            double x = (i % 5 + .5) / 5, z = (i / 5 + .5) / 5;
            boolean covered = boxes(c).stream().map(o -> (List<?>) o).anyMatch(b -> number(b, 4) >= 1 - 1e-6
                && number(b, 0) <= x && x <= number(b, 3) && number(b, 2) <= z && z <= number(b, 5));
            if (!covered) return false;
        }
        return true;
    }

    private static double number(List<?> box, int i) {
        return ((Number) box.get(i)).doubleValue();
    }
}
