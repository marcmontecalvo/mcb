package com.vulpine.mcb.core.body;

import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * A body for tests that does nothing by itself: every action is recorded and returns a RUNNING
 * handle the test settles ({@code body.last().done(...)}). Pose, inventory and vitals are set by the test.
 */
public final class ScriptedBody implements Body {
    /** One action request; {@code args} in call order (nulls kept), as the body's longest form takes them. */
    public record Call(String op, List<Object> args, ActionHandle handle) {}

    private final String id;
    private final List<Call> calls = new ArrayList<>();
    private Pose pose = new Pose(0.5, 64, 0.5, 0, 0, true);
    private boolean inWater;
    private boolean aloft;
    private Inventory inventory = Inventory.empty(36);
    private Vitals vitals = Vitals.FULL;
    private ActionHandle running;
    private Consumer<Call> script = call -> {};

    private boolean creative;

    public ScriptedBody(String id) {
        this.id = id;
    }

    public ScriptedBody pose(Pose pose) {
        this.pose = pose;
        return this;
    }

    public ScriptedBody creative(boolean creative) {
        this.creative = creative;
        return this;
    }

    @Override
    public boolean creative() {
        return creative;
    }

    public ScriptedBody aloft(boolean aloft) {
        this.aloft = aloft;
        return this;
    }

    public ScriptedBody inWater(boolean inWater) {
        this.inWater = inWater;
        return this;
    }

    public ScriptedBody inventory(Inventory inventory) {
        this.inventory = inventory;
        return this;
    }

    public ScriptedBody vitals(Vitals vitals) {
        this.vitals = vitals;
        return this;
    }

    /** Plays each accepted call after recording it. The script may update the fixture and settle the handle. */
    public ScriptedBody onCall(Consumer<Call> script) {
        this.script = Objects.requireNonNull(script);
        return this;
    }

    public List<Call> calls() {
        return Collections.unmodifiableList(calls);
    }

    /** Handle of the newest action. */
    public ActionHandle last() {
        return calls.getLast().handle();
    }

    @Override public String id() { return id; }
    @Override public Pose pose() { return pose; }
    @Override public boolean inWater() { return inWater; }
    @Override public boolean aloft() { return aloft; }
    @Override public Inventory inventory() { return inventory; }
    @Override public Vitals vitals() { return vitals; }

    @Override
    public boolean busy() {
        return running != null && running.status() == Action.Status.RUNNING;
    }

    @Override public Action goTo(Goal goal, WalkRules rules) { return record("goTo", goal, rules); }

    /** Accepted while a near walk runs; recorded as a call of the running action, its goal the new one. */
    @Override
    public boolean redirect(Goal.Near goal) {
        if (!busy() || !(calls.getLast().args().getFirst() instanceof Goal.Near)) return false;
        calls.add(new Call("redirect", List.of(goal), running));
        return true;
    }

    @Override public Action breakBlock(Cell c, String tool) { return record("breakBlock", c, tool); }
    @Override public Action placeBlock(Cell c, String state) { return record("placeBlock", c, state); }
    @Override public Action useBlock(Cell c, String item) { return record("useBlock", c, item); }

    @Override
    public Action container(Cell c, ContainerOp op, Map<String, Integer> items) {
        return record("container", c, op, items);
    }

    @Override public Action fill(Cell c, List<SlotItem> slots) { return record("fill", c, slots); }
    @Override public Action furnish(Fixture want) { return record("furnish", want); }
    @Override public Action hatch(Animal want, Cell spot) { return record("hatch", want, spot); }
    @Override public Action furnace(Cell c, FurnaceOrder order) { return record("furnace", c, order); }
    @Override public Action craft(String recipe, int times, Cell table) { return record("craft", recipe, times, table); }

    @Override
    public Action craft(String recipe, int times, Cell table, Map<String, Integer> uses) {
        return uses == null || uses.isEmpty() ? craft(recipe, times, table) : record("craft", recipe, times, table, Map.copyOf(uses));
    }
    @Override public Action equip(String item) { return record("equip", item); }
    @Override public Action fight(FightOrder order) { return record("fight", order); }
    @Override public Action useEntity(String entity, String item) { return record("useEntity", entity, item); }
    @Override public Action drop(Map<String, Integer> items, Cell toward) { return record("drop", items, toward); }
    @Override public Action eat(String item) { return record("eat", item); }
    @Override public Action drink(String potion) { return record("drink", potion); }
    @Override public Action throwPotion(String potion, String item, ThrowAt target) { return record("throwPotion", potion, item, target); }
    @Override public Action escape(EscapeOrder order) { return record("escape", order); }
    @Override public Action pearlClose(double x, double z) { return record("pearlClose", x, z); }
    @Override public Action wear() { return record("wear"); }
    @Override public Action sleep(Cell head) { return record("sleep", head); }

    @Override
    public void cancel() {
        if (busy()) running.fail("cancelled", "");
    }

    /** Like a real body, a request while busy gets an already FAILED handle; it is still recorded. */
    private Action record(String op, Object... args) {
        boolean accepted = !busy();
        ActionHandle h = accepted ? new ActionHandle() : ActionHandle.failed("busy", "another action is running");
        Call call = new Call(op, Collections.unmodifiableList(Arrays.asList(args)), h);
        calls.add(call);
        if (accepted) {
            running = h;
            script.accept(call);
        }
        return h;
    }
}
