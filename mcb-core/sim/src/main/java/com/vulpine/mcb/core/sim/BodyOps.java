package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.RecipeTable;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Optional;
import java.util.LinkedHashMap;
import java.util.Set;

/**
 * The actions of a {@link SimBody} that settle inside the call (the measured cost is 0 ticks):
 * place, use, container, furnace, craft and equip. Each returns an already settled handle; every check
 * reads the world at call time, in the order the real body checks them.
 */
final class BodyOps {
    private BodyOps() {}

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
        Simulation sim = b.sim();
        String now = sim.world().state(c);
        boolean slabMerge = now != null && isSlabHalfBecomingDouble(now, state);
        boolean doubleSlab = BlockState.name(state).endsWith("_slab") && "double".equals(BlockState.property(state, "type"));
        int count = doubleSlab && !slabMerge ? 2 : 1;
        if (b.items().count(item) < count) return b.refuse(SimReasons.MISSING_ITEM, "need " + count + " " + item + " to place");
        if (now == null || !(slabMerge || sim.terrain().blocks().sweptOnPlace(now) || sim.terrain().blocks().replaceable(now))) {
            return b.refuse(SimReasons.OCCUPIED, c.text() + " holds " + now);
        }
        Optional<String> occupant = sim.occupant(c);
        if (!item.equals(ItemIds.SCAFFOLDING) && occupant.isPresent()) {
            return b.refuse(SimReasons.ENTITY_IN_WAY, occupant.get() + " is at " + c.text());
        }
        String why = b.reach(c, Goal.Purpose.PLACE, state);
        if (why != null) return b.refuse(why, "cannot place at " + c.text());
        if (!(sim.rules() instanceof ReachRules) && !slabMerge && !hasSupportFace(sim, c)) {
            return b.refuse(SimReasons.NO_SUPPORT_FACE, "nothing to place " + c.text() + " against");
        }
        BlockState parsed = BlockState.parse(state);
        Cell other = otherHalf(parsed, c);
        if (other != null) {
            String there = sim.world().state(other);
            if (there == null || !sim.terrain().blocks().replaceable(there)) {
                return b.refuse(SimReasons.OCCUPIED, "its other half's cell " + other.text() + " holds " + there);
            }
            // a bed goes in under a body that stands there, as in the game: the server asks only for the clicked cell
            if (other.y() != c.y() && sim.occupant(other).isPresent()) return b.refuse(SimReasons.ENTITY_IN_WAY, "its upper cell is occupied");
        }
        sim.world().set(c, state);
        if (other != null) {
            sim.world().set(other, (other.y() == c.y() ? parsed.with("part", "head") : parsed.with("half", "upper")).toString());
        }
        b.items().remove(item, count);
        return b.completed("placed " + state + " at " + c.text());
    }

    /** Where the second half of a door, a tall flower or a bed goes when its first is placed; null for anything else. */
    private static Cell otherHalf(BlockState placed, Cell c) {
        if ("lower".equals(placed.property("half"))) return c.offset(0, 1, 0);
        if (!"foot".equals(placed.property("part"))) return null;
        return switch (placed.property("facing")) {
            case "north" -> c.offset(0, 0, -1);
            case "south" -> c.offset(0, 0, 1);
            case "west" -> c.offset(-1, 0, 0);
            default -> c.offset(1, 0, 0);
        };
    }

    static ActionHandle use(SimBody b, Cell c, String requestedItem) {
        String why = reach(b, c, Goal.Purpose.USE);
        if (why != null) return b.refuse(why, "cannot use " + c.text());
        String item = requestedItem == null ? null : ItemIds.namespaced(requestedItem);
        if (item != null && b.items().count(item) < 1) return b.refuse(SimReasons.MISSING_ITEM, "no " + item + " to use");
        SimWorld world = b.sim().world();
        String state = world.state(c);
        if (ItemIds.FLOWER_POT.equals(state) && item != null) {
            String potted = "minecraft:potted_" + Blocks.bare(item);
            if (BlockFacts.vanilla().has(potted)) {
                world.set(c, potted);
                b.items().remove(item, 1);
                return b.completed("planted " + item + " at " + c.text());
            }
        }
        if (state != null && isOpenable(BlockState.name(state))) {
            toggle(world, c, state);
            return b.completed("toggled " + BlockState.name(state) + " at " + c.text());
        }
        if (item != null) return b.completed("used " + item + " on " + c.text() + ": bone meal and the like are not modelled, nothing changes");
        return b.refuse(SimReasons.NOT_USABLE, (state == null ? "unloaded" : state) + " cannot be used by hand");
    }

    static ActionHandle container(SimBody b, Cell c, ContainerOp op, Map<String, Integer> requested) {
        Optional<SimInventory> found = b.sim().world().container(c);
        if (found.isEmpty()) return b.refuse(SimReasons.NOT_A_CONTAINER, "no container at " + c.text());
        String why = reach(b, c, Goal.Purpose.USE);
        if (why != null) return b.refuse(why, "cannot reach the container at " + c.text());
        SimInventory chest = found.get();
        String state = b.sim().world().state(c);
        String above = b.sim().world().state(c.offset(0, 1, 0));
        if (BlockState.name(state).endsWith("chest") && above != null && b.sim().terrain().blocks().fullCube(above)) {
            return b.refuse("cannot_open", "the chest is blocked at " + c.text());
        }
        boolean deposit = op == ContainerOp.DEPOSIT;
        SimInventory source = deposit ? b.items() : chest, target = deposit ? chest : b.items();
        Map<String, Integer> moved = new LinkedHashMap<>();
        String failure = null;
        if (op != ContainerOp.PEEK) for (var entry : positive(requested).entrySet()) {
            String item = entry.getKey();
            int count = entry.getValue();
            if (source.count(item) < count) {
                failure = SimReasons.MISSING_ITEM;
                break;
            }
            int actual = source.transferTo(target, item, count);
            if (actual > 0) moved.put(item, actual);
            if (actual < count) {
                failure = deposit ? SimReasons.CONTAINER_FULL : SimReasons.INVENTORY_FULL;
                break;
            }
        }
        ActionHandle action = new ActionHandle();
        if (failure != null) b.sim().metrics().failed(b.id(), failure);
        action.transfer(failure, op.name().toLowerCase() + " moved " + moved + " at " + c.text(), chest.contents(), moved);
        return action;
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
        return b.reach(target, purpose, null);
    }

    static ActionHandle hunt(SimBody b, String id) {
        if (id == null) return b.refuse(SimReasons.NOT_SIMULATED, "nothing here attacks");
        SimAnimal animal = b.sim().animal(id);
        ActionHandle no = outOfReach(b, id, animal);
        if (no != null) return no;
        b.sim().remove(animal);
        Cell at = animal.feet();
        String lost = b.sim().world().drop(at, animal.killed(), b.items());
        return b.completed("killed " + id + lost, new FightReport(1, true, new FightReport.At(at.x() + .5, at.y(), at.z() + .5)));
    }

    static ActionHandle shear(SimBody b, String id, String item) {
        String shears = "minecraft:shears";
        if (!shears.equals(item)) return b.refuse(SimReasons.NOT_SIMULATED, item + " on an animal");
        SimAnimal animal = b.sim().animal(id);
        ActionHandle no = outOfReach(b, id, animal);
        if (no != null) return no;
        if (animal.sheared()) return b.refuse("already_sheared", id);
        if (b.items().count(shears) == 0) return b.refuse(SimReasons.MISSING_ITEM, shears);
        Map<String, Integer> wool = animal.wool();
        if (wool.isEmpty()) return b.refuse("not_shearable", id);
        b.items().wear(shears);
        return b.completed("sheared " + id + b.sim().world().drop(animal.feet(), wool, b.items()));
    }

    private static ActionHandle outOfReach(SimBody b, String id, SimAnimal animal) {
        if (animal == null) return b.refuse("no_animal", id);
        Vec eye = ReachCheck.eye(b.pose());
        Cell feet = animal.feet();
        Vec point = new Vec(feet.x() + .5, feet.y() + .65, feet.z() + .5);
        if (eye.distance(point) > b.sim().costs().reach()) return b.refuse(SimReasons.OUT_OF_REACH, id);
        return b.sim().reachWorld().look(eye, point, false) != null ? b.refuse(SimReasons.NO_LINE_OF_SIGHT, id) : null;
    }

    static boolean motorPlace(SimBody body, Cell cell, String item) {
        Simulation sim = body.sim();
        String state = sim.world().state(cell);
        if (state == null || !sim.terrain().blocks().replaceable(state)) return false;
        if (!ItemIds.SCAFFOLDING.equals(item) && sim.occupant(cell).isPresent()) return false;
        if (!body.items().remove(item, 1)) return false;
        sim.world().set(cell, item);
        return true;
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
    static void toggle(SimWorld world, Cell c) {
        String state = world.state(c);
        if (state != null && isOpenable(BlockState.name(state))) toggle(world, c, state);
    }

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
        Map<String, Integer> out = new LinkedHashMap<>();
        requested.forEach((item, n) -> {
            if (n > 0) out.merge(ItemIds.namespaced(item), n, Math::addExact);
        });
        return out;
    }

}
