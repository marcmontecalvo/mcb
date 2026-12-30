package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.crew.Crews;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * The bridge's side of mcb-core's {@link Crews}: which ready body is attached where, what every container op of a body
 * saw (a job's or a bridge client's), {@code GET /crews} and {@code mcb-crews.json}. Server thread, except
 * {@link #json}, which reads what the server thread last published. Ticks are the server's, the ones
 * {@link ServerJobs#tick} gives the jobs. Free of Minecraft types (tested by {@code ServerCrewsTest}).
 */
final class ServerCrews {
    /** What a body saw of a container it opened: its item totals, or that there is none there. */
    interface Eyes {
        void saw(Cell cell, Map<String, Integer> totals);

        void gone(Cell cell);
    }

    static final String FILE = "mcb-crews.json";
    /**
     * Ticks between two GET /crews snapshots (one second). A fixed interval, not "when something changed": the
     * snapshot holds what each member carries, which changes without telling the crews, and the expiry of each
     * reservation, which a fetch renews every tick. Jobs read the stocks themselves; the JSON is for a client
     * asking now and then what the crew has, for which a second-old answer is the same answer.
     */
    static final int PUBLISH_TICKS = 20;
    private static final Gson GSON = new Gson();
    private static final java.lang.reflect.Type JSON_MAP = new com.google.gson.reflect.TypeToken<Map<String, Object>>() { }.getType();

    private final String launchId;
    private final ServerJobs.Bodies bodies;
    private final Crews crews;
    private Set<String> attached = new TreeSet<>();
    private volatile String json;
    private long publishedAt;

    /** {@code worlds}: a dimension's live world, asked once per crew stock made there. */
    ServerCrews(String launchId, ServerJobs.Bodies bodies, Function<String, WorldView> worlds) {
        this.launchId = launchId;
        this.bodies = bodies;
        this.crews = new Crews(worlds);
        publish(0);
    }

    Crews crews() { return crews; }

    String crewOf(String bodyId) { return crews.crewOf(bodyId); }

    void assign(String bodyId, String crew) { crews.assign(bodyId, crew); }

    CrewStock stock(String crew, String dimension) { return crews.stock(crew, dimension); }

    /** The crew a spawn request names, checked like any id; none is everyone's. */
    static String crew(Map<String, Object> request) {
        return request.containsKey("crew") ? JobPayload.id(request, "crew") : Crews.DEFAULT;
    }

    /** Attaches every ready body where it is now and detaches the rest; before the jobs tick. */
    void tick(long tick) {
        Set<String> now = new TreeSet<>();
        for (String id : bodies.ready()) {
            String dimension = bodies.dimension(id);
            if (dimension == null) continue;
            crews.attach(bodies.body(id), dimension);
            now.add(id);
        }
        for (String id : attached) if (!now.contains(id)) crews.detach(id);
        attached = now;
    }

    /** What {@code bodyId} sees, in {@code dimension} at {@code tick}, goes to its crew's stock there. */
    Eyes eyes(String bodyId, String dimension, long tick) {
        return new Eyes() {
            @Override public void saw(Cell cell, Map<String, Integer> totals) {
                stock(crews.crewOf(bodyId), dimension).observe(cell, totals, tick, bodyId);
            }

            @Override public void gone(Cell cell) {
                stock(crews.crewOf(bodyId), dimension).forget(cell);
            }
        };
    }

    /** A person closed the container at {@code cell} with this in it. */
    void personLeft(String dimension, Cell cell, Map<String, Integer> totals, long tick, String person) {
        crews.personLeft(dimension, cell, totals, tick, person);
    }

    /** A container op's {@code contents} (one entry per slot: item, count, and its data if any) as totals by item key. */
    static Map<String, Integer> totals(List<Map<String, Object>> slots) {
        Map<String, Integer> out = new TreeMap<>();
        for (var slot : slots) out.merge(slot.get("item") + (String) slot.getOrDefault("data", ""), ((Number) slot.get("count")).intValue(), Integer::sum);
        return out;
    }

    /** Publishes what GET /crews serves when {@link #PUBLISH_TICKS} have passed since the last time; server thread. */
    void publishDue(long tick) {
        if (tick - publishedAt >= PUBLISH_TICKS) publish(tick);
    }

    /** Publishes what GET /crews serves: {@code {schema_version, launch_id, crews: [...]}} as of {@code tick}. */
    private void publish(long tick) {
        var out = new LinkedHashMap<String, Object>();
        out.put("schema_version", 1);
        out.put("launch_id", launchId);
        out.put("crews", crews.snapshot(tick));
        json = GSON.toJson(out);
        publishedAt = tick;
    }

    /** GET /crews; any thread. */
    String json() { return json; }

    /** Writes what the crews have seen to a temp file, then moves it over {@code file}. Logged, never thrown. */
    void save(Path file) {
        var temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.writeString(temp, new GsonBuilder().setPrettyPrinting().create().toJson(crews.save()), StandardCharsets.UTF_8);
            try { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException | RuntimeException error) {
            LoggerFactory.getLogger("mcb-body").error("Cannot save {}", file, error);
        }
    }

    /** Loads {@code file} when there is one; one that cannot be read is moved aside ({@code .broken}) and logged. */
    void load(Path file) {
        if (!Files.exists(file)) return;
        try {
            Map<String, Object> saved = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), JSON_MAP);
            if (saved == null) throw new IllegalArgumentException("empty file");
            crews.load(saved);
        } catch (IOException | RuntimeException error) {
            var aside = file.resolveSibling(file.getFileName() + ".broken");
            LoggerFactory.getLogger("mcb-body").error("Cannot read {}; moved to {}, crews start knowing nothing", file, aside, error);
            try { Files.move(file, aside, StandardCopyOption.REPLACE_EXISTING); }
            catch (IOException moveError) { LoggerFactory.getLogger("mcb-body").error("Cannot move {} aside", file, moveError); }
        }
    }
}
