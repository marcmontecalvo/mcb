package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.crew.Crews;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The server's crews over fake ports: who is attached where, what a body's container ops write, crew_assign,
 * other_crew, the stock a job is given, GET /crews and mcb-crews.json.
 */
public final class ServerCrewsTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    private static final Gson GSON = new Gson();
    private static final String OVER = "minecraft:overworld", NETHER = "minecraft:the_nether";
    private static final Cell CHEST = new Cell(4, 64, 4), BARREL = new Cell(9, 64, 9);
    private static final String STONE = "minecraft:stone";

    private final Map<String, ScriptJobTest.FakeBody> bodies = new HashMap<>();
    private final Map<String, String> dims = new HashMap<>();
    private final Set<String> ready = new TreeSet<>();
    private final List<String> types = new ArrayList<>();
    private final List<Map<String, Object>> data = new ArrayList<>();
    private final Map<String, CrewStock> given = new HashMap<>();
    private final ServerJobs.Bodies port = new ServerJobs.Bodies() {
        @Override
        public Body body(String id) {
            var body = bodies.get(id);
            if (body == null) throw new IllegalStateException("unknown_body: " + id);
            if (!ready.contains(id)) throw new IllegalStateException("body_not_ready: " + id);
            return body;
        }
        @Override public String dimension(String id) { return dims.get(id); }
        @Override public String name(String id) { return bodies.containsKey(id) ? "bot-" + id : null; }
        @Override public void stop(String id, String why) { }
        @Override public List<String> ready() { return List.copyOf(ready); }
    };
    private final ServerCrews crews = new ServerCrews("launch-1", port, dimension -> new Feed().world());
    private final JobHub hub = new JobHub();
    private final ServerJobs jobs;
    private long seq, tick;

    private record Feed() implements WorldFeed {
        @Override public String dimension() { return "minecraft:overworld"; }
        @Override public EntityView entities() { return (x, y, z, radius) -> List.of(); }
        @Override public DropView drops() { return (x, y, z, radius) -> List.of(); }
        @Override public WorldScan scan() { return query -> List.of(); }
        @Override public WorldView world() {
            return c -> c.equals(CHEST) ? "minecraft:chest[facing=north,type=single,waterlogged=false]"
                    : c.equals(BARREL) ? "minecraft:barrel[facing=up,open=false]" : STONE;
        }
        @Override public Watch watch(Box box, WorldChanges changes) { return () -> { }; }
    }

    /** A job that holds the stock it was given. */
    private final class Holding implements Job {
        final String id;
        Holding(String id) { this.id = id; }
        @Override public String id() { return id; }
        @Override public String kind() { return "hold"; }
        @Override public void join(Body body) { }
        @Override public void leave(String bodyId) { }
        @Override public void tick(long tick) { }
        @Override public void cancel(String why) { }
        @Override public JobStatus status() { return JobStatus.RUNNING; }
        @Override public Map<String, Object> snapshot() { return Map.of(); }
    }

    private ServerCrewsTest() {
        for (String id : List.of("a", "b", "c")) {
            bodies.put(id, new ScriptJobTest.FakeBody(id));
            dims.put(id, OVER);
            ready.add(id);
        }
        jobs = new ServerJobs("launch-1", hub, port, dimension -> new Feed(), crews,
                new ServerProjects(java.nio.file.Path.of("build", "no-projects")),
                (type, d) -> { types.add(type); data.add(d); });
        hub.register("hold", (request, context) -> {
            given.put(request.id(), jobs.stock(request));
            return new Holding(request.id());
        });
    }

    private void tick() { jobs.tick(++tick); }

    private void op(String op, Object... kv) {
        var request = new LinkedHashMap<String, Object>();
        for (int i = 0; i < kv.length; i += 2) request.put((String) kv[i], kv[i + 1]);
        types.clear();
        data.clear();
        jobs.handle(op, request, ++seq);
    }

    private void ok(String type) { check(types.getFirst().equals(type), "expected " + type + ": " + types + " " + data); }

    private void failed(String op, String reason, String detail) {
        check(types.getFirst().equals(op + "_failed") && data.getFirst().get("reason").equals(reason)
                && (detail == null || data.getFirst().get("detail").equals(detail)), op + " should fail " + reason + ": " + types + " " + data);
    }

    private CrewStock stock(String crew, String dimension) { return crews.stock(crew, dimension); }

    public static void main(String[] args) throws IOException {
        new ServerCrewsTest().attaching();
        new ServerCrewsTest().eyes();
        new ServerCrewsTest().person();
        new ServerCrewsTest().assigning();
        new ServerCrewsTest().otherCrew();
        new ServerCrewsTest().jobStock();
        new ServerCrewsTest().published();
        new ServerCrewsTest().throttled();
        new ServerCrewsTest().saving();
        new ServerCrewsTest().broken();
        System.out.println("ServerCrewsTest: " + checks + " checks passed");
    }

    /** A ready body is attached in its dimension; one that goes is detached; a move re-attaches and lets go there. */
    private void attaching() {
        tick();
        check(crews.crews().dimensionOf("a").orElse("").equals(OVER), "a ready body is attached");
        stock(Crews.DEFAULT, OVER).reserve("a", CHEST, Map.of(STONE, 1), tick);
        dims.put("a", NETHER);
        tick();
        check(crews.crews().dimensionOf("a").orElse("").equals(NETHER), "a dimension change re-attaches");
        check(stock(Crews.DEFAULT, OVER).reservations(tick).isEmpty(), "and lets go of what it held there");
        ready.remove("a");
        tick();
        check(crews.crews().dimensionOf("a").isEmpty(), "a body that is not ready is detached");
        dims.put("b", null);
        tick();
        check(crews.crews().dimensionOf("b").isEmpty(), "and one with no player");
    }

    /** What a person leaves in a chest goes to the crews that build beside it, in that dimension, and to nobody else. */
    private void person() {
        stock("red", OVER);
        stock(Crews.DEFAULT, OVER).welcome("house", CHEST::equals);
        crews.personLeft(OVER, CHEST, Map.of(STONE, 5), 7, "Ann");
        crews.personLeft(NETHER, CHEST, Map.of(STONE, 9), 7, "Ann");
        crews.personLeft(OVER, BARREL, Map.of(STONE, 9), 7, "Ann");
        check(stock(Crews.DEFAULT, OVER).container(CHEST).orElseThrow().contents().equals(Map.of(STONE, 5)), "the crew that builds there knows it");
        check(stock("red", OVER).container(CHEST).isEmpty(), "another crew does not");
        check(stock(Crews.DEFAULT, NETHER).container(CHEST).isEmpty(), "nor does another dimension");
        check(stock(Crews.DEFAULT, OVER).container(BARREL).isEmpty(), "a chest away from the build stays the person's");
    }

    /** Every container op writes to the crew of the body that did it, in the dimension it did it in. */
    private void eyes() {
        crews.eyes("a", OVER, 7).saw(CHEST, Map.of(STONE, 5));
        var seen = stock(Crews.DEFAULT, OVER).container(CHEST).orElseThrow();
        check(seen.contents().equals(Map.of(STONE, 5)) && seen.seenTick() == 7 && "a".equals(seen.seenBy()), "a look is written: " + seen);
        crews.assign("b", "solo");
        crews.eyes("b", OVER, 8).saw(BARREL, Map.of());
        check(stock("solo", OVER).container(BARREL).isPresent() && stock(Crews.DEFAULT, OVER).container(BARREL).isEmpty(),
                "a body of its own crew writes only there");
        crews.eyes("a", NETHER, 9).saw(CHEST, Map.of(STONE, 1));
        check(stock(Crews.DEFAULT, OVER).container(CHEST).orElseThrow().contents().get(STONE) == 5, "dimensions are apart");
        crews.eyes("c", OVER, 10).gone(CHEST);
        check(stock(Crews.DEFAULT, OVER).container(CHEST).isEmpty(), "not_a_container forgets it");
        check(ServerCrews.totals(List.of(Map.of("slot", 0, "item", STONE, "count", 64), Map.of("slot", 3, "item", STONE, "count", 2),
                Map.of("slot", 5, "item", "minecraft:dirt", "count", 1))).equals(Map.of(STONE, 66, "minecraft:dirt", 1)),
                "slots are summed into item totals");
    }

    /** crew_assign moves a body that is in no job; a bad crew id is refused. */
    private void assigning() {
        tick();
        op("crew_assign", "body", "a", "crew", "scouts");
        ok("crew_assign_done");
        check(crews.crewOf("a").equals("scouts") && data.getFirst().get("crew").equals("scouts"), "assigned: " + data);
        op("crew_assign", "body", "a", "crew", "bad crew");
        failed("crew_assign", "bad_request", "crew");
        op("crew_assign", "body", "zz", "crew", "x");
        failed("crew_assign", "unknown_body", null);
        op("job_start", "job_id", "j", "kind", "hold", "bodies", List.of("b"));
        op("crew_assign", "body", "b", "crew", "scouts");
        failed("crew_assign", "in_job", "b is in j");
        check(crews.crewOf("b").equals(Crews.DEFAULT), "unchanged");
        op("crew_assign", "body", "a", "crew", Crews.DEFAULT);
        check(crews.crewOf("a").equals(Crews.DEFAULT), "back to everyone");
        check(ServerCrews.crew(Map.of()).equals(Crews.DEFAULT) && ServerCrews.crew(Map.of("crew", "x")).equals("x"),
                "a spawn with no crew is in everyone's");
        boolean refused = false;
        try { ServerCrews.crew(Map.of("crew", "")); } catch (IllegalArgumentException e) { refused = true; }
        check(refused, "a spawn's crew is validated like an id");
    }

    /** A job is its first body's crew's: starting or joining with another crew's body is refused. */
    private void otherCrew() {
        tick();
        crews.assign("b", "solo");
        op("job_start", "job_id", "j", "kind", "hold", "bodies", List.of("a", "b"));
        failed("job_start", "other_crew", "b is in solo");
        check(jobs.jobOf("a").isEmpty(), "nothing started");
        op("job_start", "job_id", "j", "kind", "hold", "bodies", List.of("a"));
        ok("job_start_done");
        op("job_join", "job_id", "j", "body", "b");
        failed("job_join", "other_crew", "b is in solo");
        op("job_join", "job_id", "j", "body", "c");
        ok("job_join_done");
        op("job_start", "job_id", "q", "kind", "hold", "bodies", List.of("b", "a"), "when", "queue");
        failed("job_start", "other_crew", "a is in all");
    }

    /** A job's stock is its crew's in the job's dimension: the same object for every job of the crew. */
    private void jobStock() {
        tick();
        op("job_start", "job_id", "j1", "kind", "hold", "bodies", List.of("a"));
        op("job_start", "job_id", "j2", "kind", "hold", "bodies", List.of("b"));
        crews.assign("c", "solo");
        op("job_start", "job_id", "j3", "kind", "hold", "bodies", List.of("c"));
        op("job_start", "job_id", "j4", "kind", "hold", "dimension", NETHER);
        op("job_start", "job_id", "j5", "kind", "hold");
        check(given.get("j1") == given.get("j2") && given.get("j1") == stock(Crews.DEFAULT, OVER), "one crew, one stock");
        check(given.get("j3") == stock("solo", OVER), "another crew's own");
        check(given.get("j4") == stock(Crews.DEFAULT, NETHER), "the dimension the job names");
        check(given.get("j5") == stock(Crews.DEFAULT, OVER), "no body, no dimension: everyone's, in the overworld");
        boolean unknown = false;
        try { jobs.stock(new JobRequest("none", "hold", Map.of())); } catch (IllegalStateException e) { unknown = true; }
        check(unknown, "a job the server did not start has no crew");
    }

    /** GET /crews: per crew and dimension, the containers, the members and what they carry, the reservations. */
    private void published() {
        bodies.get("a").give(STONE, 3);
        tick();
        long seen = tick;
        crews.eyes("a", OVER, tick).saw(CHEST, Map.of(STONE, 5));
        stock(Crews.DEFAULT, OVER).reserve("b", CHEST, Map.of(STONE, 2), tick);
        for (int i = 0; i < ServerCrews.PUBLISH_TICKS; i++) tick();
        var json = GSON.fromJson(crews.json(), JsonObject.class);
        check(json.get("launch_id").getAsString().equals("launch-1") && json.get("schema_version").getAsInt() == 1, "stamped");
        var all = json.getAsJsonArray("crews").get(0).getAsJsonObject();
        check(all.get("crew").getAsString().equals(Crews.DEFAULT) && all.get("dimension").getAsString().equals(OVER), "crew and dimension");
        var box = all.getAsJsonArray("containers").get(0).getAsJsonObject();
        check(box.get("cell").getAsString().equals(CHEST.text()) && box.getAsJsonObject("contents").get(STONE).getAsInt() == 5
                && box.get("seen_by").getAsString().equals("a") && box.get("seen_tick").getAsLong() == seen, "a container: " + box);
        check(all.getAsJsonObject("members").getAsJsonObject("a").get(STONE).getAsInt() == 3, "a member and what it carries: " + all);
        check(all.getAsJsonArray("reservations").get(0).getAsJsonObject().get("body").getAsString().equals("b"), "reservations");
    }

    /**
     * GET /crews is made every {@link ServerCrews#PUBLISH_TICKS} ticks, not every tick nor every op: between two,
     * what was published stays served; the next one carries all that changed since.
     */
    private void throttled() {
        String first = crews.json();
        for (int i = 1; i < ServerCrews.PUBLISH_TICKS; i++) {
            tick();
            crews.eyes("a", OVER, tick).saw(CHEST, Map.of(STONE, (int) tick));
            op("crew_assign", "body", "c", "crew", "solo" + tick);
            check(crews.json() == first, "no publish at tick " + tick + " after " + types);
        }
        tick();
        var all = GSON.fromJson(crews.json(), JsonObject.class).getAsJsonArray("crews").get(0).getAsJsonObject();
        var box = all.getAsJsonArray("containers").get(0).getAsJsonObject();
        check(box.getAsJsonObject("contents").get(STONE).getAsInt() == ServerCrews.PUBLISH_TICKS - 1, "the next carries the latest: " + box);
        String second = crews.json();
        tick();
        check(crews.json() == second, "and stays until the one after");
    }

    /** mcb-crews.json: what was seen comes back, both dimensions; a missing file is no crews. */
    private void saving() throws IOException {
        Path dir = Files.createTempDirectory("crews");
        Path file = dir.resolve(ServerCrews.FILE);
        crews.load(file);
        check(crews.crews().save().get("crews").equals(Map.of()), "no file, nothing known");
        crews.eyes("a", OVER, 3).saw(CHEST, Map.of(STONE, 5));
        crews.eyes("a", NETHER, 4).saw(BARREL, Map.of("minecraft:dirt", 2));
        crews.save(file);
        check(Files.exists(file) && !Files.exists(dir.resolve(ServerCrews.FILE + ".tmp")), "written through a temp file");
        var again = new ServerCrews("launch-2", port, dimension -> new Feed().world());
        again.load(file);
        check(again.stock(Crews.DEFAULT, OVER).container(CHEST).orElseThrow().contents().equals(Map.of(STONE, 5)), "the overworld chest is back");
        check(again.stock(Crews.DEFAULT, NETHER).container(BARREL).orElseThrow().contents().equals(Map.of("minecraft:dirt", 2)), "and the nether barrel");
    }

    /** An unreadable file is moved aside and the server goes on knowing nothing. */
    private void broken() throws IOException {
        Path dir = Files.createTempDirectory("crews");
        Path file = dir.resolve(ServerCrews.FILE);
        Files.writeString(file, "{\"crews\": [", StandardCharsets.UTF_8);
        crews.load(file);
        check(!Files.exists(file) && Files.exists(dir.resolve(ServerCrews.FILE + ".broken")), "moved aside");
        check(crews.crews().save().get("crews").equals(Map.of()), "nothing known");
        Files.writeString(file, "{\"crews\": {\"all\": {\"minecraft:overworld\": [{\"cell\": \"no\"}]}}}", StandardCharsets.UTF_8);
        crews.load(file);
        check(!Files.exists(file), "a well-formed file with a bad cell is moved aside too");
    }
}
