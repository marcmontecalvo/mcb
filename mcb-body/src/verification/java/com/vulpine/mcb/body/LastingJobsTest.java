package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

/** A job that asked to outlive the server: over stops, crashes, lost bodies and orders, through the server's own ops. */
public final class LastingJobsTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    private static final Gson GSON = new Gson();

    /** Counts its ticks, and goes on counting from what it saved. */
    private static final class Counter implements Job {
        final JobRequest request;
        final TreeSet<String> crew = new TreeSet<>();
        int count;
        boolean finish;
        JobStatus status = JobStatus.RUNNING;

        Counter(JobRequest request) {
            this.request = request;
            if (Boolean.TRUE.equals(request.progress().get("refuse"))) throw new IllegalArgumentException("bad_saved: count");
            if (request.progress().get("count") instanceof Number n) count = n.intValue();
        }

        @Override public String id() { return request.id(); }
        @Override public String kind() { return "count"; }
        @Override public void join(Body body) { crew.add(body.id()); }
        @Override public void leave(String bodyId) { crew.remove(bodyId); }
        @Override public void tick(long tick) {
            count++;
            if (crew.isEmpty()) status = JobStatus.FAILED;
            else if (finish) status = JobStatus.DONE;
        }
        @Override public void cancel(String why) { status = JobStatus.CANCELLED; }
        @Override public JobStatus status() { return status; }
        @Override public Map<String, Object> snapshot() { return Map.of("count", count); }
        @Override public Optional<Saved> saved() {
            return Optional.of(new Saved(Box.of(new Cell(0, 64, 0), new Cell(5, 70, 5)), Map.of("count", count)));
        }
    }

    private record Feed() implements WorldFeed {
        @Override public String dimension() { return "minecraft:overworld"; }
        @Override public EntityView entities() { return (x, y, z, radius) -> List.of(); }
        @Override public DropView drops() { return (x, y, z, radius) -> List.of(); }
        @Override public WorldScan scan() { return query -> List.of(); }
        @Override public WorldView world() { return c -> "minecraft:air"; }
        @Override public Watch watch(Box box, WorldChanges changes) { return () -> { }; }
    }

    /** One run of the server over the world in {@code folder}. */
    private static final class Server {
        final Map<String, ScriptJobTest.FakeBody> bodies = new LinkedHashMap<>();
        final Map<String, String> names = new HashMap<>(), dimensions = new HashMap<>();
        final List<String> events = new ArrayList<>();
        final Map<String, Counter> made = new HashMap<>();
        final JobHub hub = new JobHub();
        final ServerJobs jobs;
        long tick, seq;

        Server(Path folder) {
            hub.register("count", (r, c) -> { var job = new Counter(r); made.put(r.id(), job); return job; });
            hub.register("script", ScriptJob::create);
            var port = new ServerJobs.Bodies() {
                @Override public Body body(String id) {
                    if (!bodies.containsKey(id)) throw new IllegalStateException("unknown_body: " + id);
                    return bodies.get(id);
                }
                @Override public String dimension(String id) { return dimensions.getOrDefault(id, "minecraft:overworld"); }
                @Override public void stop(String id, String why) { }
                @Override public List<String> ready() { return List.copyOf(bodies.keySet()); }
                @Override public String name(String id) { return names.get(id); }
            };
            jobs = new ServerJobs("launch", hub, port, d -> new Feed(), new ServerCrews("launch", port, d -> new Feed().world()),
                    new ServerProjects(folder), (type, data) -> events.add(type));
        }

        Server spawn(String id, String name) {
            bodies.put(id, new ScriptJobTest.FakeBody(id));
            names.put(id, name);
            return this;
        }

        void despawn(String id) { bodies.remove(id); jobs.bodyGone(id); }

        Server ticks(int n) {
            for (int i = 0; i < n; i++) jobs.tick(++tick);
            return this;
        }

        void op(String op, Object... kv) {
            var request = new LinkedHashMap<String, Object>();
            for (int i = 0; i < kv.length; i += 2) request.put((String) kv[i], kv[i + 1]);
            events.clear();
            jobs.handle(op, request, ++seq);
        }

        Server build(String id, String... crew) {
            op("job_start", "job_id", id, "kind", "count", "bodies", List.of(crew), "survives_restart", true, "margin", 2);
            check(events.get(0).equals("job_start_done"), "started: " + events);
            return this;
        }

        JsonObject job(String id) { return GSON.fromJson(jobs.snapshotJson(id), JsonObject.class); }
        String status(String id) { return jobs.snapshotJson(id) == null ? null : job(id).get("status").getAsString(); }
        int count(String id) { return job(id).getAsJsonObject("state").get("count").getAsInt(); }
        String parked() { return GSON.fromJson(jobs.indexJson(), JsonObject.class).getAsJsonArray("parked").toString(); }
    }

    private static Path world() throws IOException { return Files.createTempDirectory("lasting").resolve(ServerProjects.FOLDER); }

    private static long files(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) return 0;
        try (var found = Files.list(folder)) { return found.filter(f -> f.toString().endsWith(".gz")).count(); }
    }

    public static void main(String[] args) throws IOException {
        stopAndStart();
        theHostTakesTheBodiesOutFirst();
        crash();
        orders();
        endings();
        refusals();
        System.out.println("LastingJobsTest: " + checks + " checks passed");
    }

    private static void stopAndStart() throws IOException {
        Path world = world();
        var first = new Server(world).spawn("a1", "Ada").spawn("b1", "Bo");
        first.op("job_start", "job_id", "short", "kind", "script", "bodies", List.of("b1"), "hold", true);
        first.op("job_cancel", "job_id", "short");
        first.build("tower", "a1", "b1").ticks(10);
        first.jobs.close();
        check(first.status("tower").equals("PARKED"), "set aside: " + first.status("tower"));
        check(first.parked().contains("\"waits_for\":[\"Ada\",\"Bo\"]"), first.parked());

        var second = new Server(world);
        check(second.status("tower").equals("PARKED"), "known from the start");
        second.ticks(5).spawn("x", "Eve").ticks(5);
        check(second.status("tower").equals("PARKED"), "nobody else goes on with it");
        check(second.jobs.ownedByOther("x", "minecraft:overworld", new Cell(2, 65, 2)), "its site is its own meanwhile");
        second.spawn("a2", "Ada").ticks(1);
        check(second.status("tower").equals("RUNNING") && second.hub.jobOf("a2").orElse("").equals("tower"), "the first one back goes on");
        check(second.made.get("tower").request.payload().get("bodies").equals(List.of("a2"))
                && ((Number) second.made.get("tower").request.payload().get("margin")).intValue() == 2, "the same request, for the body it has now");
        second.ticks(3);
        check(second.count("tower") >= 13, "from where it was: " + second.count("tower"));
        second.dimensions.put("b2", "minecraft:the_nether");
        second.spawn("b2", "Bo").ticks(2);
        check(second.hub.jobOf("b2").isEmpty(), "not from another world");
        second.dimensions.remove("b2");
        second.ticks(1);
        check(second.made.get("tower").crew.equals(new TreeSet<>(List.of("a2", "b2"))), "the other joins it");
        second.jobs.close();
        var third = new Server(world).spawn("a3", "Ada").spawn("b3", "Bo").ticks(1);
        check(third.made.get("tower").crew.size() == 2, "again, both at once");
    }

    /** On a normal stop the companion host despawns its bodies before the server goes down. */
    private static void theHostTakesTheBodiesOutFirst() throws IOException {
        Path world = world();
        var s = new Server(world).spawn("a1", "Ada").spawn("b1", "Bo").build("tower", "a1", "b1").ticks(4);
        s.despawn("a1");
        s.ticks(1);
        check(s.status("tower").equals("RUNNING"), "the other works on");
        s.despawn("b1");
        s.ticks(1);
        check(s.status("tower").equals("PARKED"), "nobody left: set aside, not failed: " + s.status("tower"));
        s.spawn("b2", "Bo").ticks(1);
        check(s.status("tower").equals("RUNNING"), "a bot that comes back goes on without a restart");
        s.despawn("b2");
        s.ticks(1);
        s.jobs.close();
        var next = new Server(world).spawn("a9", "Ada").ticks(1);
        check(next.status("tower").equals("RUNNING"), "and over a restart, the one who left first too");
        next.bodies.remove("a9");
        next.jobs.bodyDied("a9", "zombie");
        next.ticks(1);
        check(next.status("tower").equals("PARKED") && next.parked().contains("[\"Bo\"]"), "Ada died; Bo is waited for: " + next.parked());

        var alone = new Server(world()).spawn("a1", "Ada").build("hut", "a1").ticks(1);
        alone.bodies.remove("a1");
        alone.jobs.bodyDied("a1", "zombie");
        alone.ticks(2);
        check(alone.status("hut").equals("FAILED"), "the only one died: it ends as it always did, " + alone.status("hut"));

        var two = new Server(world()).spawn("a1", "Ada").spawn("b1", "Bo").build("barn", "a1", "b1").ticks(1);
        two.bodies.remove("a1");
        two.jobs.bodyDied("a1", "fall");
        two.ticks(1);
        check(two.status("barn").equals("RUNNING") && two.hub.jobOf("a1").isEmpty(), "Bo builds on while Ada is dead");
        two.spawn("a2", "Ada").ticks(1);
        check("barn".equals(two.hub.jobOf("a2").orElse("")), "back from the dead she goes on with it: " + two.hub.jobOf("a2"));
    }

    private static void crash() throws IOException {
        Path world = world();
        var s = new Server(world).spawn("a1", "Ada").build("tower", "a1").ticks(7);
        check(new Server(world).spawn("a2", "Ada").ticks(1).count("tower") <= 2, "never saved: from the start");
        s.ticks(1);
        s.jobs.saved();
        s.ticks(20);
        var after = new Server(world).spawn("a2", "Ada").ticks(1);
        check(after.count("tower") >= 8 && after.count("tower") < 20, "from the last save of the world: " + after.count("tower"));
    }

    private static void orders() throws IOException {
        Path world = world();
        var s = new Server(world).spawn("a1", "Ada").build("tower", "a1").ticks(2);
        s.op("job_stop", "body", "a1");
        check(s.status("tower").equals("CANCELLED") && files(world) == 0, "stopped is over, at once on disk too");

        s.build("dome", "a1").ticks(2);
        s.despawn("a1");
        s.ticks(1);
        s.op("job_cancel", "job_id", "dome");
        check(s.events.get(0).equals("job_cancel_done") && s.status("dome").equals("CANCELLED") && files(world) == 0, "a waiting one can be cancelled: " + s.events);
        s.spawn("a2", "Ada").ticks(2);
        check(s.hub.jobOf("a2").isEmpty(), "and does not come back");

        s.spawn("b1", "Bo").build("wall", "a2", "b1").ticks(1);
        s.op("job_leave", "job_id", "wall", "body", "b1");
        s.jobs.close();
        var next = new Server(world).spawn("b2", "Bo").ticks(2);
        check(next.status("wall").equals("PARKED"), "who was taken out of it does not go on with it");
        next.spawn("a3", "Ada");
        next.op("job_start", "job_id", "other", "kind", "script", "bodies", List.of("a3"), "hold", true);
        next.ticks(2);
        check(next.status("wall").equals("CANCELLED") && files(world) == 0, "its only bot was given other work first: " + next.status("wall"));
    }

    private static void endings() throws IOException {
        Path world = world();
        var s = new Server(world).spawn("a1", "Ada").build("tower", "a1").ticks(2);
        s.jobs.saved();
        s.made.get("tower").finish = true;
        s.ticks(1);
        check(s.status("tower").equals("DONE") && files(world) == 2, "done: kept until the world with its last block is saved");
        s.jobs.saved();
        check(files(world) == 0, "then gone");

        s.op("job_start", "job_id", "plain", "kind", "count", "bodies", List.of("a1"));
        s.jobs.close();
        check(s.status("plain").equals("CANCELLED") && files(world) == 0, "a job that did not ask ends with the server");
    }

    private static void refusals() throws IOException {
        Path world = world();
        var s = new Server(world).spawn("a1", "Ada");
        s.op("job_start", "job_id", "t", "kind", "count", "bodies", List.of("a1"), "survives_restart", "yes");
        check(s.events.get(0).equals("job_start_failed") && s.hub.jobOf("a1").isEmpty(), "true or false: " + s.events);

        new ServerProjects(world).write(new ServerProjects.Project(new JobHub.Parked("tower", "count", "minecraft:overworld",
                Box.of(new Cell(0, 64, 0), new Cell(1, 65, 1)), Map.of(), Map.of("refuse", true)), java.util.Set.of("Ada")));
        var next = new Server(world).spawn("a2", "Ada").ticks(3);
        check(next.status("tower").equals("FAILED"), "it cannot go on, and says so: " + next.status("tower"));
        check(next.job("tower").toString().contains("bad_saved: count"), next.job("tower").toString());
        check(files(world) == 0 && next.hub.jobOf("a2").isEmpty(), "set aside on disk; the bot is free");
    }
}
