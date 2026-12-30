package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.EscapeOrder;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FlySpeed;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.ThrowAt;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.nav.GoToAction;
import com.vulpine.mcb.core.nav.NavFacts;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.sim.physics.Aabb;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * A simulated bot body, created by {@link Simulation#addBody}. One action at a time; a request
 * while busy returns an already FAILED handle ({@code busy}). Place, use, container, furnace, craft
 * and equip settle inside the call (the measured cost is 0 ticks); walking, breaking and eating
 * advance in {@link Simulation#step()}. Failure reasons are {@link SimReasons}.
 *
 * <p>Timing: a break of N ticks started in tick t is ticked in phase 4 of t, t+1, ... t+N-1 and
 * settles in the last of those, so a job that started it in phase 3 of t sees DONE at t+N. A walk
 * that arrives in phase 4 of tick t is seen at t+1; one that is already on its goal settles in
 * phase 4 of the tick it was requested (or of the next step when requested between steps).
 * Cancelling releases the motor controls and the body settles where its motion takes it.
 */
public final class SimBody implements Body {
    /** What a body was doing on a tick, for {@link Metrics}. */
    enum Activity { WALKING, BLOCKED, ACTING, IDLE }

    private enum Op {
        GO_TO("goTo"), BREAK("breakBlock"), EAT("eat"), FIGHT("fight");

        private final String text;

        Op(String text) {
            this.text = text;
        }
    }

    /** BreakTask: ticks a dig may take, and ticks something may stand before the block. */
    private static final int DIG_TIMEOUT = 400, ENTITY_WAIT = 20;
    private static final double BREAK_EXHAUSTION = .005;

    private final Simulation sim;
    private final String id;
    private final SimInventory items;
    private final BodyHealth health = new BodyHealth();
    private final Map<String, String> worn = new java.util.TreeMap<>();
    private final BodyTravel travel;
    private String held;
    private Op op;
    private ActionHandle handle;
    private Action walk;
    private Flight flight;
    private boolean creative;
    private Cell breakCell;
    private String breakTool;
    private String breakState;
    private double dug;
    private int digTicks;
    private int blockedTicks;
    private SimFight fight;
    private String eatItem;
    private ActionHandle meal;
    private int eatTicksLeft;
    private long walkTick = -1;
    private long blockedTick = -1;
    private long actTick = -1;
    private long instantTick = -1;

    SimBody(Simulation sim, String id, Cell feet, SimInventory inventory) {
        this.sim = sim;
        this.id = id;
        this.items = inventory;
        this.travel = new BodyTravel(this, feet, health);
    }

    @Override public String id() { return id; }

    @Override
    public Pose pose() { return travel.pose(); }

    @Override public boolean aloft() { return travel.aloft(); }
    @Override public boolean inWater() { return travel.physics().inWater(); }

    /** The cell the feet are currently in. */
    public Cell feet() { return pose().cell(); }

    @Override
    public Inventory inventory() {
        Inventory bag = items.snapshot();
        if (riptide == 0) return bag;
        var stacks = bag.stacks().stream().map(s -> !s.item().equals(ItemIds.TRIDENT) ? s : new Inventory.Stack(s.slot(), s.item(), s.count(),
            s.potion(), s.effects(), java.util.Map.of(ItemIds.RIPTIDE, riptide), s.variant(), s.left())).toList();
        return new Inventory(bag.counts(), bag.freeSlots(), bag.uses(), stacks, bag.offhand());
    }

    private int riptide;

    /** The tridents it carries are enchanted with this much Riptide: the simulated bag knows no enchantments. */
    public SimBody riptide(int level) {
        riptide = level;
        return this;
    }

    /** The live inventory, for scenario setup and checks. */
    public SimInventory items() { return items; }

    /** The item in hand (set by {@link #equip}), or null; null too once none of it is left. */
    public String held() { return held != null && items.count(held) > 0 ? held : null; }

    @Override public boolean busy() { return op != null; }

    /** The running op ({@code goTo}, {@code breakBlock}, {@code eat}, {@code fight}) or null. */
    public String currentOp() { return op == null ? null : op.text; }

    /** The block it is breaking, if it is. */
    public Optional<Cell> breaking() { return op == Op.BREAK ? Optional.of(breakCell) : Optional.empty(); }

    /** True while a walk is waiting for another body or person to clear the next cell. */
    public boolean blocked() { return blockedTick == sim.tick() && op == Op.GO_TO; }

    @Override public Vitals vitals() { return health.vitals(); }

    /** Scenario setup: the body's starting health and hunger. */
    public SimBody vitals(Vitals v) {
        health.set(v);
        return this;
    }

    /** Current remaining air supply in ticks (0..300). */
    public int air() { return health.air(); }

    /** Scenario setup: sets remaining air supply in ticks (0..300). */
    public SimBody air(int value) {
        health.setAir(value);
        return this;
    }

    /** Scenario setup: sets the Respiration {@code minecraft:oxygen_bonus} attribute value. */
    public SimBody oxygenBonus(double bonus) {
        health.setOxygenBonus(bonus);
        return this;
    }

    /** Scenario setup: the body is in creative mode, flying, placing free blocks and breaking them at once. */
    public SimBody creative(boolean on) {
        creative = on;
        return this;
    }

    @Override public boolean creative() { return creative; }

    @Override
    public Action goTo(Goal goal, WalkRules rules) {
        ActionHandle gate = gate();
        if (gate != null) return gate;
        op = Op.GO_TO;
        if (creative && (goal instanceof Goal.StandOn || goal instanceof Goal.Near)) {
            flight = new Flight(flightTarget(goal));
            walk = flight;
            return walk;
        }
        flight = null;
        walk = travel.navigator().goTo(goal, rules);
        return walk;
    }

    /** The cell a creative body flies to: the stand cell nearest it, or the centre of a "near" goal. */
    private Cell flightTarget(Goal goal) {
        Cell from = feet();
        if (goal instanceof Goal.Near n) return n.centre();
        Cell best = null;
        long bestD = Long.MAX_VALUE;
        for (Cell c : ((Goal.StandOn) goal).cells()) {
            long dx = c.x() - from.x(), dy = c.y() - from.y(), dz = c.z() - from.z();
            long d = dx * dx + dy * dy + dz * dz;
            if (d < bestD) {
                bestD = d;
                best = c;
            }
        }
        return best;
    }

    /** A creative body's flight: a straight line at flying speed, no gravity, ended where the goal is. */
    private final class Flight implements Action {
        private final double tx, ty, tz;
        private Status status = Status.RUNNING;
        private String reason = "";
        private String detail = "";

        @Override public Status status() { return status; }
        @Override public String reason() { return reason; }
        @Override public String detail() { return detail; }

        void fail(String why, String text) {
            status = Status.FAILED;
            reason = why;
            detail = text;
        }

        Flight(Cell target) {
            tx = target.x() + .5;
            ty = target.y();
            tz = target.z() + .5;
        }

        void step() {
            Pose p = pose();
            double dx = tx - p.x(), dy = ty - p.y(), dz = tz - p.z();
            double k = FlySpeed.part(dx, dy, dz);
            if (k >= 1) {
                travel.physics().place(tx, ty, tz);
                status = Status.DONE;
                detail = "flew to " + feet().text();
                return;
            }
            travel.physics().place(p.x() + dx * k, p.y() + dy * k, p.z() + dz * k);
        }
    }

    @Override
    public boolean redirect(Goal.Near goal) {
        return op == Op.GO_TO && flight == null && travel.navigator().redirect(goal);
    }

    @Override
    public Action breakBlock(Cell c, String requestedTool) {
        ActionHandle gate = gate();
        if (gate != null) return gate;
        String state = sim.world().state(c);
        if (state == null || BlockState.isAir(state) || Blocks.isFluid(BlockState.name(state))) {
            return refuse(SimReasons.NOTHING_TO_BREAK, "nothing to break at " + c.text());
        }
        String block = BlockState.name(state);
        if (sim.costs().breakTicks(block, null) < 0) return refuse(SimReasons.UNBREAKABLE, block + " cannot be broken");
        // A creative player breaks any block with an empty hand, at once.
        String tool = creative ? null : requestedTool == null ? bestTool(state)
            : requestedTool.equals(BARE_HAND) ? null : ItemIds.namespaced(requestedTool);
        if (tool != null && items.count(tool) < 1) return refuse(SimReasons.MISSING_ITEM, "no " + tool + " to break with");
        String why = reach(c, Goal.Purpose.BREAK, null);
        if (why != null) return refuse(why, "cannot break " + c.text() + " from " + feet().text());
        if (!creative && !sim.world().blocks().harvestable(state, tool)) return refuse(SimReasons.WRONG_TOOL, block + " needs its tool");
        breakCell = c;
        breakState = state;
        breakTool = tool;
        if (tool != null) hold(tool); // the live break equips its tool, asked for or chosen
        dug = 0;
        digTicks = 0;
        blockedTicks = 0;
        return begin(Op.BREAK);
    }

    @Override public Action placeBlock(Cell c, String state) { return placeBlock(c, state, null); }

    /** Also on a flight, which goes on. */
    @Override
    public Action placeBlock(Cell c, String state, String item) {
        if (busy() && handsFree()) {
            sim.metrics().action(id);
            return BodyOps.place(this, c, state, item);
        }
        return instant(() -> BodyOps.place(this, c, state, item));
    }

    @Override public boolean handsFree() { return !busy() || creative && op == Op.GO_TO && flight != null; }

    @Override public Action useBlock(Cell c, String item) { return instant(() -> BodyOps.use(this, c, item)); }

    @Override
    public Action container(Cell c, ContainerOp containerOp, Map<String, Integer> moved) {
        return instant(() -> BodyOps.container(this, c, containerOp, moved));
    }

    @Override public Action fill(Cell c, List<SlotItem> slots) { return instant(() -> BodyOps.fill(this, c, slots)); }

    @Override public Action furnish(Fixture want) { return instant(() -> Furnish.run(this, want)); }

    @Override public Action hatch(Animal want, Cell spot) { return instant(() -> BodyOps.hatch(this, want, spot)); }

    @Override public Action write(Cell c, boolean front, SignText text) { return instant(() -> BodyOps.write(this, c, front, text)); }

    @Override public Action craft(String recipe, int times, Cell table) { return instant(() -> BodyOps.craft(this, recipe, times, table)); }
    @Override public Action craft(String recipe, int times, Cell table, Map<String, Integer> uses) { return instant(() -> BodyOps.craft(this, recipe, times, table, uses)); }

    @Override public Action equip(String item) { return instant(() -> BodyOps.equip(this, item)); }

    /** Chases and strikes one animal or hostile mob; a fight with no target ends at once. */
    @Override
    public Action fight(FightOrder order) {
        ActionHandle gate = gate();
        if (gate != null) return gate;
        if (order.tactic().style() == FightOrder.Style.SNIPE || order.tactic().style() == FightOrder.Style.KITE) return refuse(SimReasons.NOT_SIMULATED, "arrows");
        String no = BodyOps.mayFight(this, order.entity());
        if (no != null) return refuse(no, "cannot fight " + order.entity());
        fight = new SimFight(this, order, order.entity() == null ? null : sim.creature(order.entity()));
        return begin(Op.FIGHT);
    }

    /** Drinks one potion held under that id, or milk. */
    @Override public Action drink(String potion) { return instant(() -> BodyOps.drink(this, potion)); }

    /** Throws one potion held under that id. */
    @Override public Action throwPotion(String potion, String item, ThrowAt target) { return instant(() -> BodyOps.throwPotion(this, potion, item, target)); }

    /** Nothing here is hostile, so the way is clear at once. */
    @Override public Action escape(EscapeOrder order) { return instant(() -> BodyOps.escape(this)); }

    @Override public Action wear() { return instant(() -> BodyOps.wear(this)); }

    /** The armor on the body, by place ({@code helmet}, {@code chestplate}, {@code leggings}, {@code boots}). */
    public Map<String, String> worn() { return worn; }

    BodyHealth health() { return health; }

    /** The body's own physics, for a fight that falls on its target. */
    com.vulpine.mcb.core.sim.physics.PlayerPhysics physics() { return travel.physics(); }

    /** Shears or milks an animal in reach; nothing else is done to one. */
    @Override public Action useEntity(String entity, String item) { return instant(() -> BodyOps.useEntity(this, entity, item)); }

    @Override public Action drop(Map<String, Integer> items, Cell toward) { return instant(() -> BodyOps.drop(this, items, toward)); }

    @Override public Action furnace(Cell c, FurnaceOrder order) { return instant(() -> BodyOps.furnace(this, c, order)); }

    /** One meal; null picks the most nourishing food carried (ties in item id order). */
    @Override
    public Action eat(String requested) {
        ActionHandle gate = gate();
        if (gate != null) return gate;
        ActionHandle action = startMeal(requested);
        if (action.status() == Action.Status.RUNNING) op = Op.EAT;
        return action;
    }

    String food(String requested) {
        String item = requested == null ? null : ItemIds.namespaced(requested);
        return items.contents().keySet().stream()
            .filter(i -> SimItems.isFood(i) && (item == null || item.equals(i)))
            .sorted(Comparator.comparingInt(i -> -SimItems.nutrition(i)))
            .findFirst().orElse(null);
    }

    ActionHandle startMeal(String requested) {
        if (meal != null) return meal;
        eatItem = food(requested);
        if (eatItem == null) return refuse(SimReasons.NO_FOOD, "no " + (requested == null ? "food" : requested) + " to eat");
        if (vitals().food() >= Vitals.MAX_FOOD) return refuse(SimReasons.NOT_HUNGRY, "the food bar is full");
        eatTicksLeft = sim.costs().eatTicks();
        meal = new ActionHandle();
        return meal;
    }

    @Override
    public void cancel() {
        if (op == Op.GO_TO) {
            if (flight != null) flight.fail(SimReasons.CANCELLED, "cancelled flight");
            else travel.navigator().cancel();
            settleWalk();
        } else if (op == Op.BREAK) {
            finish(SimReasons.CANCELLED, "cancelled breakBlock");
        } else if (op == Op.FIGHT) {
            finish(SimReasons.CANCELLED, "cancelled fight");
        } else if (meal != null) {
            meal.fail(SimReasons.CANCELLED, "cancelled eat");
            meal = null;
            op = null;
            sim.metrics().failed(id, SimReasons.CANCELLED);
        }
    }

    /** The navigator reads the previous tick's motor status before this tick applies controls. */
    void tick(long tick) {
        Pose before = pose();
        boolean handsBusy = op == Op.BREAK || meal != null;
        if (op == Op.FIGHT) {
            tickFight(tick);
            return;
        }
        if (op == Op.GO_TO) {
            walkTick = tick;
            if (flight != null) flight.step();
            else travel.navigator().tick(tick);
            if (walk.status().terminal()) settleWalk();
        } else if (op == Op.BREAK) {
            actTick = tick;
            tickBreak();
        }
        if (meal != null) tickMeal(tick);
        if (!creative) travel.move(handsBusy); // a creative body hovers: flight has no gravity
        if (walkTick == tick) {
            Pose after = pose();
            sim.metrics().walked(id, Math.hypot(after.x() - before.x(), after.z() - before.z()));
        }
    }

    Simulation sim() { return sim; }

    /** Repositions a fixture body, cancelling any action and clearing its velocity. */
    public void setFeet(Cell c) {
        setPose(c.x() + .5, c.y(), c.z() + .5);
    }

    /**
     * Repositions a fixture body at an exact point, cancelling any action and clearing its velocity. Reach and sight
     * read the eye from this point, so a body can stand where a live one does, not only at a cell's middle.
     */
    public void setPose(double x, double y, double z) {
        cancel();
        travel.physics().place(x, y, z);
    }

    /** Takes the item into the hand as the live equip does: into the selected hotbar slot (see {@link SimInventory#select}). */
    void hold(String item) {
        held = item;
        items.select(item);
    }

    void exhaust(double by) { health.exhaust(by); }

    private void settleWalk() {
        if (walk.status() == Action.Status.FAILED) sim.metrics().failed(id, walk.reason());
        walk = null;
        flight = null;
        if (meal != null) {
            meal.fail(SimReasons.CANCELLED, "walk ended while eating");
            meal = null;
        }
        op = null;
    }

    private void tickFight(long tick) {
        actTick = tick;
        String end = fight.tick();
        travel.drive(fight.controls());
        if (end == null) return;
        if (!end.equals("done")) {
            ActionHandle h = handle;
            op = null;
            handle = null;
            h.fail(end, "fight", fight.report());
            sim.metrics().failed(id, end);
            return;
        }
        ActionHandle h = handle;
        op = null;
        handle = null;
        h.done("fight", fight.report());
    }

    private void tickMeal(long tick) {
        actTick = tick;
        if (--eatTicksLeft > 0) return;
        if (!items.remove(eatItem, 1)) {
            meal.fail(SimReasons.NO_FOOD, "no " + eatItem + " left");
        } else {
            health.eat(SimItems.nutrition(eatItem), PackLoot.saturation(eatItem));
            meal.done("ate " + eatItem + " in " + sim.costs().eatTicks() + " ticks");
        }
        meal = null;
        if (op == Op.EAT) op = null;
    }

    Activity activityAt(long tick) {
        if (walkTick == tick) return blockedTick == tick ? Activity.BLOCKED : Activity.WALKING;
        return actTick == tick || instantTick == tick ? Activity.ACTING : Activity.IDLE;
    }

    /** Whether the player's collision box occupies this cell. */
    boolean holds(Cell c) {
        return travel.physics().box().intersects(new Aabb(
            c.x(), c.y(), c.z(), c.x() + 1, c.y() + 1, c.z() + 1));
    }

    String reach(Cell c, Goal.Purpose purpose, String state) {
        if (sim.rules() instanceof ReachRules real) {
            Pose p = pose();
            return real.reach(sim.world(), new Vec(p.x(), p.y() + 1.62, p.z()), c, purpose, state, creative);
        }
        return sim.rules().reach(sim.world(), feet(), c, purpose);
    }

    BodyTravel travel() { return travel; }

    /** An action that failed before it started; counted as a failure of this body. */
    ActionHandle refuse(String reason, String detail) {
        sim.metrics().failed(id, reason);
        return ActionHandle.failed(reason, detail);
    }

    /** An instant action that went through. */
    ActionHandle completed(String detail) {
        return completed(detail, Map.of());
    }

    ActionHandle completed(String detail, Map<String, Integer> contents) {
        ActionHandle h = new ActionHandle();
        h.done(detail, contents);
        return h;
    }

    private Action instant(Supplier<ActionHandle> action) {
        ActionHandle gate = gate();
        if (gate != null) return gate;
        instantTick = sim.tick();
        return action.get();
    }

    /** Counts the request; a busy body refuses it. */
    private ActionHandle gate() {
        sim.metrics().action(id);
        return busy() ? refuse(SimReasons.BUSY, "busy with " + op.text) : null;
    }

    ActionHandle completed(String detail, FurnaceState holds) {
        ActionHandle h = new ActionHandle();
        h.done(detail, holds);
        return h;
    }

    private ActionHandle begin(Op started) {
        op = started;
        handle = new ActionHandle();
        return handle;
    }

    private void finish(String reason, String detail) {
        ActionHandle h = handle;
        op = null;
        handle = null;
        if (reason == null) {
            h.done(detail);
        } else {
            h.fail(reason, detail);
            sim.metrics().failed(id, reason);
        }
    }

    private void tickBreak() {
        String now = sim.world().state(breakCell);
        if (!breakState.equals(now)) {
            finish(null, "the block at " + breakCell.text() + " is gone");
            return;
        }
        if (++digTicks > DIG_TIMEOUT) {
            finish(SimReasons.TIMEOUT, "digging " + now);
            return;
        }
        var cond = travel.condition();
        if (cond.eyeInWater()) {
            Cell f = feet();
            double escape = new RouteGeometry(NavFacts.reader(sim.terrain(), Set.of())).airEscapeTicks(f.x(), f.y(), f.z());
            if (RouteMotor.drowning(true, cond.breath(), escape)) {
                finish(SimReasons.DROWNING, "low air while breaking " + now);
                return;
            }
        }
        if (!BodyOps.clearBlow(this, breakCell)) {
            if (++blockedTicks > ENTITY_WAIT) finish(SimReasons.ENTITY_IN_WAY, "something stands before " + breakCell.text());
            return;
        }
        if (creative) {
            dug = 1; // instant break
        } else {
            int total = sim.costs().breakTicks(now, breakTool, travel.physics().onGround(), travel.physics().eyeInWater(), sim.world().blocks());
            dug += 1.0 / total;
        }
        if (dug < 1 - 1e-9) return;
        String lost = removeBlock(breakCell, breakTool);
        finish(null, "broke " + BlockState.name(now) + " with " + (breakTool == null ? "hand" : breakTool)
            + " in " + digTicks + " ticks" + lost);
    }

    String removeBlock(Cell cell, String tool) {
        SimWorld world = sim.world();
        String state = world.state(cell);
        Cell half = BodyOps.partner(state, cell);
        if (half != null && BlockState.name(state).equals(BlockState.name(world.state(half)))) world.set(half, BlockState.AIR);
        if (creative) { // creative breaking drops nothing and wears nothing
            world.set(cell, BlockState.AIR);
            world.unhang(cell);
            return "";
        }
        var drop = PackLoot.block(state, tool, world.blocks(), world.lootRandom());
        String box = BlockState.name(state);
        if (box.endsWith("shulker_box")) { // it takes along what is in it
            var in = world.container(cell).map(SimInventory::contents).orElseGet(java.util.TreeMap::new);
            if (!in.isEmpty()) drop = Map.of(com.vulpine.mcb.core.item.BoxedItems.key(box, in, com.vulpine.mcb.core.item.ItemFacts.vanilla()), 1);
        }
        world.set(cell, BlockState.AIR);
        health.exhaust(BREAK_EXHAUSTION);
        int wear = world.blocks().hardness(state) <= 0 ? 0 : "sword".equals(SimItems.toolClass(tool)) ? 2 : 1;
        for (int i = 0; i < wear; i++) items.wear(tool);
        return world.drop(cell, drop, items);
    }

    /**
     * The carried tool that harvests the block, of those the one that breaks it in the fewest ticks; null, the bare
     * hand, when none does better than it. Ties between tools go to the held item, then to item id order.
     */
    private String bestTool(String state) {
        String block = BlockState.name(state);
        List<String> candidates = new ArrayList<>();
        String inHand = held();
        if (inHand != null) candidates.add(inHand);
        items.contents().keySet().stream().filter(i -> !i.equals(inHand)).forEach(candidates::add);
        candidates.removeIf(i -> SimItems.toolClass(i).equals("hand"));
        // The hand is what a tool has to beat: one no better is not picked up, held or not, as on the live body.
        String best = null;
        int bestTicks = sim.costs().breakTicks(block, null);
        boolean harvests = sim.world().blocks().harvestable(state, null);
        for (String tool : candidates) {
            int t = sim.costs().breakTicks(block, tool);
            boolean harvest = sim.world().blocks().harvestable(state, tool);
            if (harvest == harvests ? t < bestTicks : harvest) {
                best = tool;
                bestTicks = t;
                harvests = harvest;
            }
        }
        return best;
    }
}
