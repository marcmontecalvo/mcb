package com.vulpine.mcb.arena;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.vulpine.mcb.core.arena.WaveSpec;
import com.vulpine.mcb.core.arena.design.Designs;
import com.vulpine.mcb.core.arena.design.Slots;
import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanJson;
import com.vulpine.mcb.core.arena.plan.PlanValidator;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.nio.file.Files;
import com.vulpine.mcb.core.arena.kit.KitLibrary;
import com.vulpine.mcb.core.arena.lobby.LobbyRefusal;
import com.vulpine.mcb.core.arena.series.Field;
import com.vulpine.mcb.core.arena.series.SeriesDesk;
import com.vulpine.mcb.core.arena.standings.PlainText;
import com.vulpine.mcb.core.arena.standings.Seg;
import com.vulpine.mcb.core.arena.standings.SeriesBoard;
import com.vulpine.mcb.core.arena.standings.SeriesRecord;
import com.vulpine.mcb.core.arena.standings.SeriesStandings;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The arena runtime: the registry of arenas, the placing jobs, the matches and their series, and the arena ops. It lives for one server run
 * (created at SERVER_STARTED, closed at SERVER_STOPPING) and never needs the body: arena ops reach it before the body's
 * identity checks. Everything here runs on the server thread.
 */
public final class ArenaRuntime {
    private static final Logger LOG = LoggerFactory.getLogger("mcb-arena");
    private static volatile ArenaRuntime active;
    private static volatile ArenaEmit emitter = (type, data) -> { };
    private static volatile ArenaBots bots;

    /** The time one tick may spend placing blocks, across every job. */
    static final long BUDGET_NANOS = 4_000_000L;
    static final int MAX_BUILDS = 4;
    static final String TRIAL_TAG = "mcb_trial";
    /** Names the arena's own scoreboard teams carry (ArenaLogic.teamName), swept at start after a crash. */
    private static final java.util.regex.Pattern TEAM_NAME = java.util.regex.Pattern.compile("mcb_[0-9a-f]{8}");
    /** The kill boards' and series boards' names (ArenaLogic.objectiveName, seriesBoardName), swept the same way. */
    private static final java.util.regex.Pattern BOARD_NAME = java.util.regex.Pattern.compile("mcb[ks]_[0-9a-f]{8}");
    /**
     * Who is healing right now (HealOrHarmMobEffect's thrower or drinker, set around its instant effect), else null: the
     * heal that follows is theirs. Server thread only.
     */
    private static Entity healer;

    private final MinecraftServer server;
    private final ArenaRegistry registry;
    private final ChunkForce force = new ChunkForce();
    private final List<ArenaBuild> builds = new ArrayList<>();
    private final Map<String, ArenaMatch> matches = new LinkedHashMap<>();
    /** Arenas whose match holds its chunks forceloaded right now. */
    private final Set<String> holding = new HashSet<>();
    /** Players who died in a keep_inventory match and are waiting to respawn with what they carried. */
    private final Set<UUID> keepOnRespawn = new HashSet<>();
    private final Map<String, Integer> blocked = new HashMap<>();
    private final List<Runnable> afterAck = new ArrayList<>();
    /** The lobby's game menu, signs and floating board. */
    private final ArenaLobby lobby;
    /** The lobby is being cleared at start to be built again (an older version stood there, or it was incomplete). */
    private boolean lobbyRebuild;
    /** The kit library: the built-in kits plus the custom ones saved at {@code -Dmcb.arena.kits}. */
    private final KitLibrary kits;
    /** The series the mod plays itself, one per arena. */
    private final SeriesDesk series;
    /** The series match its followers were last told of, by id; null for none. */
    private String told;

    private ArenaRuntime(MinecraftServer server, ArenaRegistry registry, KitLibrary kits, Path records) {
        this.server = server;
        this.registry = registry;
        this.kits = kits;
        this.series = new SeriesDesk(new ArenaField(server, this, () -> bots),
                request -> require(ArenaRequests.parseStart(request).name()),
                (id, fault) -> LOG.error("series {} failed", id, fault));
        this.lobby = new ArenaLobby(server, kits, new ArenaStage(records, this::stateOf, this::build, this::remove, series::answer), this::emit);
    }

    public ArenaLobby lobby() { return lobby; }

    public static ArenaRuntime active() { return active; }

    /** BodyRuntime hands over the event log; until then (or without a bridge) events go nowhere. */
    public static void setEmitter(ArenaEmit emit) { emitter = emit; }

    /** The server that holds the bots hands them over, as it does the event log. */
    public static void setBots(ArenaBots now) { bots = now; }

    /** A player said they are ready ({@code /mcb ready}, or "ready" in chat); server thread. */
    public static void heardReady(String player) {
        var runtime = active;
        if (runtime != null) runtime.series.heard(player);
    }

    /** One step of a bot's job; server thread. */
    public static void jobStep(String jobId, JsonObject step) {
        var runtime = active;
        if (runtime != null) runtime.series.step(jobId, step);
    }

    public static boolean handles(String op) { return ArenaLogic.isOperationName(op); }

    /** Loads the registry, repairs what a crash left (jobs that cannot resume, chunks left forced, stale mobs and teams). */
    public static ArenaRuntime start(MinecraftServer server) {
        Path world = server.getWorldPath(LevelResource.ROOT);
        var kits = ArenaKits.open(System.getProperty("mcb.arena.kits"), world);
        var runtime = new ArenaRuntime(server, ArenaRegistry.load(world.resolve("mcb_arenas.json")), kits,
                ArenaStage.folder(System.getProperty("mcb.arena.matches"), world));
        runtime.recover();
        active = runtime;
        LOG.info("MCB arena runtime loaded: {} arena(s), kits at {}", runtime.registry.all().size(), kits.path());
        if (hostsLobby()) runtime.ensureLobby();
        return runtime;
    }

    /**
     * The arena server's world has the lobby, and so does an {@code arena-<tag>} copy of it (one thread's own
     * arena server beside the shared one; mirrors {@code mclab.paths.is_arena_instance}). Any other instance
     * (the lab, a play world) never builds one.
     */
    static boolean hostsLobby() {
        String instance = System.getProperty("mclab.instance");
        return instance != null && (instance.equals("arena") || instance.startsWith("arena-"));
    }

