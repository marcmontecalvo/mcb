package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.reach.drops.Strays;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.reach.Spots;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;

/** Carries out what it is asked on the rig: walks in a straight line, everything else takes a few ticks. */
final class ActingBody implements Body {
    private static final double SPEED = 0.22;
    private static final double REACH = 4.5;
    private static final Map<String, String> LEAVES = Map.of("minecraft:stone", "minecraft:cobblestone",
        "minecraft:iron_ore", "minecraft:raw_iron", "minecraft:coal_ore", "minecraft:coal");

    private final String id;
    private final GatherRig rig;
    private final Map<String, Integer> items = new LinkedHashMap<>();
    /** Every request, as {@code op target}. */
    final List<String> log = new ArrayList<>();
    /** The tool each break was asked with, in order; null where the body was left to pick. */
    final List<String> brokeWith = new ArrayList<>();
    /** What it was told to use on a block, one per use. */
    final List<String> usedWith = new ArrayList<>();
    /** Every fight it was ordered to. */
    final List<FightOrder> fights = new ArrayList<>();
    final Set<Cell> unreachable = new HashSet<>();
    /** The first walk to this cell ends with this reason (another body in the way, ...); the next one goes through. */
    final Map<Cell, String> hindered = new HashMap<>();
    /** The next walks, whatever they go to, end with these reasons, in order; the one after goes through. */
    final java.util.ArrayDeque<String> hinderNext = new java.util.ArrayDeque<>();
    /** Every walk, whatever it goes to, ends with this reason, for as long as it is set. */
    String hinderAlways;
    /** The next container requests are refused with these reasons, in order (no_line_of_sight, ...), before any works. */
    final java.util.ArrayDeque<String> refusals = new java.util.ArrayDeque<>();
    final Set<String> escapes = new HashSet<>();
    final Map<String, String> breakFails = new HashMap<>();
    int breakTicks = 5;
    /** How long a craft takes before its result lands. */
    int craftTicks = 1;
    int planTicks;
    /** While it stands still for planTicks it gets a block out of its way this often; 0 for never. */
    int digTicks;
    int maxSlots = 36;
    Vitals vitals = Vitals.FULL;
    /** Breaks throw the item this far along x, to the ground, instead of into the inventory. */
    Integer throwDrops;
    private Drop thrown;
    /** Thrown items have not landed yet. */
    boolean falling;
    boolean regrow;
    double chase;
    private double x;
    private double y = 64;
    private double z;
    private ActionHandle running;
    private BooleanSupplier step;
    private int nextDrop;

    ActingBody(String id, GatherRig rig, double x, double z) {
        this.id = id;
        this.rig = rig;
        this.x = x + 0.5;
        this.z = z + 0.5;
    }

    ActingBody give(String item, int n) {
        items.merge(item, n, Integer::sum);
        items.remove(item, 0);
        return this;
    }

    int count(String item) { return items.getOrDefault(item, 0); }
    long asked(String prefix) { return log.stream().filter(line -> line.startsWith(prefix)).count(); }

    void tick() {
        if (thrown != null && rig.drops.removeIf(d -> d.uuid().equals(thrown.uuid()))) rig.drops.add(thrown);
        thrown = null;
        if (!busy()) return;
        if (step.getAsBoolean() && busy()) running.done("");
    }

    @Override public String id() { return id; }
    @Override public Pose pose() { return new Pose(x, y, z, 0, 0, true); }
    @Override public boolean inWater() { return false; }
    @Override public Vitals vitals() { return vitals; }
    @Override public boolean busy() { return running != null && running.status() == Action.Status.RUNNING; }
    @Override public Inventory inventory() { return new Inventory(items, Math.max(0, maxSlots - slots(items))); }

    private int slots(Map<String, Integer> counts) { return rig.pack.items().slots(counts); }

    private boolean fits(String item, int n) {
        var after = new LinkedHashMap<>(items);
        after.merge(item, n, Integer::sum);
        return slots(after) <= maxSlots;
    }

