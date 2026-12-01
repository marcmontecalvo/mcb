package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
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
 * {@code cancel()} stops a walk on the nearer end of its current edge.
 */
public final class SimBody implements Body {
    /** What a body was doing on a tick, for {@link Metrics}. */
    enum Activity { WALKING, BLOCKED, ACTING, IDLE }

    private enum Op {
        GO_TO("goTo"), BREAK("breakBlock"), EAT("eat");

        private final String text;

        Op(String text) {
            this.text = text;
        }
    }

    private final Simulation sim;
    private final String id;
    private final SimInventory items;
    private Vitals vitals = Vitals.FULL;
    private Cell feet;
    private float yaw;
    private String held;
    private Op op;
    private ActionHandle handle;
    private Walk walk;
    private Cell breakCell;
    private String breakTool;
    private int breakTotal;
    private int ticksLeft;
    private String eatItem;
    private long walkTick = -1;
    private long blockedTick = -1;
    private long actTick = -1;
    private long instantTick = -1;

    SimBody(Simulation sim, String id, Cell feet, SimInventory inventory) {
        this.sim = sim;
        this.id = id;
        this.feet = feet;
        this.items = inventory;
    }

    @Override public String id() { return id; }

    @Override
    public Pose pose() {
        double[] at = walk == null ? null : walk.position();
        if (at == null) at = new double[] {feet.x() + 0.5, feet.y(), feet.z() + 0.5};
        return new Pose(at[0], at[1], at[2], yaw, 0f, true);
    }

    /** The cell the feet are in (while walking, the cell last entered). */
    public Cell feet() { return feet; }

    @Override public Inventory inventory() { return items.snapshot(); }

    /** The live inventory, for scenario setup and checks. */
    public SimInventory items() { return items; }

    /** The item in hand (set by {@link #equip}), or null; null too once none of it is left. */
    public String held() { return held != null && items.count(held) > 0 ? held : null; }

    @Override public boolean busy() { return handle != null; }

    /** The running op ({@code goTo}, {@code breakBlock}, {@code eat}) or null. */
    public String currentOp() { return op == null ? null : op.text; }

    /** True while a walk is waiting for another body or person to clear the next cell. */
    public boolean blocked() { return blockedTick == sim.tick() && op == Op.GO_TO; }

    @Override public Vitals vitals() { return vitals; }

    /** Scenario setup: the body's health and hunger. Nothing here drains them by itself. */
    public SimBody vitals(Vitals v) {
        vitals = v;
        return this;
    }

    /**
     * A simulated walk breaks and places nothing, uses no items, opens no doors and drops at most three blocks
     * (no damage), so it keeps every rule there is without looking at them.
     */
    @Override
    public Action goTo(Goal goal, WalkRules rules) {
        ActionHandle gate = gate();
        if (gate != null) return gate;
        Walk w = new Walk(this, goal);
        String why = w.plan();
        if (why != null) return refuse(why, w.detail());
        walk = w;
        return begin(Op.GO_TO);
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
        String tool = requestedTool == null ? bestTool(block) : ItemIds.namespaced(requestedTool);
        if (tool != null && items.count(tool) < 1) return refuse(SimReasons.MISSING_ITEM, "no " + tool + " to break with");
        String why = sim.rules().reach(sim.world(), feet, c, Goal.Purpose.BREAK);
        if (why != null) return refuse(why, "cannot break " + c.text() + " from " + feet.text());
        breakCell = c;
        breakTool = tool;
        if (requestedTool != null) hold(tool);
        breakTotal = sim.costs().breakTicks(block, breakTool);
        ticksLeft = breakTotal;
        return begin(Op.BREAK);
    }

    @Override public Action placeBlock(Cell c, String state) { return instant(() -> BodyOps.place(this, c, state)); }

    @Override public Action useBlock(Cell c, String item) { return instant(() -> BodyOps.use(this, c, item)); }

    @Override
    public Action container(Cell c, ContainerOp containerOp, Map<String, Integer> moved) {
        return instant(() -> BodyOps.container(this, c, containerOp, moved));
    }

    @Override public Action craft(String recipe, int times, Cell table) { return instant(() -> BodyOps.craft(this, recipe, times, table)); }

    @Override public Action equip(String item) { return instant(() -> BodyOps.equip(this, item)); }

    /** Nothing is alive in this simulator yet but its bodies and people, and they are not fought. */
    @Override public Action fight(FightOrder order) { return refuse(SimReasons.NOT_SIMULATED, "this simulator has no creatures to fight"); }

    @Override public Action useEntity(String entity, String item) { return refuse(SimReasons.NOT_SIMULATED, "this simulator has no creatures to use"); }

    @Override public Action furnace(Cell c, FurnaceOrder order) { return instant(() -> BodyOps.furnace(this, c, order)); }

