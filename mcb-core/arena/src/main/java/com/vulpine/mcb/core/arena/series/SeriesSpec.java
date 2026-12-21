package com.vulpine.mcb.core.arena.series;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a series is asked to play: {@code matches} times the same match (an {@code arena_start} request), who of its
 * roster are bots, and what everyone the match itself does not dress is given.
 */
public final class SeriesSpec {
    static final int TICKS = 20;
    /** The one team of a match without sides. */
    static final String COOP = "coop";
    private static final int MAX_MATCHES = 1000;
    private static final double READY_S = 900;
    private static final double TIMEOUT_S = 600;
    private static final double MAX_WAIT_S = 86_400;
    private static final Set<String> FIELDS = Set.of("do", "id", "match", "kit", "solo", "bots", "ops", "matches",
            "wait_first", "ready_timeout_s", "timeout_s");

    private final String id;
    private final JsonObject match;
    private final List<String> people;
    private final Map<String, List<String>> teams;
    private final List<String> bots;
    private final List<String> solo;
    private final Map<String, String> roles;
    private final JsonArray kit;
    private final Map<String, Boolean> ops;
    private final int matches;
    private final boolean waitFirst;
    private final int readyTicks;
    private final int timeoutTicks;

    private SeriesSpec(JsonObject request) {
        for (var key : request.keySet()) need(FIELDS.contains(key), "unknown field: " + key);
        id = name(request, "id");
        need(request.get("match") instanceof JsonObject, "'match' must be an arena_start request");
        match = request.getAsJsonObject("match").deepCopy();
        name(match, "name");
        name(match, "mode");
        need(!match.has("series") && !match.has("keep_inventory"), "'series' and 'keep_inventory' are the series' to set");
        teams = Json.get(match, "teams") == null ? null : teamsOf(match.get("teams"));
        people = teams == null ? names(match, "participants") : teams.values().stream().flatMap(List::stream).toList();
        var named = names(request, "bots");
        bots = people.stream().filter(p -> has(named, p)).toList();
        solo = names(request, "solo");
        for (var team : solo) need(teams == null ? team.equals(COOP) : teams.containsKey(team), "'solo' names no team of the match: " + team);
        roles = rolesOf(Json.object(match, "roles"));
        var given = Json.get(request, "kit");
        need(given == null || given.isJsonArray(), "'kit' must be a list of items");
        kit = given == null ? null : given.getAsJsonArray().deepCopy();
        ops = opsOf(Json.get(request, "ops"));
        double count = number(request, "matches", 1);
        need(count == Math.rint(count) && count >= 1 && count <= MAX_MATCHES, "'matches' must be 1 to " + MAX_MATCHES);
        matches = (int) count;
        var wait = Json.get(request, "wait_first");
        need(wait == null || wait.isJsonPrimitive() && wait.getAsJsonPrimitive().isBoolean(), "'wait_first' must be true or false");
        waitFirst = wait != null && wait.getAsBoolean();
        readyTicks = ticks(request, "ready_timeout_s", READY_S);
        timeoutTicks = ticks(request, "timeout_s", TIMEOUT_S);
    }

    /** Throws {@link IllegalArgumentException} naming the field that makes no sense. */
    public static SeriesSpec parse(JsonObject request) { return new SeriesSpec(request); }

    private static void need(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }

    private static String string(JsonElement el, String what) {
        need(el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString() && !el.getAsString().isBlank(), what + " must be a name");
        return el.getAsString();
    }

    private static String name(JsonObject o, String key) { return string(o.get(key), "'" + key + "'"); }

    private static List<String> names(JsonObject o, String key) {
        var el = Json.get(o, key);
        return el == null ? List.of() : list(el, "'" + key + "'");
    }

    private static List<String> list(JsonElement el, String what) {
        need(el.isJsonArray(), what + " must be a list of names");
        var out = new ArrayList<String>();
        el.getAsJsonArray().forEach(e -> out.add(string(e, "each of " + what)));
        return List.copyOf(out);
    }

