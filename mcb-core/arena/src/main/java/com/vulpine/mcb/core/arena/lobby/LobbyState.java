package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.standings.Palette;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The lobby as its screens, signs and boards need it: who sits where, the settings, and how the last match went. Until the
 * lobby itself moves to Java it is read from the snapshot Python sends ({@link #parse}); fields nothing draws are left out.
 */
public record LobbyState(long revision, Phase phase, String host, String map, String mode, List<String> compatibleModes,
        Map<String, MapInfo> maps, boolean mobWaves, String kit, String kitMode, List<String> kitPool, Map<String, String> teamKits,
        Map<String, String> playerKits, Map<String, String> kitOverrides, boolean reroll, Respawns respawns, boolean allowUneven,
        Map<String, Team> teams, List<Bot> bots, List<MobGroup> mobGroups, List<String> spectators, List<String> queuedNext,
        Set<String> ready, List<String> blockingReasons, String lastChangeReason, Double countdownRemaining, Recap lastRecap,
        String lastStartError) {

    public enum Phase { OPEN, COUNTDOWN, RUNNING, RECAP }

    /** A map: its teams, how many players each takes, how many allied mobs fit and the modes it can play. */
    public record MapInfo(List<String> teams, int perTeam, int maxMobs, List<String> compatibleModes) {
        static final MapInfo NONE = new MapInfo(List.of(), 0, 0, List.of());
    }

    public record Team(List<String> humans, List<Bot> bots, List<MobGroup> mobGroups, boolean active, int playerCount, int capacity) {
        static final Team EMPTY = new Team(List.of(), List.of(), List.of(), false, 0, 0);

        /** Everyone on the team as a player reads it: "Ann", "Rusty (bot)". */
        List<String> members() {
            var out = new ArrayList<>(humans);
            for (var bot : bots) out.add(bot.name() + " (bot)");
            return out;
        }
    }

    /** A companion bot's seat. {@code error} is null unless it failed to connect and said why. */
    public record Bot(String id, String name, String team, String status, String error) {
        boolean connected() { return status.equals("connected"); }
        boolean failed() { return status.equals("failed"); }
    }

    public record MobGroup(String id, String team, String mob, int count) {}

    /** How often players come back: {@code mode} is elimination, player or team. */
    public record Respawns(String mode, int count) {}

    /** A player's line in the results; a count the match did not record is null. */
    public record Score(String name, Integer kills, Integer deaths) {}

    /** The last match: its winner (null for none), outcome ("" when unknown), length (null when unknown), scores and kits. */
    public record Recap(String winner, String outcome, Double seconds, List<Score> scores, String kits) {}

    /** Where a player sits: on {@code team}, among the watchers, or (both unset) nowhere. */
    record Seat(String team, boolean watching) {
        boolean seated() { return team != null; }
    }

    // ---- questions the screens ask

    static boolean same(String a, String b) { return a != null && b != null && key(a).equals(key(b)); }

    static String key(String name) { return name.toLowerCase(Locale.ROOT); }

    boolean hostedBy(String player) { return same(host, player); }

    boolean hosted() { return host != null && !host.isEmpty(); }

    String hostName() { return hosted() ? host : "nobody yet"; }

    MapInfo mapInfo() { return maps.getOrDefault(map, MapInfo.NONE); }

    /** The map's teams (a map the lobby does not know: the teams people sit on). */
    List<String> mapTeams() {
        var named = mapInfo().teams();
        return named.isEmpty() ? List.copyOf(teams.keySet()) : named;
    }

    List<String> modes() {
        var named = mapInfo().compatibleModes();
        return named.isEmpty() ? compatibleModes : named;
    }

    List<String> humans() {
        var out = new ArrayList<String>();
        for (var team : teams.values()) out.addAll(team.humans());
        return out;
    }

    /** Everyone taking part, players then watchers. */
    List<String> people() {
        var out = new ArrayList<>(humans());
        out.addAll(spectators);
        return out;
    }

    /** Everyone taking part but {@code player}, each once. */
    List<String> others(String player) {
        var seen = new LinkedHashMap<String, String>();
        for (var name : people()) if (!same(name, player)) seen.putIfAbsent(key(name), name);
        return List.copyOf(seen.values());
    }

    boolean isReady(String player) { return ready.contains(key(player)); }

    Seat seat(String player) {
        for (var entry : teams.entrySet())
            for (var name : entry.getValue().humans()) if (same(name, player)) return new Seat(entry.getKey(), false);
        for (var name : spectators) if (same(name, player)) return new Seat(null, true);
        return new Seat(null, false);
    }

    /** The team's colour, by its name or its place in the lobby (a match's own boards colour it the same way). */
    String teamColor(String team) {
        int index = 0;
        for (var name : teams.keySet()) {
            if (name.equals(team)) return Palette.teamColor(team, index);
            index++;
        }
        return Palette.teamColor(team, 0);
    }

    /** Whole seconds left before the match starts, or null when none are counted. */
    Integer countdown() {
        if (phase != Phase.COUNTDOWN || countdownRemaining == null) return null;
        return Math.max(0, (int) Math.ceil(countdownRemaining));
    }

    // ---- reading the snapshot

    /** The state in a lobby snapshot. @throws LobbyStateException naming a field that is missing or of the wrong kind */
    public static LobbyState parse(JsonObject o) {
        long revision = whole(o, "revision");
        var teams = new LinkedHashMap<String, Team>();
        for (var entry : object(o, "teams").entrySet()) teams.put(entry.getKey(), team(asObject(entry.getValue(), "teams." + entry.getKey())));
        var maps = new LinkedHashMap<String, MapInfo>();
        for (var entry : object(o, "maps").entrySet()) maps.put(entry.getKey(), map(asObject(entry.getValue(), "maps." + entry.getKey())));
        var bots = new ArrayList<Bot>();
        for (var entry : object(o, "bots").entrySet()) bots.add(bot(asObject(entry.getValue(), "bots." + entry.getKey())));
        var ready = new LinkedHashSet<String>();
        var marks = object(o, "ready_revisions");
        for (var name : marks.keySet()) if (whole(marks, name) == revision) ready.add(key(name));
        var remaining = o.get("countdown_remaining_s");
        return new LobbyState(revision, phase(string(o, "phase")), text(o, "host"), string(o, "map"), string(o, "mode"),
                strings(o, "compatible_modes"), Collections.unmodifiableMap(maps), flag(o, "hazards_enabled"), string(o, "kit"),
                string(o, "kit_mode"), strings(o, "kit_pool"), words(o, "team_kits"), words(o, "player_kits"), words(o, "kit_overrides"),
                flag(o, "reroll_on_respawn"), new Respawns(string(o, "respawn_mode"), count(o, "respawn_count")), flag(o, "allow_uneven"),
                Collections.unmodifiableMap(teams), List.copyOf(bots), groups(o), strings(o, "spectators"), strings(o, "queued_next"),
                Collections.unmodifiableSet(ready), strings(o, "blocking_reasons"), blank(text(o, "last_change_reason")),
                isNumber(remaining) ? (Double) remaining.getAsDouble() : null, recap(o.get("last_recap")), text(o, "last_start_error"));
    }

    private static Phase phase(String name) {
        for (var phase : Phase.values()) if (phase.name().toLowerCase(Locale.ROOT).equals(name)) return phase;
        throw new LobbyStateException("phase must be open, countdown, running or recap, not " + name);
    }

    private static MapInfo map(JsonObject o) {
        return new MapInfo(strings(o, "teams"), count(o, "per_team"), count(o, "max_mobs"), strings(o, "compatible_modes"));
    }

    private static Team team(JsonObject o) {
        var bots = new ArrayList<Bot>();
        for (var e : array(o, "bots")) bots.add(bot(asObject(e, "bots")));
        return new Team(strings(o, "humans"), List.copyOf(bots), groups(o), flag(o, "active"), count(o, "player_count"), count(o, "capacity"));
    }

    private static Bot bot(JsonObject o) {
        return new Bot(string(o, "bot_id"), string(o, "name"), string(o, "team"), string(o, "status"), text(o, "error"));
    }

    private static List<MobGroup> groups(JsonObject o) {
        var out = new ArrayList<MobGroup>();
        for (var e : array(o, "mob_groups")) {
            var g = asObject(e, "mob_groups");
            out.add(new MobGroup(string(g, "id"), string(g, "team"), string(g, "mob"), count(g, "count")));
        }
        return List.copyOf(out);
    }

    /** The recap as the match left it: anything it did not record, or recorded oddly, is left out of the results. */
    private static Recap recap(JsonElement e) {
        if (e == null || e.isJsonNull()) return null;
        var o = asObject(e, "last_recap");
        var scores = new ArrayList<Score>();
        var players = o.get("players");
        if (players != null && players.isJsonObject()) {
            for (var entry : players.getAsJsonObject().entrySet())
                if (entry.getValue().isJsonObject()) scores.add(score(entry.getKey(), entry.getValue().getAsJsonObject()));
        } else if (players != null && players.isJsonArray()) {
            for (var row : players.getAsJsonArray())
                if (row.isJsonObject() && text(row.getAsJsonObject(), "name") != null)
                    scores.add(score(text(row.getAsJsonObject(), "name"), row.getAsJsonObject()));
        }
        var seconds = o.get("seconds");
        var kits = o.get("kit_assignment");
        return new Recap(text(o, "winner"), blank(text(o, "outcome")), isNumber(seconds) ? (Double) seconds.getAsDouble() : null,
                List.copyOf(scores), kits != null && kits.isJsonObject() ? text(kits.getAsJsonObject(), "recap_summary") : null);
    }

    private static Score score(String name, JsonObject row) {
        return new Score(name, tally(row.get(row.has("player_kills") ? "player_kills" : "kills")), tally(row.get("deaths")));
    }

    private static Integer tally(JsonElement e) { return isWhole(e) ? (Integer) e.getAsInt() : null; }

    private static boolean isNumber(JsonElement e) { return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber(); }

    private static boolean isWhole(JsonElement e) { return isNumber(e) && e.getAsString().matches("-?[0-9]{1,9}"); }

    private static String blank(String text) { return text == null ? "" : text; }

    /** An optional text: null when it is absent, null or not text. */
    private static String text(JsonObject o, String field) {
        var e = o.get(field);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() ? e.getAsString() : null;
    }

    private static String string(JsonObject o, String field) {
        var value = text(o, field);
        if (value == null) throw new LobbyStateException(field + " must be text");
        return value;
    }

    private static long whole(JsonObject o, String field) {
        var e = o.get(field);
        if (!isNumber(e) || !e.getAsString().matches("-?[0-9]{1,18}")) throw new LobbyStateException(field + " must be a whole number");
        return e.getAsLong();
    }

    private static int count(JsonObject o, String field) {
        if (!isWhole(o.get(field))) throw new LobbyStateException(field + " must be a whole number");
        return o.get(field).getAsInt();
    }

    private static boolean flag(JsonObject o, String field) {
        var e = o.get(field);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean()) throw new LobbyStateException(field + " must be true or false");
        return e.getAsBoolean();
    }

    private static JsonObject object(JsonObject o, String field) { return asObject(o.get(field), field); }

    private static JsonObject asObject(JsonElement e, String where) {
        if (e == null || !e.isJsonObject()) throw new LobbyStateException(where + " must be an object");
        return e.getAsJsonObject();
    }

    private static JsonArray array(JsonObject o, String field) {
        var e = o.get(field);
        if (e == null || !e.isJsonArray()) throw new LobbyStateException(field + " must be a list");
        return e.getAsJsonArray();
    }

    private static List<String> strings(JsonObject o, String field) {
        var out = new ArrayList<String>();
        for (var e : array(o, field)) {
            if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) throw new LobbyStateException(field + " must hold text");
            out.add(e.getAsString());
        }
        return List.copyOf(out);
    }

    /** A map of names to words; a name with no word (null) is left out. */
    private static Map<String, String> words(JsonObject o, String field) {
        var in = object(o, field);
        var out = new LinkedHashMap<String, String>();
        for (var name : in.keySet()) if (!in.get(name).isJsonNull()) out.put(name, string(in, name));
        return Collections.unmodifiableMap(out);
    }
}
