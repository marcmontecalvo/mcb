package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiPredicate;

/**
 * What a bucket does to a cell: pour a source, waterlog a block, scoop either up again. Fluids do not
 * spread in this world; the one thing that forms by itself is the source between two sources, because
 * a player fills a basin, and never runs out of water, by it.
 */
final class Buckets {
    private Buckets() {}

    private static final String EMPTY = "minecraft:bucket", AIR = "minecraft:air", WATER = "minecraft:water";
    private static final Map<String, String> FLUID_OF = Map.of("minecraft:water_bucket", WATER, "minecraft:lava_bucket", "minecraft:lava");
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    static boolean isBucket(String item) {
        return item != null && (item.equals(EMPTY) || FLUID_OF.containsKey(item));
    }

    /** Uses a held bucket on a cell in reach. {@code against} says whether a cell has a face to click. */
    static ActionHandle use(SimBody b, Cell c, String item, BiPredicate<Simulation, Cell> against) {
        String now = b.sim().world().state(c);
        if (now == null) return b.refuse(SimReasons.NOT_USABLE, c.text() + " is not loaded");
        if (b.sim().terrain().blocks().replaceable(now)) { // air and fluid have no face of their own: reach the cell as a place does
            String why = b.reach(c, Goal.Purpose.PLACE, null);
            if (why != null) return b.refuse(why, "cannot use a bucket at " + c.text());
        }
        return EMPTY.equals(item) ? scoop(b, c, now) : pour(b, c, now, item, against);
    }

    /** Whether a water source stands here, as itself or inside a waterlogged block. */
    static boolean waterSource(String state) {
        return state != null && (source(state, WATER) || "true".equals(BlockState.property(state, "waterlogged")));
    }

    /** The state a block takes in a cell that held {@code now}: it keeps the water of a source, and no other water. */
    static BlockState placedInto(String now, BlockState placed) {
        if (placed.property("waterlogged") == null) return placed;
        boolean wet = source(now, WATER) && !"double".equals(placed.property("type"));
        return placed.with("waterlogged", String.valueOf(wet));
    }

    /** Empties or fills the held bucket at a cell the look has met; false when nothing changed. */
    static boolean exchange(SimBody b, Cell c, String item) {
        String now = b.sim().world().state(c);
        if (now == null || !isBucket(item)) return false;
        return (EMPTY.equals(item) ? scoop(b, c, now) : pour(b, c, now, item, (sim, at) -> true)).status() == com.vulpine.mcb.core.body.Action.Status.DONE;
    }

    private static ActionHandle pour(SimBody b, Cell c, String now, String item, BiPredicate<Simulation, Cell> against) {
        String fluid = FLUID_OF.get(item);
        if (source(now, fluid) || fluid.equals(WATER) && waterSource(now)) {
            return b.refuse(SimReasons.NO_EFFECT, c.text() + " already holds a source");
        }
        String after;
        if (now.equals("minecraft:cauldron")) {
            after = fluid.equals(WATER) ? "minecraft:water_cauldron[level=3]" : "minecraft:lava_cauldron";
        } else if (fluid.equals(WATER) && "false".equals(BlockState.property(now, "waterlogged"))) {
            after = BlockState.parse(now).with("waterlogged", "true").toString();
        } else if (!b.sim().terrain().blocks().replaceable(now)) {
            return b.refuse(SimReasons.NOT_USABLE, now + " takes no " + fluid);
        } else if (!against.test(b.sim(), c)) {
            return b.refuse(SimReasons.NO_SUPPORT_FACE, "nothing to pour " + c.text() + " against");
        } else {
            after = fluid + "[level=0]";
        }
        if (!exchange(b, item, EMPTY)) return b.refuse(SimReasons.INVENTORY_FULL, "no room for the empty bucket");
        b.sim().world().set(c, after);
        settle(b.sim(), c);
        return b.completed("poured " + fluid + " at " + c.text());
    }

    private static ActionHandle scoop(SimBody b, Cell c, String now) {
        String filled = source(now, "minecraft:lava") ? "minecraft:lava_bucket" : waterSource(now) ? "minecraft:water_bucket" : null;
        if (filled == null) return b.refuse(SimReasons.NOT_USABLE, now + " holds no source to scoop");
        if (!exchange(b, EMPTY, filled)) return b.refuse(SimReasons.INVENTORY_FULL, "no room for the " + filled);
        boolean block = "true".equals(BlockState.property(now, "waterlogged"));
        b.sim().world().set(c, block ? BlockState.parse(now).with("waterlogged", "false").toString() : AIR);
        settle(b.sim(), c);
        return b.completed("scooped " + filled + " at " + c.text());
    }

    /** Swaps one bucket for the other; false, with nothing changed, when the new one has no slot. Creative swaps nothing. */
    private static boolean exchange(SimBody b, String used, String got) {
        if (b.creative()) return true;
        if (b.items().count(used) > 1 && b.items().room(got) < 1) return false;
        b.items().remove(used, 1);
        b.items().add(got, 1);
        return true;
    }

    /** The change reaches the cell and those around it when the water next moves. */
    private static void settle(Simulation sim, Cell changed) {
        sim.water().stir(changed, sim.tick());
    }

    /**
     * Where a source may form, and when: water moves every {@link #DELAY} ticks as in the game, so a basin fills
     * a ring at a time and a cell between two sources is open for a moment first.
     */
    static final class Forming {
        static final int DELAY = 5;
        private final LinkedHashMap<Cell, Long> due = new LinkedHashMap<>();

        private void stir(Cell changed, long now) {
            due.putIfAbsent(changed, now + DELAY);
            for (int[] s : SIDES) due.putIfAbsent(changed.offset(s[0], 0, s[1]), now + DELAY);
            due.putIfAbsent(changed.offset(0, 1, 0), now + DELAY); // what flows there rests on this one
        }

        void tick(Simulation sim) {
            if (due.isEmpty()) return;
            var ready = new ArrayList<Cell>();
            due.forEach((c, at) -> { if (at <= sim.tick()) ready.add(c); });
            ready.forEach(due::remove);
            ready.removeIf(c -> !forms(sim, c)); // all from the water as it stood
            for (Cell c : ready) {
                sim.world().set(c, WATER + "[level=0]");
                stir(c, sim.tick());
            }
        }
    }

    private static boolean forms(Simulation sim, Cell c) {
        String now = sim.world().state(c);
        if (now == null || source(now, WATER)) return false;
        String name = BlockState.name(now);
        if (!name.equals(WATER) && !name.endsWith("air")) return false;
        int beside = 0;
        for (int[] s : SIDES) if (wet(sim, c.offset(s[0], 0, s[1]))) beside++;
        if (beside < 2) return false;
        String below = sim.world().state(c.offset(0, -1, 0));
        return below != null && (wet(sim, c.offset(0, -1, 0)) || sim.terrain().blocks().fullCube(below));
    }

    /** A source is there: water, a waterlogged block, or a plant that only lives in water. */
    private static boolean wet(Simulation sim, Cell c) {
        String state = sim.world().state(c);
        return state != null && sim.terrain().blocks().fluid(state) == BlockTable.Fluid.WATER;
    }

    private static boolean source(String state, String fluid) {
        if (!BlockState.name(state).equals(fluid)) return false;
        String level = BlockState.property(state, "level");
        return level == null || level.equals("0");
    }
}