    private static Map<String, List<String>> teamsOf(JsonElement el) {
        need(el.isJsonObject(), "'teams' must be lists of names by team");
        var out = new LinkedHashMap<String, List<String>>();
        el.getAsJsonObject().entrySet().forEach(t -> out.put(t.getKey(), list(t.getValue(), "team " + t.getKey())));
        return Collections.unmodifiableMap(out);
    }

    private static Map<String, String> rolesOf(JsonObject roles) {
        var out = new LinkedHashMap<String, String>();
        Json.object(roles, "players").entrySet().forEach(r -> out.put(r.getKey(), string(r.getValue(), "the role of " + r.getKey())));
        return Collections.unmodifiableMap(out);
    }

    private static Map<String, Boolean> opsOf(JsonElement el) {
        var out = new LinkedHashMap<String, Boolean>();
        if (el == null) return out;
        need(el.isJsonObject(), "'ops' must be true or false by player");
        for (var e : el.getAsJsonObject().entrySet()) {
            var flag = e.getValue();
            need(flag.isJsonPrimitive() && flag.getAsJsonPrimitive().isBoolean(), "'ops' must be true or false for " + e.getKey());
            out.put(e.getKey(), flag.getAsBoolean());
        }
        return Collections.unmodifiableMap(out);
    }

    private static double number(JsonObject o, String key, double fallback) {
        if (Json.get(o, key) == null) return fallback;
        var n = Json.number(o, key);
        need(n != null, "'" + key + "' must be a number");
        return n;
    }

    private static int ticks(JsonObject o, String key, double fallback) {
        double seconds = number(o, key, fallback);
        need(seconds > 0 && seconds <= MAX_WAIT_S, "'" + key + "' must be more than 0 and at most " + (int) MAX_WAIT_S);
        return Math.max(1, (int) Math.round(seconds * TICKS));
    }

    static boolean has(Iterable<String> names, String name) {
        for (var n : names) if (n.equalsIgnoreCase(name)) return true;
        return false;
    }

    public String id() { return id; }

    public String arena() { return match.get("name").getAsString(); }

    public String mode() { return match.get("mode").getAsString(); }

    public JsonObject match() { return match; }

    /** Everyone in the match: the teams' members in order, else the participants. */
    public List<String> people() { return people; }

    /** Null in a match without sides. */
    public Map<String, List<String>> teams() { return teams; }

    /** The bots of the roster, as the roster spells them. */
    public List<String> bots() { return bots; }

    public List<String> humans() { return people.stream().filter(p -> !has(bots, p)).toList(); }

    public String teamOf(String name) {
        if (teams == null) return null;
        for (var t : teams.entrySet()) if (has(t.getValue(), name)) return t.getKey();
        return null;
    }

    public List<String> solo() { return solo; }

    public Map<String, String> roles() { return roles; }

    /** What everyone the match does not dress is given; null leaves them what they carry. */
    public JsonArray kit() { return kit; }

    public Map<String, Boolean> ops() { return ops; }

    public int matches() { return matches; }

    /** Whether the people are waited for before the first match too. */
    public boolean waitFirst() { return waitFirst; }

    public int readyTicks() { return readyTicks; }

    public int timeoutTicks() { return timeoutTicks; }

    /** Whether the match itself dresses the player, at the start and after each respawn: with kits everyone, else who has a role. */
    public boolean planned(String name) { return Json.get(match, "kits") != null || has(roles.keySet(), name); }

    /** The {@code arena_start} request of the series' match {@code number}. */
    public JsonObject start(int number) {
        var out = match.deepCopy();
        var series = new JsonObject();
        series.addProperty("id", id);
        series.addProperty("match", number);
        series.addProperty("of", matches);
        out.add("series", series);
        out.addProperty("keep_inventory", kit == null && Json.get(match, "kits") == null && roles.isEmpty());
        return out;
    }
}
