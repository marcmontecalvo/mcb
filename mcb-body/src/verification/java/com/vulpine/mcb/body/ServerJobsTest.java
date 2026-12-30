package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.Box3;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The server's job ops, events and published snapshots over fake ports and the real job hub. */
public final class ServerJobsTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    private static final Gson GSON = new Gson();
    private static final Map<String, ScriptJobTest.FakeBody> BODIES = new HashMap<>();
    private static final List<String> EVENT_TYPES = new ArrayList<>();
    private static final List<Map<String, Object>> EVENT_DATA = new ArrayList<>();
    private static final List<String> STOPPED = new ArrayList<>(), FEEDS = new ArrayList<>();
    private static final java.util.Set<String> NOT_READY = new java.util.HashSet<>();
    private static int opened, closed;
    private static long seq;

    private static final class Watch implements WorldFeed.Watch {
        boolean shut;
        @Override public void close() { if (!shut) { shut = true; closed++; } }
    }

    private static final Cell TABLE = new Cell(9, 65, 10);

    /** The fake world's shapes: air is empty, all else a cube. The live registry is not up in this JVM. */
    private static final BlockShapes CUBES = new BlockShapes() {
        @Override public List<Box3> collision(String state) {
            return state.equals("minecraft:air") ? List.of() : List.of(new Box3(0, 0, 0, 1, 1, 1));
        }

        @Override public List<Box3> outline(String state) { return collision(state); }
    };

    private record Feed() implements WorldFeed {
        @Override public String dimension() { return "minecraft:overworld"; }
        @Override public EntityView entities() { return (x, y, z, radius) -> List.of(); }
        @Override public DropView drops() { return (x, y, z, radius) -> List.of(); }
        @Override public WorldScan scan() { return query -> List.of(); }
        @Override public WorldView world() { return c -> c.y() > 319 ? "minecraft:void_air" : c.equals(TABLE) ? "minecraft:crafting_table" : "minecraft:air"; }
        @Override public Watch watch(Box box, WorldChanges changes) { opened++; return new ServerJobsTest.Watch(); }
    }

    /** A job with a status to set that throws from its tick when told to. */
    private static final class Plain implements Job {
        final String id;
        JobStatus status = JobStatus.RUNNING;
        boolean breaks;
        long ticks;
        Plain(String id) { this.id = id; }
        @Override public String id() { return id; }
        @Override public String kind() { return "plain"; }
        @Override public void join(Body body) { }
        @Override public void leave(String bodyId) { }
        @Override public void tick(long tick) { ticks++; if (breaks) throw new IllegalStateException("broken tick"); }
        @Override public void cancel(String why) { status = JobStatus.CANCELLED; }
        @Override public JobStatus status() { return status; }
        @Override public Map<String, Object> snapshot() { return Map.of("ticks", ticks); }
        @Override public java.util.Set<Cell> keeps() { return keeps; }
        java.util.Set<Cell> keeps = java.util.Set.of();
    }

    private static JobHub hub() {
        var hub = new JobHub();
        hub.register("script", ScriptJob::create);
        return hub;
    }

    private static ServerJobs server(JobHub hub) {
        for (String id : List.of("a", "b", "c")) BODIES.put(id, new ScriptJobTest.FakeBody(id));
        var bodies = new ServerJobs.Bodies() {
            @Override
            public Body body(String id) {
                var body = BODIES.get(id);
                if (body == null) throw new IllegalStateException("unknown_body: " + id);
                if (NOT_READY.contains(id)) throw new IllegalStateException("body_not_ready: " + id);
                return body;
            }

            @Override public String dimension(String id) { return id.equals("c") ? "minecraft:the_nether" : null; }
            @Override public String name(String id) { return BODIES.containsKey(id) ? "bot-" + id : null; }
            @Override public void stop(String id, String why) { body(id); STOPPED.add(id + " " + why); }
            @Override public List<String> ready() { return BODIES.keySet().stream().filter(id -> !NOT_READY.contains(id)).sorted().toList(); }
        };
        ServerJobs.Worlds worlds = dimension -> {
            FEEDS.add(String.valueOf(dimension));
            if ("nowhere".equals(dimension)) throw new IllegalArgumentException("unknown_dimension: nowhere");
            return new Feed();
        };
        var crews = new ServerCrews("launch-1", bodies, dimension -> new Feed().world());
        return new ServerJobs("launch-1", hub, bodies, worlds, crews,
                new ServerProjects(java.nio.file.Path.of("build", "no-projects")), (type, data) -> { EVENT_TYPES.add(type); EVENT_DATA.add(data); });
    }

    private static void op(ServerJobs s, String op, Object... kv) {
        var request = new LinkedHashMap<String, Object>();
        for (int i = 0; i < kv.length; i += 2) request.put((String) kv[i], kv[i + 1]);
        EVENT_TYPES.clear();
        EVENT_DATA.clear();
        s.handle(op, request, ++seq);
    }

    private static Map<String, Object> reply() { return EVENT_DATA.get(0); }
    private static void ok(String type) { check(EVENT_TYPES.get(0).equals(type), "expected " + type + " got " + EVENT_TYPES); }
    private static void failed(String op, String reason) {
        check(EVENT_TYPES.get(0).equals(op + "_failed") && reply().get("reason").equals(reason), op + " should fail " + reason + ": " + EVENT_TYPES + " " + EVENT_DATA);
    }

    private static JsonObject snapshot(ServerJobs s, String id) {
        String json = s.snapshotJson(id);
        return json == null ? null : GSON.fromJson(json, JsonObject.class);
    }

    private static List<String> index(ServerJobs s, String key) {
        var out = new ArrayList<String>();
        GSON.fromJson(s.indexJson(), JsonObject.class).getAsJsonArray(key).forEach(e -> out.add(e.getAsString()));
        return out;
    }

    private static int bodyCount(ServerJobs s, String id) { return snapshot(s, id).getAsJsonArray("bodies").size(); }

    public static void main(String[] args) {
        arenaAttack();
        var hub = hub();
        hub.register("boom", (r, c) -> {
            c.watch(Box.of(new Cell(0, 0, 0), new Cell(1, 1, 1)), (cell, o, n) -> { });
            throw new IllegalArgumentException("bad_request: boom");
        });
        var s = server(hub);
        check(ServerJobs.handles("job_start") && !ServerJobs.handles("goto"), "handles names the job ops");
        check(s.snapshotJson("none") == null && index(s, "running").isEmpty(), "empty server");
        check(GSON.fromJson(s.indexJson(), JsonObject.class).get("launch_id").getAsString().equals("launch-1"),
                "GET /jobs carries the launch id a bridge client checks");

        // job_start success: events in order, snapshot JSON.
        op(s, "job_start", "job_id", "j1", "kind", "script", "bodies", List.of("a"), "hold", true,
                "watch", List.of(List.of(0, 0, 0), List.of(2, 2, 2)));
        check(EVENT_TYPES.equals(List.of("job_start_done", "job_started", "job_joined")), "start events in order: " + EVENT_TYPES);
        check(EVENT_DATA.get(0).get("job_id").equals("j1") && EVENT_DATA.get(0).get("bodies").equals(List.of("a")), "start reply");
        check(EVENT_DATA.get(2).get("body").equals("a") && EVENT_DATA.get(2).get("job_id").equals("j1"), "joined names the body and the job");
        check(snapshot(s, "j1").get("status").getAsString().equals("RUNNING"), "snapshot JSON has the status");
        check(snapshot(s, "j1").get("launch_id").getAsString().equals("launch-1"), "a snapshot carries the launch id");
        check(index(s, "running").equals(List.of("j1")) && s.jobOf("a").orElse("").equals("j1"), "indexed running; body in job");
        check(opened == 1 && closed == 0, "the watch is open");

        // job_start failures.
        op(s, "job_start", "job_id", "j1", "kind", "script"); failed("job_start", "job_exists");
        op(s, "job_start", "job_id", "j2", "kind", "nope"); failed("job_start", "unknown_kind");
        op(s, "job_start", "job_id", "j2", "kind", "script", "bodies", List.of("zz")); failed("job_start", "unknown_body");
        op(s, "job_start", "job_id", "j2", "kind", "script", "bodies", List.of("a")); failed("job_start", "body_in_job");
        op(s, "job_start", "job_id", "j2", "kind", "script", "dimension", "nowhere"); failed("job_start", "unknown_dimension");
        op(s, "job_start", "job_id", "j2", "kind", "script", "hold", "x"); failed("job_start", "bad_request");
        check(reply().get("detail").equals("hold") && reply().get("job_id").equals("j2"), "bad_request names the field");
        op(s, "job_start", "kind", "script"); failed("job_start", "bad_request");
        check(!reply().containsKey("job_id"), "no job id to echo");
        check(s.snapshotJson("j2") == null && s.jobOf("b").isEmpty(), "failed starts leave nothing behind");
        op(s, "job_bogus"); failed("job_bogus", "unknown_job_op");

        // A factory that registers a watch and then throws leaves no watch open.
        int openedBefore = opened, closedBefore = closed;
        op(s, "job_start", "job_id", "j3", "kind", "boom"); failed("job_start", "bad_request");
        check(opened == openedBefore + 1 && closed == closedBefore + 1, "the failed factory's watch was closed");

        // join / leave.
        op(s, "job_join", "job_id", "j1", "body", "b");
        ok("job_join_done");
        check(EVENT_TYPES.contains("job_joined") && s.jobOf("b").orElse("").equals("j1") && bodyCount(s, "j1") == 2, "join admits the body");
        op(s, "job_join", "job_id", "j1", "body", "b"); failed("job_join", "body_in_job");
        op(s, "job_join", "job_id", "nojob", "body", "c"); failed("job_join", "no_running_job");
        op(s, "job_join", "job_id", "j1", "body", "zz"); failed("job_join", "unknown_body");
        op(s, "job_leave", "job_id", "j1", "body", "b");
        ok("job_leave_done");
        check(EVENT_TYPES.contains("job_left") && s.jobOf("b").isEmpty(), "leave frees the body");
        op(s, "job_leave", "job_id", "j1", "body", "b"); failed("job_leave", "not_in_job");
        op(s, "job_leave", "job_id", "nojob", "body", "b"); failed("job_leave", "not_in_job");

        // bodyGone: leaves at the next tick, job_body_gone first.
        op(s, "job_join", "job_id", "j1", "body", "c");
        s.bodyGone("zz");
        s.bodyGone("c");
        EVENT_TYPES.clear();
        s.tick(5);
        check(EVENT_TYPES.equals(List.of("job_body_gone", "job_left")), "gone body: " + EVENT_TYPES);
        check(s.jobOf("c").isEmpty() && s.jobOf("a").isPresent(), "only the gone body left");
        EVENT_TYPES.clear();
        s.tick(6);
        check(EVENT_TYPES.isEmpty(), "nothing more on the next tick");

        // bodyDied: as bodyGone at the next tick, and job_body_gone says the death and the killer.
        op(s, "job_join", "job_id", "j1", "body", "c");
        s.bodyDied("c", "minecraft:player");
        s.bodyDied("zz", null);
        check(s.jobOf("c").isPresent(), "a death is not dealt with inside the tick it came in");
        EVENT_TYPES.clear(); EVENT_DATA.clear();
        s.tick(7);
        check(EVENT_TYPES.equals(List.of("job_body_gone", "job_left")), "dead body: " + EVENT_TYPES);
        Map<String, Object> gone = EVENT_DATA.getFirst();
        check(Boolean.TRUE.equals(gone.get("died")) && "minecraft:player".equals(gone.get("killed_by")) && "c".equals(gone.get("body")),
            "the death and its killer: " + gone);
        check(s.jobOf("c").isEmpty() && s.jobOf("a").isPresent(), "only the dead body left");
        op(s, "job_join", "job_id", "j1", "body", "c");
        s.bodyDied("c", "fall");
        s.bodyGone("c");
        EVENT_TYPES.clear(); EVENT_DATA.clear();
        s.tick(8);
        check(EVENT_TYPES.equals(List.of("job_body_gone", "job_left")) && Boolean.TRUE.equals(EVENT_DATA.getFirst().get("died")),
            "a body that died and then left is told once, as a death: " + EVENT_TYPES + " " + EVENT_DATA);

        // cancel: ends the job, closes the watch, moves it to finished.
        op(s, "job_cancel", "job_id", "j1", "why", "because");
        ok("job_cancel_done");
        check(EVENT_TYPES.indexOf("job_cancelled") > 0 && EVENT_TYPES.contains("job_ended"), "cancel events: " + EVENT_TYPES);
        check(snapshot(s, "j1").get("status").getAsString().equals("CANCELLED"), "cancelled snapshot");
        check(closed == closedBefore + 2, "the cancelled job's watch is closed");
        check(index(s, "finished").equals(List.of("j1")) && index(s, "running").isEmpty(), "finished in the index");
        check(s.jobOf("a").isEmpty(), "the body is free");
        op(s, "job_cancel", "job_id", "j1"); failed("job_cancel", "no_running_job");

        // A job that ends by itself closes its watches.
        int c0 = closed;
        op(s, "job_start", "job_id", "j4", "kind", "script", "bodies", List.of("a"), "watch", List.of(List.of(0, 0, 0), List.of(1, 1, 1)));
        check(closed == c0 && index(s, "running").equals(List.of("j4")), "open while running");
        s.tick(10);
        check(snapshot(s, "j4").get("status").getAsString().equals("DONE"), "no steps: DONE on the first tick");
        check(closed == c0 + 1 && index(s, "finished").contains("j4"), "the ended job's watch closed and it is finished");

        // close() cancels running jobs and closes watches.
        op(s, "job_start", "job_id", "j5", "kind", "script", "hold", true, "watch", List.of(List.of(0, 0, 0), List.of(1, 1, 1)));
        op(s, "job_start", "job_id", "j6", "kind", "script", "hold", true, "bodies", List.of("b"));
        int c1 = closed;
        s.close();
        check(snapshot(s, "j5").get("status").getAsString().equals("CANCELLED") && snapshot(s, "j6").get("status").getAsString().equals("CANCELLED"), "close cancels running jobs");
        check(closed == c1 + 1 && index(s, "running").isEmpty(), "close closes the watches");

        brokenJob();
        overAtOnce();
        queued();
        stopped();
        dimensions();
        buildKind();
        ownerKept();
        keptCells();

        // Retention is the hub's: what it forgets is not served.
        var s2 = server(hub());
        int total = JobHub.KEEP_FINISHED + 6;
        for (int i = 0; i < total; i++) {
            op(s2, "job_start", "job_id", "k" + i, "kind", "script", "hold", true);
            op(s2, "job_cancel", "job_id", "k" + i);
        }
        check(s2.snapshotJson("k0") == null && s2.snapshotJson("k5") == null, "the oldest finished snapshots are evicted");
        check(s2.snapshotJson("k6") != null && s2.snapshotJson("k" + (total - 1)) != null, "the newest are kept");
        var finished = index(s2, "finished");
        check(finished.size() == JobHub.KEEP_FINISHED && finished.get(0).equals("k6"), "the index lists the kept ones in order");

        owned();
        System.out.println("ServerJobsTest ok (" + checks + " checks)");
    }

    /** A job that owns one cell. */
    private static final class Keeper implements Job {
        final String id;
        final Cell cell;
        Keeper(String id, Cell cell) { this.id = id; this.cell = cell; }
        @Override public String id() { return id; }
        @Override public String kind() { return "keeper"; }
        @Override public void join(Body body) { }
        @Override public void leave(String bodyId) { }
        @Override public void tick(long tick) { }
        @Override public void cancel(String why) { }
        @Override public JobStatus status() { return JobStatus.RUNNING; }
        @Override public Map<String, Object> snapshot() { return Map.of(); }
        @Override public boolean owns(Cell c) { return c.equals(cell); }
    }

    /** What a walk that belongs to no job (the goto op) is asked to leave alone: what a running job owns, in its dimension. */
    private static void owned() {
        var hub = hub();
        var kept = new Cell(3, 65, 3);
        hub.register("keeper", (request, context) -> new Keeper(request.id(), kept));
        var s = server(hub);
        op(s, "job_start", "job_id", "keeper", "kind", "keeper", "bodies", List.of("a"));
        ok("job_start_done");
        check(s.ownedByOther("b", "minecraft:overworld", kept), "a body with no job keeps off the cells of a running job");
        check(!s.ownedByOther("b", "minecraft:overworld", kept.offset(1, 0, 0)), "and off no others");
        check(!s.ownedByOther("b", "minecraft:the_nether", kept), "nothing of another dimension");
        check(!s.ownedByOther("a", "minecraft:overworld", kept), "the cells of a body's own job are its own");
    }

    private static void buildKind() {
        var hub = hub();
        var held = new ServerJobs[1];
        hub.register("build", new BuildJobs(() -> com.vulpine.mcb.core.reach.BlockTable.fromPack("{\"blocks\":{}}", "{}", "{}"),
                CUBES, (job, context) -> held[0].stock(job), (request, context) -> { throw new IllegalArgumentException("no gather in this test"); },
                p -> null));
        var s = server(hub);
        held[0] = s;
        var template = Map.<String, Object>of("schema", 1, "size", List.of(1, 1, 1), "palette", List.of("minecraft:air"), "blocks", "AAA=");
        op(s, "job_start", "job_id", "house", "kind", "build", "bodies", List.of("a"),
                "template", template, "origin", List.of(5, 65, 5), "phase", "details");
        ok("job_start_done");
        int before = closed;
        s.tick(1);
        var result = snapshot(s, "house");
        check(result.get("status").getAsString().equals("DONE"), "resumed build completes against live air: " + result);
        check(result.getAsJsonObject("state").getAsJsonObject("bodies").has("a"), "build snapshot has worker metrics");
        check(result.getAsJsonObject("state").get("scaffolds_count").getAsInt() == 0, "the snapshot counts the scaffolds it lists");
        check(closed == before + 1, "build watch closed on completion");

        refusals(s, template);
        check(GSON.fromJson(s.indexJson(), JsonObject.class).getAsJsonArray("kept").size() == 1, "the finished house stays kept: " + s.indexJson());
        op(s, "job_start", "job_id", "again", "kind", "build", "bodies", List.of("b"), "template", template, "origin", List.of(5, 65, 5));
        failed("job_start", "kept_cells");
        check(reply().get("detail").equals("house"), "a template over a kept house is refused, naming it: " + reply());
        op(s, "job_release", "job_id", "house");
        ok("job_release_done");
        overTheWire(s);
        chestsHere(s, template);
    }

    /** A player beside a house half built says "the chests here": the barrels the house itself has are among those seen, and are furniture. */
    private static void chestsHere(ServerJobs s, Map<String, Object> template) {
        op(s, "job_start", "job_id", "here", "kind", "build", "bodies", List.of("a"), "template", template, "origin", List.of(5, 65, 5),
            "supply_chests", List.of(List.of(5, 65, 5), List.of(9, 65, 9)), "chests_here", true);
        ok("job_start_done");
        op(s, "job_cancel", "job_id", "here");
    }

    /** Each field of the payload, refused by name, with nothing watched and nothing running. */
    private static void refusals(ServerJobs s, Map<String, Object> template) {
        int watched = opened;
        refused(s, template, "phase", "phase", "roof");
        refused(s, template, "phase", "phase", 3);
        refused(s, template, "bodies", "bodies", List.of());
        refused(s, template, "origin", "origin", List.of(1, 2));
        refused(s, template, "origin: 5,400,5 is outside the world", "origin", List.of(5, 400, 5));
        refused(s, template, "margin", "margin", 17);
        refused(s, template, "rotation", "rotation", 45);
        refused(s, template, "mirror", "mirror", "yes");
        refused(s, template, "supply_chests", "supply_chests", List.of(List.of(1, 2)));
        refused(s, template, "supply_chests: 5,65,5 is inside the template", "supply_chests", List.of(List.of(5, 65, 5)));
        refused(s, template, "chests_here", "chests_here", "yes");
        refused(s, template, "furnaces", "furnaces", List.of(List.of(1, 2)));
        refused(s, template, "furnaces: 5,65,5 is inside the template", "furnaces", List.of(List.of(5, 65, 5)));
        refused(s, template, "protected_cells: 5,65,5 is inside the template", "protected_cells", List.of(List.of(5, 65, 5)));
        refused(s, template, "crafting_table: 5,65,5 is inside the template", "crafting_table", List.of(5, 65, 5));
        refused(s, template, "crafting_table", "crafting_table", "here");
        refused(s, template, "scaffolds", "scaffolds", java.util.Collections.nCopies(4097, List.of(0, 0, 0)));
        refused(s, template, "template", "template", "house");
        badTemplate(s, template, "template.schema", "schema", 3);
        badTemplate(s, template, "template.size", "size", List.of(1, 1, 0));
        badTemplate(s, template, "template.size: three whole numbers", "size", List.of(1, 1));
        badTemplate(s, template, "template.size: 17039360 cells, at most 16777216", "size", List.of(512, 512, 65));
        badTemplate(s, template, "template.palette", "palette", "air");
        badTemplate(s, template, "template.palette: unknown block minecraft:no_such", "palette", List.of("minecraft:air", "minecraft:no_such"));
        badTemplate(s, template, "template.palette: block state names", "palette", List.of("minecraft:air", 4));
        badTemplate(s, template, "template: build file palette entry 0 must be minecraft:air", "palette", List.of("minecraft:stone"));
        badTemplate(s, template, "template: build file block data does not match its size", "size", List.of(1, 1, 2));
        badTemplate(s, template, "template: build file block index outside the palette", "blocks", "AQA=");
        badTemplate(s, template, "template.blocks", "blocks", 7);
        check(opened == watched && index(s, "running").isEmpty(), "a refused build leaves no watch and no job");
        check(s.jobOf("a").isEmpty(), "and its bodies are free");
    }

    private static void refused(ServerJobs s, Map<String, Object> template, String detail, String field, Object value) {
        var request = new LinkedHashMap<String, Object>(Map.of("job_id", "invalid", "kind", "build", "bodies", List.of("a"),
                "template", template, "origin", List.of(5, 65, 5)));
        request.put(field, value);
        EVENT_TYPES.clear();
        EVENT_DATA.clear();
        s.handle("job_start", request, ++seq);
        failed("job_start", "bad_request");
        check(reply().get("detail").equals(detail), "expected detail " + detail + ": " + reply());
    }

    private static void badTemplate(ServerJobs s, Map<String, Object> template, String detail, String field, Object value) {
        var changed = new LinkedHashMap<>(template);
        changed.put(field, value);
        refused(s, changed, detail, "template", changed);
    }

    /** The bridge parses a request with Gson, so every number of the payload is a double and every list a JSON list. */
    private static void overTheWire(ServerJobs s) {
        Map<String, Object> request = GSON.fromJson("""
            {"op":"job_start","job_id":"wire","kind":"build","bodies":["a","b"],"phase":"structure","margin":1,"rotation":90,
             "origin":[5,65,5],"supply_chests":[[9,65,9]],"scaffolds":[[3,65,3]],"crafting_table":[9,65,10],"furnaces":[[9,65,11]],
             "template":{"schema":1,"size":[2,1,1],"palette":["minecraft:air","minecraft:oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]"],
                         "blocks":"AQAAAA==","materials":{"minecraft:oak_stairs":1}}}
            """, new com.google.gson.reflect.TypeToken<Map<String, Object>>() { }.getType());
        EVENT_TYPES.clear();
        EVENT_DATA.clear();
        s.handle("job_start", request, ++seq);
        ok("job_start_done");
        var state = snapshot(s, "wire").getAsJsonObject("state");
        check(state.get("total").getAsInt() == 1 && state.getAsJsonObject("bodies").size() == 2, "the house and both bodies: " + state);
        check(state.getAsJsonArray("crafting_table").get(2).getAsInt() == 10, "the known table is the job's: " + state);
        check(state.getAsJsonArray("furnaces").size() == 1
            && state.getAsJsonArray("furnaces").get(0).getAsJsonArray().get(2).getAsInt() == 11,
            "a stage's furnace is the crew's again: " + state);
        check(state.get("scaffolds_count").getAsInt() == 0, "a saved scaffold that is gone is not adopted");
        op(s, "job_cancel", "job_id", "wire");
        check(snapshot(s, "wire").get("status").getAsString().equals("CANCELLED") && s.jobOf("b").isEmpty(), "cancelled, bodies free");
    }

    /** A job whose tick throws is served as failed with its error; the job beside it keeps running. */
    private static void brokenJob() {
        var hub = hub();
        var made = new HashMap<String, Plain>();
        hub.register("plain", (r, c) -> {
            c.watch(Box.of(new Cell(0, 0, 0), new Cell(1, 1, 1)), (cell, o, n) -> { });
            var job = new Plain(r.id());
            made.put(r.id(), job);
            return job;
        });
        var s = server(hub);
        op(s, "job_start", "job_id", "bad", "kind", "plain", "bodies", List.of("a"));
        op(s, "job_start", "job_id", "good", "kind", "plain", "bodies", List.of("b"));
        int before = closed;
        made.get("bad").breaks = true;
        EVENT_TYPES.clear();
        EVENT_DATA.clear();
        s.tick(1);
        check(EVENT_TYPES.equals(List.of("job_error", "job_ended")), "the broken job's events: " + EVENT_TYPES);
        check(EVENT_DATA.get(0).get("job_id").equals("bad") && EVENT_DATA.get(0).get("where").equals("tick")
                && String.valueOf(EVENT_DATA.get(0).get("error")).contains("broken tick"), "job_error says where and what");
        check(snapshot(s, "bad").get("status").getAsString().equals("FAILED")
                && snapshot(s, "bad").getAsJsonObject("state").get("error").getAsString().contains("broken tick"), "served as failed with its error");
        check(index(s, "running").equals(List.of("good")) && index(s, "finished").equals(List.of("bad")), "only the broken job ended");
        check(made.get("good").ticks == 1 && closed == before + 1, "the other job ticked; the broken one's watch closed");
        check(s.jobOf("a").isEmpty() && s.jobOf("b").isPresent(), "the broken job's body is free");
        s.tick(2);
        check(made.get("good").ticks == 2 && made.get("bad").ticks == 1, "the broken job is not ticked again");
    }

    private static JsonObject queuedEntry(ServerJobs s, int i) {
        return GSON.fromJson(s.indexJson(), JsonObject.class).getAsJsonArray("queued").get(i).getAsJsonObject();
    }

    private static int queuedCount(ServerJobs s) {
        return GSON.fromJson(s.indexJson(), JsonObject.class).getAsJsonArray("queued").size();
    }

    /** A job for a busy body waits and starts by itself; it can be cancelled and replaced. */
    private static void queued() {
        var s = server(hub());
        op(s, "job_start", "job_id", "q1", "kind", "script", "bodies", List.of("a"), "hold", true, "when", "queue");
        ok("job_start_done");
        check(reply().get("queued").equals(false) && index(s, "running").equals(List.of("q1")), "a free body starts at once");
        op(s, "job_start", "job_id", "q2", "kind", "script", "bodies", List.of("a"), "hold", true, "when", "queue");
        ok("job_start_done");
        check(reply().get("queued").equals(true) && EVENT_TYPES.contains("job_queued"), "a busy one waits: " + EVENT_TYPES);
        check(queuedEntry(s, 0).get("id").getAsString().equals("q2") && queuedEntry(s, 0).get("position").getAsInt() == 1, "indexed queued");
        check(snapshot(s, "q2").get("status").getAsString().equals("QUEUED"), "its snapshot says so");
        op(s, "job_start", "job_id", "q2", "kind", "script", "bodies", List.of("b")); failed("job_start", "job_exists");
        op(s, "job_start", "job_id", "q9", "kind", "script", "bodies", List.of("b"), "when", "soon"); failed("job_start", "bad_request");
        op(s, "job_start", "job_id", "q9", "kind", "script", "bodies", List.of("b"), "when", "queue", "replace", true); failed("job_start", "bad_request");
        op(s, "job_start", "job_id", "q9", "kind", "script", "bodies", List.of("zz"), "when", "queue"); failed("job_start", "unknown_body");
        op(s, "job_start", "job_id", "q3", "kind", "script", "bodies", List.of("a"), "hold", "x", "when", "queue");
        op(s, "job_cancel", "job_id", "q1");
        s.tick(1);
        check(index(s, "running").equals(List.of("q2")) && s.jobOf("a").orElse("").equals("q2"), "the next one started");
        op(s, "job_cancel", "job_id", "q2");
        s.tick(2);
        check(snapshot(s, "q3").get("status").getAsString().equals("FAILED") && queuedCount(s) == 0, "one that cannot start ends: " + snapshot(s, "q3"));
        check(snapshot(s, "q3").getAsJsonObject("state").get("reason").getAsString().equals("bad_request"), "with the reason");

        NOT_READY.add("a");
        op(s, "job_start", "job_id", "q4", "kind", "script", "bodies", List.of("a"), "hold", true, "when", "queue");
        s.tick(3);
        check(queuedCount(s) == 1, "a respawning body is waited for");
        NOT_READY.clear();
        s.tick(4);
        check(index(s, "running").equals(List.of("q4")), "and works once it is back");

        op(s, "job_start", "job_id", "q5", "kind", "script", "bodies", List.of("a"), "hold", true, "when", "queue");
        op(s, "job_start", "job_id", "q6", "kind", "script", "bodies", List.of("a"), "hold", "x", "replace", true); failed("job_start", "bad_request");
        check(index(s, "running").equals(List.of("q4")) && queuedCount(s) == 1, "a bad replacement changes nothing");
        op(s, "job_start", "job_id", "q6", "kind", "script", "bodies", List.of("a"), "hold", true, "replace", true);
        ok("job_start_done");
        check(index(s, "running").equals(List.of("q6")) && queuedCount(s) == 0, "a replacement ends what runs and what waits");
        check(snapshot(s, "q5").get("status").getAsString().equals("CANCELLED"), "the one that waited is cancelled");
        op(s, "job_start", "job_id", "q7", "kind", "script", "bodies", List.of("a"), "when", "queue");
        op(s, "job_cancel", "job_id", "q7");
        ok("job_cancel_done");
        check(EVENT_TYPES.contains("job_dequeued") && queuedCount(s) == 0, "a waiting job is cancelled by id: " + EVENT_TYPES);
        op(s, "job_start", "job_id", "q8", "kind", "script", "bodies", List.of("a"), "when", "queue");
        s.stopAll("player_stop");
        check(index(s, "running").isEmpty() && queuedCount(s) == 0 && s.jobOf("a").isEmpty(), "stopAll ends everything");
    }

    /** job_stop ends what one body does, and only that. */
    private static void stopped() {
        var s = server(hub());
        op(s, "job_start", "job_id", "s1", "kind", "script", "bodies", List.of("a", "b"), "hold", true);
        op(s, "job_start", "job_id", "s2", "kind", "script", "bodies", List.of("a"), "when", "queue");
        STOPPED.clear();
        op(s, "job_stop", "body", "a", "why", "stop_now");
        ok("job_stop_done");
        check(reply().get("stopped").equals("s1") && reply().get("cancelled").equals(List.of("s2")), "what it ended: " + reply());
        check(index(s, "running").equals(List.of("s1")) && s.jobOf("a").isEmpty() && s.jobOf("b").isPresent(), "the crew goes on without it");
        check(STOPPED.equals(List.of("a stop_now")), "its own walk is stopped too: " + STOPPED);
        op(s, "job_stop", "body", "b");
        check(snapshot(s, "s1").get("status").getAsString().equals("CANCELLED"), "the last body's stop cancels the job");
        op(s, "job_stop", "body", "b");
        ok("job_stop_done");
        check(!reply().containsKey("stopped") && reply().get("cancelled").equals(List.of()), "stopping an idle body is fine");
        op(s, "job_stop", "body", "zz"); failed("job_stop", "unknown_body");
        op(s, "job_stop"); failed("job_stop", "bad_request");

        // a player's /mcb stop of one companion: its work ends, another body's goes on
        op(s, "job_start", "job_id", "p1", "kind", "script", "bodies", List.of("a"), "hold", true);
        op(s, "job_start", "job_id", "p2", "kind", "script", "bodies", List.of("b"), "hold", true);
        op(s, "job_start", "job_id", "p3", "kind", "script", "bodies", List.of("a"), "when", "queue");
        STOPPED.clear();
        s.stop("a", "player_stop");
        check(index(s, "running").equals(List.of("p2")) && queuedCount(s) == 0, "only that body's work: " + index(s, "running"));
        check(STOPPED.equals(List.of("a player_stop")), "and its walk: " + STOPPED);
    }

    /** A finished build's cells stay kept: the index lists them, job_release lets them go, and only that does. */
    private static void keptCells() {
        var hub = hub();
        hub.register("house", (r, c) -> {
            var job = new Plain(r.id());
            job.keeps = java.util.Set.of(new Cell(1, 1, 1), new Cell(2, 1, 1));
            job.status = JobStatus.DONE;
            return job;
        });
        var s = server(hub);
        check(GSON.fromJson(s.indexJson(), JsonObject.class).getAsJsonArray("kept").isEmpty(), "nothing kept at first");
        check(ServerJobs.handles("job_release"), "job_release is a job op");
        op(s, "job_start", "job_id", "h1", "kind", "house", "bodies", List.of("a"));
        ok("job_start_done");
        var kept = GSON.fromJson(s.indexJson(), JsonObject.class).getAsJsonArray("kept");
        check(kept.size() == 1, "the finished build is kept: " + s.indexJson());
        var one = kept.get(0).getAsJsonObject();
        check(one.get("id").getAsString().equals("h1") && one.get("kind").getAsString().equals("plain")
            && one.get("dimension").getAsString().equals("minecraft:overworld") && one.get("cells").getAsInt() == 2,
            "id, kind, dimension, cell count: " + one);
        op(s, "job_start", "job_id", "h1", "kind", "house", "bodies", List.of("b")); failed("job_start", "job_exists");
        op(s, "job_release", "job_id", "zz"); failed("job_release", "no_kept_job");
        check(reply().get("job_id").equals("zz"), "the failure names the job");
        op(s, "job_release", "job_id", "h1");
        ok("job_release_done");
        check(reply().get("job_id").equals("h1") && reply().get("cells").equals(2), "released: " + reply());
        check(EVENT_TYPES.contains("job_released"), "the hub's event is forwarded: " + EVENT_TYPES);
        check(GSON.fromJson(s.indexJson(), JsonObject.class).getAsJsonArray("kept").isEmpty(), "gone from the index");
        op(s, "job_release", "job_id", "h1"); failed("job_release", "no_kept_job");
        op(s, "job_release"); failed("job_release", "bad_request");
    }

    /** A start that is refused leaves the crew of the job that runs under that id as it was. */
    private static void ownerKept() {
        var s = server(hub());
        op(s, "job_start", "job_id", "o1", "kind", "script", "bodies", List.of("a"), "hold", true);
        var request = new com.vulpine.mcb.core.job.JobRequest("o1", "script", Map.of());
        var stock = s.stock(request);
        op(s, "crew_assign", "body", "b", "crew", "solo");
        ok("crew_assign_done");
        op(s, "job_start", "job_id", "o1", "kind", "script", "bodies", List.of("b"), "hold", true); failed("job_start", "job_exists");
        check(s.stock(request) == stock, "a duplicate id does not take over the running job's crew");
        op(s, "job_start", "job_id", "o1", "kind", "script", "bodies", List.of("b"), "hold", true, "replace", true); failed("job_start", "job_exists");
        check(s.stock(request) == stock, "nor does a duplicate that would replace");
        op(s, "job_start", "job_id", "o1", "kind", "script", "bodies", List.of("c"), "dimension", "minecraft:the_end", "hold", true); failed("job_start", "job_exists");
        check(s.stock(request) == stock, "nor one in another dimension");
        check(s.jobOf("b").isEmpty() && s.jobOf("a").equals(java.util.Optional.of("o1")), "and the bodies are where they were");
    }

    /** A job is in the world its request names, else where its first body is. */
    private static void dimensions() {
        var s = server(hub());
        FEEDS.clear();
        op(s, "job_start", "job_id", "d1", "kind", "script", "bodies", List.of("c", "a"));
        op(s, "job_start", "job_id", "d2", "kind", "script", "bodies", List.of("c"), "dimension", "minecraft:the_end", "replace", true);
        op(s, "job_start", "job_id", "d3", "kind", "script");
        check(FEEDS.equals(List.of("minecraft:the_nether", "minecraft:the_end", "null")), "dimensions: " + FEEDS);
    }

    /** A job that is over as it starts is published too, though it never ran. */
    private static void overAtOnce() {
        var hub = hub();
        hub.register("instant", (r, c) -> {
            var job = new Plain(r.id());
            job.status = JobStatus.DONE;
            return job;
        });
        var s = server(hub);
        op(s, "job_start", "job_id", "now", "kind", "instant", "bodies", List.of("a"));
        ok("job_start_done");
        check(EVENT_TYPES.contains("job_ended") && s.jobOf("a").isEmpty(), "it ended: " + EVENT_TYPES);
        check(snapshot(s, "now") != null && snapshot(s, "now").get("status").getAsString().equals("DONE"), "its snapshot is served");
        check(index(s, "finished").equals(List.of("now")) && index(s, "running").isEmpty(), "indexed finished");
    }

    /** An arena sends a bot in over what it does, and a refused start reaches the match as a refusal. */
    private static void arenaAttack() {
        var hub = hub();
        var targets = new ArrayList<Object>();
        hub.register("attack", (r, c) -> {
            targets.add(r.payload().get("target"));
            return new Plain(r.id());
        });
        var s = server(hub);
        op(s, "job_start", "job_id", "old", "kind", "script", "bodies", List.of("a"), "hold", true);
        EVENT_TYPES.clear();
        SeriesBots.begin(s, "arena-1", "a", "pit");
        check(s.jobOf("a").equals(java.util.Optional.of("arena-1")), "the attack replaces what the bot did: " + s.jobOf("a"));
        check(targets.equals(List.of(Map.of("arena", "pit"))), "everyone against it in that arena: " + targets);
        check(EVENT_TYPES.contains("job_started") && snapshot(s, "arena-1") != null, "published at once: " + EVENT_TYPES);
        NOT_READY.add("b");
        try {
            SeriesBots.begin(s, "arena-2", "b", "pit");
            throw new AssertionError("a body that isn't ready was sent in");
        } catch (com.vulpine.mcb.core.arena.series.Field.Refused refused) {
            check(refused.getMessage().equals("body_not_ready: b"), "why: " + refused.getMessage());
        } finally {
            NOT_READY.remove("b");
        }
    }
}
