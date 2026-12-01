package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobFactory;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.supply.RecipeBook;
import com.vulpine.mcb.core.supply.StationSpots;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

public final class GatherJob implements Job {
    public static final String KIND = "gather";

    final GamePack pack;
    final JobContext context;
    final GatherRequest request;
    final GatherPlanner planner;
    final SupplyLedger supply;
    final Wants wants;
    final FurnaceBook furnaces;
    final DeliveryChest chest;
    final HelpDesk help = new HelpDesk();
    final WalkTurn walks = new WalkTurn();
    private final String id;
    private final Function<WorldView, ReachWorld> reach;
    private final Map<String, GatherWorker> workers = new LinkedHashMap<>();
    private final Map<String, Map<String, Object>> departed = new LinkedHashMap<>();
    private final Map<String, Integer> delivered = new TreeMap<>();
    private final Map<String, Long> milestones = new LinkedHashMap<>();
    private JobStatus status = JobStatus.RUNNING;
    private String phase = "planning";
    private String stop;
    private Cell home;
    private boolean reassess = true;
    private boolean stalled;
    private long tick;

    public static JobFactory factory(GamePack pack, Function<WorldView, ReachWorld> reach) {
        return (request, context) -> new GatherJob(request, context, pack, reach);
    }

    private GatherJob(JobRequest job, JobContext context, GamePack pack, Function<WorldView, ReachWorld> reach) {
        this.id = job.id();
        this.context = context;
        this.pack = pack;
        this.reach = reach;
        this.request = GatherRequest.read(job.payload());
        this.planner = new GatherPlanner(pack);
        this.home = request.home();
        this.wants = new Wants(planner::members);
        var recipes = new RecipeBook();
        for (var recipe : pack.recipes().all()) {
            if (GatherSources.STATIONS.contains(recipe.station())) recipes.add(recipe);
        }
        supply = new SupplyLedger(id, context.hub().claims(), context.world(), pack.items(), recipes, StationSpots.reach(this::reach));
        supply.walkRules(this::rules);
        supply.protect(this::kept);
        furnaces = new FurnaceBook(id, context.hub().claims(), context.world(), pack);
        chest = new DeliveryChest(id, context, supply);
        if (request.container() != null) chest.set(request.container());
    }

    @Override public String id() { return id; }
    @Override public String kind() { return KIND; }
    @Override public JobStatus status() { return status; }
    ReachWorld reach() { return reach.apply(context.world()); }
    Cell home() { return home; }
    long now() { return tick; }

    /** Blocks no body of this job takes or builds on: those it was told to leave and those of another running job. */
    boolean kept(Cell cell) {
        return request.protectedCells().contains(cell) || context.hub().ownedByOther(id, cell);
    }

    WalkRules rules() {
        var protectedCells = new TreeSet<>(request.protectedCells());
        if (chest.chosen() != null) protectedCells.add(chest.chosen());
        supply.station(Station.CRAFTING_TABLE).ifPresent(protectedCells::add);
        protectedCells.addAll(furnaces.cells());
        return WalkRules.OPEN.withProtected(protectedCells).withNoFallDamage();
    }

    Set<Station> stations() {
        var found = EnumSet.noneOf(Station.class);
        if (supply.station(Station.CRAFTING_TABLE).isPresent()) found.add(Station.CRAFTING_TABLE);
        if (furnaces.any(tick).isPresent()) found.add(Station.FURNACE);
        return found;
    }

    @Override public void join(Body body) {
        if (home == null) home = body.pose().cell();
        workers.put(body.id(), new GatherWorker(this, body));
        supply.track(body);
        reassess = true;
    }

    @Override public void leave(String bodyId) {
        var worker = workers.remove(bodyId);
        if (worker == null) return;
        worker.cancel();
        departed.put(bodyId, worker.snapshot());
        furnaces.left(bodyId);
        help.left(bodyId);
        supply.untrack(bodyId);
        reassess = true;
    }

    @Override public void tick(long now) {
        if (status.terminal()) return;
        tick = now;
        if (workers.isEmpty()) {
            end(JobStatus.FAILED, stalled ? "stalled" : "missing");
            return;
        }
        furnaces.tick(now);
        if (reassess) allocate();
        for (GatherWorker worker : List.copyOf(workers.values())) {
            worker.tick(now);
            if (worker.ops.stalled != null || worker.body().vitals().health() <= 0) {
                stalled = true;
                String why = worker.body().vitals().health() <= 0 ? "died" : worker.ops.stalled;
                worker.ops.wait = why.equals("died") ? why : "stalled";
                context.hub().emit(id, "job_worker_stalled", Map.of("body", worker.body().id(), "reason", why));
                context.hub().leave(id, worker.body().id());
            }
        }
        if (workers.isEmpty()) {
            end(JobStatus.FAILED, stalled ? "stalled" : "missing");
            return;
        }
        if (!reassess && workers.values().stream().allMatch(w -> w.settled() || help.helps(w.body().id()))) {
            if (lacking().isEmpty()) end(JobStatus.DONE, "done");
            else {
                context.hub().emit(id, "job_missing", Map.of("items", missing()));
                end(JobStatus.FAILED, "missing");
            }
            return;
        }
        phase(!furnaces.batches().isEmpty() ? "smelting" : "gathering");
    }