    /** The file in the world root that says which version of the lobby room stands there. */
    private Path lobbyVersionFile() { return server.getWorldPath(LevelResource.ROOT).resolve("mcb_arena_lobby.json"); }

    private int lobbyVersion() {
        try {
            return JsonParser.parseString(Files.readString(lobbyVersionFile())).getAsJsonObject().get("version").getAsInt();
        } catch (IOException | RuntimeException error) {
            return 0;
        }
    }

    private void writeLobbyVersion() {
        try {
            Files.writeString(lobbyVersionFile(), "{\"version\": " + Designs.LOBBY_VERSION + "}\n");
        } catch (IOException error) {
            LOG.warn("MCB arena: could not record the lobby version", error);
        }
    }

    /**
     * Brings the lobby to the current room at the world's spawn: builds it when the world has none, clears and rebuilds it
     * when it is incomplete or of an older version (the rebuild follows the clearing, see {@link #finishBuild}), and sets
     * the spawn once it stands.
     */
    private void ensureLobby() {
        var record = registry.get(Slots.LOBBY);
        var level = server.overworld();
        if (record != null && record.state().equals("built") && lobbyVersion() == Designs.LOBBY_VERSION) {
            setSpawn(Slots.LOBBY_SPAWN.x(), Slots.LOBBY_SPAWN.y(), Slots.LOBBY_SPAWN.z());
            return;
        }
        if (record != null) {
            var clear = new JsonObject();
            clear.addProperty("name", Slots.LOBBY);
            clear.addProperty("restore", true);
            remove(clear);
            lobbyRebuild = true;
            return;
        }
        var origin = Slots.LOBBY_ORIGIN;
        place(Designs.lobby().withDescription(Designs.description(Slots.LOBBY)), Slots.LOBBY, "minecraft:overworld", level,
                new int[] {origin.x(), origin.y(), origin.z()});
    }

