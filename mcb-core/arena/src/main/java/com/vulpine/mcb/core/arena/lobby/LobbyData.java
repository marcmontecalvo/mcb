package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the lobby remembers while the server runs: who sits where and what the host set. The rules live in the classes that
 * change it ({@link LobbySeats}, {@link LobbySettings}, {@link LobbyBots}, {@link LobbyMobs}); this one holds the parts they
 * share, above all {@link #bump}: every change takes everyone's ready away.
 */
final class LobbyData {
    enum Phase { OPEN, COUNTDOWN, RUNNING, RECAP;
        String id() { return LobbyState.key(name()); }
    }

    /** The end of a change's reason when it took someone's ready away ({@link LobbyEvents} reads it). */
    static final String READY_AGAIN = "Ready up again.";
    static final String DEFAULT_KIT = "sword+axe+spear+bow+trident+shield+armor+food+potions";
    static final String TEAM_KIT = "team:", SLOT_KIT = "slot:";

    static final class Human {
        final String name;
        String team;

        Human(String name, String team) {
            this.name = name;
            this.team = team;
        }
    }

    static final class Bot {
        static final String CONNECTED = "connected", CONNECTING = "connecting", FAILED = "failed";

        final String id;
        String name, team, status = CONNECTING, error;
        /** When the lobby last asked for this bot because it was missing. */
        double askedAt = Double.NEGATIVE_INFINITY;

        Bot(String id, String name, String team) {
            this.id = id;
            this.name = name;
            this.team = team;
        }
    }

    record Mobs(String id, String team, String mob, int count, String kit) {
        Mobs on(String newTeam) { return new Mobs(id, newTeam, mob, count, kit); }
    }

    final Map<String, LobbyMap> maps;
    final List<String> wavePresets;

    long revision = 1;
    Phase phase = Phase.OPEN;
    String host;
    String map, mode;
    JsonArray waves = new JsonArray();
    String wavesPreset;
    String kit = DEFAULT_KIT, kitMode = KitNames.UNIFORM, weaponMaterial = "iron", armorMaterial = "iron";
    /** The kits players may pick; empty for every kit in the library. */
    final List<String> kitPool = new ArrayList<>();
    final Map<String, String> teamKits = new LinkedHashMap<>(), playerKits = new LinkedHashMap<>(), kitOverrides = new LinkedHashMap<>();
    boolean reroll, allowUneven;
    LobbyState.Respawns respawns = LobbySettings.ONE_LIFE;
    final List<Human> humans = new ArrayList<>();
    final Map<String, Bot> bots = new LinkedHashMap<>();
    final List<Mobs> mobs = new ArrayList<>();
    int nextMobs = 1;
    final List<String> spectators = new ArrayList<>(), queued = new ArrayList<>();
    /** Who is ready, by lower-case name, and the revision they said so at. */
    final Map<String, Long> ready = new LinkedHashMap<>();
    String reason = "Lobby created.";
    double countdownEnds;
    Long countdownRevision;
    JsonObject lastRecap, lastKits;
    /** Why the last match could not start; gone once a countdown or a finished match moves on. */
    String startError;

    LobbyData(List<LobbyMap> maps, List<String> wavePresets) {
        if (maps.isEmpty()) throw new IllegalArgumentException("the lobby needs at least one map");
        this.maps = new LinkedHashMap<>();
        for (var m : maps) this.maps.put(m.name(), m);
        this.wavePresets = List.copyOf(wavePresets);
        var first = this.maps.getOrDefault("crossroads", maps.getFirst());
        map = first.name();
        mode = first.modes().getFirst();
        if (LobbyMap.needsWaves(mode)) wavesPreset = defaultPreset();
    }

    LobbyMap mapInfo() { return maps.get(map); }

    String defaultPreset() {
        return wavePresets.contains("mixed-10") ? "mixed-10" : wavePresets.isEmpty() ? null : wavePresets.getFirst();
    }

    boolean hasWaves() { return !waves.isEmpty() || wavesPreset != null; }

    // ---- people

    Human human(String name) {
        for (var human : humans) if (LobbyState.same(human.name, name)) return human;
        return null;
    }

    boolean watching(String name) { return holds(spectators, name); }

    /** Everyone in the lobby: the players in the order they sat down, then the watchers. */
    List<String> people() {
        var out = new ArrayList<String>();
        for (var human : humans) out.add(human.name);
        for (var name : spectators) if (!holds(out, name)) out.add(name);
        return out;
    }

    void hostIfNone(String player) { if (host == null) host = player; }

    void stopWatching(String player) {
        spectators.removeIf(s -> LobbyState.same(s, player));
        queued.removeIf(s -> LobbyState.same(s, player));
    }

    static boolean holds(List<String> names, String name) { return names.stream().anyMatch(n -> LobbyState.same(n, name)); }

    boolean ready(Human human) { return Long.valueOf(revision).equals(ready.get(LobbyState.key(human.name))); }

    /** Players and bots on each team, in the order the teams filled up. */
    Map<String, Integer> players() {
        var out = new LinkedHashMap<String, Integer>();
        for (var human : humans) out.merge(human.team, 1, Integer::sum);
        for (var bot : bots.values()) out.merge(bot.team, 1, Integer::sum);
        return out;
    }

    int allies() { return mobs.stream().mapToInt(Mobs::count).sum(); }

    // ---- changes

    /** A change: nobody is ready any more, and the reason says so to whoever was. */
    void bump(String why) {
        revision++;
        reason = ready.isEmpty() ? why : why + " " + READY_AGAIN;
        ready.clear();
    }

    /** The first change after a match ends its results. */
    void leaveRecap() { if (phase == Phase.RECAP) phase = Phase.OPEN; }

    void cancelCountdown(String why) {
        if (phase != Phase.COUNTDOWN) return;
        open();
        reason = why;
    }

    void open() {
        phase = Phase.OPEN;
        countdownRevision = null;
    }

    // ---- who may do what

    /** Refuses a click on a screen drawn before the last change. */
    void requireRevision(Object expected) {
        if (expected == null) return;
        if (!(expected instanceof Number n) || n.doubleValue() != revision)
            throw new LobbyRefusal(LobbyRefusal.STALE, "Lobby changed to revision " + revision + ": " + reason);
    }

    void requireNotFrozen() {
        if (phase == Phase.COUNTDOWN)
            throw new LobbyRefusal(LobbyRefusal.FROZEN, "Lobby is frozen during countdown. Host can reopen or a player can unready.");
        if (phase == Phase.RUNNING)
            throw new LobbyRefusal(LobbyRefusal.RUNNING, "A match is running right now. Use watch to spectate and queue for the next round.");
    }

    /** Only the host changes the lobby; the server's operator may too while there is no host. */
    void requireHost(Caller caller) {
        if (host == null && caller.operator()) return;
        if (host == null) throw new LobbyRefusal(LobbyRefusal.NOT_ALLOWED, "Only the lobby host can do that; join the lobby first.");
        if (!LobbyState.same(host, caller.name()))
            throw new LobbyRefusal(LobbyRefusal.NOT_ALLOWED, "Only host " + host + " can change lobby settings or manage bots.");
    }

    /** What every host's change checks first, in this order. */
    void requireHostChange(Caller caller) {
        requireRevision(caller.revision());
        requireNotFrozen();
        requireHost(caller);
    }

    /** Who asks: their name, whether the server operator, and the revision they were looking at (null when they don't say). */
    record Caller(String name, boolean operator, Object revision) {
        String player() { return playerName(name); }
    }

    static String playerName(Object name) {
        if (!(name instanceof String s) || !s.strip().matches("[A-Za-z0-9_]{1,16}"))
            throw new LobbyRefusal("Invalid player name: " + (name == null ? "nobody" : LobbyRefusal.quoted(name)));
        return s.strip();
    }
}
