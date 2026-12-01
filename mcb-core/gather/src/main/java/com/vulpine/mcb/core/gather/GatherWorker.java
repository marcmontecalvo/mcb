package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.job.StallWatch;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class GatherWorker {
    private static final String CHEST = "minecraft:chest";
    final GatherOps ops;
    private final GatherJob job;
    private final ToolPolicy tools;
    private final StallWatch usefulWork = new StallWatch();
    private final int startY;
    private final ArrayDeque<Cell> exploration;
    private final Map<String, Integer> delivered = new LinkedHashMap<>();
    private Map<String, Integer> wanted = Map.of();
    private Map<String, Integer> help = Map.of();
    private Map<String, Integer> incoming = Map.of();
    private GatherPlanner.Plan plan;
    private GatherStep step;
    private Task task;
    private FurnaceBatch pending;
    private GatherStep.Smelt pendingStep;
    private GatherStation station;
    private Cell taskOrigin;
    private Map<String, Integer> beforeTask;
    private long started;
    private long idleUntil;
    private boolean hungryPlan;
    private int foodPoints;
    private String attemptedFood;
    private boolean settled;
    private String outcome = "";
    private String lastFinished = "";
    private long sequence;

    GatherWorker(GatherJob job, Body body) {
        this.job = job;
        tools = new ToolPolicy(job.pack);
        ops = new GatherOps(body, new StepBoard(job.context.hub().claims(), body.id()));
        startY = body.pose().cell().y();
        exploration = new ArrayDeque<>(Explore.rings(job.home(), job.request.exploreCap()));
    }

    Body body() { return ops.body; }
    boolean settled() { return settled; }
    boolean smelting() { return pending != null || task instanceof FurnaceBatch; }
    Map<String, Object> furnace() { return (pending != null ? pending : (FurnaceBatch) task).snapshot(); }

    void assign(Map<String, Integer> share) {
        wanted = share;
        help = Map.of();
        incoming = Map.of();
        delivered.clear();
        settled = false;
        outcome = "";
    }

    void help(String item, int count) { help = Map.of(item, count); }
    void acceptHelp(String item, int count) { incoming = Map.of(item, count); }

    GatherPlanner.Plan plan(Map<String, Integer> wants, boolean withFood) {
        return job.planner.plan(wants, body().inventory(), options(withFood));
    }

    private GatherPlanner.Options options(boolean withFood) {
        return new GatherPlanner.Options(job.stations(), Set.of(), null, withFood ? foodPoints : 0,
            job.request.starter(), job.request.kit());
    }

    void tick(long tick) {
        if (settled || ops.stalled != null) return;
        if (task != null) {
            Task.Status status = task.tick(tick);
            if (task instanceof FurnaceBatch batch && batch.cooking()) {
                pending = batch;
                pendingStep = (GatherStep.Smelt) step;
                task = null;
                step = null;
            } else if (status == Task.Status.RUNNING) return;
            else finish(tick, status);
        }
        if (ops.stalled != null || settled || task != null) return;
        if (pending != null && tick >= pending.readyTick()) {
            task = pending;
            step = pendingStep;
            pending = null;
            pendingStep = null;
            runTask(tick);
            return;
        }
        if (tick < idleUntil) {
            ops.idle(tick, pending == null ? "waiting_to_replan" : "furnace_cooking", pending != null);
            return;
        }
        decide(tick);
    }

    private void decide(long tick) {
        var wants = remaining();
        if (wants.isEmpty() && pending == null) {
            settle("");
            return;
        }
        if (eat(tick)) return;
        var inventory = body().inventory();
        boolean deliver = job.request.deliver() || !help.isEmpty();
        boolean satisfied = wants.entrySet().stream().allMatch(e -> job.count(e.getKey(), inventory.counts()) >= e.getValue());
        if (deliver && (satisfied || inventory.freeSlots() == 0)) {
            if (job.chest() == null) {
                if (body().inventory().has(CHEST, 1) && !deliveryItems(wants).containsKey(CHEST)) {
                    station = new GatherStation(ops, job.supply, CHEST, job.rules());
                    begin(tick, station, null);
                    return;
                }
                wants.put(CHEST, Math.addExact(wants.getOrDefault(CHEST, 0), 1));
            } else if (!deliveryItems(wants).isEmpty()) {
                begin(tick, new Delivery(ops, job.supply, job.chest(), deliveryItems(wants), job.rules()), null);
                return;
            }
        }
        if (receiveHelp(tick)) return;
        plan = job.planner.plan(wants, projected(inventory), options(true));
        if (foodPoints > 0 && (heldFood() != null || plan.steps().isEmpty())) foodPoints = 0;
        String equip = null;
        for (var work : plan.steps()) {
            if (work instanceof GatherStep.Equip gear) {
                equip = gear.item();
                continue;
            }
            Task next = taskFor(work, equip, tick);
            if (next != null) {
                begin(tick, next, work);
                return;
            }
            if (pending == null) break;
            equip = null;
        }
        if (pending != null) {
            idleUntil = pending.readyTick();
            ops.idle(tick, "furnace_cooking", true);
        } else {
            settle(plan.missing().isEmpty() && satisfied && !deliver ? "" : "missing");
        }
    }

    private boolean eat(long tick) {
        int food = body().vitals().food();
        String held = heldFood();
        if (food <= 14 && held != null && !held.equals(attemptedFood)) {
            attemptedFood = held;
            begin(tick, single("eat", () -> body().eat(held)), null);
            return true;
        }
        if (food <= 10 && held == null && !hungryPlan) {
            hungryPlan = true;
            foodPoints = 16;
        }
        return false;
    }

    private String heldFood() {
        return body().inventory().counts().keySet().stream().filter(job.pack.items()::isFood)
            .max(Comparator.comparingInt(job.pack.items()::nutrition)).orElse(null);
    }

    private boolean receiveHelp(long tick) {
        if (job.chest() == null || incoming.isEmpty()) return false;
        var ask = new LinkedHashMap<String, Integer>();
        incoming.forEach((item, quota) -> {
            int stored = job.supply.available(job.chest(), item, body().id(), tick);
            if (stored > 0) ask.put(item, body().inventory().count(item) + Math.min(quota, stored));
        });
        if (ask.isEmpty()) return false;
        begin(tick, job.supply.fetch(body(), ask), null);
        return true;
    }

    private Inventory projected(Inventory inventory) {
        if (pendingStep == null) return inventory;
        var counts = new LinkedHashMap<>(inventory.counts());
        int ready = (int) pending.snapshot().get("count") * job.pack.recipes().get(pendingStep.recipeId()).count();
        counts.merge(pendingStep.result(), ready, Integer::sum);
        return new Inventory(counts, inventory.freeSlots(), inventory.uses());
    }

    private Task taskFor(GatherStep work, String equip, long tick) {
        var rules = job.rules();
        return switch (work) {
            case GatherStep.Gather mine -> new MineBlocks(ops, job.context, job.pack, mine, job::reach, job.trees,
                rules, job.home(), startY, job.request.visionRadius(), job.request.exploreCap() == 0);
            case GatherStep.Hunt hunt -> new HuntAnimals(ops, job.context, hunt.entityType(), hunt.item(), hunt.weapon(), false,
                hunt.count(), hunt.itemCount(), job.request.visionRadius(), rules);
            case GatherStep.Shear shear -> new HuntAnimals(ops, job.context, shear.entityType(), shear.item(),
                equip == null ? "minecraft:shears" : equip, true, shear.count(), shear.itemCount(), job.request.visionRadius(), rules);
            case GatherStep.Craft craft -> pending != null && job.pack.recipes().get(craft.recipeId())
                .consume(body().inventory().counts(), craft.times()) == null ? null :
                    new CraftItems(ops, craft, job.pack, job.supply, rules, job.context.drops());
            case GatherStep.Smelt smelt -> pending == null ? job.supply.station(Station.FURNACE)
                .map(cell -> new FurnaceBatch(ops, smelt, cell, job.pack, rules)).orElse(null) : null;
            case GatherStep.PlaceStation place -> {
                if (pending != null && !body().inventory().has("minecraft:" + place.kind(), 1)) yield null;
                station = new GatherStation(ops, job.supply, "minecraft:" + place.kind(), rules);
                yield station;
            }
            case GatherStep.Transform transform -> pending != null && !body().inventory().has(transform.input(), 1) ? null
                : new TransformBlocks(ops, transform, job.context, job.supply, tools, rules);
            case GatherStep.Equip gear -> null;
        };
    }

    private Task single(String op, java.util.function.Supplier<com.vulpine.mcb.core.body.Action> action) {
        return new WorkTask(ops) {
            @Override void advance(long tick) {
                if (!ops.active()) ops.start(tick, op, null, action);
                else {
                    var result = ops.poll(tick);
                    if (result != null) {
                        if (result.ok()) done();
                        else fail(result.reason());
                    }
                }
            }
        };
    }

    private Map<String, Integer> remaining() {
        var wants = new LinkedHashMap<String, Integer>();
        (help.isEmpty() ? wanted : help).forEach((item, n) -> {
            int remaining = n - job.count(item, delivered);
            if (remaining > 0) wants.put(item, remaining);
        });
        return wants;
    }

    private Map<String, Integer> deliveryItems(Map<String, Integer> wants) {
        var items = new LinkedHashMap<String, Integer>();
        wants.forEach((item, count) -> {
            int remaining = count;
            for (String member : job.planner.members(item)) {
                int already = items.getOrDefault(member, 0);
                int n = Math.min(remaining, Math.max(0, body().inventory().count(member) - already));
                if (n > 0) items.merge(member, n, Integer::sum);
                remaining -= n;
            }
        });
        return items;
    }

    private void begin(long tick, Task next, GatherStep work) {
        task = next;
        step = work;
        started = tick;
        taskOrigin = body().pose().cell();
        beforeTask = body().inventory().counts();
        runTask(tick);
    }

    private void runTask(long tick) {
        if (!(task instanceof WorkTask)) ops.idle(tick, "fetching_helper_supplies", true);
        Task.Status status = task.tick(tick);
        if (status != Task.Status.RUNNING) finish(tick, status);
    }

    private void finish(long tick, Task.Status status) {
        Task completed = task;
        task = null;
        var work = step;
        step = null;
        String reason = completed.reason();
        ops.board.releaseWork();
        if (completed instanceof Delivery delivery && !delivery.sent().isEmpty()) {
            delivery.sent().forEach((i, n) -> delivered.merge(i, n, Integer::sum));
            if (help.isEmpty()) job.delivered(delivery.sent());
        }
        if (status == Task.Status.DONE) {
            if (completed == station) {
                if (work instanceof GatherStep.PlaceStation placed) {
                    job.supply.noteStation(Station.valueOf(placed.kind().toUpperCase(Locale.ROOT)), station.cell());
                } else job.setChest(station.cell());
            }
            if (work != null) {
                lastFinished = work.getClass().getSimpleName();
                job.context.hub().emit(job.id(), "job_step_done", Map.of("step", ++sequence, "body", body().id(),
                    "kind", lastFinished));
            }
        } else {
            ops.failure(reason);
        }
        station = null;
        boolean changed = !body().inventory().counts().equals(beforeTask) || !body().pose().cell().equals(taskOrigin);
        if (changed || completed instanceof GatherStation && status == Task.Status.DONE) {
            usefulWork.progress(tick, body().pose());
            if (heldFood() == null || !body().inventory().counts().equals(beforeTask)) attemptedFood = null;
        } else if (status == Task.Status.FAILED || work != null || completed instanceof com.vulpine.mcb.core.supply.Fetch) {
            var verdict = usefulWork.check(tick, reason.isEmpty() ? "no_item_change" : reason, null, false,
                started, body().pose(), body().pose());
            if (verdict.stops(false)) ops.stalled = verdict.stopReason();
        }
        if (status == Task.Status.FAILED && missingResource(reason) && pending == null) {
            Cell point = exploration.pollFirst();
            if (point == null) settle(reason);
            else begin(tick, new Explore(ops, Explore.surfaceNear(point, job.reach()), job.rules()), null);
        } else if (status == Task.Status.FAILED) {
            outcome = reason;
            idleUntil = tick + 1;
        }
    }

    private static boolean missingResource(String reason) {
        return Set.of("no_source_in_view", "no_reachable_source", "no_animals_in_view").contains(reason);
    }

    private void settle(String reason) {
        settled = true;
        outcome = reason;
        ops.wait = reason.isEmpty() ? "done" : reason;
    }

    void cancel() {
        if (task != null) task.cancel();
        if (pending != null) pending.cancel();
        ops.cancel();
        ops.board.releaseAll();
    }

    List<GatherPlanner.Missing> missing() {
        if (plan != null && !plan.missing().isEmpty()) return plan.missing();
        if (outcome.isEmpty() || !settled) return List.of();
        return remaining().keySet().stream().map(i -> new GatherPlanner.Missing(i, outcome)).toList();
    }

    Map<String, Integer> surplus() { return plan == null ? Map.of() : plan.surplus(); }

    List<Map<String, Object>> planRows() {
        if (plan == null) return List.of();
        var rows = new ArrayList<Map<String, Object>>();
        int index = 0;
        for (var planned : plan.steps()) {
            String item = switch (planned) {
                case GatherStep.Gather s -> s.item();
                case GatherStep.Craft s -> s.result();
                case GatherStep.Smelt s -> s.result();
                case GatherStep.Transform s -> s.output();
                case GatherStep.Hunt s -> s.item();
                case GatherStep.Shear s -> s.item();
                case GatherStep.Equip s -> s.item();
                case GatherStep.PlaceStation s -> "minecraft:" + s.kind();
            };
            int count = switch (planned) {
                case GatherStep.Gather s -> s.itemCount();
                case GatherStep.Hunt s -> s.itemCount();
                case GatherStep.Shear s -> s.itemCount();
                case GatherStep.Craft s -> s.resultCount();
                case GatherStep.Smelt s -> s.resultCount();
                case GatherStep.Transform s -> s.resultCount();
                default -> 1;
            };
            rows.add(Map.of("step", ++index, "kind", planned.getClass().getSimpleName(), "item", item, "count", count,
                "done", 0, "owner", body().id(), "status", planned == step || planned == pendingStep ? "running" : "ready"));
        }
        return List.copyOf(rows);
    }

    Map<String, Object> snapshot() {
        var data = new LinkedHashMap<String, Object>();
        data.put("state", ops.wait);
        data.put("step", step == null ? lastFinished : step.getClass().getSimpleName());
        data.put("mined", ops.mined);
        data.put("killed", ops.killed);
        data.put("crafted", ops.crafted);
        data.put("smelted", ops.smelted);
        data.put("picked", ops.picked);
        data.put("walk_ticks", ops.walkTicks);
        data.put("act_ticks", ops.actTicks);
        data.put("idle_ticks", ops.idleTicks);
        data.put("stalls", ops.watch.stalls().size() + usefulWork.stalls().size());
        data.put("failed", Map.copyOf(ops.failures));
        return Collections.unmodifiableMap(data);
    }
}