    private void setSpawn(int x, int y, int z) {
        var level = server.overworld();
        server.setRespawnData(net.minecraft.world.level.storage.LevelData.RespawnData.of(level.dimension(),
                new net.minecraft.core.BlockPos(x, y, z), 0f, 0f));
        server.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.RESPAWN_RADIUS, 0, server);
    }

    private void recover() {
        boolean changed = false;
        for (var record : registry.all()) {
            if (record.state().equals("building") || record.state().equals("clearing")) { record.setState("incomplete"); changed = true; }
            // An arena built before its design grew gets the design's start pads and team sizes; its blocks are the same.
            if (record.state().equals("built") && Designs.NAMES.contains(record.name())
                    && record.refresh(Designs.build(record.name()))) changed = true;
            if (!record.forced().isEmpty()) {
                var level = levelOf(record.dimension());
                if (level != null) ChunkForce.unforceAll(level, record.forced());
                record.setForced(List.of());
                changed = true;
            }
        }
        if (changed) registry.save();
        var scoreboard = server.getScoreboard();
        for (var team : new ArrayList<>(scoreboard.getPlayerTeams())) {
            if (TEAM_NAME.matcher(team.getName()).matches()) scoreboard.removePlayerTeam(team);
        }
        for (var objective : new ArrayList<>(scoreboard.getObjectives())) {
            if (BOARD_NAME.matcher(objective.getName()).matches()) scoreboard.removeObjective(objective);
        }
        for (var level : server.getAllLevels()) {
            // a lobby board from an earlier run goes too: the lobby draws its board again
            for (var entity : level.getAllEntities())
                if (hasArenaTag(entity) || entity.entityTags().contains(ArenaLobby.DISPLAY_TAG)) entity.discard();
        }
    }

    public ArenaRegistry registry() { return registry; }

    /** The match of this arena as a hunt reads it, or null when it runs none. Server thread only. */
    public ArenaMatchView matchView(String arena) {
        var match = matches.get(arena);
        return match == null ? null : ArenaMatchView.of(match);
    }

    /** Whether an arena of this name is registered. */
    public boolean known(String arena) { return registry.get(arena) != null; }

    /** The name of the arena the point is inside, or null when it is in none. Server thread only. */
    public String arenaAt(String dimension, double x, double y, double z) {
        var record = registry.atPoint(dimension, x, y, z);
        return record == null ? null : record.name();
    }

    ServerLevel levelOf(String dimension) {
        var id = Identifier.tryParse(dimension);
        return id == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
    }

    private ServerLevel requireLevel(String dimension) {
        var level = levelOf(dimension);
        if (level == null) throw new ArenaFail("unknown_dimension", dimension);
        return level;
    }

    private void emit(String type, Map<String, Object> data) { emitter.emit(type, data); }

    // ---- the ops

    public void handle(String op, JsonObject request, long sequence) {
        String requestId = request.has("request_id") && request.get("request_id").isJsonPrimitive()
                ? request.get("request_id").getAsString() : null;
        afterAck.clear();
        var data = new LinkedHashMap<String, Object>();
        try {
            switch (op) {
                case "arena_build" -> data.putAll(build(request));
                case "arena_plan" -> data.putAll(plan(request));
                case "arena_remove" -> data.putAll(remove(request));
                case "arena_list" -> data.putAll(list());
                case "arena_status" -> data.putAll(status(request));
                case "arena_start" -> data.putAll(start(request));
                case "arena_stop" -> data.putAll(stop(request));
                case "arena_spawn" -> data.putAll(spawn(request));
                case "arena_op" -> data.putAll(op(request));
                case "arena_kit" -> data.putAll(kit(request));
                case "arena_lobby" -> data.putAll(lobbyCall(request));
                case "arena_kits" -> data.putAll(kits(request));
                case "arena_series" -> data.putAll(seriesCall(request));
                default -> throw new ArenaFail("unknown_op", op);
            }
        } catch (ArenaFail fail) {
            afterAck.clear();
            failed(op, sequence, requestId, fail.reason, fail.detail, fail.issues);
            return;
        } catch (RuntimeException error) {
            afterAck.clear();
            LOG.error("{} failed", op, error);
            failed(op, sequence, requestId, "internal", error.getClass().getSimpleName() + ": " + error.getMessage(), List.of());
            return;
        }
        data.put("request_sequence", sequence);
        if (requestId != null) data.put("request_id", requestId);
        emit(op + "_done", data);
        runAfterAck();
    }

    private void runAfterAck() {
        var later = new ArrayList<>(afterAck);
        afterAck.clear();
        later.forEach(Runnable::run);
    }

    private void failed(String op, long sequence, String requestId, String reason, String detail, List<String> issues) {
        var data = new LinkedHashMap<String, Object>();
        data.put("request_sequence", sequence);
        if (requestId != null) data.put("request_id", requestId);
        data.put("reason", reason);
        if (detail != null && !detail.isEmpty()) data.put("detail", detail);
        if (!issues.isEmpty()) data.put("issues", issues);
        emit(op + "_failed", data);
    }

    /** {@code arena_plan}: a design's plan and what the validator finds wrong with it (nothing, for the shipped designs). */
    private Map<String, Object> plan(JsonObject request) {
        var ask = ArenaRequests.parsePlan(request);
        var plan = ArenaRequests.designPlan(ask);
        var out = new LinkedHashMap<String, Object>();
        out.put("design", ask.design());
        out.put("plan", PlanJson.toObject(plan));
        out.put("problems", PlanValidator.validate(plan));
        return out;
    }

    private Map<String, Object> build(JsonObject request) {
        var req = ArenaRequests.parseBuild(request);
        var level = requireLevel(req.dimension());
        return place(req.plan(), req.name(), req.dimension(), level, req.origin() != null ? req.origin() : slotOrigin(req));
    }

    /** Where a design goes when the request gave no cell: its own arena's origin if it has one, else the first free slot. */
    private int[] slotOrigin(ArenaRequests.Build req) {
        var listed = new ArrayList<Slots.Listed>();
        for (var record : registry.all()) {
            if (record.dimension().equals(req.dimension())) listed.add(new Slots.Listed(record.name(), cellOf(record.origin()), cellOf(record.size())));
        }
        var cell = Slots.originFor(req.name(), listed);
        return new int[] {cell.x(), cell.y(), cell.z()};
    }

    private static Cell cellOf(int[] c) { return new Cell(c[0], c[1], c[2]); }

    /** Registers the arena and queues the job that places the (already validated) plan with its min corner at {@code origin}. */
    private Map<String, Object> place(Plan plan, String name, String dimension, ServerLevel level, int[] origin) {
        if (builds.size() >= MAX_BUILDS) throw new ArenaFail("busy", builds.size() + " jobs are running");
        var size = new int[] {plan.size().x(), plan.size().y(), plan.size().z()};
        var box = ArenaBox.of(origin, size);
        ArenaLogic.checkHeight(box, level.getMinY(), level.getMaxY());
        var cache = new HashMap<String, BlockState>();
        var states = new BlockState[plan.fills().size()];
        for (int i = 0; i < states.length; i++) {
            String block = plan.fills().get(i).block();
            var state = cache.get(block);
            if (state == null) { state = parseBlock(block, "fills[" + i + "]"); cache.put(block, state); }
            states[i] = state;
        }
        var record = ArenaRecord.of(plan, name, dimension, origin);
        registry.add(record);
        holdChunks(record, level);
        registry.save();
        builds.add(new ArenaBuild(record, level, ArenaBuild.Kind.BUILD, plan.fills(), states));
        var out = new LinkedHashMap<String, Object>();
        out.put("name", record.name());
        out.put("state", record.state());
        out.put("cells", plan.totalCells());
        out.put("chunks", box.chunks().length);
        out.put("bounds", bounds(record));
        return out;
    }

    private static BlockState parseBlock(String block, String where) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, block, false).blockState();
        } catch (CommandSyntaxException error) {
            throw new ArenaFail("bad_block", where + " " + block + ": " + error.getRawMessage().getString());
        }
    }

    private void holdChunks(ArenaRecord record, ServerLevel level) {
        long[] chunks = record.box().chunks();
        force.hold(level, record.dimension(), chunks);
        record.setForced(force.owned(record.dimension(), chunks));
    }

    private void releaseChunks(ArenaRecord record, ServerLevel level) {
        force.release(level, record.dimension(), record.box().chunks());
        record.setForced(List.of());
    }

    private Map<String, Object> remove(JsonObject request) {
        var req = ArenaRequests.parseRemove(request);
        var record = require(req.name());
        var level = requireLevel(record.dimension());
        var match = matches.get(record.name());
        if (match != null && match.running()) { match.stop("removed"); releaseMatch(record.name()); }
        if (match != null) match.hideBoard();
        lobby.removed(record, level);
        var series = seriesBoards.remove(record.name());
        if (series != null) series.hide();
        seriesRecords.remove(record.name());
        seriesDue.remove(record.name());
        matches.remove(record.name());
        for (Iterator<ArenaBuild> it = builds.iterator(); it.hasNext(); ) {
            var job = it.next();
            if (job.record == record) { it.remove(); releaseChunks(record, level); }
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("name", record.name());
        if (req.restore()) {
            record.setState("clearing");
            holdChunks(record, level);
            registry.save();
            builds.add(ArenaBuild.restore(record, level));
            out.put("restoring", true);
        } else {
            registry.remove(record.name());
            registry.save();
            out.put("restoring", false);
            afterAck.add(() -> emit("arena_removed", Map.of("name", record.name(), "restored", false)));
        }
        return out;
    }

    private Map<String, Object> list() {
        var out = new ArrayList<Map<String, Object>>();
        for (var record : registry.all()) out.add(summary(record));
        return Map.of("arenas", out, "protocol", ArenaLogic.PROTOCOL);
    }

    /** The arena's match as {@code arena_status} tells it; null without one. */
    Map<String, Object> matchStatus(String arena) {
        var match = matches.get(arena);
        return match == null ? null : match.status();
    }

    private Map<String, Object> status(JsonObject request) {
        var record = require(ArenaRequests.parseName(request));
        var out = summary(record);
        for (var job : builds) if (job.record == record) out.put("build", job.progress());
        var match = matches.get(record.name());
        if (match != null) out.put("match", match.status());
        out.put("blocked_spawns", blocked.getOrDefault(record.name(), 0));
        return out;
    }

    private Map<String, Object> summary(ArenaRecord record) {
        var out = new LinkedHashMap<String, Object>();
        out.put("name", record.name());
        out.put("dimension", record.dimension());
        out.put("state", record.state());
        out.put("origin", cell(record.origin()));
        out.put("size", cell(record.size()));
        out.put("bounds", bounds(record));
        var cap = new LinkedHashMap<String, Object>();
        cap.put("teams", record.capacity().teams());
        cap.put("per_team", record.capacity().perTeam());
        cap.put("mobs", record.capacity().mobs());
        out.put("capacity", cap);
        var teams = new LinkedHashMap<String, Object>();
        record.teams().forEach((team, t) -> teams.put(team, t.pads().size()));
        out.put("teams", teams);
        out.put("mob_spawns", record.mobSpawns().size());
        if (record.spectator() != null) out.put("spectator", cell(record.world(record.spectator())));
        var match = matches.get(record.name());
        out.put("match_state", match == null ? "none" : match.state().name().toLowerCase());
        return out;
    }

    private static Map<String, Object> bounds(ArenaRecord record) {
        var box = record.box();
        var out = new LinkedHashMap<String, Object>();
        out.put("min", cell(box.min()));
        out.put("max", cell(box.max()));
        return out;
    }

    private static List<Integer> cell(int[] c) { return List.of(c[0], c[1], c[2]); }

    /** How the arena stands; null when there is none of that name. */
    private String stateOf(String name) {
        var record = registry.get(name);
        return record == null ? null : record.state();
    }

    private ArenaRecord require(String name) {
        var record = registry.get(name);
        if (record == null) throw new ArenaFail("unknown_arena", name);
        return record;
    }

    // ---- matches

    /** Each team marker's pad count, in plan order. */
    static Map<String, Integer> padCounts(ArenaRecord record) {
        var pads = new LinkedHashMap<String, Integer>();
        record.teams().forEach((team, t) -> pads.put(team, t.pads().size()));
        return pads;
    }

    /** Starts a match for a series: an {@code arena_start} nobody waits for an answer to. From the tick, never inside an op. */
    Map<String, Object> startNow(JsonObject request) {
        afterAck.clear();
        try {
            var out = start(request);
            runAfterAck();
            return out;
        } finally {
            afterAck.clear();
        }
    }

    private Map<String, Object> start(JsonObject request) {
        var req = ArenaRequests.parseStart(request);
        var record = require(req.name());
        if (!record.state().equals("built")) throw new ArenaFail("arena_not_ready", "state is " + record.state());
        var existing = matches.get(record.name());
        if (existing != null && existing.running()) throw new ArenaFail("match_running", record.name());
        var level = requireLevel(record.dimension());
        boolean teamMode = ArenaLogic.sided(req.mode());
        if (!req.waves().isEmpty()) checkWaves(record, level, req.waves());
        if (req.exit() != null) ArenaLogic.checkHeight(ArenaBox.of(req.exit(), new int[] {1, 2, 1}), level.getMinY(), level.getMaxY());
        var players = new ArrayList<ServerPlayer>();
        var teamPlayers = new LinkedHashMap<String, List<ServerPlayer>>();
        var alliedSpecs = List.<ArenaAlliedMobs.MemberSpec>of();
        boolean hasAllied = req.hasAlliedMobs() || !req.teamMobs().isEmpty() || !req.teamMobKits().isEmpty();
        if (teamMode) {
            var arenaTeams = record.teams().keySet();
            Map<String, List<String>> assignment;
            if (req.teams() != null) {
                assignment = req.teams();
            } else if (req.participants() != null) {
                if (hasAllied && req.participants().size() < 2) {
                    var dealt = new LinkedHashMap<String, List<String>>();
                    var teamList = new ArrayList<>(arenaTeams);
                    for (var t : teamList) dealt.put(t, new ArrayList<>());
                    for (int i = 0; i < req.participants().size(); i++) {
                        dealt.get(teamList.get(i % teamList.size())).add(req.participants().get(i));
                    }
                    assignment = dealt;
                } else {
                    assignment = ArenaLogic.assignTeams(new ArrayList<>(arenaTeams), req.participants());
                }
            } else if (hasAllied) {
                assignment = Map.of();
            } else {
                var names = inBounds(record, level);
                assignment = ArenaLogic.assignTeams(new ArrayList<>(arenaTeams), names);
            }
            if (hasAllied) {
                ArenaAlliedMobs.checkConfig(new LinkedHashSet<>(arenaTeams), assignment, req.teamMobs(), req.teamMobKits(),
                        record.capacity().mobs());
                alliedSpecs = ArenaAlliedMobs.resolveMembers(req.teamMobs(), req.teamMobKits());
                ArenaMatch.validateAlliedMobs(level, alliedSpecs);
                ArenaLogic.checkTeams(assignment, new LinkedHashSet<>(arenaTeams), padCounts(record),
                        record.capacity().perTeam(), ArenaAlliedMobs.countByTeam(req.teamMobs()));
            } else {
                ArenaLogic.checkTeams(assignment, new LinkedHashSet<>(arenaTeams), padCounts(record), record.capacity().perTeam());
            }
            assignment.forEach((team, members) -> {
                var resolved = new ArrayList<ServerPlayer>();
                for (var name : members) resolved.add(living(name));
                teamPlayers.put(team, resolved);
                players.addAll(resolved);
            });
            for (var team : req.teamMobs().keySet()) {
                teamPlayers.computeIfAbsent(team, t -> new ArrayList<>());
            }
        } else {
            var names = req.participants() != null ? req.participants() : inBounds(record, level);
            if (names.isEmpty()) throw new ArenaFail("no_participants", "no player is inside " + record.name());
            var seen = new LinkedHashSet<String>();
            for (var name : names) {
                if (!seen.add(name)) throw new ArenaFail("duplicate_participant", name);
                players.add(living(name));
            }
            ArenaLogic.wavePads(padCounts(record), players.size(), record.capacity().teams() * record.capacity().perTeam());
        }
        var names = players.stream().map(p -> p.getName().getString()).toList();
        var teamNames = new LinkedHashMap<String, List<String>>();
        teamPlayers.forEach((team, members) -> teamNames.put(team, members.stream().map(p -> p.getName().getString()).toList()));
        var plan = ArenaKits.plan(kits, req.kits(), req.roles(), names, teamNames);
        var dressings = dressings(plan, players);  // every kit checked before anyone's inventory changes
        var seriesRecord = seriesFor(record, req.series(), req.mode());
        sweep(record, level);
        var dressed = dress(dressings);
        var match = new ArenaMatch(server, emitter, record, level, req.mode(), req.waves(), players, teamPlayers, req.exit(), req.series(),
                seriesRecord, req.keepInventory(), req.respawns(), alliedSpecs, plan, kits);
        if (seriesRecord != null) seriesRecords.put(record.name(), seriesRecord);
        else seriesRecords.remove(record.name());
        seriesDue.remove(record.name());
        var seriesBoard = seriesBoards.get(record.name());
        if (seriesBoard != null) seriesBoard.hide();
        matches.put(record.name(), match);
        holdChunks(record, level);
        registry.save();
        holding.add(record.name());
        blocked.remove(record.name());
        var out = new LinkedHashMap<String, Object>();
        out.put("name", record.name());
        out.put("mode", req.mode());
        out.put("participants", players.stream().map(p -> p.getName().getString()).toList());
        out.put("respawn_mode", req.respawns().mode().wireName());
        out.put("respawn_count", req.respawns().count());
        out.put("respawn_delay_ticks", req.respawns().delayTicks());
        if (!req.waves().isEmpty()) out.put("waves", req.waves().size());
        if (teamMode) {
            var assigned = new LinkedHashMap<String, Object>();
            teamPlayers.forEach((team, members) -> assigned.put(team, members.stream().map(p -> p.getName().getString()).toList()));
            out.put("teams", assigned);
        }
        if (hasAllied) out.put("team_mobs", ArenaAlliedMobs.countByTeam(req.teamMobs()));
        if (plan != null) {
            out.put("kits", plan.toJson());
            out.put("dressed", dressed);
        }
        afterAck.add(match::start);
        return out;
    }

    /** One player's kit, checked against the registries and ready to put on. */
    private record Dressing(ServerPlayer player, com.vulpine.mcb.body.PlayerKit kit) {}

    /** The kit each planned player will wear; a kit the body refuses fails the whole request before anyone is dressed. */
    private static List<Dressing> dressings(com.vulpine.mcb.core.arena.kit.KitPlan plan, List<ServerPlayer> players) {
        var out = new ArrayList<Dressing>();
        if (plan == null) return out;
        try {
            for (var player : players) {
                var give = plan.giveFor(player.getName().getString());
                if (give != null) out.add(new Dressing(player, com.vulpine.mcb.body.PlayerKit.ofGive(player, give)));
            }
        } catch (com.vulpine.mcb.body.PlayerKit.Refused refused) {
            throw new ArenaFail(refused.reason, refused.getMessage());
        }
        return out;
    }

    /** Puts every kit on; what each player was given, by name. */
    private static Map<String, Object> dress(List<Dressing> dressings) {
        var dressed = new LinkedHashMap<String, Object>();
        try {
            for (var d : dressings) dressed.put(d.player().getName().getString(), d.kit().dress(d.player()));
        } catch (com.vulpine.mcb.body.PlayerKit.Refused refused) {
            throw new ArenaFail(refused.reason, refused.getMessage());
        }
        return dressed;
    }

    // ---- the world and its players (the arena server's lobby, operators, kits)

    /** The overworld's spawn (new players, and everyone without a bed, appear there), exactly: no spawn radius. */
    private Map<String, Object> spawn(JsonObject request) {
        var cell = ArenaRequests.parseSpawn(request);
        var level = server.overworld();
        ArenaLogic.checkHeight(ArenaBox.of(cell, new int[] {1, 2, 1}), level.getMinY(), level.getMaxY());
        setSpawn(cell[0], cell[1], cell[2]);
        return Map.of("position", cell(cell));
    }

    /** Operator status for an online player: an op can use every command (teleporting to an arena included). */
    private Map<String, Object> op(JsonObject request) {
        var req = ArenaRequests.parseOp(request);
        return setOperator(req.player(), req.op());
    }

    Map<String, Object> setOperator(String name, boolean op) {
        var player = online(name);
        var list = server.getPlayerList();
        var who = new net.minecraft.server.players.NameAndId(player.getGameProfile());
        boolean was = list.isOp(who);
        if (op && !was) list.op(who);
        if (!op && was) list.deop(who);
        return Map.of("player", player.getName().getString(), "op", op, "changed", op != was);
    }

    /** The kit library's ops: list, get, catalog, check, create, update, delete, duplicate. */
    private Map<String, Object> kits(JsonObject request) {
        return ArenaKits.run(kits, ArenaRequests.parseKits(request));
    }

    /**
     * A kit for every player named, all checked before anyone's inventory changes: one raw kit for all of them, or the
     * kits and roles the mod resolves for them (the same plan a match start makes, with the same seed rules).
     */
    private Map<String, Object> kit(JsonObject request) {
        var req = ArenaRequests.parseKit(request);
        var players = new ArrayList<ServerPlayer>();
        for (var name : req.players()) players.add(living(name));
        var given = new LinkedHashMap<String, Object>();
        if (req.kit() == null) {
            var names = players.stream().map(p -> p.getName().getString()).toList();
            var plan = ArenaKits.plan(kits, req.kits(), req.roles(), names, Map.of());
            if (plan == null) throw ArenaRequests.bad("roles name no player, so there is no kit to give");
            given.putAll(dress(dressings(plan, players)));
            var out = new LinkedHashMap<String, Object>();
            out.put("players", given);
            out.put("kits", plan.toJson());
            return out;
        }
        try {
            var kit = com.vulpine.mcb.body.PlayerKit.check(players.get(0), req.kit());
            for (var player : players) given.put(player.getName().getString(), kit.dress(player));
        } catch (com.vulpine.mcb.body.PlayerKit.Refused refused) {
            throw new ArenaFail(refused.reason, refused.getMessage());
        }
        return Map.of("players", given);
    }

    // ---- the series (played by the mod, the board between matches, the standings at its end)

    /** {@code arena_series}: starts, reads or stops a series the mod plays (docs/ARENA_RUNTIME.md). */
    private Map<String, JsonElement> seriesCall(JsonObject request) {
        try {
            return series.answer(ArenaRequests.bare(request)).asMap();
        } catch (Field.Refused refused) {
            throw ArenaFail.told(refused.getMessage(), refused.issues());
        } catch (IllegalArgumentException bad) {
            throw ArenaRequests.bad(bad.getMessage());
        }
    }

    /** Says that the match the series' bots fight in changed (none: {@code match_id} is empty). */
    static final String SERIES_MATCH = "arena_series_match";

    /** Plays every series on; the companion host hears when the match its bots fight in changes. */
    private void tickSeries() {
        series.tick();
        var hunting = series.hunting();
        String now = hunting == null ? null : hunting.get("match_id").getAsString();
        if (java.util.Objects.equals(now, told)) return;
        told = now;
        emit(SERIES_MATCH, Map.of("match_id", now == null ? "" : now));
    }

    /** How long a match's own final board stays before the series board replaces it (ticks). */
    static final int SERIES_BOARD_DELAY_TICKS = 100;

    private final Map<String, ArenaBoard> seriesBoards = new HashMap<>();
    /** Each arena's series so far: its matches add their results as they end. */
    private final Map<String, SeriesRecord> seriesRecords = new HashMap<>();
    /** The server tick at which an arena whose series match just ended shows its series board. */
    private final Map<String, Integer> seriesDue = new HashMap<>();

    private ArenaBoard seriesBoard(String arena) {
        return seriesBoards.computeIfAbsent(arena, n -> new ArenaBoard(server, ArenaLogic.seriesBoardName(n)));
    }

    /**
     * The record of the series this match belongs to: a new id, or its first match, starts a fresh one; a later match of the
     * same series (same id, size and game) joins it. Null outside a series.
     */
    private SeriesRecord seriesFor(ArenaRecord arena, ArenaRequests.Series series, String mode) {
        if (series == null) return null;
        var known = seriesRecords.get(arena.name());
        if (known != null && known.id().equals(series.id()) && series.match() > 1) {
            if (known.of() != series.of()) throw new ArenaFail("bad_request", "series " + series.id() + " has " + known.of() + " matches, not " + series.of());
            if (!known.mode().equals(mode)) throw new ArenaFail("bad_request", "series " + series.id() + " plays " + known.mode() + ", not " + mode);
            return known;
        }
        return new SeriesRecord(series.id(), arena.name(), mode, series.of());
    }

    /**
     * A series match ended: once its own board has been read, the series board takes the sidebar (a series of one match has
     * none), and the standings go to chat when the series is complete or a match was cut short.
     */
    private void showSeries(String arena) {
        var match = matches.get(arena);
        var record = registry.get(arena);
        if (match == null || match.running() || match.series() == null || record == null) return;
        var series = match.seriesRecord();
        if (series.of() < 2) return;
        var drawn = SeriesBoard.draw(series);
        seriesBoard(arena).show(drawn.title(), drawn.lines());
        LOG.info("series {} board: {}", series.id(), PlainText.board(drawn));
        var level = levelOf(record.dimension());
        if (level != null && (series.finished() || match.state() == ArenaMatch.State.STOPPED)) {
            var table = SeriesStandings.table(series);
            int heard = tell(level, List.of(), table);
            LOG.info("series {} standings, told to {} player(s): {}", series.id(), heard, PlainText.table(table));
        }
    }

    /** What the companion host and the dashboard ask of the live lobby (docs/LOBBY_MENU.md). */
    private Map<String, JsonElement> lobbyCall(JsonObject request) {
        if (registry.get(ArenaLobbyStations.LOBBY_ARENA) == null) throw new ArenaFail("no_lobby", "this server has no lobby");
        try {
            return lobby.answer(request);
        } catch (LobbyRefusal refusal) {
            throw new ArenaFail("bad_request", refusal.getMessage());
        }
    }

    /** Chat lines for every player in {@code level} and for {@code also} wherever they are; how many heard them. */
    static int tell(ServerLevel level, java.util.Collection<UUID> also, List<List<Seg>> lines) {
        var heard = new java.util.LinkedHashSet<ServerPlayer>(level.players());
        for (var id : also) {
            var player = level.getServer().getPlayerList().getPlayer(id);
            if (player != null) heard.add(player);
        }
        for (var line : lines) {
            var component = ArenaBoard.line(line);
            for (var player : heard) player.sendSystemMessage(component);
        }
        return heard.size();
    }

    // ---- damage and healing (the stats mixins)

    /** LivingEntity.hurtServer ended having taken {@code amount} of health and absorption: every running match hears of it. */
    public static void hurt(LivingEntity entity, DamageSource source, float amount) {
        var runtime = active;
        if (runtime == null || amount <= 0 || runtime.matches.isEmpty()) return;
        for (var match : runtime.matches.values()) match.hurt(entity, source, amount);
    }

    /** LivingEntity.heal is about to give {@code amount} health back (already capped at what was missing). */
    public static void healed(LivingEntity entity, float amount) {
        var runtime = active;
        if (runtime == null || amount <= 0 || runtime.matches.isEmpty()) return;
        for (var match : runtime.matches.values()) match.healed(entity, healer, amount);
    }

    /** Around an instant health effect: who it came from (the thrower or the drinker); returns who was set before. */
    public static Entity healing(Entity by) {
        var before = healer;
        healer = by;
        return before;
    }

    // ---- deaths and hits (the entity events)

    /** AFTER_DEATH: every running match hears of it (a wave mob's killer, a participant downed). */
    public static void died(LivingEntity entity, DamageSource source) {
        var runtime = active;
        if (runtime == null) return;
        for (var match : runtime.matches.values()) match.died(entity, source);
    }

    /** ALLOW_DAMAGE: false refuses friendly fire in teams mode, PvP outside team against team and any PvP in the lobby. */
    public static boolean allowDamage(LivingEntity entity, DamageSource source) {
        var runtime = active;
        if (runtime == null) return true;
        for (var match : runtime.matches.values()) if (!match.allowsDamage(entity, source)) return false;
        if (!(entity instanceof ServerPlayer) || !(source.getEntity() instanceof ServerPlayer by)) return true;
        var arena = ArenaGuard.arenaAt(entity.level(), entity.blockPosition());
        return !ArenaLogic.lobbyTruce(arena == null ? null : arena.name(), ArenaLobbyStations.LOBBY_ARENA, true, by == entity);
    }

    /** MobTargetMixin: false blocks Mob.setTarget when an arena mob would target an ally or non-participant. */
    public static boolean canMobTarget(Mob mob, LivingEntity target) {
        if (mob == null || target == null) return true;
        var runtime = active;
        if (runtime == null || runtime.matches.isEmpty()) return true;
        for (var match : runtime.matches.values()) if (!match.canMobTarget(mob, target)) return false;
        return true;
    }

    /** The player plays in a running match (their gear is match gear, not to be stripped). */
    boolean inRunningMatch(UUID player) {
        for (var match : matches.values()) if (match.running() && match.hasParticipant(player)) return true;
        return false;
    }

    private ArenaLogic.DeathInventory deathRule(ServerPlayer player) {
        boolean inMatch = false, keep = false;
        for (var match : matches.values()) {
            if (match.running() && match.hasParticipant(player.getUUID())) {
                inMatch = true;
                if (match.keepsInventory()) keep = true;
            }
        }
        boolean inArena = ArenaGuard.protectedPoint(player.level(), player.getX(), player.getY(), player.getZ());
        return ArenaLogic.onPlayerDeath(inArena, inMatch, keep);
    }

    /**
     * Player.dropEquipment: decides whether a dying player drops items (vanilla), clears their inventory without
     * dropping, or keeps it across respawn (for a {@code keep_inventory} match). Remembers KEEP until respawn,
     * since the match may finish while the player is still on the death screen.
     */
    public static ArenaLogic.DeathInventory deathInventory(ServerPlayer player) {
        var runtime = active;
        if (runtime == null) return ArenaLogic.DeathInventory.DROP;
        var action = runtime.deathRule(player);
        if (action == ArenaLogic.DeathInventory.KEEP) {
            runtime.keepOnRespawn.add(player.getUUID());
            for (var match : runtime.matches.values()) match.captureDeathInventory(player);
        } else runtime.keepOnRespawn.remove(player.getUUID());
        return action;
    }

    /** Player.getBaseExperienceReward: true when a dying player is in an arena or match and should drop no XP orbs. */
    public static boolean suppressDeathExperience(ServerPlayer player) {
        var runtime = active;
        return runtime != null && runtime.deathRule(player) != ArenaLogic.DeathInventory.DROP;
    }

    /** ServerPlayer.restoreFrom: true once when this player died in a {@code keep_inventory} match and keeps their gear. */
    public static boolean consumeKeepOnRespawn(UUID playerId) {
        var runtime = active;
        return runtime != null && runtime.keepOnRespawn.remove(playerId);
    }

    /** ServerPlayer.restoreFrom: notifies running matches that a participant respawned (e.g. awaiting countdown re-entry). */
    public static void respawned(ServerPlayer player) {
        var runtime = active;
        if (runtime == null || runtime.matches.isEmpty()) return;
        for (var match : runtime.matches.values()) match.onPlayerRespawned(player);
    }

    /**
     * Every wave names a real mob; one creation per type proves it can be spawned. A wave may be bigger than the arena's
     * mob cap: the rest come in as wave mobs fall ({@link ArenaLogic.WaveFeed}). An arena with no mob room takes none.
     */
    private void checkWaves(ArenaRecord record, ServerLevel level, List<WaveSpec> waves) {
        if (record.mobSpawns().isEmpty()) throw new ArenaFail("no_mob_spawns", record.name() + " has no mob_spawns marker");
        if (record.capacity().mobs() < 1) throw new ArenaFail("over_capacity", record.name() + " takes no mobs");
        var checked = new HashSet<String>();
        for (int i = 0; i < waves.size(); i++) {
            var wave = waves.get(i);
            for (var id : wave.mobs().keySet()) {
                if (!checked.add(id)) continue;
                var key = Identifier.tryParse(id);
                if (key == null || !BuiltInRegistries.ENTITY_TYPE.containsKey(key)) throw new ArenaFail("unknown_entity", id);
                Entity probe = BuiltInRegistries.ENTITY_TYPE.getValue(key).create(level, EntitySpawnReason.COMMAND);
                boolean mob = probe instanceof Mob;
                if (probe != null) probe.discard();
                if (!mob) throw new ArenaFail("not_a_mob", id);
            }
        }
    }

    private List<String> inBounds(ArenaRecord record, ServerLevel level) {
        var out = new ArrayList<String>();
        var box = record.box();
        for (var player : level.players()) {
            if (player.isAlive() && box.containsPoint(player.getX(), player.getY(), player.getZ())) out.add(player.getName().getString());
        }
        return out;
    }

    private ServerPlayer online(String name) {
        var player = server.getPlayerList().getPlayerByName(name);
        if (player == null) throw new ArenaFail("participant_offline", name);
        return player;
    }

    /** An online player who is not on the death screen: a match's participant, or one to kit. */
    ServerPlayer living(String name) {
        var player = online(name);
        ArenaLogic.requireAlive(player.getName().getString(), player.isDeadOrDying());
        return player;
    }

    /** Ends what the arena is doing: its series, also one still waiting for players, or a match on its own. */
    private Map<String, Object> stop(JsonObject request) {
        var name = require(ArenaRequests.parseName(request)).name();
        return series.end(name, "stopped") ? Map.of("name", name, "state", "stopped") : stopMatch(name);
    }

    Map<String, Object> stopMatch(String arena) {
        var record = require(arena);
        var match = matches.get(record.name());
        if (match == null || !match.running()) throw new ArenaFail("no_match", record.name());
        match.stop("stopped");
        releaseMatch(record.name());
        return Map.of("name", record.name(), "state", "stopped");
    }

    private void releaseMatch(String name) {
        if (!holding.remove(name)) return;
        var ended = matches.get(name);
        if (ended != null && ended.series() != null) seriesDue.put(name, server.getTickCount() + SERIES_BOARD_DELAY_TICKS);
        var record = registry.get(name);
        if (record == null) return;
        var level = levelOf(record.dimension());
        if (level == null) return;
        int cleared = clearLitter(record, level);  // while its chunks are still held: the floor is clean for the next match
        if (cleared > 0) emit("arena_cleared", Map.of("name", name, "litter", cleared));
        releaseChunks(record, level);
        registry.save();
    }

    // ---- the tick

    public void tick() {
        if (!builds.isEmpty()) {
            long deadline = System.nanoTime() + BUDGET_NANOS;
            var finished = new ArrayList<ArenaBuild>();
            for (Iterator<ArenaBuild> it = builds.iterator(); it.hasNext(); ) {
                var job = it.next();
                if (job.tick(Math.max(1L, deadline - System.nanoTime()), emitter)) {
                    it.remove();
                    finished.add(job);
                }
            }
            // Finished after the loop: finishing one job may queue the next (the old lobby's clearing queues its rebuild).
            for (var job : finished) finishBuild(job);
        }
        if (!matches.isEmpty()) {
            int now = server.getTickCount();
            for (var entry : matches.entrySet()) {
                var match = entry.getValue();
                match.tick(now);
                if (!match.running()) releaseMatch(entry.getKey());
            }
            if (!seriesDue.isEmpty()) {
                for (var due : new ArrayList<>(seriesDue.entrySet())) {
                    if (now < due.getValue()) continue;
                    seriesDue.remove(due.getKey());
                    showSeries(due.getKey());
                }
            }
        }
        tickSeries();
        var lobbyRecord = registry.get(ArenaLobbyStations.LOBBY_ARENA);
        lobby.tick(lobbyRecord, lobbyRecord == null ? null : levelOf(lobbyRecord.dimension()));
    }

    private void finishBuild(ArenaBuild job) {
        var record = job.record;
        var level = job.level();
        releaseChunks(record, level);
        var data = new LinkedHashMap<String, Object>(job.progress());
        data.put("ticks", job.ticks());
        if (job.aborted() != null) {
            record.setState("incomplete");
            registry.save();
            data.put("reason", job.aborted());
            emit("arena_build_aborted", data);
            return;
        }
        if (job.kind == ArenaBuild.Kind.BUILD) {
            record.setState("built");
            sweep(record, level);
            registry.save();
            lobby.built(record, level);
            emit("arena_built", data);
            if (hostsLobby() && record.name().equals(Slots.LOBBY)) {
                writeLobbyVersion();
                setSpawn(Slots.LOBBY_SPAWN.x(), Slots.LOBBY_SPAWN.y(), Slots.LOBBY_SPAWN.z());
            }
        } else {
            registry.remove(record.name());
            matches.remove(record.name());
            registry.save();
            emit("arena_removed", Map.of("name", record.name(), "restored", true));
            if (lobbyRebuild && record.name().equals(Slots.LOBBY)) {
                lobbyRebuild = false;
                ensureLobby();
            }
        }
    }

    /**
     * Removes mobs the arena does not own from its bounds (what stood there before it was built, or wandered in) and
     * the litter a match leaves (drops, experience, projectiles, potion clouds), so every match starts on a clean floor.
     */
    private void sweep(ArenaRecord record, ServerLevel level) {
        var area = area(record);
        for (var mob : level.getEntitiesOfClass(Mob.class, area, m -> !spared(m))) mob.discard();
        clearLitter(record, level);
    }

    /** The litter in the arena's bounds goes; how much there was. */
    private static int clearLitter(ArenaRecord record, ServerLevel level) {
        var litter = level.getEntities((Entity) null, area(record), ArenaRuntime::litter);
        for (var entity : litter) entity.discard();
        return litter.size();
    }

    private static AABB area(ArenaRecord record) {
        var box = record.box();
        return new AABB(box.minX(), box.minY(), box.minZ(), box.maxX() + 1.0, box.maxY() + 1.0, box.maxZ() + 1.0);
    }

    /** What a match leaves lying about: dropped items, experience orbs, arrows and other projectiles, potion clouds. */
    static boolean litter(Entity entity) {
        return entity instanceof net.minecraft.world.entity.item.ItemEntity
                || entity instanceof net.minecraft.world.entity.ExperienceOrb
                || entity instanceof net.minecraft.world.entity.projectile.Projectile
                || entity instanceof net.minecraft.world.entity.AreaEffectCloud;
    }

    /**
     * Litter loaded from a chunk file inside an arena whose match is running: left from an earlier match, in chunks that
     * were not loaded when this one started (a running match holds its chunks, so its own litter never loads from disk).
     */
    boolean staleLitter(Entity entity, ServerLevel level) {
        if (!litter(entity)) return false;
        var arena = registry.atPoint(ArenaGuard.dimension(level), entity.getX(), entity.getY(), entity.getZ());
        if (arena == null) return false;
        var match = matches.get(arena.name());
        return match != null && match.running();
    }

    // ---- the mob rules (called from the entity load event)

    private static boolean tamed(Mob mob) {
        return (mob instanceof TamableAnimal pet && pet.isTame()) || (mob instanceof AbstractHorse horse && horse.isTamed());
    }

    private boolean spared(Mob mob) {
        var tags = mob.entityTags();
        if (tags.contains(TRIAL_TAG) || tamed(mob)) return true;
        for (var tag : tags) {
            var arena = ArenaLogic.arenaOfTag(tag);
            if (arena != null && matches.get(arena) != null && matches.get(arena).owns(mob.getUUID())) return true;
        }
        return false;
    }

    private static boolean hasArenaTag(Entity entity) {
        for (var tag : entity.entityTags()) if (ArenaLogic.arenaOfTag(tag) != null) return true;
        return false;
    }

    /** A mob loaded from a chunk file that carries an arena's wave tag, when no match of that arena is running: left over. */
    boolean staleWaveMob(Entity entity) {
        for (var tag : entity.entityTags()) {
            var arena = ArenaLogic.arenaOfTag(tag);
            if (arena == null) continue;
            var match = matches.get(arena);
            if (match == null || !match.running()) return true;
        }
        return false;
    }

    /** Whether a mob added inside this arena may be: a wave mob, a trial mob, a pet, or made by a wave mob. */
    boolean admitMob(ArenaRecord arena, Mob mob, EntitySpawnReason reason) {
        if (mob.entityTags().contains(ArenaLogic.waveTag(arena.name())) || mob.entityTags().contains(TRIAL_TAG) || tamed(mob)) return true;
        var match = matches.get(arena.name());
        if (match != null && match.adoptDerived(mob, reason)) return true;
        blocked.merge(arena.name(), 1, Integer::sum);
        return false;
    }

    // ---- shutdown

    public void close() {
        for (var entry : matches.entrySet()) {
            entry.getValue().abandon();
            releaseMatch(entry.getKey());
        }
        for (var job : builds) {
            job.record.setState("incomplete");
            releaseChunks(job.record, job.level());
        }
        builds.clear();
        keepOnRespawn.clear();
        lobby.close();
        try { registry.save(); } catch (RuntimeException error) { LOG.error("cannot save the arena registry", error); }
        if (active == this) active = null;
    }
}