    @Override
    public Action goTo(Goal goal, WalkRules rules) {
        Cell named = switch (goal) {
            case Goal.Reach reach -> reach.target();
            case Goal.ReachAny any -> nearest(any);
            case Goal.Near near -> near.centre();
            case Goal.StandOn stand -> stand.cells().stream()
                .min(Comparator.comparingLong((Cell c) -> c.distanceSquared(pose().cell())).thenComparing(c -> c)).orElseThrow();
        };
        if (named == null) {
            log.add("goTo nothing");
            var over = new ActionHandle();
            over.done("");
            return over;
        }
        if (hinderAlways != null) {
            log.add("goTo " + named.text());
            return ActionHandle.failed(hinderAlways, "");
        }
        if (!hinderNext.isEmpty()) {
            log.add("goTo " + named.text());
            return ActionHandle.failed(hinderNext.poll(), "");
        }
        if (unreachable.contains(named)) {
            log.add("goTo " + named.text());
            return ActionHandle.failed("unreachable", "");
        }
        if (hindered.containsKey(named)) {
            log.add("goTo " + named.text());
            return ActionHandle.failed(hindered.remove(named), "");
        }
        Cell to = named;
        if (goal instanceof Goal.Reach reach) {
            int side = named.x() > Math.floor(x) ? -1 : 1;
            // The stance beside the target on the near side, else the far side, else along z, as the goal allows.
            to = java.util.stream.Stream.of(named.offset(side, 0, 0), named.offset(-side, 0, 0), named.offset(0, 0, -1),
                    named.offset(0, 0, 1))
                .filter(s -> !reach.avoid().contains(s)).findFirst().orElse(named.offset(side, 0, 0));
        } else if (goal instanceof Goal.ReachAny) {
            to = named.offset(named.x() > Math.floor(x) ? -1 : 1, 0, 0);
        }
        Cell stance = to;
        int[] planning = {planTicks};
        return start("goTo " + named.text(), () -> {
            if (planning[0]-- > 0) {
                if (digTicks > 0 && planning[0] % digTicks == 0) running.advance();
                return false;
            }
            double dx = stance.x() + 0.5 - x, dz = stance.z() + 0.5 - z, left = Math.hypot(dx, dz);
            if (left > SPEED) {
                x += dx / left * SPEED;
                z += dz / left * SPEED;
                return false;
            }
            if (Math.abs(stance.y() - y) > SPEED) {
                y += Math.signum(stance.y() - y) * SPEED;
                return false;
            }
            x = stance.x() + 0.5;
            y = stance.y();
            z = stance.z() + 0.5;
            return true;
        });
    }

    /** The nearest target that is still there and can be reached, else one that cannot; null when all are gone. */
    private Cell nearest(Goal.ReachAny goal) {
        var there = goal.targets().stream().filter(c -> !BlockState.isAir(rig.world.state(c)))
            .sorted(Comparator.comparingLong(pose().cell()::distanceSquared)).toList();
        return there.stream().filter(c -> !unreachable.contains(c)).findFirst()
            .orElse(there.isEmpty() ? null : there.getFirst());
    }

    @Override
    public Action breakBlock(Cell c, String tool) {
        String what = "break " + c.text();
        brokeWith.add(tool);
        // What a break reaches is the rule gather itself asks, so the two never disagree.
        if (new Spots(ReachFixtures.world(rig.world)).served(pose(), Goal.reachToBreak(c)).isEmpty()) return refuse(what, "out_of_reach");
        if (breakFails.containsKey(BlockState.name(rig.world.state(c)))) {
            return refuse(what, breakFails.get(BlockState.name(rig.world.state(c))));
        }
        return start(what, after(breakTicks, () -> {
            String state = rig.world.state(c);
            String block = BlockState.name(state);
            if (!regrow) rig.world.set(c, "minecraft:air");
            rig.chests.remove(c);
            String item = LEAVES.getOrDefault(block, block);
            if (regrow) return;
            if (throwDrops != null) {
                var drop = new Drop(id + nextDrop++, item, 1, c.x() + 0.5, c.y(), c.z() + 0.5, false);
                rig.drops.add(drop);
                thrown = new Drop(drop.uuid(), item, 1, c.x() + 0.5 + throwDrops, Math.min(c.y(), 64), c.z() + 0.5, !falling);
            }
            else if (fits(item, 1)) give(item, 1);
            else rig.drops.add(new Drop(id + nextDrop++, item, 1, c.x() + 0.5, c.y(), c.z() + 0.5));
        }));
    }

