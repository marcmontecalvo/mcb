package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.ThrowAt;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.RecipeTable;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.reach.DoorHinge;
import com.vulpine.mcb.core.reach.DoorSwitches;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.Pen;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.sim.physics.Aabb;
import com.vulpine.mcb.core.tend.Dials;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.TreeMap;

/**
 * The actions of a {@link SimBody} that settle inside the call (the measured cost is 0 ticks):
 * place, use, container, furnace, craft and equip. Each returns an already settled handle; every check
 * reads the world at call time, in the order the real body checks them.
 */
final class BodyOps {
    private BodyOps() {}

    private static final Set<Recipe.Station> HAND_CRAFTED = Set.of(Recipe.Station.INVENTORY, Recipe.Station.CRAFTING_TABLE);
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    static ActionHandle place(SimBody b, Cell c, String requested, String from) {
        String state;
        try {
            state = BlockState.canonical(requested);
        } catch (IllegalArgumentException e) {
            return b.refuse(SimReasons.INVALID_STATE, e.getMessage());
        }
        String item = from == null ? SimItems.itemFor(state) : from;
        Simulation sim = b.sim();
        String now = sim.world().state(c);
        boolean slabMerge = now != null && isSlabHalfBecomingDouble(now, state);
        boolean doubleSlab = BlockState.name(state).endsWith("_slab") && "double".equals(BlockState.property(state, "type"));
        int count = doubleSlab && !slabMerge ? 2 : 1;
        if (!b.creative() && b.items().count(item) < count) return b.refuse(SimReasons.MISSING_ITEM, "need " + count + " " + item + " to place");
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
        if (sim.rules() instanceof ReachRules && !DoorHinge.possible(sim.reachWorld(), c, state)) {
            return b.refuse(SimReasons.STATE_UNREACHABLE, "the blocks beside " + c.text() + " put the hinge on the other side");
        }
        if (sim.rules() instanceof ReachRules && !Dials.fresh(state).equals(state)) {
            return b.refuse(SimReasons.STATE_UNREACHABLE, "it is set once it stands: " + state);
        }
        if (Tending.unmade(state)) return b.refuse(SimReasons.STATE_UNREACHABLE, "no click makes " + state);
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
        state = Buckets.placedInto(now, parsed).toString();
        sim.world().set(c, state);
        if (BlockState.name(state).endsWith("shulker_box")) {
            SimInventory box = sim.world().container(c).orElseThrow();
            com.vulpine.mcb.core.item.BoxedItems.in(item).forEach(box::add);
        }
        if (other != null) {
            sim.world().set(other, (other.y() == c.y() ? parsed.with("part", "head") : parsed.with("half", "upper")).toString());
        }
        Tending.joined(sim.world(), c, state);
        if (!b.creative()) b.items().remove(item, count); // creative blocks are free
        Leads.golem(sim, c);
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

    /** The cell that empties with this one when its block is broken: the other half of a door, a tall flower or a bed. */
    static Cell partner(String state, Cell c) {
        BlockState there = BlockState.parse(state);
        if ("upper".equals(there.property("half"))) return c.offset(0, -1, 0);
        if (!"head".equals(there.property("part"))) return otherHalf(there, c);
        Cell ahead = otherHalf(there.with("part", "foot"), c);
        return new Cell(2 * c.x() - ahead.x(), c.y(), 2 * c.z() - ahead.z());
    }

    static ActionHandle use(SimBody b, Cell c, String requestedItem) {
        String item = requestedItem == null ? null : ItemIds.namespaced(requestedItem);
        boolean strikes = Tend.FLINT.equals(item) && BlockState.isAir(b.sim().world().state(c));
        String why = strikes ? null : reach(b, c, Goal.Purpose.USE);
        if (why != null) return b.refuse(why, "cannot use " + c.text());
        if (item != null && !b.creative() && b.items().count(item) < 1) return b.refuse(SimReasons.MISSING_ITEM, "no " + item + " to use");
        if (strikes) return Tending.strike(b, c);
        if (Buckets.isBucket(item)) return Buckets.use(b, c, item, BodyOps::hasSupportFace);
        SimWorld world = b.sim().world();
        String state = world.state(c);
        if (ItemIds.FLOWER_POT.equals(state) && item != null) {
            String potted = "minecraft:potted_" + Blocks.bare(item);
            if (BlockFacts.vanilla().has(potted)) {
                world.set(c, potted);
                if (!b.creative()) b.items().remove(item, 1);
                return b.completed("planted " + item + " at " + c.text());
            }
        }
        String turned = state == null ? null : Dials.turned(BlockState.parse(state), item);
        if (turned != null) {
            world.set(c, turned);
            return b.completed("set " + turned + " at " + c.text());
        }
        if (state != null && isOpenable(BlockState.name(state))) {
            toggle(world, c, swung(BlockState.parse(state), c, ReachCheck.eye(b.pose())));
            return b.completed("toggled " + BlockState.name(state) + " at " + c.text());
        }
        if (item != null && state != null) {
            Optional<ActionHandle> tended = Tending.use(b, c, state, item);
            if (tended.isPresent()) return tended.get();
        }
        if (item != null) return b.completed("used " + item + " on " + c.text() + ": what it does is not modelled, nothing changes");
        return b.refuse(SimReasons.NOT_USABLE, (state == null ? "unloaded" : state) + " cannot be used by hand");
    }

    /** Throws whole stacks or parts of them from the eyes toward the middle of a cell, or nothing. */
    static ActionHandle drop(SimBody b, Map<String, Integer> requested, Cell toward) {
        var items = positive(requested);
        for (var e : items.entrySet()) {
            if (b.items().count(e.getKey()) < e.getValue()) return b.refuse(SimReasons.MISSING_ITEM, "holds too few " + e.getKey());
        }
        SimWorld world = b.sim().world();
        if (world.dropMode() == SimWorld.DropMode.DIRECT) return b.refuse(SimReasons.NOT_SIMULATED, "items do not lie in this world");
        Vec eye = ReachCheck.eye(b.pose());
        double dx = toward.x() + .5 - eye.x(), dy = toward.y() + .5 - eye.y(), dz = toward.z() + .5 - eye.z();
        double yaw = Math.toDegrees(Math.atan2(-dx, dz)), pitch = Math.toDegrees(-Math.atan2(dy, Math.hypot(dx, dz)));
        items.forEach((item, n) -> b.items().take(item, n)
            .forEach(stack -> world.thrown(new double[]{eye.x(), eye.y(), eye.z()}, yaw, pitch, stack)));
        return b.completed("threw " + items);
    }

    static ActionHandle container(SimBody b, Cell c, ContainerOp op, Map<String, Integer> requested) {
        SimInventory chest = b.sim().world().box(c);
        if (chest == null || !BoxSlots.alike(b.sim().world().state(c))) return b.refuse(SimReasons.NOT_A_CONTAINER, "no container at " + c.text());
        String why = reach(b, c, Goal.Purpose.USE);
        if (why != null) return b.refuse(why, "cannot reach the container at " + c.text());
        if (blocked(b.sim(), c)) return b.refuse(SimReasons.CANNOT_OPEN, "the chest is blocked at " + c.text());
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

    /** A chest whose lid, or its other half's, has a full block on it. */
    private static boolean blocked(Simulation sim, Cell c) {
        if (!BlockState.name(sim.world().state(c)).endsWith("chest")) return false;
        var blocks = sim.terrain().blocks();
        String above = sim.world().state(c.offset(0, 1, 0));
        return above != null && blocks.fullCube(above) || BoxSlots.otherHalf(c, sim.world()::state)
            .map(other -> sim.world().state(other.offset(0, 1, 0)))
            .filter(blocks::fullCube)
            .isPresent();
    }

    static ActionHandle fill(SimBody b, Cell c, List<SlotItem> slots) {
        SimInventory box = b.sim().world().box(c);
        if (box == null || slots.stream().anyMatch(s -> s.slot() >= box.slots())) {
            return b.refuse(SimReasons.NOT_A_CONTAINER, "no such slot at " + c.text());
        }
        String why = reach(b, c, Goal.Purpose.USE);
        if (why != null) return b.refuse(why, "cannot reach the slots at " + c.text());
        if (blocked(b.sim(), c)) return b.refuse(SimReasons.CANNOT_OPEN, "the chest is blocked at " + c.text());
        String failure = null;
        for (SlotItem s : slots) {
            // a shelf's slot takes a click on its own part of the front, seen or not
            String no = b.reach(c, Goal.Purpose.FILL, String.valueOf(s.slot()));
            if (no == null) no = b.items().bring(s, box, b.creative());
            if (failure == null) failure = no;
        }
        b.sim().world().furnace(c).ifPresent(f -> f.hold(box));
        b.sim().world().showBooks(c);
        ActionHandle action = new ActionHandle();
        if (failure != null) b.sim().metrics().failed(b.id(), failure);
        action.filled(failure, "filled " + slots.size() + " slots at " + c.text(), box.bySlot());
        return action;
    }

    static ActionHandle write(SimBody b, Cell c, boolean front, SignText text) {
        SimWorld world = b.sim().world();
        String state = world.state(c);
        if (state == null || !BlockState.name(state).endsWith("_sign")) return b.refuse(SimReasons.NOT_A_SIGN, "no sign at " + c.text());
        String why = reach(b, c, text == null ? Goal.Purpose.USE : front ? Goal.Purpose.USE_FRONT : Goal.Purpose.USE_BACK);
        if (why != null) return b.refuse(why, "cannot reach that side of the sign at " + c.text());
        String failure = text == null ? null : write(b, world, c, front, text);
        ActionHandle action = new ActionHandle();
        if (failure != null) b.sim().metrics().failed(b.id(), failure);
        action.wrote(failure, "sign at " + c.text(), world.sign(c));
        return action;
    }

    /** The words, then dye and ink on them, then the wax that ends it: the reason it stopped short, or null. */
    private static String write(SimBody b, SimWorld world, Cell c, boolean front, SignText text) {
        SignText now = world.sign(c);
        SignText.Side wanted = text.side(front), is = now.side(front);
        if (!text.has(front, now)) {
            if (now.waxed()) return SimReasons.WAXED;
            String color = is == null ? "black" : is.color();
            boolean glow = is != null && is.glow();
            world.sign(c, now.with(front, new SignText.Side(wanted.lines(), color, glow)));
            if (!color.equals(wanted.color())) {
                if (!spend(b, "minecraft:" + wanted.color() + "_dye")) return SimReasons.MISSING_ITEM;
                world.sign(c, now.with(front, new SignText.Side(wanted.lines(), wanted.color(), glow)));
            }
            if (glow != wanted.glow() && !spend(b, wanted.glow() ? "minecraft:glow_ink_sac" : "minecraft:ink_sac")) return SimReasons.MISSING_ITEM;
            world.sign(c, now.with(front, wanted));
        }
        if (text.in(world.sign(c)) || !text.has(!front, now)) return null;
        if (!spend(b, "minecraft:honeycomb")) return SimReasons.MISSING_ITEM;
        world.sign(c, world.sign(c).wax());
        return null;
    }

    /** Uses up one of the item; a creative body has it anyway. */
    private static boolean spend(SimBody b, String item) {
        return b.creative() || b.items().remove(item, 1);
    }

    static ActionHandle furnace(SimBody b, Cell c, FurnaceOrder order) {
        Optional<SimFurnace> found = b.sim().world().furnace(c);
        if (found.isEmpty()) return b.refuse(SimReasons.NOT_A_FURNACE, "no furnace at " + c.text());
        if (!within(b, c)) return b.refuse(SimReasons.OUT_OF_REACH, "cannot reach the furnace at " + c.text());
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
        int fitted = b.items().addShifted(output.item(), output.count());
        if (fitted == 0) return SimReasons.INVENTORY_FULL;
        furnace.take(fitted);
        return null;
    }

    static ActionHandle craft(SimBody b, String requested, int times, Cell table) {
        return craft(b, requested, times, table, Map.of());
    }

    static ActionHandle craft(SimBody b, String requested, int times, Cell table, Map<String, Integer> uses) {
        if (times < 1 || times > MAX_CRAFTS) return b.refuse(SimReasons.INVALID_TIMES, times + " x " + requested);
        Recipe recipe = RecipeTable.vanilla().get(ItemIds.namespaced(requested));
        if (recipe == null || !HAND_CRAFTED.contains(recipe.station())) {
            return b.refuse(SimReasons.UNKNOWN_RECIPE, "no crafting recipe " + requested);
        }
        if (recipe.station() == Recipe.Station.CRAFTING_TABLE) {
            String at = table == null ? null : b.sim().world().state(table);
            if (at == null || !BlockState.name(at).equals(ItemIds.CRAFTING_TABLE)) {
                return b.refuse(SimReasons.NO_TABLE, recipe.output() + " needs a crafting table");
            }
            if (!within(b, table)) return b.refuse(SimReasons.OUT_OF_REACH, "cannot reach the table at " + table.text());
        }
        Map<String, Integer> budget = null;
        if (uses != null && !uses.isEmpty()) {
            budget = new TreeMap<>();
            for (var e : uses.entrySet()) {
                if (e.getValue() > 0) budget.merge(ItemIds.namespaced(e.getKey()), e.getValue(), Integer::sum);
            }
        }
        int crafted = 0;
        String stop = null;
        while (crafted < times && (stop = craftOnce(b.items(), recipe, budget)) == null) crafted++;
        if (crafted == 0) return b.refuse(stop, "cannot make " + recipe.output());
        return b.completed("crafted_items=" + crafted * recipe.count() + (stop == null ? "" : " " + stop));
    }

    /** Takes the ingredients and shift-clicks what they make into the bag; why not, or null. */
    private static String craftOnce(SimInventory items, Recipe recipe, Map<String, Integer> budget) {
        Map<String, Integer> held = items.contents();
        Map<String, Integer> have = held;
        if (budget != null) {
            Map<String, Integer> bounded = new TreeMap<>();
            budget.forEach((item, left) -> {
                if (left > 0) bounded.put(item, Math.min(left, held.getOrDefault(item, 0)));
            });
            have = bounded;
        }
        Map<String, Integer> take = recipe.consume(have, 1);
        if (take == null) return SimReasons.MISSING_INGREDIENTS;
        SimInventory trial = items.copy();
        take.forEach(trial::remove);
        if (trial.addShifted(recipe.output(), recipe.count()) < recipe.count()) return SimReasons.INVENTORY_FULL;
        take.forEach(items::remove);
        if (budget != null) take.forEach((item, n) -> budget.merge(item, -n, Integer::sum));
        items.addShifted(recipe.output(), recipe.count());
        return null;
    }

    /** As the game's menus ask it: the block is in reach of the eye, seen or not. */
    private static boolean within(SimBody b, Cell c) {
        Vec eye = ReachCheck.eye(b.pose());
        return new Aabb(c.x(), c.y(), c.z(), c.x() + 1, c.y() + 1, c.z() + 1).distance(eye.x(), eye.y(), eye.z()) <= b.sim().costs().reach();
    }

    static ActionHandle equip(SimBody b, String requested) {
        String item = ItemIds.namespaced(requested);
        if (b.items().count(item) < 1) return b.refuse(SimReasons.MISSING_ITEM, "no " + item + " to hold");
        b.hold(item);
        return b.completed("holding " + item);
    }

    /** What a potion does, by its id: an instant change in health, or an effect for so many ticks. */
    private record Potion(String effect, int amplifier, int ticks, double heal) {
        static Potion timed(String effect, int amplifier, int ticks) { return new Potion(effect, amplifier, ticks, 0); }
        static Potion instant(double heal) { return new Potion(null, 0, 0, heal); }
    }

    private static final Map<String, Potion> POTIONS = Map.ofEntries(
        Map.entry("minecraft:healing", Potion.instant(4)), Map.entry("minecraft:strong_healing", Potion.instant(8)),
        Map.entry("minecraft:harming", Potion.instant(-6)), Map.entry("minecraft:strong_harming", Potion.instant(-12)),
        Map.entry("minecraft:regeneration", Potion.timed("minecraft:regeneration", 0, 900)),
        Map.entry("minecraft:long_regeneration", Potion.timed("minecraft:regeneration", 0, 1800)),
        Map.entry("minecraft:strong_regeneration", Potion.timed("minecraft:regeneration", 1, 450)),
        Map.entry("minecraft:swiftness", Potion.timed("minecraft:speed", 0, 3600)),
        Map.entry("minecraft:strong_swiftness", Potion.timed("minecraft:speed", 1, 1800)),
        Map.entry("minecraft:strength", Potion.timed("minecraft:strength", 0, 3600)),
        Map.entry("minecraft:strong_strength", Potion.timed("minecraft:strength", 1, 1800)),
        Map.entry("minecraft:fire_resistance", Potion.timed("minecraft:fire_resistance", 0, 3600)),
        Map.entry("minecraft:water_breathing", Potion.timed("minecraft:water_breathing", 0, 3600)),
        Map.entry("minecraft:night_vision", Potion.timed("minecraft:night_vision", 0, 3600)),
        Map.entry("minecraft:leaping", Potion.timed("minecraft:jump_boost", 0, 3600)),
        Map.entry("minecraft:slowness", Potion.timed("minecraft:slowness", 0, 1800)),
        Map.entry("minecraft:weakness", Potion.timed("minecraft:weakness", 0, 1800)));
    private static final String MILK = "minecraft:milk_bucket";
    private static final double SPLASH_REACH = 4;

    private static void apply(SimBody b, Potion potion) {
        if (potion.effect() == null) b.health().heal(potion.heal());
        else b.health().affect(new Vitals.Effect(potion.effect(), potion.amplifier(), potion.ticks()));
    }

    /** One potion of this id (namespaced; counted under that id) drunk, or milk, which clears every effect. */
    static ActionHandle drink(SimBody b, String requested) {
        boolean milk = requested.equals("milk") || ItemIds.namespaced(requested).equals(MILK);
        String held = milk ? MILK : ItemIds.namespaced(requested);
        Potion potion = milk ? null : POTIONS.get(held);
        if (!milk && potion == null) return b.refuse(SimReasons.NOT_USABLE, held);
        if (b.items().count(held) < 1) return b.refuse(SimReasons.MISSING_ITEM, "no " + held + " to drink");
        b.items().remove(held, 1);
        if (milk) {
            b.items().add("minecraft:bucket", 1);
            b.health().clearEffects();
        } else {
            apply(b, potion);
        }
        return b.completed("drank " + held);
    }

    /**
     * One potion of this id thrown. It lands as a splash on whoever is within {@link #SPLASH_REACH} of the cloud; only
     * the body can be there (nothing else carries effects in the sim), so it takes the effect when the target is its feet
     * or a point near them.
     */
    static ActionHandle throwPotion(SimBody b, String requested, String item, ThrowAt target) {
        String held = ItemIds.namespaced(requested);
        Potion potion = POTIONS.get(held);
        String kind = ItemIds.namespaced(item);
        if (potion == null || !kind.equals("minecraft:splash_potion") && !kind.equals("minecraft:lingering_potion")) {
            return b.refuse(SimReasons.NOT_USABLE, held + " as " + kind);
        }
        if (b.items().count(held) < 1) return b.refuse(SimReasons.MISSING_ITEM, "no " + held + " to throw");
        b.items().remove(held, 1);
        var feet = b.feet();
        boolean near = switch (target.kind()) {
            case SELF -> true;
            case ENTITY -> false;
            case POINT -> Math.sqrt(Math.pow(target.x() - (feet.x() + .5), 2) + Math.pow(target.y() - feet.y(), 2)
                + Math.pow(target.z() - (feet.z() + .5), 2)) <= SPLASH_REACH;
        };
        if (near) apply(b, potion);
        return b.completed("threw " + held);
    }

    /** No hostile is simulated, so there is nothing to run from. */
    static ActionHandle escape(SimBody b) {
        return b.completed("clear");
    }

    private static final List<String> TIERS = List.of("leather", "golden", "chainmail", "copper", "iron", "diamond", "netherite");
    private static final List<String> PIECES = List.of("helmet", "chestplate", "leggings", "boots");

    /** Puts the best carried piece in each free armor place, and a shield in an empty offhand; the rest stays carried. */
    static ActionHandle wear(SimBody b) {
        var put = new ArrayList<String>();
        for (String piece : PIECES) {
            if (b.worn().containsKey(piece)) continue;
            String best = null;
            int rank = -1;
            for (String item : b.items().contents().keySet()) {
                if (!item.startsWith("minecraft:") || !item.endsWith("_" + piece)) continue;
                int tier = TIERS.indexOf(item.substring("minecraft:".length(), item.length() - piece.length() - 1));
                if (tier > rank) {
                    rank = tier;
                    best = item;
                }
            }
            if (best == null) continue;
            b.items().remove(best, 1);
            b.worn().put(piece, best);
            put.add(best);
        }
        if (b.items().offhand() == null && b.items().count("minecraft:shield") > 0) {
            b.items().remove("minecraft:shield", 1);
            b.items().putOffhand("minecraft:shield", 1);
            put.add("minecraft:shield");
        }
        return b.completed(put.isEmpty() ? "nothing to put on" : "put on " + String.join(", ", put));
    }

    private static String reach(SimBody b, Cell target, Goal.Purpose purpose) {
        return b.reach(target, purpose, null);
    }

    private static final int MAX_CRAFTS = 256;
    private static final double ENTITY_REACH = 3;
    private static final String SHEARS = "minecraft:shears";

    /** Why the body may not fight this, or null: only animals and mobs are fought here. */
    static String mayFight(SimBody b, String id) {
        if (id == null || b.sim().creature(id) != null) return null;
        boolean player = b.sim().bodies().stream().anyMatch(o -> o.id().equals(id)) || b.sim().humans().stream().anyMatch(h -> h.id().equals(id));
        return player ? SimReasons.NOT_ALLOWED : SimReasons.NOT_FOUND;
    }

    /** An egg on the floor of the spot, and then what is used on the animal. */
    static ActionHandle hatch(SimBody b, Animal want, Cell spot) {
        ReachWorld world = b.sim().reachWorld();
        String why = b.reach(Pen.mount(world, spot), Goal.Purpose.PLACE, "minecraft:stone");
        if (why != null) return b.refuse(why, "cannot reach the floor at " + spot.text());
        if (!b.creative() && !b.items().remove(want.egg(), 1)) return b.refuse(SimReasons.MISSING_ITEM, want.egg());
        SimAnimal animal = b.sim().hatched(want.type(), spot);
        if (want.item() != null) animal.treated(want.item());
        return b.completed("hatched " + want.type() + " at " + spot.text());
    }

    static ActionHandle useEntity(SimBody b, String id, String requested) {
        SimAnimal animal = b.sim().animal(id);
        if (animal == null) return b.refuse(SimReasons.NOT_FOUND, id);
        String no = touches(b, animal);
        if (no != null) return b.refuse(no, id);
        if (animal.holder() == b) {
            animal.lead(null);
            b.sim().world().drop(animal.feet(), Map.of(Animal.LEAD, 1), b.items());
            return b.completed("took the lead off " + id);
        }
        if (requested == null) return b.refuse(SimReasons.NO_EFFECT, "a bare hand on " + id);
        String item = ItemIds.namespaced(requested);
        if (b.items().count(item) == 0) return b.refuse(SimReasons.MISSING_ITEM, item);
        b.hold(item);
        if (Leads.used(b, animal, item)) {
            b.items().remove(item, 1);
            return b.completed("used " + item + " on " + id);
        }
        Map<String, Integer> given = animal.use(item);
        if (given.isEmpty()) return b.refuse(SimReasons.NO_EFFECT, item + " on " + id);
        if (item.equals(SHEARS)) {
            b.items().wear(item);
            b.sim().world().drop(animal.feet().offset(0, 1, 0), given, b.items());
        } else {
            b.items().remove(item, 1);
            given.forEach(b.items()::add);
        }
        return b.completed("used " + item + " on " + id);
    }

    /** Why the body cannot strike or use the animal from here, or null. */
    static String touches(SimBody b, SimCreature animal) {
        Vec eye = ReachCheck.eye(b.pose());
        if (animal.box().distance(eye.x(), eye.y(), eye.z()) > ENTITY_REACH) return SimReasons.OUT_OF_REACH;
        return b.sim().reachWorld().look(eye, animal.eye(), false) == null ? null : SimReasons.NO_LINE_OF_SIGHT;
    }

    /** A blow at the block meets nobody on the way: at its nearest visible point, else at some other one. */
    static boolean clearBlow(SimBody b, Cell target) {
        Vec eye = ReachCheck.eye(b.pose());
        List<Entity> near = b.sim().entitiesNear(b.id(), eye.x(), eye.y(), eye.z(), b.sim().costs().reach() + 2);
        if (near.isEmpty()) return true;
        var world = b.sim().reachWorld();
        Vec hit = new ReachCheck(world).breakFrom(eye, target).hit();
        if (hit == null || clear(near, eye, hit)) return true;
        for (int[] face : FACES) {
            for (double u = .1; u < 1; u += .2) for (double v = .1; v < 1; v += .2) {
                Vec point = point(target, face, u, v);
                var seen = world.look(eye, beyond(eye, point), false);
                if (seen != null && seen.cell().equals(target) && eye.distance(seen.point()) <= ReachCheck.REACH && clear(near, eye, seen.point())) return true;
            }
        }
        return false;
    }

    private static Vec point(Cell c, int[] face, double u, double v) {
        double x = face[0] == 0 ? u : (face[0] + 1) / 2.0;
        double y = face[1] == 0 ? face[0] == 0 ? v : u : (face[1] + 1) / 2.0;
        double z = face[2] == 0 ? v : (face[2] + 1) / 2.0;
        return new Vec(c.x() + x, c.y() + y, c.z() + z);
    }

    private static Vec beyond(Vec from, Vec to) {
        return to.add((to.x() - from.x()) * .01, (to.y() - from.y()) * .01, (to.z() - from.z()) * .01);
    }

    private static boolean clear(List<Entity> near, Vec eye, Vec hit) {
        return near.stream().noneMatch(e -> Aabb.at(e.x(), e.y(), e.z(), e.width(), e.height())
            .crosses(eye.x(), eye.y(), eye.z(), hit.x(), hit.y(), hit.z()));
    }

    /** A leap's bucket on the cell under the body: no eye check, the look has met the cell already. */
    static boolean bucket(SimBody body, Cell cell, String item) {
        return Buckets.exchange(body, cell, item);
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
            if (s != null && (BlockState.name(s).endsWith("_sign") || !Blocks.isFluid(BlockState.name(s)) && !sim.rules().passable(sim.world(), n))) return true;
        }
        return false;
    }

    private static boolean isOpenable(String name) {
        String b = Blocks.bare(name);
        return b.endsWith("_door") || b.endsWith("_trapdoor") || b.endsWith("_fence_gate");
    }

    /** A gate opened from the side it faces turns round to swing away from who opens it (FenceGateBlock). */
    private static String swung(BlockState gate, Cell c, Vec eye) {
        Face facing = Face.of(gate.property("facing"));
        if (!gate.name().endsWith("_fence_gate") || !"false".equals(gate.property("open")) || facing == null) return gate.toString();
        double x = c.x() + .5 - eye.x(), z = c.z() + .5 - eye.z();
        Face looks = Math.abs(x) > Math.abs(z) ? x > 0 ? Face.EAST : Face.WEST : z > 0 ? Face.SOUTH : Face.NORTH;
        return looks == facing.opposite() ? gate.with("facing", looks.id()).toString() : gate.toString();
    }

    /** Flips {@code open}, and a door's other half follows; of a button or lever {@code powered}. */
    static void toggle(SimWorld world, Cell c) {
        String state = world.state(c);
        if (state == null) return;
        String powered = BlockState.property(state, "powered");
        if (DoorSwitches.ironDoor(state) || isOpenable(BlockState.name(state))) toggle(world, c, state);
        else if (powered != null) world.set(c, BlockState.parse(state).with("powered", String.valueOf(powered.equals("false"))).toString());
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
        Map<String, Integer> out = new TreeMap<>();
        requested.forEach((item, n) -> {
            if (n > 0) out.merge(ItemIds.namespaced(item), n, Math::addExact);
        });
        return out;
    }

}
