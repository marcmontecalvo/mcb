package com.vulpine.mcb.core.body;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * A body for tests that does nothing by itself: every action is recorded and returns a RUNNING
 * handle the test settles ({@code body.last().done(...)}). Pose and inventory are set by the test.
 */
public final class ScriptedBody implements Body {
    /** One action request; {@code args} in call order (nulls kept). */
    public record Call(String op, List<Object> args, ActionHandle handle) {}

    private final String id;
    private final List<Call> calls = new ArrayList<>();
    private Pose pose = new Pose(0.5, 64, 0.5, 0, 0, true);
    private Inventory inventory = Inventory.empty(36);
    private ActionHandle running;

    public ScriptedBody(String id) {
        this.id = id;
    }

    public ScriptedBody pose(Pose pose) {
        this.pose = pose;
        return this;
    }

    public ScriptedBody inventory(Inventory inventory) {
        this.inventory = inventory;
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
    @Override public Inventory inventory() { return inventory; }

    @Override
    public boolean busy() {
        return running != null && running.status() == Action.Status.RUNNING;
    }

    @Override public Action goTo(Goal goal) { return record("goTo", goal); }
    @Override public Action breakBlock(Cell c) { return record("breakBlock", c); }
    @Override public Action placeBlock(Cell c, String state) { return record("placeBlock", c, state); }
    @Override public Action useBlock(Cell c, String item) { return record("useBlock", c, item); }

    @Override
    public Action container(Cell c, ContainerOp op, Map<String, Integer> items) {
        return record("container", c, op, items);
    }

    @Override public Action craft(String recipe, int times, Cell table) { return record("craft", recipe, times, table); }
    @Override public Action equip(String item) { return record("equip", item); }
    @Override public Action eat() { return record("eat"); }

    @Override
    public void cancel() {
        if (busy()) running.fail("cancelled", "");
    }

    /** Like a real body, a request while busy gets an already FAILED handle; it is still recorded. */
    private Action record(String op, Object... args) {
        ActionHandle h = busy() ? ActionHandle.failed("busy", "another action is running") : new ActionHandle();
        if (!busy()) running = h;
        calls.add(new Call(op, Collections.unmodifiableList(Arrays.asList(args)), h));
        return h;
    }
}
