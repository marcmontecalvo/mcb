package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.RecipeTable;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * The actions of a {@link SimBody} that settle inside the call (the measured cost is 0 ticks):
 * place, use, container, furnace, craft and equip. Each returns an already settled handle; every check
 * reads the world at call time, in the order the real body checks them.
 */
final class BodyOps {
    private BodyOps() {}

    /** Not blocks in the way: what a placed block simply replaces. */
    private static final Set<String> REPLACEABLE = Set.of(
        "minecraft:water", "minecraft:short_grass", "minecraft:tall_grass", "minecraft:fern", "minecraft:dead_bush",
        "minecraft:vine");
    private static final Set<Recipe.Station> HAND_CRAFTED = Set.of(Recipe.Station.INVENTORY, Recipe.Station.CRAFTING_TABLE);
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    static ActionHandle place(SimBody b, Cell c, String requested) {
        String state;
        try {
            state = BlockState.canonical(requested);
        } catch (IllegalArgumentException e) {
            return b.refuse(SimReasons.INVALID_STATE, e.getMessage());
        }
        String item = SimItems.itemFor(state);
        if (b.items().count(item) < 1) return b.refuse(SimReasons.MISSING_ITEM, "no " + item + " to place");
        String why = reach(b, c, Goal.Purpose.PLACE);
        if (why != null) return b.refuse(why, "cannot place at " + c.text());
        Simulation sim = b.sim();
        String now = sim.world().state(c);
        boolean slabMerge = now != null && isSlabHalfBecomingDouble(now, state);
        if (now == null || !(slabMerge || replaceable(now))) return b.refuse(SimReasons.OCCUPIED, c.text() + " holds " + now);
        if (sim.occupant(c).isPresent()) return b.refuse(SimReasons.ENTITY_IN_WAY, sim.occupant(c).get() + " is at " + c.text());
        if (!slabMerge && !hasSupportFace(sim, c)) return b.refuse(SimReasons.NO_SUPPORT_FACE, "nothing to place " + c.text() + " against");
        sim.world().set(c, state);
        b.items().remove(item, 1);
        return b.completed("placed " + state + " at " + c.text());
    }

    static ActionHandle use(SimBody b, Cell c, String requestedItem) {
        String why = reach(b, c, Goal.Purpose.USE);
        if (why != null) return b.refuse(why, "cannot use " + c.text());
        String item = requestedItem == null ? null : ItemIds.namespaced(requestedItem);
        if (item != null && b.items().count(item) < 1) return b.refuse(SimReasons.MISSING_ITEM, "no " + item + " to use");
        SimWorld world = b.sim().world();
        String state = world.state(c);
        if (state != null && isOpenable(BlockState.name(state))) {
            toggle(world, c, state);
            return b.completed("toggled " + BlockState.name(state) + " at " + c.text());
        }
        if (item != null) return b.completed("used " + item + " on " + c.text() + ": bone meal and the like are not modelled, nothing changes");
        return b.refuse(SimReasons.NOT_USABLE, (state == null ? "unloaded" : state) + " cannot be used by hand");
    }

    static ActionHandle container(SimBody b, Cell c, ContainerOp op, Map<String, Integer> requested) {
        String why = reach(b, c, Goal.Purpose.USE);
        if (why != null) return b.refuse(why, "cannot reach the container at " + c.text());
        Optional<SimInventory> found = b.sim().world().container(c);
        if (found.isEmpty()) return b.refuse(SimReasons.NOT_A_CONTAINER, "no container at " + c.text());
        SimInventory chest = found.get();
        Map<String, Integer> wanted = positive(requested);
        switch (op) {
            case PEEK -> {}
            case WITHDRAW -> {
                if (!has(chest, wanted)) return b.refuse(SimReasons.MISSING_ITEM, "the container lacks " + wanted);
                if (!fits(b.items(), wanted)) return b.refuse(SimReasons.INVENTORY_FULL, "no room for " + wanted);
                wanted.forEach(chest::remove);
                wanted.forEach(b.items()::add);
            }
            case DEPOSIT -> {
                if (!has(b.items(), wanted)) return b.refuse(SimReasons.MISSING_ITEM, "the body lacks " + wanted);
                if (!fits(chest, wanted)) return b.refuse(SimReasons.CONTAINER_FULL, "the container has no room for " + wanted);
                wanted.forEach(b.items()::remove);
                wanted.forEach(chest::add);
            }
        }
        return b.completed(op.name().toLowerCase() + " " + wanted + " at " + c.text(), chest.contents());
    }

    static ActionHandle furnace(SimBody b, Cell c, FurnaceOrder order) {
        Optional<SimFurnace> found = b.sim().world().furnace(c);
        if (found.isEmpty()) return b.refuse(SimReasons.NOT_A_FURNACE, "no furnace at " + c.text());
        String why = reach(b, c, Goal.Purpose.USE);
        if (why != null) return b.refuse(why, "cannot reach the furnace at " + c.text());
        SimFurnace furnace = found.get();
        String no = switch (order.kind()) {
            case PEEK -> null;
            case LOAD -> load(b, furnace, order);
            case FUEL -> fuel(b, furnace, order);
            case TAKE -> take(b, furnace);
        };
        if (no != null) return b.refuse(no, order + " at " + c.text());
        return b.completed(order.kind().name().toLowerCase() + " at " + c.text(), furnace.state());
    }

    /** The reason nothing was loaded, or null. */
    private static String load(SimBody b, SimFurnace furnace, FurnaceOrder order) {
        String item = ItemIds.namespaced(order.item());
        int carried = b.items().count(item);
        if (carried == 0) return SimReasons.MISSING_INPUT;
        if (!furnace.smelts(item)) return SimReasons.NOT_SMELTABLE;
        return moveIn(b, item, furnace.load(item, Math.min(order.count(), carried)));
    }

