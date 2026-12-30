package com.vulpine.mcb.body;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.companion.CompanionBook;
import com.vulpine.mcb.core.companion.SafeSpot;
import com.vulpine.mcb.core.companion.SpawnSpot;
import com.vulpine.mcb.core.world.Cell;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * What keeps a companion in the world (free of Minecraft types; the hub feeds it what each body does each tick).
 * It replaces the Python host's Session and host recovery: where a companion starts ({@link SpawnSpot}), the stance it
 * is kept at ({@link SafeSpot} into the {@link CompanionBook}), how it comes back after a death or a failed spawn, what
 * it says when it is back, its guard settings, and when it puts its gear on ({@link GearWatch}).
 */
final class CompanionKeeper {
    /** A respawn that failed is tried again after this many ticks, doubling up to {@link #LAST_RETRY_TICKS}. */
    static final int FIRST_RETRY_TICKS = 20;
    static final int LAST_RETRY_TICKS = 600;
    /** States of a body that is not in the world and must be spawned again. */
    private static final Set<String> GONE = Set.of("dead", "disconnected_or_dead", "spawn_timeout");
    private static final Set<String> DEFENSE_KEYS = CompanionBook.DEFENSE_KEYS;

    /** The body's stance this tick. {@code onGround} is null when the body does not say. */
    record Stance(Cell feet, double health, Boolean onGround, boolean inWater, String dimension) {
        Stance(Cell feet, double health, Boolean onGround, boolean inWater) {
            this(feet, health, onGround, inWater, CompanionBook.OVERWORLD);
        }
    }

    /** The spawn to send again. */
    record Respawn(JsonObject request, Cell at, boolean afterDeath) {}

    /** What a tick asks of the hub: a spawn to send, a line to say, an event to emit (its {@code type} is in the map). */
    record Step(Respawn respawn, String say, Map<String, Object> event) {}

    private static final Step NONE = new Step(null, null, null);

    private static final class Tracked {
        JsonObject template;
        Map<String, Double> defenseBase = Map.of();
        final SafeSpot spot = new SafeSpot();
        String dimension = CompanionBook.OVERWORLD; // of the spot's last good cell
        final GearWatch gear = new GearWatch();
        boolean usedSaved;
        boolean everReady;     // reached ready since prepare: only then does the keeper bring it back itself
        boolean readyThisSpawn;
        boolean wasGone;
        boolean diedPending;
        Cell death;
        String line;           // said when it is back
        long nextTry;
        int backoff;
    }

    private final CompanionBook book;
    private final Map<String, Tracked> tracked = new HashMap<>();

    CompanionKeeper(CompanionBook book) { this.book = book; }

    CompanionBook book() { return book; }

    // ---- start

    /**
     * The spawn request of a companion, with its position filled in when it names none: where it was kept, else the
     * operator's {@code spawn_point}, else {@code worldSpawn}. {@code defense} is the profile's guard settings. Tracks the
     * companion from here on.
     *
     * @throws IllegalArgumentException no place to start, or a guard setting that is unknown or not a number
     */
    JsonObject prepare(JsonObject request, Cell worldSpawn) {
        String name = request.get("name").getAsString();
        var base = defenseBase(request.get("defense"));
        var copy = request.deepCopy();
        copy.remove("defense");
        Cell saved = book.position(name);
        boolean explicit = copy.has("position");
        Cell at = null;
        if (!explicit) {
            Cell point = cell(copy.get("spawn_point"));
            at = SpawnSpot.start(saved, point != null ? point : worldSpawn);
            if (at == null) {
                throw new IllegalArgumentException("No saved position and no world spawn in level.dat; is the play server's world created?");
            }
            copy.add("position", middle(at));
            copy.addProperty("dimension", at.equals(saved) ? book.dimension(name) : CompanionBook.OVERWORLD);
        }
        copy.remove("spawn_point");
        var t = new Tracked();
        t.template = copy;
        t.defenseBase = base;
        t.usedSaved = !explicit && saved != null && saved.equals(at);
        tracked.put(name, t);
        t.spot.loaded(saved);
        return copy.deepCopy();
    }

