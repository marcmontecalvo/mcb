package com.vulpine.mcb.arena;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.design.DesignException;
import com.vulpine.mcb.core.arena.design.Designs;
import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanFormatException;
import com.vulpine.mcb.core.arena.plan.PlanJson;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import com.vulpine.mcb.core.arena.plan.PlanValidator;
import com.vulpine.mcb.core.arena.kit.KitError;
import com.vulpine.mcb.core.arena.kit.KitTweak;
import com.vulpine.mcb.core.arena.kit.MatchKitsRequest;
import com.vulpine.mcb.core.arena.kit.RolesRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The arena ops' requests (pure, checked by ArenaLogicTest). Structured fields only, never a command string; an unknown
 * field is refused. Every request also carries the bridge envelope and may carry a {@code request_id} the answer echoes.
 */
public final class ArenaRequests {
    private ArenaRequests() {}

    static final Set<String> ENVELOPE = Set.of("schema_version", "run_id", "episode_id", "body_id", "sequence", "op", "request_id");
    public static final int MAX_WAVES = 50, MAX_PER_TYPE = 64, MAX_PER_WAVE = 256, MAX_DELAY = 72_000, MAX_PARTICIPANTS = 64;
    /** A dragon takes the world apart; everything else (a wither included) is the arena's to contain. */
    static final Set<String> FORBIDDEN_MOBS = Set.of("minecraft:ender_dragon");
    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    static final Pattern PLAYER = Pattern.compile("[A-Za-z0-9_]{1,16}");

    /**
     * A build: the validated plan (a plan file's, or a design's), where its min corner goes ({@code origin}, null when
     * the runtime picks the first free slot: only for a design) and what it is called and where.
     */
    public record Build(Plan plan, int[] origin, String name, String dimension) {}

    /** The design an {@code arena_plan} asks for, with its parameters (null when it gave none). */
    public record DesignRequest(String design, JsonObject params) {}

    public record Remove(String name, boolean restore) {}

    /** The most wave mobs a wave's {@code mob_cap} lets be alive at once (a horde past the arena's own capacity). */
    public static final int MAX_MOB_CAP = 128;

    /**
     * One wave: mob type to count (in the order given), the ticks to wait before it spawns, and {@code cap}: the wave
     * mobs alive at once in place of the arena's {@code capacity.mobs}, or null for the arena's.
     */
    public record Wave(Map<String, Integer> mobs, int delay, Integer cap) {
        public int total() { return mobs.values().stream().mapToInt(Integer::intValue).sum(); }

        /** The wave mobs alive at once: the wave's own cap, else the arena's. */
        public int capOr(int arenaCap) { return cap != null ? cap : arenaCap; }
    }

    /**
     * participants: player names, or null for every player inside the bounds; teams: an explicit team to names map, or
     * null; exit: the cell participants still in the arena are sent to when the match ends (null: they stay); series:
     * {match, of} when the match is one of a series (its board and recap say which), else null; keepInventory: true to
     * let participants keep what they carry across death (still dropping nothing), false to clear their inventory on death.
     * kits, roles: how the match's kits are chosen and which players hold a role (null for none: nobody is dressed).
     */
    public record Start(String name, String mode, List<Wave> waves, List<String> participants, Map<String, List<String>> teams,
                        int[] exit, int[] series, boolean keepInventory, ArenaRespawns.Config respawns,
                        Map<String, List<ArenaAlliedMobs.Group>> teamMobs,
                        Map<String, ArenaAlliedMobs.MobKit> teamMobKits,
                        MatchKitsRequest kits, RolesRequest roles) {
        public boolean hasAlliedMobs() { return ArenaAlliedMobs.totalCount(teamMobs) > 0; }
    }

    /** A sidebar board for an arena (the series standings between matches): title and rows, or clear to take it down. */
    public record Board(String name, String title, List<ArenaLogic.Line> rows, boolean clear) {}

    /**
     * An after-action table for the players at an arena (the series totals), drawn by {@link ArenaRecap#table}: its title,
     * the lines under it (the score), the teams in order (none in co-op) and each player's numbers.
     */
    public record Recap(String name, String title, List<List<ArenaLogic.Seg>> lines, List<String> teams, List<ArenaLogic.Stat> players) {}

