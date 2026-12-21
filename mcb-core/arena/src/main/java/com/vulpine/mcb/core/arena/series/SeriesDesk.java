package com.vulpine.mcb.core.arena.series;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Every arena's series: the one it runs, or its last one until the next begins. Answers the {@code arena_series} op:
 * {@code start} (see {@link SeriesSpec}), {@code status {id, next_note?, next_row?}} and {@code stop {id, why?}}, each with
 * the series' {@link SeriesDriver#status}; and {@code hunting}, with the match being played ({@link #hunting}), whichever
 * series it belongs to.
 */
public final class SeriesDesk {
    private static final Set<String> ASKS = Set.of("do", "id", "why", "next_note", "next_row");

    private final Field field;
    private final Consumer<JsonObject> check;
    private final BiConsumer<String, RuntimeException> onFault;
    /** By arena, the series started last at the end. */
    private final Map<String, SeriesDriver> series = new LinkedHashMap<>();

    /**
     * @param check   throws for a match request the arena would not take (called with the first match of a new series)
     * @param onFault hears of a series that a fault of ours ended: its id and the fault
     */
    public SeriesDesk(Field field, Consumer<JsonObject> check, BiConsumer<String, RuntimeException> onFault) {
        this.field = field;
        this.check = check;
        this.onFault = onFault;
    }

    /**
     * @throws IllegalArgumentException for a request that is not understood
     * @throws Field.Refused            ({@code reason: detail}) for one that cannot be met
     */
    public JsonObject answer(JsonObject request) {
        var what = Objects.requireNonNullElse(Json.text(request, "do"), "");
        if (what.equals("start")) return start(SeriesSpec.parse(request)).status(0, 0);
        if (what.equals("hunting")) {
            if (request.size() > 1) throw new IllegalArgumentException("hunting takes no fields");
            var answer = new JsonObject();
            answer.add("hunting", Objects.requireNonNullElse(hunting(), JsonNull.INSTANCE));
            return answer;
        }
        if (!what.equals("status") && !what.equals("stop")) throw new IllegalArgumentException("do must be start, status, stop or hunting");
        for (var key : request.keySet()) if (!ASKS.contains(key)) throw new IllegalArgumentException("unknown field " + key);
        int notes = cursor(request, "next_note");
        int rows = cursor(request, "next_row");
        var driver = find(request);
        if (what.equals("stop")) driver.stop(Objects.requireNonNullElse(Json.text(request, "why"), "stopped"));
        return driver.status(notes, rows);
    }

    private SeriesDriver start(SeriesSpec spec) {
        var before = series.get(spec.arena());
        if (series.values().stream().anyMatch(d -> d.id().equals(spec.id()))) throw new Field.Refused("series_exists: " + spec.id());
        if (before != null && !before.over()) {
            throw new Field.Refused("series_running: " + spec.arena() + " runs series " + before.id());
        }
        check.accept(spec.start(1));
        var driver = new SeriesDriver(spec, field);
        series.remove(spec.arena());
        series.put(spec.arena(), driver);
        return driver;
    }

    private SeriesDriver find(JsonObject request) {
        var id = request.get("id");
        if (id == null || !id.isJsonPrimitive() || !id.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("'id' must be a series id");
        for (var driver : series.values()) if (driver.id().equals(id.getAsString())) return driver;
        throw new Field.Refused("unknown_series: " + id.getAsString());
    }

    private static int cursor(JsonObject request, String key) {
        var value = request.get(key);
        if (value == null) return 0;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("'" + key + "' must be a number");
        return value.getAsInt();
    }

    /** Ends the series an arena runs, with the match it is in or the wait before one; false when it runs none. */
    public boolean end(String arena, String why) {
        var driver = series.get(arena);
        if (driver == null || driver.over()) return false;
        driver.stop(why);
        return true;
    }

    /** Once per server tick. A fault ends the series it happened in, not the server. */
    public void tick() {
        for (var driver : series.values()) {
            try {
                driver.tick();
            } catch (RuntimeException fault) {
                onFault.accept(driver.id(), fault);
                driver.broke(fault);
            }
        }
    }

    /** Someone said they are ready. */
    public void heard(String player) { series.values().forEach(d -> d.heard(player)); }

    /** One step of a bot's running job. */
    public void step(String jobId, JsonObject step) { series.values().forEach(d -> d.step(jobId, step)); }

    /** The match being played, for whoever follows its teams (the latest one: the bots' team book holds one match); null without one. */
    public JsonObject hunting() {
        JsonObject latest = null;
        for (var driver : series.values()) {
            var now = driver.hunting();
            if (now != null) latest = now;
        }
        return latest;
    }
}