    private static Map<String, Double> defenseBase(com.google.gson.JsonElement raw) {
        if (raw == null || raw.isJsonNull()) return Map.of();
        if (!raw.isJsonObject()) throw new IllegalArgumentException("defense must be an object");
        var unknown = new TreeSet<String>();
        var out = new TreeMap<String, Double>();
        for (var entry : raw.getAsJsonObject().entrySet()) {
            if (!DEFENSE_KEYS.contains(entry.getKey())) { unknown.add(entry.getKey()); continue; }
            var value = entry.getValue();
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
                throw new IllegalArgumentException(entry.getKey() + " must be a number");
            }
            out.put(entry.getKey(), value.getAsDouble());
        }
        if (!unknown.isEmpty()) throw new IllegalArgumentException("unknown defense settings: " + String.join(", ", unknown));
        return out;
    }

    private static JsonArray middle(Cell at) {
        var position = new JsonArray();
        position.add(at.x() + 0.5);
        position.add(at.y());
        position.add(at.z() + 0.5);
        return position;
    }

    private static Cell cell(com.google.gson.JsonElement value) {
        if (value == null || !value.isJsonArray() || value.getAsJsonArray().size() != 3) return null;
        var parts = value.getAsJsonArray();
        return new Cell((int) Math.floor(parts.get(0).getAsDouble()), (int) Math.floor(parts.get(1).getAsDouble()),
                (int) Math.floor(parts.get(2).getAsDouble()));
    }

    // ---- guard settings

    /** The guard's settings for a companion: its profile's, with the ones changed in play on top. */
    Map<String, Double> defense(String name) {
        var t = tracked.get(name);
        var out = new LinkedHashMap<String, Double>(t == null ? Map.of() : t.defenseBase);
        out.putAll(book.defense(name));
        return out;
    }

    /** A guard setting the guard accepted: kept for the next start. */
    void changed(String name, Map<String, Double> settings) { book.defense(name, settings); }

    // ---- each tick

    /**
     * One tick of one body in {@code state}. A ready body's stance is kept; a body that is gone is brought back (after a
     * death at the world spawn, else where it was), with a delay between tries that doubles. {@code stance} may be null
     * unless the body is ready.
     */
    Step observe(String name, long tick, String state, Cell worldSpawn, Stance stance) {
        var t = tracked.get(name);
        if (t == null) return NONE;
        if (state.equals("ready") && stance != null) return ready(name, t, tick, stance);
        if (!GONE.contains(state)) return NONE;
        boolean timedOut = state.equals("spawn_timeout");
        if (timedOut && t.usedSaved) { // the spot did not work: the retry goes elsewhere (it drowned the body at every retry)
            t.usedSaved = false;
            t.spot.forget();
            book.position(name, null);
        }
        if (!t.everReady) return NONE; // the first start is its caller's to retry
        if (!t.wasGone) {
            t.wasGone = true;
            t.nextTry = tick;
        }
        if (tick < t.nextTry) return NONE;
        if (timedOut) { t.spot.forget(); book.position(name, null); }
        boolean afterDeath = t.diedPending;
        Cell at = SpawnSpot.back(afterDeath, worldSpawn, t.spot.lastGood(), book.position(name));
        t.backoff = t.backoff == 0 ? FIRST_RETRY_TICKS : Math.min(t.backoff * 2, LAST_RETRY_TICKS);
        t.nextTry = tick + t.backoff;
        if (at == null) return new Step(null, null, event("companion_respawn_failed", "reason", "no_spawn_position"));
        var request = t.template.deepCopy();
        request.add("position", middle(at));
        request.addProperty("dimension", at == worldSpawn ? CompanionBook.OVERWORLD : t.spot.lastGood() != null ? t.dimension : book.dimension(name));
        request.addProperty("replace", true);
        t.diedPending = false;
        t.readyThisSpawn = false;
        t.line = SpawnSpot.deathLine(t.death);
        var failed = timedOut ? event("companion_respawn_failed", "reason", "spawn_timeout") : null;
        return new Step(new Respawn(request, at, afterDeath), null, failed);
    }

    private Step ready(String name, Tracked t, long tick, Stance stance) {
        t.wasGone = false;
        t.backoff = 0;
        if (!t.readyThisSpawn) { // a spawn or a respawn: where it stands is kept at once, whatever the stance
            boolean first = !t.everReady;
            t.readyThisSpawn = t.everReady = true;
            t.gear.reset();
            t.dimension = stance.dimension();
            book.position(name, t.spot.keep(tick, stance.feet()), t.dimension);
            String line = t.line;
            t.line = null;
            if (first || line == null) return NONE;
            var event = event("body_respawned", "position", List.of(stance.feet().x(), stance.feet().y(), stance.feet().z()));
            if (t.death != null) event.put("death", List.of(t.death.x(), t.death.y(), t.death.z()));
            event.put("text", line); // what it said: the host mirrors it into its chat log
            return new Step(null, line, event);
        }
        boolean good = SafeSpot.good(true, stance.health(), stance.onGround(), stance.inWater());
        if (good) t.dimension = stance.dimension();
        Cell write = t.spot.offer(tick, stance.feet(), good);
        if (write != null) book.position(name, write, t.dimension);
        return NONE;
    }

    private static Map<String, Object> event(String type, String key, Object value) {
        var out = new LinkedHashMap<String, Object>();
        out.put("type", type);
        out.put(key, value);
        return out;
    }

    /** The body died here: where its things lie, and a reason to come back at the world spawn. */
    void died(String name, Cell where) {
        var t = tracked.get(name);
        if (t == null) return;
        t.death = where;
        t.diedPending = true;
    }

    /** The body is about to be despawned (a logout): the last good cell is kept at once. */
    void despawning(String name, long tick) {
        var t = tracked.get(name);
        if (t == null || t.spot.lastGood() == null) return;
        book.position(name, t.spot.keep(tick, t.spot.lastGood()), t.dimension);
    }

    // ---- gear

    /**
     * Whether the body is to put its gear on now: it carries gear it has not dressed for, and it is free to (a busy body
     * is not asked, and the gear stays due).
     */
    boolean dress(String name, List<GearWatch.Row> carried, List<GearWatch.Row> worn, boolean free) {
        var t = tracked.get(name);
        return t != null && free && t.gear.due(carried, worn);
    }

    /** The wear did not happen: ask again. */
    void dressRefused(String name) {
        var t = tracked.get(name);
        if (t != null) t.gear.refused();
    }
}