    public static final int MAX_SERIES = 1000, MAX_TITLE = 64, MAX_ROW_TEXT = 40, MAX_ROW_VALUE = 16, MAX_RECAP_LINES = 4,
            MAX_RECAP_PARTS = 16, MAX_RECAP_TEXT = 120, MAX_RECAP_PLAYERS = 64, MAX_RECAP_TEAMS = 8, MAX_COUNT = 1_000_000;
    public static final double MAX_HEALTH_TOTAL = 1e9;
    static final Set<String> RECAP_PLAYER_FIELDS = Set.of("name", "team", "mob_kills", "player_kills", "deaths", "dealt", "taken", "healing");

    /** Give or take away a player's operator status. */
    public record Op(String player, boolean op) {}

    /**
     * A kit for each player: one raw kit (the trial op's give, clear_inventory, heal and wear, which TrialLogic reads) or
     * a kits and/or roles config the mod resolves for the players (exactly one of the two ways).
     */
    public record Kit(List<String> players, JsonObject kit, MatchKitsRequest kits, RolesRequest roles) {}

    /**
     * One {@code arena_kits} request. Which fields count depends on the action: id (get, update, delete, duplicate), kit
     * (check, create, update), name, newId, description and tweak (duplicate), catalog and includeCompiled (list; get
     * takes includeCompiled).
     */
    public record KitsOp(String action, String id, JsonObject kit, String name, String newId, String description,
                         KitTweak tweak, boolean catalog, boolean includeCompiled) {}

    static final Set<String> KIT_FIELDS = Set.of("give", "clear_inventory", "heal", "wear");
    static final Map<String, Set<String>> KITS_ACTIONS = Map.of(
            "list", Set.of("catalog", "include_compiled"),
            "get", Set.of("id", "include_compiled"),
            "catalog", Set.of(),
            "check", Set.of("kit"),
            "create", Set.of("kit"),
            "update", Set.of("id", "kit"),
            "delete", Set.of("id"),
            "duplicate", Set.of("id", "name", "new_id", "description", "tweak"));

    static ArenaFail bad(String detail) { return new ArenaFail("bad_request", detail); }

    static void only(JsonObject request, Set<String> fields) {
        for (var key : request.keySet()) if (!fields.contains(key) && !ENVELOPE.contains(key)) throw bad("unknown field " + key);
    }

