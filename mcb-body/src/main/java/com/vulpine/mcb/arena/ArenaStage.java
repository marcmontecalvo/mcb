package com.vulpine.mcb.arena;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.design.Slots;
import com.vulpine.mcb.core.arena.lobby.MatchStage;
import com.vulpine.mcb.core.arena.series.Field;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The live server under a lobby match: {@link ArenaRuntime}'s arenas and series, and the folder its records go to. */
public final class ArenaStage implements MatchStage {
    private static final Logger LOG = LoggerFactory.getLogger("mcb-arena");
    /** The folder beside the world when {@code -Dmcb.arena.matches} names none. */
    public static final String WORLD_FOLDER = "mcb_matches";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private final Path records;
    private final Function<String, String> state;
    private final Consumer<JsonObject> build, remove;
    private final Function<JsonObject, JsonObject> series;

    /** {@code state} tells how an arena stands; the others take the ops' own requests. */
    public ArenaStage(Path records, Function<String, String> state, Consumer<JsonObject> build, Consumer<JsonObject> remove,
                      Function<JsonObject, JsonObject> series) {
        this.records = records;
        this.state = state;
        this.build = build;
        this.remove = remove;
        this.series = series;
    }

    /** Where the records go: {@code configured} (the {@code mcb.arena.matches} property), else beside the world. */
    public static Path folder(String configured, Path world) {
        return configured == null || configured.isBlank() ? world.resolve(WORLD_FOLDER) : Path.of(configured.strip());
    }

    /** What a match that starts now is called; its record's file too. */
    public static String matchId(Instant now) { return "lobby-" + STAMP.format(now); }

    @Override public String arena(String name) { return state.apply(name); }

    @Override public void build(String name) {
        var ask = new JsonObject();
        ask.addProperty("design", name);
        ask.addProperty("name", name);
        ask(build, ask);
    }

    @Override public void clear(String name) {
        var ask = new JsonObject();
        ask.addProperty("name", name);
        ask.addProperty("restore", true);
        ask(remove, ask);
    }

    /** The arena's refusals as a match knows them. */
    private static void ask(Consumer<JsonObject> op, JsonObject request) {
        try {
            op.accept(request);
        } catch (ArenaFail fail) {
            throw new Field.Refused(fail.getMessage(), fail.issues);
        }
    }

    @Override public Cell exit() { return Slots.LOBBY_SPAWN; }

    /** A match the arena would not take is refused before the series begins. */
    @Override public JsonObject series(JsonObject request) {
        try {
            return series.apply(request);
        } catch (ArenaFail fail) {
            throw new Field.Refused(fail.getMessage(), fail.issues);
        }
    }

    @Override public String keep(String id, JsonObject record) {
        var file = records.resolve(id + ".json");
        try {
            Files.createDirectories(records);
            Files.writeString(file, new GsonBuilder().setPrettyPrinting().create().toJson(record));
        } catch (IOException error) {
            LOG.warn("lobby match {}: its record could not be saved", id, error);
            return null;
        }
        LOG.info("lobby match {}: {}", id, Map.of("record", file));
        return file.toString();
    }

    @Override public void fault(String id, RuntimeException error) { LOG.error("lobby match {} failed", id, error); }
}