    /** One meal; null picks the most nourishing food carried (ties in item id order). */
    @Override
    public Action eat(String requested) {
        ActionHandle gate = gate();
        if (gate != null) return gate;
        String item = requested == null ? null : ItemIds.namespaced(requested);
        eatItem = items.contents().keySet().stream()
            .filter(i -> SimItems.isFood(i) && (item == null || item.equals(i)))
            .sorted(Comparator.comparingInt(i -> -SimItems.nutrition(i)))
            .findFirst().orElse(null);
        if (eatItem == null) return refuse(SimReasons.NO_FOOD, "no " + (item == null ? "food" : item) + " to eat");
        if (vitals.food() >= Vitals.MAX_FOOD) return refuse(SimReasons.NOT_HUNGRY, "the food bar is full");
        ticksLeft = sim.costs().eatTicks();
        return begin(Op.EAT);
    }

    @Override
    public void cancel() {
        if (handle == null) return;
        String what = op.text;
        if (walk != null) walk.cancel();
        finish(SimReasons.CANCELLED, "cancelled " + what);
    }

    /** Advances the running walk, break or eat by one tick (called by {@link Simulation#step()}). */
    void tick(long tick) {
        if (op == null) return;
        switch (op) {
            case GO_TO -> {
                walkTick = tick;
                walk.tick(tick);
            }
            case BREAK -> {
                actTick = tick;
                tickBreak();
            }
            case EAT -> {
                actTick = tick;
                if (--ticksLeft <= 0) {
                    items.remove(eatItem, 1);
                    int food = Math.min(Vitals.MAX_FOOD, vitals.food() + SimItems.nutrition(eatItem));
                    vitals = new Vitals(vitals.health(), vitals.maxHealth(), food, vitals.saturation());
                    finish(null, "ate " + eatItem + " in " + sim.costs().eatTicks() + " ticks");
                }
            }
        }
    }

    Simulation sim() { return sim; }

    void setFeet(Cell c) { feet = c; }

    void hold(String item) { held = item; }

    /** Faces the way of travel: yaw 0 looks along +z, 90 along -x. */
    void face(int dx, int dz) { yaw = (float) Math.toDegrees(Math.atan2(-dx, dz)); }

    void markBlocked(long tick) { blockedTick = tick; }

    /** Ends the walk: DONE for a null reason, else FAILED with it. */
    void endWalk(String reason, String detail) {
        finish(reason, detail);
    }

    Activity activityAt(long tick) {
        if (walkTick == tick) return blockedTick == tick ? Activity.BLOCKED : Activity.WALKING;
        return actTick == tick || instantTick == tick ? Activity.ACTING : Activity.IDLE;
    }

    /** Whether this body's feet, head, or (while it moves) the cells it moves into are {@code c}. */
    boolean holds(Cell c) {
        return heldCells().contains(c);
    }

    List<Cell> heldCells() {
        List<Cell> cells = new ArrayList<>(4);
        cells.add(feet);
        cells.add(feet.offset(0, 1, 0));
        Cell target = walk == null ? null : walk.edgeTarget();
        if (target != null) {
            cells.add(target);
            cells.add(target.offset(0, 1, 0));
        }
        return cells;
    }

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
        walk = null;
        if (reason == null) {
            h.done(detail);
        } else {
            h.fail(reason, detail);
            sim.metrics().failed(id, reason);
        }
    }

    private void tickBreak() {
        String now = sim.world().state(breakCell);
        if (now == null || BlockState.isAir(now)) {
            finish(SimReasons.NOTHING_TO_BREAK, "the block at " + breakCell.text() + " is gone");
            return;
        }
        if (--ticksLeft > 0) return;
        sim.world().set(breakCell, BlockState.AIR);
        String drop = SimItems.dropOf(now, breakTool);
        String lost = drop != null && items.add(drop, 1) == 0 ? "; the " + drop + " drop was lost, inventory full" : "";
        finish(null, "broke " + BlockState.name(now) + " with " + (breakTool == null ? "hand" : breakTool)
            + " in " + breakTotal + " ticks" + lost);
    }

    /**
     * The carried tool that breaks the block in the fewest ticks, else bare hands. Ties go to the
     * held item, then to item id order; a tool that is no faster than a hand still wins a tie.
     */
    private String bestTool(String block) {
        List<String> candidates = new ArrayList<>();
        String inHand = held();
        if (inHand != null) candidates.add(inHand);
        items.contents().keySet().stream().filter(i -> !i.equals(inHand)).forEach(candidates::add);
        candidates.removeIf(i -> SimItems.toolClass(i).equals("hand"));
        candidates.add(null);
        String best = null;
        int bestTicks = Integer.MAX_VALUE;
        for (String tool : candidates) {
            int t = sim.costs().breakTicks(block, tool);
            if (t < bestTicks) {
                best = tool;
                bestTicks = t;
            }
        }
        return best;
    }
}