    static String text(JsonObject o, String key) {
        var e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) throw bad(key + " must be text");
        return e.getAsString();
    }

    static String name(JsonObject o) {
        String name = text(o, "name");
        if (!PlanLimits.ARENA_NAME.matcher(name).matches()) throw bad("name must match " + PlanLimits.ARENA_NAME.pattern());
        return name;
    }

    static int whole(JsonElement e, String where, int lo, int hi) {
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) throw bad(where + " must be a whole number");
        double v = e.getAsDouble();
        if (v != Math.rint(v) || v < lo || v > hi) throw bad(where + " must be " + lo + ".." + hi);
        return (int) v;
    }

    static boolean flag(JsonObject o, String key) {
        if (!o.has(key)) return false;
        var e = o.get(key);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean()) throw bad(key + " must be true or false");
        return e.getAsBoolean();
    }

    private static int[] cell(JsonElement e, String where) {
        if (e == null || !e.isJsonArray() || e.getAsJsonArray().size() != 3) throw bad(where + " must be [x,y,z]");
        var cell = new int[3];
        for (int i = 0; i < 3; i++) cell[i] = whole(e.getAsJsonArray().get(i), where, -30_000_000, 30_000_000);
        return cell;
    }

    /** The design's name and parameters out of a request that asks for one ({@code design}, optional {@code params}). */
    private static DesignRequest design(JsonObject request) {
        String design = text(request, "design");
        JsonObject params = null;
        if (request.has("params")) {
            if (!request.get("params").isJsonObject()) throw bad("params must be an object");
            params = request.getAsJsonObject("params");
        }
        return new DesignRequest(design, params);
    }

    /** The plan a design makes, with its one line description; a design that cannot be made is refused with its own reason. */
    public static Plan designPlan(DesignRequest ask) {
        try {
            return Designs.build(ask.design(), ask.params()).withDescription(Designs.description(ask.design()));
        } catch (DesignException error) {
            throw new ArenaFail(error.reason(), error.detail());
        }
    }

    /** {@code arena_plan}: which design, and its parameters. */
    public static DesignRequest parsePlan(JsonObject request) {
        only(request, Set.of("design", "params"));
        return design(request);
    }

    /** A plan out of a plan file's JSON, read and then judged by the one validator; every problem is named. */
    public static Plan filePlan(JsonObject json) {
        Plan plan;
        try {
            plan = PlanJson.parse(json);
        } catch (PlanFormatException error) {
            throw new ArenaFail("bad_plan", error.getMessage());
        }
        return checked(plan);
    }

    /** The plan itself when {@link PlanValidator} finds nothing wrong, else a {@code bad_plan} naming what it found. */
    public static Plan checked(Plan plan) {
        var problems = PlanValidator.validate(plan);
        if (!problems.isEmpty()) {
            int shown = Math.min(problems.size(), 8);
            String more = problems.size() > shown ? " (+" + (problems.size() - shown) + " more)" : "";
            throw new ArenaFail("bad_plan", String.join("; ", problems.subList(0, shown)) + more);
        }
        return plan;
    }

    /**
     * {@code arena_build}: either a {@code plan} (the plan file's object) or a {@code design} (with optional
     * {@code params}), at {@code at} (also written {@code origin}); without one the runtime puts it in the first free
     * slot. Either way the plan goes through the validator.
     */
    public static Build parseBuild(JsonObject request) {
        only(request, Set.of("plan", "design", "params", "origin", "at", "name", "dimension"));
        if (request.has("plan") == request.has("design")) throw bad("give a plan or a design, not both or neither");
        if (request.has("origin") && request.has("at")) throw bad("give origin or at, not both");
        String where = request.has("at") ? "at" : "origin";
        Plan plan;
        int[] cell;
        if (request.has("plan")) {
            if (request.has("params")) throw bad("params go with a design");
            if (!request.get("plan").isJsonObject()) throw bad("plan must be the plan object");
            plan = filePlan(request.getAsJsonObject("plan"));
        } else {
            plan = checked(designPlan(design(request)));
        }
        cell = request.has(where) ? cell(request.get(where), where) : null;
        String name = request.has("name") ? name(request) : plan.name();
        String dimension = "minecraft:overworld";
        if (request.has("dimension")) {
            dimension = text(request, "dimension");
            if (!ID.matcher(dimension).matches()) throw bad("dimension must be a namespaced id");
        }
        return new Build(plan, cell, name, dimension);
    }

    /** A request that names an arena and nothing else (status, stop). */
    public static String parseName(JsonObject request) {
        only(request, Set.of("name"));
        return name(request);
    }

    public static Remove parseRemove(JsonObject request) {
        only(request, Set.of("name", "restore"));
        return new Remove(name(request), flag(request, "restore"));
    }

    /**
     * A match: waves (co-op: waves required, no teams), teams (team against team, waves optional) or race (teams race to
     * kill the waves: waves required).
     */
    public static Start parseStart(JsonObject request) {
        only(request, Set.of("name", "mode", "waves", "participants", "teams", "exit", "series", "keep_inventory",
                "respawn_mode", "respawn_count", "respawn_delay_ticks", "team_mobs", "team_mob_kits", "kits", "roles"));
        String name = name(request), mode = text(request, "mode");
        if (!ArenaLogic.MODES.contains(mode)) throw bad("mode must be waves, teams or race");
        if (!ArenaLogic.sided(mode) && request.has("teams")) throw bad("teams belong to the teams and race modes");
        if (!ArenaLogic.pvp(mode) && (request.has("team_mobs") || request.has("team_mob_kits"))) {
            throw bad("team_mobs and team_mob_kits belong to the teams mode");
        }
        var teamMobs = request.has("team_mobs") ? ArenaAlliedMobs.parseTeamMobs(request.get("team_mobs")) : Map.<String, List<ArenaAlliedMobs.Group>>of();
        var teamMobKits = request.has("team_mob_kits") ? ArenaAlliedMobs.parseTeamMobKits(request.get("team_mob_kits")) : Map.<String, ArenaAlliedMobs.MobKit>of();
        var waves = new ArrayList<Wave>();
        boolean optional = mode.equals("teams");
        if (request.has("waves") || !optional) {
            if (!request.has("waves") || !request.get("waves").isJsonArray()) throw bad("waves must be a list of waves");
            var list = request.getAsJsonArray("waves");
            if ((list.isEmpty() && !optional) || list.size() > MAX_WAVES) throw bad("waves must hold 1.." + MAX_WAVES + " waves");
            for (int i = 0; i < list.size(); i++) waves.add(wave(list.get(i), "waves[" + i + "]"));
        }
        int[] exit = request.has("exit") ? cell(request.get("exit"), "exit") : null;
        List<String> participants = null;
        Map<String, List<String>> teams = null;
        if (request.has("participants")) participants = players(request.get("participants"), "participants");
        if (request.has("teams")) {
            if (participants != null) throw bad("give participants or teams, not both");
            if (!request.get("teams").isJsonObject()) throw bad("teams must map a team to its players");
            teams = new LinkedHashMap<>();
            var flat = new ArrayList<String>();
            for (var entry : request.getAsJsonObject("teams").entrySet()) {
                if (!PlanLimits.ARENA_NAME.matcher(entry.getKey()).matches()) throw bad("team name " + entry.getKey());
                var names = entry.getValue().isJsonArray() && entry.getValue().getAsJsonArray().isEmpty() ? List.<String>of()
                        : players(entry.getValue(), "teams." + entry.getKey());
                teams.put(entry.getKey(), names);
                flat.addAll(names);
            }
            participants = flat;
        }
        int[] series = request.has("series") ? series(request.get("series")) : null;
        var respawns = parseRespawns(request, mode);
        return new Start(name, mode, List.copyOf(waves), participants == null ? null : List.copyOf(participants), teams, exit, series,
                flag(request, "keep_inventory"), respawns, teamMobs, teamMobKits, kitsConfig(request), rolesConfig(request));
    }

    /** The {@code kits} config of a request, or null when it has none; the core's refusals are this op's. */
    private static MatchKitsRequest kitsConfig(JsonObject request) {
        if (!request.has("kits")) return null;
        try {
            return MatchKitsRequest.parse(request.get("kits"));
        } catch (KitError error) {
            throw ArenaKits.fail(error);
        }
    }

    private static RolesRequest rolesConfig(JsonObject request) {
        if (!request.has("roles")) return null;
        try {
            return RolesRequest.parse(request.get("roles"));
        } catch (KitError error) {
            throw ArenaKits.fail(error);
        }
    }

    private static ArenaRespawns.Config parseRespawns(JsonObject request, String mode) {
        boolean hasMode = request.has("respawn_mode");
        boolean hasCount = request.has("respawn_count");
        boolean hasDelay = request.has("respawn_delay_ticks");
        var rMode = hasMode ? ArenaRespawns.Mode.parse(text(request, "respawn_mode")) : ArenaRespawns.Mode.ELIMINATION;
        int rCount = hasCount ? whole(request.get("respawn_count"), "respawn_count", 0, ArenaRespawns.MAX_RESPAWNS) : 0;
        int rDelay = hasDelay
                ? whole(request.get("respawn_delay_ticks"), "respawn_delay_ticks", 0, ArenaRespawns.MAX_DELAY_TICKS)
                : ArenaRespawns.DEFAULT_DELAY_TICKS;
        if (rMode != ArenaRespawns.Mode.ELIMINATION && !hasCount) {
            throw bad("respawn_count is required for " + rMode.wireName() + " respawns");
        }
        var cfg = ArenaRespawns.Config.of(rMode, rCount, rDelay);
        if (!ArenaLogic.pvp(mode) && (cfg.enabled() || hasDelay || (hasMode && rMode != ArenaRespawns.Mode.ELIMINATION) || rCount > 0)) {
            throw bad("respawns belong to the teams mode");
        }
        return cfg;
    }

    private static int[] series(JsonElement e) {
        if (!e.isJsonObject()) throw bad("series must be {match, of}");
        var o = e.getAsJsonObject();
        for (var key : o.keySet()) if (!key.equals("match") && !key.equals("of")) throw bad("series has unknown field " + key);
        int of = whole(o.get("of"), "series.of", 1, MAX_SERIES);
        return new int[] {whole(o.get("match"), "series.match", 1, of), of};
    }

    public static Board parseBoard(JsonObject request) {
        only(request, Set.of("name", "title", "rows", "clear"));
        String name = name(request);
        if (flag(request, "clear")) {
            if (request.has("title") || request.has("rows")) throw bad("clear takes nothing else");
            return new Board(name, null, List.of(), true);
        }
        String title = bounded(text(request, "title"), "title", MAX_TITLE);
        if (!request.has("rows") || !request.get("rows").isJsonArray()) throw bad("rows must be a list of rows");
        var list = request.getAsJsonArray("rows");
        if (list.size() > ArenaLogic.BOARD_LINES) throw bad("a board holds at most " + ArenaLogic.BOARD_LINES + " rows");
        var rows = new ArrayList<ArenaLogic.Line>();
        for (int i = 0; i < list.size(); i++) {
            String where = "rows[" + i + "]";
            if (!list.get(i).isJsonObject()) throw bad(where + " must be an object");
            var o = list.get(i).getAsJsonObject();
            for (var key : o.keySet())
                if (!Set.of("text", "value", "color", "bold", "struck").contains(key)) throw bad(where + " has unknown field " + key);
            rows.add(new ArenaLogic.Line(bounded(text(o, "text"), where + ".text", MAX_ROW_TEXT),
                    o.has("value") ? bounded(text(o, "value"), where + ".value", MAX_ROW_VALUE) : "", color(o, where),
                    flag(o, "bold"), flag(o, "struck")));
        }
        return new Board(name, title, List.copyOf(rows), false);
    }

    public static Recap parseRecap(JsonObject request) {
        only(request, Set.of("name", "title", "lines", "teams", "players"));
        String name = name(request);
        String title = bounded(text(request, "title"), "title", MAX_TITLE);
        var lines = request.has("lines") ? lines(request.get("lines")) : List.<List<ArenaLogic.Seg>>of();
        var teams = new ArrayList<String>();
        if (request.has("teams")) {
            var e = request.get("teams");
            if (!e.isJsonArray() || e.getAsJsonArray().size() > MAX_RECAP_TEAMS) throw bad("teams must be a list of up to " + MAX_RECAP_TEAMS + " names");
            for (var team : e.getAsJsonArray()) {
                if (!team.isJsonPrimitive() || !PlanLimits.ARENA_NAME.matcher(team.getAsString()).matches() || teams.contains(team.getAsString()))
                    throw bad("teams must be distinct names matching " + PlanLimits.ARENA_NAME.pattern());
                teams.add(team.getAsString());
            }
        }
        var e = request.get("players");
        if (e == null || !e.isJsonArray() || e.getAsJsonArray().isEmpty() || e.getAsJsonArray().size() > MAX_RECAP_PLAYERS)
            throw bad("players must be a list of 1.." + MAX_RECAP_PLAYERS + " players");
        var players = new ArrayList<ArenaLogic.Stat>();
        for (int i = 0; i < e.getAsJsonArray().size(); i++) {
            String where = "players[" + i + "]";
            if (!e.getAsJsonArray().get(i).isJsonObject()) throw bad(where + " must be an object");
            var o = e.getAsJsonArray().get(i).getAsJsonObject();
            for (var key : o.keySet()) if (!RECAP_PLAYER_FIELDS.contains(key)) throw bad(where + " has unknown field " + key);
            String player = text(o, "name");
            if (!PLAYER.matcher(player).matches()) throw bad(where + ".name must be a player name");
            String team = o.has("team") ? text(o, "team") : "";
            if (teams.isEmpty() ? !team.isEmpty() : !teams.contains(team)) throw bad(where + ".team must be one of " + teams);
            players.add(new ArenaLogic.Stat(player, team, count(o, "mob_kills", where), count(o, "player_kills", where),
                    count(o, "deaths", where), health(o, "dealt", where), health(o, "taken", where), health(o, "healing", where)));
        }
        return new Recap(name, title, lines, List.copyOf(teams), List.copyOf(players));
    }

    private static int count(JsonObject o, String key, String where) {
        return o.has(key) ? whole(o.get(key), where + "." + key, 0, MAX_COUNT) : 0;
    }

    private static double health(JsonObject o, String key, String where) {
        if (!o.has(key)) return 0;
        var e = o.get(key);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) throw bad(where + "." + key + " must be a number");
        double v = e.getAsDouble();
        if (!(v >= 0 && v <= MAX_HEALTH_TOTAL)) throw bad(where + "." + key + " must be 0.." + (long) MAX_HEALTH_TOTAL);
        return v;
    }

    /** Chat lines of coloured parts ({text, color?, bold?}). */
    private static List<List<ArenaLogic.Seg>> lines(JsonElement e) {
        if (!e.isJsonArray() || e.getAsJsonArray().size() > MAX_RECAP_LINES) throw bad("lines must be a list of up to " + MAX_RECAP_LINES + " lines");
        var lines = new ArrayList<List<ArenaLogic.Seg>>();
        for (int i = 0; i < e.getAsJsonArray().size(); i++) {
            var line = e.getAsJsonArray().get(i);
            String where = "lines[" + i + "]";
            if (!line.isJsonArray() || line.getAsJsonArray().isEmpty() || line.getAsJsonArray().size() > MAX_RECAP_PARTS)
                throw bad(where + " must be a list of 1.." + MAX_RECAP_PARTS + " parts");
            var parts = new ArrayList<ArenaLogic.Seg>();
            for (var part : line.getAsJsonArray()) {
                if (!part.isJsonObject()) throw bad(where + " parts must be objects");
                var o = part.getAsJsonObject();
                for (var key : o.keySet())
                    if (!Set.of("text", "color", "bold").contains(key)) throw bad(where + " part has unknown field " + key);
                parts.add(new ArenaLogic.Seg(bounded(text(o, "text"), where + ".text", MAX_RECAP_TEXT), color(o, where), flag(o, "bold")));
            }
            lines.add(List.copyOf(parts));
        }
        return List.copyOf(lines);
    }

    static String bounded(String value, String where, int max) {
        if (value.length() > max) throw bad(where + " is longer than " + max);
        return value;
    }

    static String color(JsonObject o, String where) {
        if (!o.has("color")) return "white";
        String color = text(o, "color");
        if (!ArenaLogic.COLORS.contains(color)) throw bad(where + ".color must be one of " + new java.util.TreeSet<>(ArenaLogic.COLORS));
        return color;
    }

    /** The world spawn: where new players and everyone without a bed appear (the arena server's lobby). */
    public static int[] parseSpawn(JsonObject request) {
        only(request, Set.of("position"));
        return cell(request.get("position"), "position");
    }

    /** {@code operator}: true gives operator status, false takes it away (the envelope's own {@code op} names the op). */
    public static Op parseOp(JsonObject request) {
        only(request, Set.of("player", "operator"));
        var player = request.get("player");
        if (player == null || !player.isJsonPrimitive() || !PLAYER.matcher(player.getAsString()).matches()) throw bad("player must be a player name");
        if (!request.has("operator")) throw bad("operator must be true or false");
        return new Op(player.getAsString(), flag(request, "operator"));
    }

    public static Kit parseKit(JsonObject request) {
        only(request, Set.of("players", "kit", "kits", "roles"));
        var players = players(request.get("players"), "players");
        boolean config = request.has("kits") || request.has("roles");
        if (request.has("kit") && config) throw bad("give a kit, or kits and roles, not both");
        if (!request.has("kit") && !config) throw bad("kit must be an object (or give kits or roles)");
        if (config) {
            return new Kit(List.copyOf(players), null, kitsConfig(request), rolesConfig(request));
        }
        if (!request.get("kit").isJsonObject()) throw bad("kit must be an object");
        var kit = request.getAsJsonObject("kit");
        for (var key : kit.keySet()) if (!KIT_FIELDS.contains(key)) throw bad("a kit has no " + key + " (only " + KIT_FIELDS + ")");
        return new Kit(List.copyOf(players), kit.deepCopy(), null, null);
    }

    public static KitsOp parseKits(JsonObject request) {
        var action = request.has("action") ? text(request, "action") : null;
        var fields = action == null ? null : KITS_ACTIONS.get(action);
        if (fields == null) throw bad("action must be one of " + new java.util.TreeSet<>(KITS_ACTIONS.keySet()));
        var allowed = new java.util.HashSet<>(fields);
        allowed.add("action");
        only(request, allowed);
        String id = fields.contains("id") ? required(request, "id", action) : null;
        JsonObject kit = null;
        if (fields.contains("kit")) {
            if (!request.has("kit") || !request.get("kit").isJsonObject()) throw bad(action + " needs a kit object");
            kit = request.getAsJsonObject("kit").deepCopy();
        }
        KitTweak tweak = KitTweak.NONE;
        if (fields.contains("tweak")) {
            try {
                tweak = KitTweak.parse(request.get("tweak"));
            } catch (KitError error) {
                throw ArenaKits.fail(error);
            }
        }
        return new KitsOp(action, id, kit, optional(request, "name"), optional(request, "new_id"),
                optional(request, "description"), tweak, flag(request, "catalog"), !request.has("include_compiled") || flag(request, "include_compiled"));
    }

    private static String required(JsonObject request, String key, String action) {
        if (!request.has(key)) throw bad(action + " needs " + key);
        return text(request, key);
    }

    private static String optional(JsonObject request, String key) {
        return request.has(key) && !request.get(key).isJsonNull() ? text(request, key) : null;
    }

    private static Wave wave(JsonElement e, String where) {
        if (!e.isJsonObject()) throw bad(where + " must be an object");
        var o = e.getAsJsonObject();
        for (var key : o.keySet())
            if (!key.equals("mobs") && !key.equals("delay_ticks") && !key.equals("mob_cap")) throw bad(where + " has unknown field " + key);
        if (!o.has("mobs") || !o.get("mobs").isJsonObject() || o.getAsJsonObject("mobs").isEmpty()) throw bad(where + ".mobs must name mob types and counts");
        var mobs = new LinkedHashMap<String, Integer>();
        int total = 0;
        for (var mob : o.getAsJsonObject("mobs").entrySet()) {
            if (!ID.matcher(mob.getKey()).matches()) throw bad(where + ".mobs " + mob.getKey() + " is not a namespaced id");
            if (FORBIDDEN_MOBS.contains(mob.getKey())) throw new ArenaFail("not_allowed", mob.getKey());
            int count = whole(mob.getValue(), where + ".mobs." + mob.getKey(), 1, MAX_PER_TYPE);
            total += count;
            mobs.put(mob.getKey(), count);
        }
        if (total > MAX_PER_WAVE) throw bad(where + " holds more than " + MAX_PER_WAVE + " mobs");
        int delay = o.has("delay_ticks") ? whole(o.get("delay_ticks"), where + ".delay_ticks", 0, MAX_DELAY) : 0;
        Integer cap = o.has("mob_cap") ? whole(o.get("mob_cap"), where + ".mob_cap", 1, MAX_MOB_CAP) : null;
        return new Wave(java.util.Collections.unmodifiableMap(mobs), delay, cap);
    }

    private static List<String> players(JsonElement e, String where) {
        if (e == null || !e.isJsonArray() || e.getAsJsonArray().isEmpty() || e.getAsJsonArray().size() > MAX_PARTICIPANTS)
            throw bad(where + " must be a list of 1.." + MAX_PARTICIPANTS + " player names");
        var out = new ArrayList<String>();
        for (var n : e.getAsJsonArray()) {
            if (!n.isJsonPrimitive() || !n.getAsJsonPrimitive().isString() || !PLAYER.matcher(n.getAsString()).matches())
                throw bad(where + " holds a bad player name");
            out.add(n.getAsString());
        }
        return out;
    }
}