    /** The reason no fuel went in, or null. */
    private static String fuel(SimBody b, SimFurnace furnace, FurnaceOrder order) {
        String item = ItemIds.namespaced(order.item());
        int carried = b.items().count(item);
        if (carried == 0) return SimReasons.MISSING_FUEL;
        if (!furnace.burns(item)) return SimReasons.NOT_FUEL;
        return moveIn(b, item, furnace.fuel(item, Math.min(order.count(), carried)));
    }

    private static String moveIn(SimBody b, String item, int moved) {
        if (moved < 0) return SimReasons.SLOT_OCCUPIED;
        b.items().remove(item, moved);
        return null;
    }

    private static String take(SimBody b, SimFurnace furnace) {
        FurnaceState.Slot output = furnace.state().output();
        if (output.empty()) return null;
        int fitted = b.items().add(output.item(), output.count());
        if (fitted == 0) return SimReasons.INVENTORY_FULL;
        furnace.take(fitted);
        return null;
    }

    static ActionHandle craft(SimBody b, String requested, int times, Cell table) {
        if (times < 1) throw new IllegalArgumentException("times must be positive: " + times);
        Recipe recipe = RecipeTable.vanilla().get(ItemIds.namespaced(requested));
        if (recipe == null || !HAND_CRAFTED.contains(recipe.station())) {
            return b.refuse(SimReasons.UNKNOWN_RECIPE, "no crafting recipe " + requested);
        }
        if (recipe.station() == Recipe.Station.CRAFTING_TABLE) {
            String at = table == null ? null : b.sim().world().state(table);
            if (at == null || !BlockState.name(at).equals(ItemIds.CRAFTING_TABLE)) {
                return b.refuse(SimReasons.NOT_A_TABLE, recipe.output() + " needs a crafting table");
            }
            String why = reach(b, table, Goal.Purpose.USE);
            if (why != null) return b.refuse(why, "cannot reach the table at " + table.text());
        }
        Map<String, Integer> take = recipe.consume(b.items().contents(), times);
        if (take == null) return b.refuse(SimReasons.MISSING_ITEM, "missing ingredients for " + times + " x " + recipe.output());
        int made = recipe.count() * times;
        SimInventory trial = SimInventory.of(b.items().slots(), b.items().contents());
        take.forEach(trial::remove);
        if (trial.add(recipe.output(), made) < made) return b.refuse(SimReasons.INVENTORY_FULL, "no room for " + made + " " + recipe.output());
        take.forEach(b.items()::remove);
        b.items().add(recipe.output(), made);
        return b.completed("crafted " + made + " " + recipe.output());
    }

    static ActionHandle equip(SimBody b, String requested) {
        String item = ItemIds.namespaced(requested);
        if (b.items().count(item) < 1) return b.refuse(SimReasons.MISSING_ITEM, "no " + item + " to hold");
        b.hold(item);
        return b.completed("holding " + item);
    }

    private static String reach(SimBody b, Cell target, Goal.Purpose purpose) {
        return b.sim().rules().reach(b.sim().world(), b.feet(), target, purpose);
    }

    private static boolean replaceable(String state) {
        if (BlockState.isAir(state)) return true;
        String name = BlockState.name(state);
        return REPLACEABLE.contains(name) || (name.equals("minecraft:snow") && "1".equals(BlockState.property(state, "layers")));
    }

    private static boolean isSlabHalfBecomingDouble(String now, String placing) {
        BlockState a = BlockState.parse(now), p = BlockState.parse(placing);
        String half = a.property("type");
        return a.name().endsWith("_slab") && a.name().equals(p.name()) && ("bottom".equals(half) || "top".equals(half))
            && "double".equals(p.property("type"));
    }

    private static boolean hasSupportFace(Simulation sim, Cell c) {
        for (int[] f : FACES) {
            Cell n = c.offset(f[0], f[1], f[2]);
            String s = sim.world().state(n);
            if (s != null && !Blocks.isFluid(BlockState.name(s)) && !sim.rules().passable(sim.world(), n)) return true;
        }
        return false;
    }

    private static boolean isOpenable(String name) {
        String b = Blocks.bare(name);
        return b.endsWith("_door") || b.endsWith("_trapdoor") || b.endsWith("_fence_gate");
    }

    /** Flips {@code open}; a door's other half follows. */
    private static void toggle(SimWorld world, Cell c, String state) {
        BlockState s = BlockState.parse(state);
        String open = "true".equals(s.property("open")) ? "false" : "true";
        world.set(c, s.with("open", open).toString());
        String half = s.property("half");
        if (!Blocks.bare(s.name()).endsWith("_door") || half == null) return;
        Cell other = c.offset(0, half.equals("lower") ? 1 : -1, 0);
        String os = world.state(other);
        if (os != null && BlockState.name(os).equals(s.name())) world.set(other, BlockState.parse(os).with("open", open).toString());
    }

    private static Map<String, Integer> positive(Map<String, Integer> requested) {
        Map<String, Integer> out = new TreeMap<>();
        requested.forEach((item, n) -> {
            if (n > 0) out.put(ItemIds.namespaced(item), n);
        });
        return out;
    }

    private static boolean has(SimInventory inv, Map<String, Integer> wanted) {
        return wanted.entrySet().stream().allMatch(e -> inv.count(e.getKey()) >= e.getValue());
    }

    /** Everything fits together (stacks share slots), judged on a copy so nothing moves on a no. */
    private static boolean fits(SimInventory inv, Map<String, Integer> wanted) {
        SimInventory trial = SimInventory.of(inv.slots(), inv.contents());
        return wanted.entrySet().stream().allMatch(e -> trial.add(e.getKey(), e.getValue()) == e.getValue());
    }
}
