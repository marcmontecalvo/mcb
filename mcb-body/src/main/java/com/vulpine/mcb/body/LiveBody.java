package com.vulpine.mcb.body;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import net.minecraft.core.registries.BuiltInRegistries;

import java.util.Map;
import java.util.TreeMap;

/**
 * mcb-core's {@link Body} over one live Carpet body. Every action is the bridge op of the same name, run through
 * {@link BodyRuntime#jobOp} (the very code an admin request runs), and its {@link Action} settles from that op's own
 * reply ({@link OpOutcome}). Walking is the body's navigator ({@link Walks}). Holds no decisions. Server thread only.
 */
final class LiveBody implements Body {
    /** The player's main inventory: hotbar 0-8 and storage 9-35 (armour and offhand are not building stock). */
    private static final int MAIN_SLOTS = 36;

    private final BodyRuntime runtime;
    private final Walks walks;
    private Action running;
    private boolean walking;
    private Pose lastPose = new Pose(0, 0, 0, 0, 0, false);

    LiveBody(BodyRuntime runtime, Walks walks) {
        this.runtime = runtime;
        this.walks = walks;
    }

    @Override public String id() { return runtime.bodyId(); }

    /** Where the player stands; a body whose player is gone keeps its last pose (its actions fail body_not_ready). */
    @Override
    public Pose pose() {
        var p = runtime.player();
        if (p != null) lastPose = new Pose(p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot(), p.onGround());
        return lastPose;
    }

    @Override
    public Inventory inventory() {
        return inventory(runtime.player());
    }

    /** The main 36 slots; no player is an empty inventory with no room. */
    static Inventory inventory(net.minecraft.server.level.ServerPlayer p) {
        if (p == null) return Inventory.empty(0);
        var counts = new TreeMap<String, Integer>();
        int free = 0;
        for (int i = 0; i < MAIN_SLOTS; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.isEmpty()) { free++; continue; }
            counts.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Integer::sum);
        }
        return new Inventory(counts, free);
    }

    @Override
    public boolean busy() {
        return running != null && running.status() == Action.Status.RUNNING;
    }

    /** The navigator's own {@link com.vulpine.mcb.core.nav.GoToAction} under {@link com.vulpine.mcb.core.nav.NavPolicy#OPEN}: every ability on, nothing restricted. */
    @Override
    public Action goTo(Goal goal) {
        return goTo(goal, com.vulpine.mcb.core.nav.NavPolicy.OPEN);
    }

    /**
     * A walk under the job's own policy: what it must not touch (a build's own cells), what it keeps in hand
     * (reserve) and whether it may take damaging drops. mcb-core's {@link Body} has no policy argument yet, so a job reaches this only
     * through a base-level walk rule (see docs/BODY_ACTION_OPS.md, "Job walks").
     */
    Action goTo(Goal goal, com.vulpine.mcb.core.nav.NavPolicy policy) {
        if (busy()) return refused();
        walking = true;
        running = walks.goTo(runtime, goal, policy);
        return running;
    }

    @Override
    public Action breakBlock(Cell c) {
        return op("break_block", at(c));
    }

    @Override
    public Action placeBlock(Cell c, String state) {
        var request = at(c);
        request.addProperty("state", state);
        return op("place_block", request);
    }

    @Override
    public Action useBlock(Cell c, String item) {
        var request = at(c);
        if (item != null) request.addProperty("item", item);
        return op("use_block", request);
    }

    /** An empty {@code items} on DEPOSIT is the op's own default (everything but tools, food and the first hotbar slots). */
    @Override
    public Action container(Cell c, ContainerOp kind, Map<String, Integer> items) {
        var request = at(c);
        request.addProperty("action", kind.name().toLowerCase(java.util.Locale.ROOT));
        if (kind != ContainerOp.PEEK && !items.isEmpty()) {
            var rows = new JsonArray();
            new TreeMap<>(items).forEach((item, count) -> {
                var row = new JsonObject();
                row.addProperty("item", item);
                row.addProperty("count", count);
                rows.add(row);
            });
            request.add("items", rows);
        }
        return op("container", request);
    }

    @Override
    public Action craft(String recipe, int times, Cell table) {
        var request = new JsonObject();
        request.addProperty("recipe", recipe);
        request.addProperty("times", times);
        if (table != null) request.add("table", cell(table));
        return op("craft", request);
    }

    @Override
    public Action equip(String item) {
        var request = new JsonObject();
        request.addProperty("item", item);
        return op("equip", request);
    }

    @Override
    public Action eat() {
        return op("eat", new JsonObject());
    }

    @Override
    public void cancel() {
        if (!busy()) return;
        if (walking) walks.stop(runtime.bodyId(), "job_cancel");
        else runtime.cancelForJob();
        // An op that ends without a reply of its own (none today) must still read cancelled.
        if (running instanceof ActionHandle handle && handle.status() == Action.Status.RUNNING) handle.fail("cancelled", "");
    }

    private Action op(String op, JsonObject request) {
        if (busy()) return refused();
        var handle = new ActionHandle();
        walking = false;
        running = handle;
        runtime.jobOp(op, request, handle);
        return handle;
    }

    private static ActionHandle refused() {
        return ActionHandle.failed("busy", "another action is running");
    }

    private static JsonObject at(Cell c) {
        var request = new JsonObject();
        request.add("pos", cell(c));
        return request;
    }

    private static JsonArray cell(Cell c) {
        var a = new JsonArray();
        a.add(c.x());
        a.add(c.y());
        a.add(c.z());
        return a;
    }
}