    @Override
    public Action placeBlock(Cell c, String state) {
        String what = "place " + state + " " + c.text();
        if (far(c)) return refuse(what, "out_of_reach");
        return start(what, after(1, () -> {
            if (count(state) == 0) {
                running.fail("missing_item", state);
                return;
            }
            give(state, -1);
            rig.world.set(c, state);
            if (state.equals(GatherRig.CHEST)) rig.chests.put(c, new LinkedHashMap<>());
            if (state.equals(GatherRig.FURNACE)) rig.furnaces.put(c, new GatherRig.Furnace());
        }));
    }

    @Override
    public Action useBlock(Cell c, String item) {
        usedWith.add(item);
        return start("use " + c.text(), after(1, () ->
            rig.world.set(c, rig.world.state(c).replace("minecraft:", "minecraft:stripped_"))));
    }

    @Override
    public Action container(Cell c, ContainerOp op, Map<String, Integer> moved) {
        String what = "container " + op + " " + c.text() + " " + moved;
        if (far(c)) return refuse(what, "out_of_reach");
        if (!refusals.isEmpty()) return refuse(what, refusals.poll());
        // A chest with anything on its lid will not open, as the body's will not.
        if (rig.chests.containsKey(c) && !BlockState.isAir(rig.world.state(c.offset(0, 1, 0)))) return refuse(what, "cannot_open");
        return start(what, after(1, () -> {
            var box = rig.chests.get(c);
            if (box == null) {
                running.fail("not_a_container", "");
                return;
            }
            int sign = op == ContainerOp.PEEK ? 0 : op == ContainerOp.DEPOSIT ? 1 : -1;
            var after = new LinkedHashMap<>(box);
            moved.forEach((item, n) -> after.merge(item, sign * n, Integer::sum));
            // As the server's body says it: a chest short of what is asked, or with no room for it.
            if (after.values().stream().anyMatch(n -> n < 0)) {
                running.fail("missing_item", "");
                return;
            }
            if (slots(after) > BoxSlots.of(rig.world.state(c))) {
                running.fail("container_full", "");
                return;
            }
            moved.forEach((item, n) -> give(item, -sign * n));
            after.values().removeIf(n -> n == 0);
            rig.chests.put(c, after);
            running.done("", after);
        }));
    }

    @Override
    public Action furnace(Cell c, FurnaceOrder order) {
        String what = "furnace " + order.kind() + " " + c.text();
        if (far(c)) return refuse(what, "out_of_reach");
        return start(what, after(1, () -> {
            var f = rig.furnaces.get(c);
            if (f == null) {
                running.fail("not_a_furnace", "");
                return;
            }
            int done = f.inputs == 0 || f.fuels == 0 ? 0 : (int) Math.min(f.inputs, (rig.now - f.started) / 200);
            if (done > 0) {
                f.output = GatherRig.IRON;
                f.outputs += done;
                f.inputs -= done;
                f.started += 200L * done;
            }
            switch (order.kind()) {
                case LOAD -> {
                    give(order.item(), -order.count());
                    f.input = order.item();
                    f.inputs += order.count();
                    f.started = rig.now;
                }
                case FUEL -> {
                    give(order.item(), -order.count());
                    f.fuel = order.item();
                    f.fuels += order.count();
                }
                case TAKE -> {
                    if (f.outputs > 0 && fits(f.output, f.outputs)) {
                        give(f.output, f.outputs);
                        f.outputs = 0;
                    }
                }
                case PEEK -> { }
            }
            running.done("", new FurnaceState(slot(f.input, f.inputs), slot(f.fuel, f.fuels), slot(f.output, f.outputs),
                f.inputs > 0 && f.fuels > 0, 0));
        }));
    }

