package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** The host's restock: a gather job over the short items, on the builder's own body, with what the build protects and keeps. */
public final class GatherErrandTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    /** A gather job that ends as told after {@code after} ticks, and remembers what it was asked and given. */
    private static final class Fake implements Job {
        final JobRequest request;
        final List<Object> joined = new ArrayList<>();
        final List<Long> ticks = new ArrayList<>();
        JobStatus status = JobStatus.RUNNING;
        String stop;
        String cancelled;
        Fake(JobRequest request) { this.request = request; }
        public String id() { return request.id(); }
        public String kind() { return "gather"; }
        public void tick(long tick) { ticks.add(tick); }
        public JobStatus status() { return status; }
        public Map<String, Object> snapshot() {
            var m = new LinkedHashMap<String, Object>();
            m.put("stop", stop);
            return m;
        }
        public void join(Body body) { joined.add(body); }
        public void leave(String bodyId) { }
        @Override public void suspend(String bodyId, String reason) { }
        @Override public void resume(String bodyId) { }
        public void cancel(String why) { cancelled = why; status = JobStatus.CANCELLED; }
    }

    public static void main(String[] args) {
        var made = new ArrayList<Fake>();
        var restock = new GatherErrand((request, context) -> { var f = new Fake(request); made.add(f); return f; }, null, "house");
        Set<Cell> walls = new TreeSet<>(Set.of(new Cell(1, 64, 2), new Cell(3, 65, 4)));
        var task = restock.errand(null, Map.of("minecraft:oak_planks", 12), walls, Set.of("minecraft:oak_door"));
        check(made.isEmpty(), "nothing starts before the first tick");
        check(task.tick(1) == Task.Status.RUNNING, "running while the gather runs");
        var job = made.getFirst();
        check(job.request.id().equals("house"), "under the build's id, for its crew's stock");
        check(job.kind().equals("gather") && job.request.kind().equals("gather"), "a gather job");
        check(job.joined.size() == 1, "the body joins it");
        var payload = job.request.payload();
        check(payload.get("want").equals(Map.of("minecraft:oak_planks", 12)), "wants " + payload.get("want"));
        check(payload.get("keep").equals(List.of("minecraft:oak_door")), "keeps " + payload.get("keep"));
        check(payload.get("protected_cells").equals(java.util.Set.of(new Cell(1, 64, 2), new Cell(3, 65, 4))), "protects " + payload.get("protected_cells"));
        check(!payload.containsKey("deliver"), "what it gets stays with the body");
        check(Integer.valueOf(0).equals(payload.get("carry_logs")) && Integer.valueOf(0).equals(payload.get("spare_pickaxes")),
            "the errand gets what the build lacks, no spare logs or pickaxes: " + payload);
        check(Boolean.TRUE.equals(payload.get("starter_tools")), "but the tools to get it with: " + payload);
        task.tick(2);
        check(job.ticks.equals(List.of(1L, 2L)), "ticked with the build");
        check(made.size() == 1, "one job per errand");
        job.status = JobStatus.DONE;
        check(task.tick(3) == Task.Status.DONE && task.reason().isEmpty(), "done when the gather is");
        check(task.tick(4) == Task.Status.DONE, "and stays done");

        var failing = restock.errand(null, Map.of("minecraft:glass", 3), Set.of(), Set.of());
        failing.tick(1);
        var second = made.get(1);
        second.status = JobStatus.FAILED;
        second.stop = "nothing_found";
        check(failing.tick(2) == Task.Status.FAILED && failing.reason().equals("nothing_found"), "fails with the gather's reason");

        var cancelling = restock.errand(null, Map.of("minecraft:glass", 3), Set.of(), Set.of());
        cancelling.tick(1);
        cancelling.cancel();
        check(made.get(2).cancelled != null, "cancelling stops the gather");
        check(cancelling.tick(2) == Task.Status.FAILED && cancelling.reason().equals("cancelled"), "and the task reads cancelled");

        check(!payload.containsKey("reserve"), "nothing reserved, nothing said: " + payload);
        var reserving = restock.errand(null, Map.of("minecraft:glass", 3), Set.of(), Set.of(),
            Map.of("minecraft:oak_log", 4, "minecraft:stick", 0));
        reserving.tick(1);
        var reserved = made.get(3).request.payload();
        check(Map.of("minecraft:oak_log", 4).equals(reserved.get("reserve")), "leaves what the build still needs " + reserved);
        reserving.cancel();
        var none = restock.errand(null, Map.of("minecraft:glass", 3), Set.of(), Set.of(), Map.of("minecraft:stick", 0));
        none.tick(1);
        check(!made.get(4).request.payload().containsKey("reserve"), "a reserve of nothing is left out");
        none.cancel();

        var refused = new GatherErrand((request, context) -> { throw new IllegalArgumentException("bad_request: want"); }, null, "house")
            .errand(null, Map.of("minecraft:glass", 3), Set.of(), Set.of());
        check(refused.tick(1) == Task.Status.FAILED && refused.reason().equals("bad_request: want"), "a refused request fails with its reason");
        System.out.println("GatherErrandTest ok (" + checks + " checks)");
    }
}
