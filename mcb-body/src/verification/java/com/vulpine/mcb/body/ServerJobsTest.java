package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The server's job ops, events, watches and snapshots over fake ports (and the JobKinds registry). */
public final class ServerJobsTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    private static final Gson GSON = new Gson();
    private static final Map<String, ScriptJobTest.FakeBody> BODIES = new HashMap<>();
    private static final List<String> EVENT_TYPES = new ArrayList<>();
    private static final List<Map<String, Object>> EVENT_DATA = new ArrayList<>();
    private static int opened, closed;
    private static long seq;

    private static final class Watch implements AutoCloseable {
        boolean shut;
        @Override public void close() { if (!shut) { shut = true; closed++; } }
    }

    private static ServerJobs server(JobKinds kinds) {
        for (String id : List.of("a", "b", "c")) BODIES.put(id, new ScriptJobTest.FakeBody(id));
        ServerJobs.Bodies bodies = id -> {
            var body = BODIES.get(id);
            if (body == null) throw new IllegalStateException("unknown_body: " + id);
            return body;
        };
        ServerJobs.Worlds worlds = new ServerJobs.Worlds() {
            @Override public WorldView view(String dimension) { return c -> "minecraft:air"; }
            @Override public AutoCloseable watch(String dimension, Box box, WorldChanges changes) { opened++; return new Watch(); }
        };
        return new ServerJobs("launch-1", kinds, bodies, worlds, (type, data) -> { EVENT_TYPES.add(type); EVENT_DATA.add(data); });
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
        // JobKinds.
        var kinds = JobKinds.defaults();
        check(kinds.names().equals(java.util.Set.of("script")), "script is the default kind");
        check(kinds.factory("script") != null, "factory for a known kind");
        try { kinds.factory("nope"); check(false, "unknown kind"); }
        catch (IllegalArgumentException e) { check(e.getMessage().equals("unknown_kind: nope"), "unknown_kind message"); }
        try { kinds.register("script", r -> null); check(false, "double register"); }
        catch (IllegalStateException e) { check(e.getMessage().contains("registered twice"), "a kind registers once"); }

        kinds.register("boom", r -> {
            r.context().watch(Box.of(new Cell(0, 0, 0), new Cell(1, 1, 1)), (c, o, n) -> { });
            throw new IllegalArgumentException("bad_request: boom");
        });
        var s = server(kinds);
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

        // KEEP_FINISHED eviction.
        var s2 = server(JobKinds.defaults());
        int total = ServerJobs.KEEP_FINISHED + 6;
        for (int i = 0; i < total; i++) {
            op(s2, "job_start", "job_id", "k" + i, "kind", "script", "hold", true);
            op(s2, "job_cancel", "job_id", "k" + i);
        }
        check(s2.snapshotJson("k0") == null && s2.snapshotJson("k5") == null, "the oldest finished snapshots are evicted");
        check(s2.snapshotJson("k6") != null && s2.snapshotJson("k" + (total - 1)) != null, "the newest are kept");
        var finished = index(s2, "finished");
        check(finished.size() == ServerJobs.KEEP_FINISHED && finished.get(0).equals("k6"), "the index lists the kept ones in order");

        System.out.println("ServerJobsTest ok (" + checks + " checks)");
    }
}