    private static FurnaceState.Slot slot(String item, int n) {
        return n == 0 ? FurnaceState.Slot.EMPTY : FurnaceState.Slot.of(item, n);
    }

    @Override
    public Action craft(String recipe, int times, Cell table) {
        return craft(recipe, times, table, Map.of());
    }

    @Override
    public Action craft(String recipe, int times, Cell table, Map<String, Integer> uses) {
        return start("craft " + recipe, after(craftTicks, () -> {
            var known = rig.pack.recipes().get(recipe);
            Map<String, Integer> have = items;
            if (uses != null && !uses.isEmpty()) {
                Map<String, Integer> allowed = new HashMap<>();
                uses.forEach((item, n) -> allowed.put(item, Math.min(items.getOrDefault(item, 0), n)));
                have = allowed;
            }
            var used = known.consume(have, times);
            if (used == null) {
                running.fail("missing_item", "");
                return;
            }
            used.forEach((item, n) -> give(item, -n));
            give(known.output(), known.count() * times);
        }));
    }

    @Override public Action equip(String item) { return start("equip " + item, () -> true); }

    @Override
    public Action fight(FightOrder order) {
        fights.add(order);
        return start("fight " + order.entity(), after(10, () -> {
            var target = rig.living.stream().filter(e -> e.uuid().equals(order.entity())).findFirst().orElse(null);
            if (target == null || escapes.contains(order.entity())) {
                running.done("", new FightReport(0, false, null));
                return;
            }
            rig.living.remove(target);
            x += chase;
            double at = target.x() + chase;
            rig.drops.add(new Drop("beef-" + id + nextDrop++, GatherRig.BEEF, 2, at + 2, target.y(), target.z()));
            running.done("", new FightReport(1, true, new FightReport.At(at, target.y(), target.z())));
        }));
    }

    @Override
    public Action drop(Map<String, Integer> thrown, Cell toward) {
        return start("drop " + new TreeMap<>(thrown) + " " + toward.text(), () -> {
            thrown.forEach((item, n) -> give(item, -n));
            return true;
        });
    }

    @Override public Action useEntity(String entity, String item) { return start("useEntity " + entity, () -> true); }

    @Override
    public Action eat(String item) {
        return start("eat " + item, after(5, () -> {
            give(item, -1);
            vitals = new Vitals(vitals.health(), 20, Math.min(20, vitals.food() + rig.pack.items().nutrition(item)), 5);
        }));
    }

    @Override public Action drink(String potion) { return start("drink " + potion, () -> true); }

    @Override
    public Action throwPotion(String potion, String item, com.vulpine.mcb.core.body.ThrowAt target) { return start("throwPotion " + potion, () -> true); }

    @Override public Action escape(com.vulpine.mcb.core.body.EscapeOrder order) { return start("escape", () -> true); }

    @Override public Action wear() { return start("wear", () -> true); }

    @Override public void cancel() { if (busy()) running.fail("cancelled", ""); }

    private boolean far(Cell c) {
        return Math.sqrt(Math.pow(c.x() + 0.5 - x, 2) + Math.pow(c.y() - y, 2) + Math.pow(c.z() + 0.5 - z, 2)) > REACH;
    }

    private Action refuse(String what, String why) {
        log.add(what);
        return ActionHandle.failed(why, "");
    }

    private Action start(String what, BooleanSupplier advance) {
        if (busy()) return ActionHandle.failed("busy", "");
        log.add(what);
        running = new ActionHandle();
        step = () -> {
            boolean over = advance.getAsBoolean();
            pickUp();
            return over;
        };
        return running;
    }

    private static BooleanSupplier after(int ticks, Runnable act) {
        int[] left = {ticks};
        return () -> {
            if (--left[0] > 0) return false;
            act.run();
            return true;
        };
    }

    private void pickUp() {
        rig.drops.removeIf(d -> {
            if (!DropWatch.inRange(d, pose()) || !fits(d.item(), d.count())) return false;
            give(d.item(), d.count());
            return true;
        });
    }
}