    private void allocate() {
        chest.current(home, tick);
        help.clearQuotas();
        furnaces.adopt(workers.keySet().iterator().next());
        var remaining = wants.shortage(request.wants(), delivered);
        var bodies = workers.values().stream().map(GatherWorker::body).toList();
        var allocation = WantSplitter.divide(remaining, bodies, wants, this::owned, (body, item) ->
            bodies.size() == 1 ? 0 : planner.plan(Map.of(item, 1), body.inventory(), new GatherPlanner.Options(
                stations(), Set.of(), null, 0, false, null)).cost());
        allocation.forEach((body, want) -> workers.get(body).assign(want));
        if (chest.chosen() != null) assignHelp(allocation);
        reassess = false;
    }

    private void assignHelp(Map<String, Map<String, Integer>> allocation) {
        var idle = allocation.entrySet().stream().filter(e -> e.getValue().isEmpty()).map(e -> workers.get(e.getKey())).iterator();
        for (var owner : workers.values()) {
            if (!idle.hasNext()) break;
            if (allocation.get(owner.body().id()).isEmpty()) continue;
            var plan = owner.planFor(allocation.get(owner.body().id()), owner.body().inventory());
            var raw = plan.steps().stream().filter(GatherStep.Gather.class::isInstance)
                .map(GatherStep.Gather.class::cast).filter(s -> s.itemCount() > 1
                    && !planner.members(s.item()).isEmpty()).findFirst().orElse(null);
            if (raw == null || planner.members(raw.item()).stream().anyMatch(request.wants()::containsKey)) continue;
            var helper = idle.next();
            help.quota(helper.body().id(), raw.item(), Math.max(1, raw.itemCount() / 2));
        }
    }

    /** What counts as a body's: what it carries and what cooks for it. */
    private Map<String, Integer> owned(Body body) {
        var counts = new TreeMap<>(body.inventory().counts());
        furnaces.keptBy(body.id()).forEach(batch -> counts.merge(batch.step.result(), batch.output(), Integer::sum));
        return counts;
    }

    /** Another body's batch came out in this one's inventory, so the shares no longer fit what is held. */
    void collected(FurnaceBook.Batch batch, String by) {
        if (!by.equals(batch.keeper)) reassess = true;
    }

    void delivered(Map<String, Integer> sent) {
        sent.forEach((item, n) -> delivered.merge(item, n, Integer::sum));
    }

    private Map<String, Integer> carried() {
        var counts = new TreeMap<>(delivered);
        workers.values().forEach(worker -> worker.body().inventory().counts().forEach((i, n) -> counts.merge(i, n, Integer::sum)));
        return counts;
    }

    private Map<String, Integer> have() {
        return wants.have(request.wants(), carried());
    }

    /** What the job still owes: wants not held, or not delivered when they are to be. */
    private Map<String, Integer> lacking() {
        return wants.shortage(request.wants(), request.deliver() ? delivered : carried());
    }

    private List<Map<String, Object>> missing() {
        var result = new ArrayList<Map<String, Object>>();
        var lacking = lacking();
        workers.values().forEach(worker -> worker.lost().forEach((item, reason) -> {
            var row = Map.<String, Object>of("item", item, "reason", reason);
            if (lacking.containsKey(item) && !result.contains(row)) result.add(row);
        }));
        return result;
    }

    @Override public Map<String, Object> snapshot() {
        var bodies = new LinkedHashMap<>(departed);
        workers.forEach((body, worker) -> bodies.put(body, worker.snapshot()));
        var result = new LinkedHashMap<String, Object>();
        result.put("phase", phase);
        result.put("want", request.wants());
        result.put("have", have());
        result.put("short", wants.shortage(request.wants(), carried()));
        result.put("plan", workers.values().stream().flatMap(w -> w.planRows().stream()).toList());
        result.put("bodies", bodies);
        result.put("stations", supply.snapshot(tick).get("stations"));
        result.put("furnaces", furnaces.snapshot());
        result.put("missing", missing());
        var surplus = new TreeMap<String, Integer>();
        workers.values().forEach(w -> w.surplus().forEach((item, n) -> surplus.merge(item, n, Integer::sum)));
        result.put("surplus", surplus);
        result.put("stop", stop);
        result.put("milestones", Map.copyOf(milestones));
        return Collections.unmodifiableMap(result);
    }

    private void phase(String next) {
        if (phase.equals(next)) return;
        phase = next;
        milestones.putIfAbsent(next, tick);
        context.hub().emit(id, "job_phase", Map.of("phase", next));
    }

    @Override public void cancel(String why) {
        if (!status.terminal()) end(JobStatus.CANCELLED, "cancelled");
    }

    private void end(JobStatus finish, String reason) {
        status = finish;
        stop = reason;
        workers.values().forEach(GatherWorker::cancel);
        furnaces.releaseAll();
        if (finish == JobStatus.DONE) phase("done");
    }
}
