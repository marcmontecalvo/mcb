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
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

public final class GatherJob implements Job {
    public static final String KIND = "gather";
    private static final Set<String> CHESTS = Set.of("minecraft:chest", "minecraft:barrel", "minecraft:trapped_chest");

    final GamePack pack;
    final JobContext context;
    final GatherRequest request;
    final GatherPlanner planner;
    final TreeFelling trees;
    final SupplyLedger supply;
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
    private Cell chest;
    private boolean reassess = true;
    private boolean stalled;
    private long tick;

    public static JobFactory factory(GamePack pack, Function<WorldView, ReachWorld> reach, TreeFelling trees) {
        return (request, context) -> new GatherJob(request, context, pack, reach, trees);
    }

    private GatherJob(JobRequest job, JobContext context, GamePack pack, Function<WorldView, ReachWorld> reach, TreeFelling trees) {
        this.id = job.id();
        this.context = context;
        this.pack = pack;
        this.reach = reach;
        this.trees = trees;
        this.request = GatherRequest.read(job.payload());
        this.planner = new GatherPlanner(pack);
        this.home = request.home();
        this.chest = request.container();
        var recipes = new RecipeBook();
        for (var recipe : pack.recipes().all()) {
            if (GatherSources.STATIONS.contains(recipe.station())) recipes.add(recipe);
        }
        supply = new SupplyLedger(id, context.hub().claims(), context.world(), pack.items(), recipes, StationSpots.reach(this::reach));
        supply.walkRules(this::rules);
        if (chest != null) supply.addContainer(chest);
    }

    @Override public String id() { return id; }
    @Override public String kind() { return KIND; }
    @Override public JobStatus status() { return status; }
    ReachWorld reach() { return reach.apply(context.world()); }
    Cell home() { return home; }
    Cell chest() { return chest; }

    void setChest(Cell cell) {
        chest = cell;
        supply.addContainer(cell);
    }

    WalkRules rules() {
        var protectedCells = new TreeSet<Cell>();
        if (chest != null) protectedCells.add(chest);
        for (Station station : List.of(Station.CRAFTING_TABLE, Station.FURNACE)) supply.station(station).ifPresent(protectedCells::add);
        return WalkRules.OPEN.withProtected(protectedCells).withNoFallDamage();
    }

    Set<Station> stations() {
        var found = java.util.EnumSet.noneOf(Station.class);
        for (Station station : List.of(Station.CRAFTING_TABLE, Station.FURNACE)) {
            if (supply.station(station).isPresent()) found.add(station);
        }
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
        if (!reassess && workers.values().stream().allMatch(GatherWorker::settled)) {
            if (shortage(request.deliver() ? delivered : have()).isEmpty()) end(JobStatus.DONE, "done");
            else {
                context.hub().emit(id, "job_missing", Map.of("items", missing()));
                end(JobStatus.FAILED, "missing");
            }
            return;
        }
        phase(workers.values().stream().anyMatch(GatherWorker::smelting) ? "smelting" : "gathering");
    }

    private void allocate() {
        if (chest == null) {
            context.scan().find(new WorldScan.Query(CHESTS, home, 24, 6, 12, 1)).stream()
                .findFirst().ifPresent(found -> setChest(found.cell()));
        }
        var remaining = shortage(delivered);
        var bodies = workers.values().stream().map(GatherWorker::body).toList();
        var allocation = WantSplitter.divide(remaining, bodies, planner, (body, item) ->
            bodies.size() == 1 ? 0 : planner.plan(Map.of(item, 1), body.inventory(), new GatherPlanner.Options(
                stations(), Set.of(), null, 0, false, null)).cost());
        allocation.forEach((body, want) -> workers.get(body).assign(want));
        if (chest != null) assignHelp(allocation);
        reassess = false;
    }

    private void assignHelp(Map<String, Map<String, Integer>> allocation) {
        var idle = allocation.entrySet().stream().filter(e -> e.getValue().isEmpty()).map(e -> workers.get(e.getKey())).iterator();
        for (var owner : workers.values()) {
            if (!idle.hasNext()) break;
            if (allocation.get(owner.body().id()).isEmpty()) continue;
            var plan = owner.plan(allocation.get(owner.body().id()), false);
            var raw = plan.steps().stream().filter(GatherStep.Gather.class::isInstance)
                .map(GatherStep.Gather.class::cast).filter(s -> s.itemCount() > 1
                    && !planner.members(s.item()).isEmpty()).findFirst().orElse(null);
            if (raw == null || planner.members(raw.item()).stream().anyMatch(request.wants()::containsKey)) continue;
            var helper = idle.next();
            int assist = Math.max(1, raw.itemCount() / 2);
            helper.help(raw.item(), assist);
            owner.acceptHelp(raw.item(), assist);
        }
    }

    void delivered(Map<String, Integer> sent) {
        sent.forEach((item, n) -> delivered.merge(item, n, Integer::sum));
    }

    private Map<String, Integer> have() {
        var counts = new TreeMap<>(delivered);
        workers.values().forEach(worker -> worker.body().inventory().counts().forEach((i, n) -> counts.merge(i, n, Integer::sum)));
        var have = new LinkedHashMap<String, Integer>();
        request.wants().keySet().forEach(item -> {
            int n = count(item, counts);
            if (n > 0) have.put(item, n);
        });
        return have;
    }

    int count(String item, Map<String, Integer> inventory) {
        if (!item.startsWith("#")) return inventory.getOrDefault(item, 0);
        if (inventory.containsKey(item)) return inventory.get(item);
        return planner.members(item).stream().mapToInt(i -> inventory.getOrDefault(i, 0)).sum();
    }

    private Map<String, Integer> shortage(Map<String, Integer> inventory) {
        var left = new LinkedHashMap<String, Integer>();
        request.wants().forEach((item, n) -> {
            int gap = n - count(item, inventory);
            if (gap > 0) left.put(item, gap);
        });
        return left;
    }

    private List<Map<String, Object>> missing() {
        var result = new ArrayList<Map<String, Object>>();
        workers.values().forEach(worker -> worker.missing().forEach(m -> {
            var row = Map.<String, Object>of("item", m.item(), "reason", m.reason());
            if (!result.contains(row)) result.add(row);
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
        result.put("short", shortage(have()));
        result.put("plan", workers.values().stream().flatMap(w -> w.planRows().stream()).toList());
        result.put("bodies", bodies);
        result.put("stations", supply.snapshot(tick).get("stations"));
        result.put("furnaces", workers.values().stream().filter(GatherWorker::smelting).map(GatherWorker::furnace).toList());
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
        if (finish == JobStatus.DONE) phase("done");
    }
}
