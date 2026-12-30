package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.vulpine.mcb.core.companion.FollowJob;
import com.vulpine.mcb.core.companion.GotoJob;
import com.vulpine.mcb.core.companion.Gates;
import com.vulpine.mcb.core.companion.PlaceBook;
import com.vulpine.mcb.core.companion.PortalBook;
import com.vulpine.mcb.core.companion.PortalJob;
import com.vulpine.mcb.core.crew.CrewStocks;
import com.vulpine.mcb.core.gather.GatherJob;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.redstone.BuildAndTryJob;
import com.vulpine.mcb.core.redstone.CheckCircuitsJob;
import com.vulpine.mcb.core.redstone.DeviceBook;
import com.vulpine.mcb.core.redstone.RunDeviceJob;
import com.vulpine.mcb.core.redstone.TryDeviceJob;
import com.vulpine.mcb.core.redstone.purpose.Scene;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * The body bridge: one HTTP endpoint, one request inbox, one event log and one set of bodies. Each body is a
 * {@link BodyRuntime} (a body's own motors, plans, identity and state); this class routes to them by body id and
 * tags what they emit. Spawning an id the hub does not hold adds a body, despawning removes one; every op, snapshot
 * and event belongs to exactly one body (or to none: arena and chat events are shared). A client written for one body
 * keeps working: it sends no body selector, so it reaches the first body and reads every event. Rules for which body a
 * spawn adds, replaces or refuses: {@link BodyRegistry}; for who reads which events: {@link EventLog}.
 *
 * <p>Handlers never access Minecraft world/player objects; the server thread does the work.
 */
public final class BodyHub implements AutoCloseable {
    private static final Gson GSON = new Gson();
    /** An /admin or /controls body: 256 KB, room for an arena plan with thousands of fills. */
    /** The largest build file, packed, is 1.2 MB. */
    private static final int MAX_REQUEST_BYTES = 8_388_608;
    /** Events kept per body (and for the shared ring): about 100 s of one body's policy stream. */
    static final int RING = 2048;
    /** A removed body's events stay readable this long: its last acknowledgement may not have been read yet. */
    static final int RING_LINGER_TICKS = 6000;
    /** Requests admitted per body per tick. */
    static final int ADMIT_PER_BODY = 8;
    private static final int INBOX = 256;
    private static final int SWEEP_EVERY = 100;
    private static volatile BodyHub active;

    /** One event on the wire. {@code body_id} names the body it concerns (an event nobody owns carries the first body's). */
    public record Event(int schema_version, String launch_id, String run_id, String episode_id,
                        String body_id, long sequence, int tick, String phase, String type,
                        Map<String, Object> data) {}

    private final MinecraftServer server;
    private final String launchId = System.getProperty("mclab.launch_id", "unmanaged");
    private final ArrayBlockingQueue<BodyRuntime.Inbound> inbox = new ArrayBlockingQueue<>(INBOX);
    private final EventLog<Event> events = new EventLog<>(RING);
    private final BodyRegistry<BodyRuntime> bodies = new BodyRegistry<>(BodyRuntime::name, BodyRuntime::live);
    /** No body: what /state and /policy answer for an id nobody holds, so a reader waiting for its body sees idle. */
    private final BodyRuntime blank;
    private final HttpServer http;
    private final ThreadPoolExecutor workers;
    /** The players online, published each tick for GET /players (read on the HTTP thread). */
    private volatile List<Map<String, Object>> roster = List.of();
    /** The body id whose arena op the server thread is handling right now: its acknowledgement is that body's alone. */
    private String arenaRequester;
    /** Jobs several bodies (and players) work on; ticked in {@link #preTick}. */
    private final ServerJobs jobs;
    /** Which bodies share what they saw in containers; attached and published as the jobs tick. */
    private final ServerCrews crews;
    /** The guard: each ready body defends itself before its job acts (mcb-core/companion/API.md). */
    private final com.vulpine.mcb.core.companion.GuardLayer guard;
    /** The held bodies the guard and the jobs read; built with the hub. */
    private final JobBodies jobBodies;
    /** mcb-crews.json in the world's folder: loaded at start, written when the world saves and when the server stops. */
    private final java.nio.file.Path crewsFile;
    /** mcb-kept.json beside it: the finished builds whose cells stay owned; same loading and saving, and saved when it changes. */
    private final java.nio.file.Path keptFile;
    /** The named places, saved to mcb-places.json beside it whenever one changes. */
    private final PlaceBook places = new PlaceBook();
    private final ServerBook placesFile;
    /** The nether portals bodies went through, saved to mcb-portals.json the same way. */
    private final PortalBook portals = new PortalBook();
    /** The devices bots built, saved to mcb-devices.json the same way. */
    private final DeviceBook devices = new DeviceBook();
    private final ServerBook devicesFile;
    /** Keeps the companions in the world: where they start, their return after a death, their gear and guard settings. */
    private final CompanionTender tender;
    /** Who is on which team and each body's directive: in memory only, set by the arena and the fleet. */
    private final com.vulpine.mcb.core.combat.TeamBook teams = new com.vulpine.mcb.core.combat.TeamBook(System::currentTimeMillis);
    private final com.vulpine.mcb.core.job.JobHub jobHub;
    /** Each body's navigator (mcb-core/nav/API.md): job walks and goto ops; ticked in {@link #preTick}. */
    private final Walks walks;
    /** The companions' chat: who a line is for, stop words and what their models answer; ticked in {@link #preTick}. */
    private final ServerChat chat = new ServerChat(new ChatGame());
    /** What players, the bots' chat and the host order the companions to do; ticked in {@link #preTick}. */
    private final ServerOrders orders = new ServerOrders(this);
    /** A lab server: its /mcb commands start lab runs, which the Python lab service does. */
    private final boolean labCommands = Boolean.getBoolean("mcb.lab_commands");
    private static final java.lang.reflect.Type JSON_MAP = new com.google.gson.reflect.TypeToken<Map<String, Object>>() { }.getType();

    public BodyHub(MinecraftServer server) throws IOException {
        this.server = server;
        var jobHub = this.jobHub = new JobHub();
        this.walks = new Walks(this, jobHub.claims());
        jobHub.register(ScriptJob.KIND, ScriptJob::create);
        // A job reads its crew's stock, which ServerJobs knows once it has the job's bodies (it is built below).
        CrewStocks stocks = this::crewStock;
        // Walks is built first: the gather job reads its block table for reach checks. A build runs the same factory for
        // a builder short of a material.
        var gather = GatherJob.factory(GamePack.vanilla(),
                world -> new ReachWorld(world, LiveShapes.INSTANCE, walks.table()), stocks);
        var builds = new BuildJobs(() -> KnowledgeDump.blockTable(server), LiveShapes.INSTANCE, stocks, gather, this::bodyIdOf);
        jobHub.register(com.vulpine.mcb.core.build.BuildJob.KIND, tried(builds));
        jobHub.register(com.vulpine.mcb.core.creative.CreativeBuildJob.KIND, tried(new CreativeBuildJobs(() -> KnowledgeDump.blockTable(server), LiveShapes.INSTANCE)));
        jobHub.register(TryDeviceJob.KIND, (request, job) -> TryDeviceJob.read(request.id(), request.payload(), job.world(), job.drops()).flying(blocks(job)));
        jobHub.register(RunDeviceJob.KIND, (request, job) -> RunDeviceJob.read(request.id(), request.payload(), job.dimension(), job.world(), devices).flying(blocks(job)));
        jobHub.register(CheckCircuitsJob.KIND, (request, job) -> {
            var plan = plan(request, job);
            job.hold(plan.bounds());
            var check = new CheckCircuitsJob(request.id(), plan.cells(), job.world(), CheckCircuitsJob.ticks(request.payload())).telling(plan.data());
            if (CheckCircuitsJob.asks(request.payload(), "use")) check.usingSwitches(blocks(job));
            if (CheckCircuitsJob.asks(request.payload(), "prove")) check.proving(new Scene(job.world(), job.drops(), job.entities(), () -> server.overworld().getDefaultClockTime(), () -> server.overworld().isRaining()), CheckCircuitsJob.asks(request.payload(), "slow"), blocks(job));
            return check;
        });
        jobHub.register(GatherJob.KIND, gather);
        var players = new LivePlayers(server, this::bodyPlayer);
        var worlds = new LiveWorlds(server, this::bodyIdOf);
        var gates = Gates.of(portals, worlds::feed).with(new Gates.Yard(worlds::feed, builds::create, worlds::portals));
        jobHub.register(PortalJob.KIND, PortalJob.factory(players, places, gates));
        jobHub.register(GotoJob.KIND, GotoJob.factory(players, places, gates));
        jobHub.register(com.vulpine.mcb.core.companion.GiveJob.KIND,
                com.vulpine.mcb.core.companion.GiveJob.factory(players, places, gates, GamePack.vanilla()::tag));
        jobHub.register(FollowJob.KIND, FollowJob.factory(players, gates));
        jobHub.register(FollowJob.GUARD, FollowJob.guards(players, places, gates));
        var jobBodies = this.jobBodies = new JobBodies();
        this.crews = new ServerCrews(launchId, jobBodies, dimension -> worlds.feed(dimension).world());
        this.crewsFile = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve(ServerCrews.FILE);
        crews.load(crewsFile);
        this.keptFile = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve(ServerKept.FILE);
        ServerKept.load(jobHub, keptFile);
        ServerKept.watch(jobHub, keptFile);
        var world = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
        this.placesFile = new ServerBook(world.resolve(ServerBook.PLACES), places::save, places::load);
        placesFile.load();
        places.forgetOwners(owner -> owner.startsWith("body-")); // filed under an id of an earlier session, before they went by name
        places.owners(id -> {
            var body = bodies.get(id);
            return body == null || body.name() == null ? id : body.name();
        });
        places.onChange(placesFile::save);
        var portalsFile = new ServerBook(world.resolve(ServerBook.PORTALS), portals::save, portals::load);
        portalsFile.load();
        portals.onChange(portalsFile::save);
        this.devicesFile = new ServerBook(world.resolve(ServerBook.DEVICES), devices::save, devices::load);
        devicesFile.load();
        devices.onChange(devicesFile::save);
        this.tender = new CompanionTender(this, server);
        this.jobs = new ServerJobs(launchId, jobHub, jobBodies, worlds, crews,
                new ServerProjects(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve(ServerProjects.FOLDER)),
                (type, data) -> emitJob(type, data));
        this.guard = buildGuard(jobHub, worlds, jobBodies);
        this.guard.nights(new com.vulpine.mcb.core.companion.Sleeper.Nights() {
            @Override public boolean bedtime(com.vulpine.mcb.core.body.Body body) {
                var player = bodyPlayer(body.id());
                return player != null && SleepTask.bedtime(player);
            }

            @Override public boolean personSleeps(com.vulpine.mcb.core.body.Body body) {
                var player = bodyPlayer(body.id());
                return player != null && player.level().players().stream()
                        .anyMatch(p -> p.isSleeping() && bodyIdOf(p) == null);
            }
        });
        this.guard.chores(new com.vulpine.mcb.core.redstone.FarmChores(devices, body -> worlds.feed(requireDimension(jobBodies, body.id())), body -> {
            var seen = worlds.feed(requireDimension(jobBodies, body.id())).world();
            return () -> new ReachWorld(seen, LiveShapes.INSTANCE, walks.table());
        }));
        // After the guard: the attack job reads each body's policy from it.
        jobHub.register(com.vulpine.mcb.core.companion.AttackJob.KIND, com.vulpine.mcb.core.companion.AttackJob.factory(
                players, teams, new LiveArenas(), this::onlinePeople, com.vulpine.mcb.core.item.ItemFacts.vanilla(), guard::policy));
        this.blank = new BodyRuntime(server, this);
        int port = Integer.parseInt(System.getProperty("mclab.bridge_port", "8765"));
        String token = System.getProperty("mclab.bridge_token", "");
        if (token.length() < 32) throw new IllegalStateException("Missing private bridge token");
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 128);
        workers = new ThreadPoolExecutor(2, 4, 10, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(256), runnable -> {
                    var thread = new Thread(runnable, "mcb-body-http");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
        http.setExecutor(workers);
        http.createContext("/", exchange -> handle(exchange, token));
        http.start();
        active = this;
        com.vulpine.mcb.arena.ArenaRuntime.setEmitter(this::emitArena);
        com.vulpine.mcb.arena.ArenaRuntime.setBots(new SeriesBots(this::bodyNamed, jobs, teams));
    }

    /** The world of a job as it is at the moment, for a creative body that looks for its way through the air. */
    private java.util.function.Supplier<ReachWorld> blocks(com.vulpine.mcb.core.job.JobContext job) {
        return () -> new ReachWorld(job.world(), LiveShapes.INSTANCE, walks.table());
    }

    /** A build may ask that its bodies try its redstone afterwards. */
    private com.vulpine.mcb.core.job.JobFactory tried(com.vulpine.mcb.core.job.JobFactory builds) {
        return (request, job) -> {
            var build = builds.create(request, job);
            if (Boolean.TRUE.equals(request.payload().get("try")) && !request.payload().containsKey("device")) job.hold(plan(request, job).bounds());
            return BuildAndTryJob.of(build, request, job, devices, () -> plan(request, job), blocks(job));
        };
    }

    /** What a request builds, or built, where it stands. */
    private static com.vulpine.mcb.core.build.rules.Template plan(com.vulpine.mcb.core.job.JobRequest request, com.vulpine.mcb.core.job.JobContext job) {
        return BuildJobs.template(request.payload(), com.vulpine.mcb.core.job.JobPayload.cell(request.payload().get("origin"), "origin"),
                com.vulpine.mcb.core.item.GamePack.vanilla().blocks(), job.world());
    }

    String launchId() { return launchId; }

    MinecraftServer server() { return server; }

    ServerJobs jobs() { return jobs; }

    ServerCrews crews() { return crews; }

    com.vulpine.mcb.core.companion.GuardLayer guard() { return guard; }

    /** Every player online as the combat code sees them; server thread. */
    private List<com.vulpine.mcb.core.combat.TargetPicker.Person> onlinePeople() {
        var out = new ArrayList<com.vulpine.mcb.core.combat.TargetPicker.Person>();
        for (var player : server.getPlayerList().getPlayers()) {
            out.add(new com.vulpine.mcb.core.combat.TargetPicker.Person(player.getName().getString(), LiveWorlds.name(player.level()),
                    player.isSpectator() ? "spectator" : player.isCreative() ? "creative" : "survival", player.isInvulnerable(),
                    new com.vulpine.mcb.core.combat.Point(player.getX(), player.getY(), player.getZ())));
        }
        return out;
    }

    /** The arena runtime as the attack job asks about it; none loaded: no arena is known and nobody is in one. */
    private final class LiveArenas implements com.vulpine.mcb.core.companion.AttackJob.Arenas {
        @Override public boolean known(String name) {
            var arenas = com.vulpine.mcb.arena.ArenaRuntime.active();
            return arenas != null && arenas.known(name);
        }

        @Override public String at(String bodyId) {
            var arenas = com.vulpine.mcb.arena.ArenaRuntime.active();
            var player = bodyPlayer(bodyId);
            if (arenas == null || player == null) return null;
            return arenas.arenaAt(LiveWorlds.name(player.level()), player.getX(), player.getY(), player.getZ());
        }

        @Override public com.vulpine.mcb.core.combat.MatchView match(String name) {
            var arenas = com.vulpine.mcb.arena.ArenaRuntime.active();
            return arenas == null ? null : arenas.matchView(name);
        }
    }

    /** The guard layer over the live world: who is online, where each body's base is and what weapons lie there. */
    private com.vulpine.mcb.core.companion.GuardLayer buildGuard(JobHub jobHub, LiveWorlds worlds, JobBodies jobBodies) {
        return new com.vulpine.mcb.core.companion.GuardLayer(jobHub,
                body -> worlds.feed(requireDimension(jobBodies, body.id())),
                this::onlinePeople, com.vulpine.mcb.core.item.ItemFacts.vanilla(), com.vulpine.mcb.core.combat.Burrow.Knowledge.vanilla(),
                new com.vulpine.mcb.core.companion.GuardLayer.Bases() {
                    @Override public com.vulpine.mcb.core.combat.Point base(String bodyId) {
                        String dimension = jobBodies.dimension(bodyId);
                        if (dimension == null) return null;
                        var base = baseOf(bodyId, dimension);
                        return base == null ? null : new com.vulpine.mcb.core.combat.Point(base.x() + 0.5, base.y(), base.z() + 0.5);
                    }

                    @Override public List<com.vulpine.mcb.core.combat.Guard.Stocked> weapons(String bodyId, com.vulpine.mcb.core.combat.Point base) {
                        String dimension = jobBodies.dimension(bodyId);
                        if (dimension == null) return List.of();
                        var out = new ArrayList<com.vulpine.mcb.core.combat.Guard.Stocked>();
                        for (var container : crews.stock(crews.crewOf(bodyId), dimension).containers()) {
                            for (String weapon : com.vulpine.mcb.core.combat.Guard.WEAPONS) {
                                if (container.contents().getOrDefault(weapon, 0) <= 0) continue;
                                out.add(new com.vulpine.mcb.core.combat.Guard.Stocked(new com.vulpine.mcb.core.combat.Point(
                                        container.cell().x() + 0.5, container.cell().y(), container.cell().z() + 0.5), weapon));
                            }
                        }
                        return out;
                    }
                },
                body -> {
                    var player = bodyPlayer(body.id());
                    if (player == null) throw new IllegalStateException("body_has_no_player: " + body.id());
                    return player.level().getDefaultClockTime();
                },
                (bodyId, type, data) -> {
                    var engine = bodies.get(bodyId);
                    if (engine == null) throw new IllegalStateException("unknown_body: " + bodyId);
                    emit(engine, type, "fabric_start", data);
                    if (companion(engine)) orders.desk().guard(engine.name(), type, GSON.toJsonTree(data).getAsJsonObject());
                });
    }

    private static String requireDimension(ServerJobs.Bodies jobBodies, String bodyId) {
        String dimension = jobBodies.dimension(bodyId);
        if (dimension == null) throw new IllegalStateException("body_has_no_player: " + bodyId);
        return dimension;
    }

    /** A body's base: the place named "base", else its "home" (the Python companion's rule); a spawn point is not a base. Null for none. */
    com.vulpine.mcb.core.world.Cell baseOf(String bodyId, String dimension) {
        for (String name : List.of("base", "home")) {
            var place = places.find(bodyId, dimension, name);
            if (place != null && !"spawn".equals(place.provenance())) return place.cell();
        }
        return null;
    }

    com.vulpine.mcb.core.combat.TeamBook teams() { return teams; }

    ServerChat chat() { return chat; }

    /** The stock of the crew a starting job belongs to (jobs start only after the constructor). */
    private com.vulpine.mcb.core.crew.CrewStock crewStock(com.vulpine.mcb.core.job.JobRequest job,
                                                         com.vulpine.mcb.core.job.JobContext context) {
        return jobs.stock(job);
    }

    /** The world saved (Fabric AFTER_SAVE, server thread): the builds under way and the crews' memory are saved beside it. */
    void saved() { jobs.saved(); crews.save(crewsFile); ServerKept.save(jobHub, keptFile); placesFile.save(); devicesFile.save(); tender.save(); }

    Walks walks() { return walks; }

    /** The id of the body this player is, or null for a real player (or anything else). */
    String bodyIdOf(ServerPlayer player) {
        for (var body : bodies.all()) if (body.owns(player)) return body.bodyId();
        return null;
    }

    /** The held body of that name, in any case; null without one. */
    private BodyRuntime bodyNamed(String name) {
        for (var body : bodies.all()) if (name.equalsIgnoreCase(body.name())) return body;
        return null;
    }

    /** The living player of a held body; null when it has none now. */
    ServerPlayer bodyPlayer(String bodyId) {
        var engine = bodies.get(bodyId);
        var player = engine == null ? null : engine.player();
        return player == null || player.isDeadOrDying() ? null : player;
    }

    /** The held bodies as job bodies. */
    private final class JobBodies implements ServerJobs.Bodies {
        @Override
        public com.vulpine.mcb.core.body.Body body(String bodyId) {
            var engine = held(bodyId);
            if (!engine.ready()) throw new IllegalStateException("body_not_ready: " + bodyId);
            return engine.liveBody(walks);
        }

        @Override
        public String dimension(String bodyId) {
            var player = bodyPlayer(bodyId);
            return player == null ? null : LiveWorlds.name(player.level());
        }

        @Override
        public void stop(String bodyId, String why) {
            held(bodyId).cancelAll(why);
        }

        @Override
        public List<String> ready() {
            return bodies.all().stream().filter(BodyRuntime::ready).map(BodyRuntime::bodyId).sorted().toList();
        }

        @Override
        public String name(String bodyId) {
            var engine = bodies.get(bodyId);
            return engine == null ? null : engine.name();
        }

        private BodyRuntime held(String bodyId) {
            var engine = bodies.get(bodyId);
            if (engine == null) throw new IllegalStateException("unknown_body: " + bodyId);
            return engine;
        }
    }

    // ---- the HTTP thread

    private void handle(HttpExchange exchange, String token) throws IOException {
        try {
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            if (authorization == null || !MessageDigest.isEqual(
                    authorization.getBytes(StandardCharsets.UTF_8),
                    ("Bearer " + token).getBytes(StandardCharsets.UTF_8))) {
                respond(exchange, 401, Map.of("error", "unauthorized"));
                return;
            }
            String path = exchange.getRequestURI().getPath();
            var query = query(exchange.getRequestURI().getRawQuery());
            if (exchange.getRequestMethod().equals("GET")) {
                if (path.equals("/policy")) {
                    // Mark before the slow encode+send: a scan during it must not carry this batch again.
                    respond(exchange, 200, engineFor(query.get("body")).servePolicy());
                    return;
                }
                if (path.equals("/state")) { respond(exchange, 200, engineFor(query.get("body")).snapshot()); return; }
                if (path.equals("/players")) { respond(exchange, 200, Map.of("schema_version", 1, "launch_id", launchId, "players", roster)); return; }
                if (path.equals("/surface")) {
                    var ground = LiveSurface.answer(server, query);
                    if (ground == null) respond(exchange, 503, Map.of("error", "server_busy", "launch_id", launchId));
                    else respond(exchange, 200, ground);
                    return;
                }
                if (path.equals("/events")) {
                    long after = query.containsKey("after") ? Long.parseLong(query.get("after")) : 0;
                    respond(exchange, 200, eventBatch(after, query.get("body")));
                    return;
                }
                if (path.equals("/crews")) { respondJson(exchange, 200, crews.json()); return; }
                if (path.equals("/teams")) {
                    var reply = teamsReply(query);
                    if (reply == null) respond(exchange, 404, Map.of("error", "unknown_team", "launch_id", launchId));
                    else respond(exchange, 200, reply);
                    return;
                }
                if (path.equals("/jobs")) {
                    String id = query.get("id");
                    String json = id == null ? jobs.indexJson() : jobs.snapshotJson(id);
                    if (json == null) respond(exchange, 404, Map.of("error", "unknown_job", "launch_id", launchId));
                    else respondJson(exchange, 200, json);
                    return;
                }
            }
            if (exchange.getRequestMethod().equals("POST")
                    && (path.equals("/admin") || path.equals("/controls"))) {
                var bytes = exchange.getRequestBody().readNBytes(MAX_REQUEST_BYTES + 1);
                if (bytes.length > MAX_REQUEST_BYTES) {
                    respond(exchange, 413, Map.of("error", "request_too_large"));
                    return;
                }
                var request = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
                if (!inbox.offer(new BodyRuntime.Inbound(request, path.equals("/admin"), System.nanoTime(), server.getTickCount()))) {
                    respond(exchange, 429, Map.of("error", "queue_full"));
                    return;
                }
                respond(exchange, 202, Map.of("status", "queued", "launch_id", launchId));
                return;
            }
            if (exchange.getRequestMethod().equals("POST") && path.equals("/tell")) {
                var request = JsonParser.parseString(new String(
                        exchange.getRequestBody().readNBytes(2048), StandardCharsets.UTF_8)).getAsJsonObject();
                var id = java.util.UUID.fromString(request.get("uuid").getAsString());
                var message = request.get("text").getAsString();
                if (message.length() > 256) throw new IllegalArgumentException("text_too_long");
                server.execute(() -> {
                    var player = server.getPlayerList().getPlayer(id);
                    if (player != null) player.sendSystemMessage(net.minecraft.network.chat.Component.literal(message));
                });
                respond(exchange, 202, Map.of("status", "queued", "launch_id", launchId));
                return;
            }
            if (exchange.getRequestMethod().equals("POST") && path.equals("/say")) {
                var request = JsonParser.parseString(new String(
                        exchange.getRequestBody().readNBytes(4096), StandardCharsets.UTF_8)).getAsJsonObject();
                var text = CompanionChat.requireText(request.get("text").getAsString());
                var target = request.has("to") && !request.get("to").isJsonNull()
                        ? CompanionChat.requireTarget(request.get("to").getAsString()) : null;
                var speaker = request.has("speaker") && !request.get("speaker").isJsonNull()
                        ? CompanionChat.requireSpeaker(request.get("speaker").getAsString()) : null;
                say(text, target, speaker);
                respond(exchange, 202, Map.of("status", "queued", "launch_id", launchId));
                return;
            }
            if (exchange.getRequestMethod().equals("POST") && path.equals("/chat")) {
                var bytes = exchange.getRequestBody().readNBytes(MAX_REQUEST_BYTES + 1);
                if (bytes.length > MAX_REQUEST_BYTES) {
                    respond(exchange, 413, Map.of("error", "request_too_large"));
                    return;
                }
                chat.post(JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject());
                respond(exchange, 202, Map.of("status", "queued", "launch_id", launchId));
                return;
            }
            if (exchange.getRequestMethod().equals("POST") && path.equals("/order")) {
                var bytes = exchange.getRequestBody().readNBytes(MAX_REQUEST_BYTES + 1);
                if (bytes.length > MAX_REQUEST_BYTES) {
                    respond(exchange, 413, Map.of("error", "request_too_large"));
                    return;
                }
                respondJson(exchange, 200, orders.answer(JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject()));
                return;
            }
            respond(exchange, 404, Map.of("error", "not_found"));
        } catch (RuntimeException error) {
            respond(exchange, 400, Map.of("error", "invalid_request"));
        } finally { exchange.close(); }
    }

    /** {@code /teams}: every team, or with {@code team=} that one (null when unknown), or with {@code bot=} the team that bot is on. */
    private Map<String, Object> teamsReply(Map<String, String> query) {
        long tick = server.getTickCount();
        Map<String, Object> out;
        if (query.containsKey("team")) {
            out = teams.snapshot(query.get("team"), tick);
            if (out == null) return null;
        } else if (query.containsKey("bot")) {
            out = teams.snapshotFor(query.get("bot"), tick);
        } else {
            out = teams.snapshotAll(tick);
        }
        var reply = new java.util.LinkedHashMap<String, Object>(out);
        reply.put("schema_version", 1);
        reply.put("launch_id", launchId);
        return reply;
    }

    /** The query's parameters, decoded; a repeated key keeps its last value. */
    static Map<String, String> query(String raw) {
        var out = new HashMap<String, String>();
        if (raw == null || raw.isEmpty()) return out;
        for (var pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            out.put(URLDecoder.decode(key, StandardCharsets.UTF_8), URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return out;
    }

    /** The body a reader names; with none named, the first. An id nobody holds reads as no body. */
    private BodyRuntime engineFor(String bodyId) {
        var engine = bodyId == null ? bodies.first() : bodies.get(bodyId);
        return engine == null ? blank : engine;
    }

    private static void respond(HttpExchange exchange, int code, Object payload) throws IOException {
        respondJson(exchange, code, GSON.toJson(payload));
    }

    private static void respondJson(HttpExchange exchange, int code, String json) throws IOException {
        byte[] data = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, data.length);
        exchange.getResponseBody().write(data);
    }

    private Map<String, Object> eventBatch(long after, String body) {
        var batch = events.batch(after, body);
        return Map.of("schema_version", 1, "launch_id", launchId, "gap", batch.gap(),
                "latest_sequence", batch.latest(), "events", batch.events());
    }

    // ---- events

    /** One event of {@code engine}, readable by that body's reader (and by readers of everything). */
    synchronized void emit(BodyRuntime engine, String type, String phase, Map<String, Object> data) {
        record(engine.bodyId(), engine.runId(), engine.episodeId(), engine.bodyId(), type, phase, data);
    }

    /**
     * An event no body owns (a player's command or chat, arena progress): every reader sees it. It carries the first
     * body's identity, which is what a client of one body has always seen.
     */
    synchronized void emitShared(String type, String phase, Map<String, Object> data) {
        var first = bodies.first();
        record(null, first == null ? "none" : first.runId(), first == null ? "none" : first.episodeId(),
                first == null ? "none" : first.bodyId(), type, phase, data);
    }

    /** A job's event for the log; an arena series reads its bots' steps. */
    private void emitJob(String type, Map<String, Object> data) {
        emitShared(type, "fabric_start", data);
        if (type.equals("job_step") && data.get("step") instanceof Map<?, ?> step) {
            com.vulpine.mcb.arena.ArenaRuntime.jobStep((String) data.get("job_id"), GSON.toJsonTree(step).getAsJsonObject());
        }
    }

    /**
     * The arena runtime's events. An answer to an op (emitted while that op is handled) goes to the body that asked, so
     * two bodies that number their requests alike never read each other's answers; the rest (progress, match results)
     * is shared.
     */
    private synchronized void emitArena(String type, Map<String, Object> data) {
        var asker = arenaRequester == null ? null : bodies.get(arenaRequester);
        if (asker != null) emit(asker, type, "fabric_start", data);
        else emitShared(type, "fabric_start", data);
    }

    private void record(String scope, String run, String episode, String body, String type, String phase,
                        Map<String, Object> data) {
        int tick = server.getTickCount();
        var clean = BodyRuntime.eventData(data);
        events.append(scope, tick, sequence ->
                new Event(1, launchId, run, episode, body, sequence, tick, phase, type, clean));
    }

    // ---- the server thread

    public void preTick() {
        int tick = server.getTickCount();
        var held = bodies.all();
        held.forEach(BodyRuntime::preTickHead);
        for (int budget = ADMIT_PER_BODY * Math.max(1, held.size()); budget > 0; budget--) {
            var request = inbox.poll();
            if (request == null) break;
            try {
                if (BodyRuntime.staleQueued(request.receivedTick(), tick)) {
                    throw new IllegalArgumentException("stale_queued_request");
                }
                admit(request);
            } catch (Exception error) {
                reject(request.json(), error);
            }
        }
        // Jobs tick after the drain and before the bodies' tails. After the drain: a job_cancel or job_leave sent
        // during the last tick takes effect before the job acts again, and the world changes of the whole last tick
        // (flushed first) are in every board before it chooses. Before the tails: an op a job starts this tick (a
        // break, a walk) gets its first step from tickBreak / the motors in this same tick, and an op that settles
        // in a tail (a break that ends) is seen by the job at the next tick's job step.
        WorldWatch.flush();
        SiteChunks.tick(tick);
        // The guard runs before the jobs: a body it takes this tick is then not driven by its job this tick.
        try {
            var ready = new ArrayList<com.vulpine.mcb.core.body.Body>();
            for (String id : jobBodies.ready()) ready.add(jobBodies.body(id));
            var settling = new java.util.HashSet<String>();
            for (var engine : bodies.all()) {
                if (!engine.settling()) continue;
                ready.add(engine.liveBody(walks));
                settling.add(engine.bodyId());
            }
            guard.tick(tick, ready, settling);
        } catch (RuntimeException error) {
            org.slf4j.LoggerFactory.getLogger("mcb-body").error("The guard failed at tick {}", tick, error);
        }
        jobs.tick(tick);
        orders.desk().tick(); // after the jobs, whose events of this tick are in the log before the records end
        // Navigators after the jobs (a walk a job starts this tick plans now) and before the tails (the motor order
        // a navigator gives this tick takes its first step in this same tick), as nav/API.md asks: tick, then motors.
        walks.tick(tick);
        chat.tick();
        publishMarks();
        // After the drain, so a request queued during a long tick counts as contact.
        bodies.all().forEach(BodyRuntime::preTickTail);
        if (tick % SWEEP_EVERY == 0) sweep(tick);
    }

    /**
     * Each ready body's stance and work block, as tags on its player ({@link BodyMarks}), for the lab's viewing aid.
     * The stance is its walk's (a job's or a goto's); the block is its walk's or its running op's.
     */
    private void publishMarks() {
        for (var body : bodies.all()) {
            var player = body.player();
            if (player == null) continue;
            var id = body.bodyId();
            var feet = new com.vulpine.mcb.core.world.Cell(player.getBlockX(), player.getBlockY(), player.getBlockZ());
            var marks = body.ready()
                    ? BodyMarks.of(walks.stance(id), walks.workBlock(id), body.workBlock(), feet) : BodyMarks.NONE;
            BodyMarks.sync(player.entityTags(), marks, player::addTag, player::removeTag);
        }
    }

    /** Refuses a request: the reason goes to the sender's body when it has one here, else to everyone. */
    private void reject(JsonObject request, Exception error) {
        var data = Map.<String, Object>of("request_sequence",
                request.has("sequence") ? request.get("sequence").toString() : "missing",
                "reason", error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
        String bodyId = request.has("body_id") && request.get("body_id").isJsonPrimitive()
                ? request.get("body_id").getAsString() : null;
        var engine = bodyId == null ? null : bodies.get(bodyId);
        if (engine != null) emit(engine, "rejected", "fabric_start", data);
        else if (bodyId != null && bodyId.matches("[A-Za-z0-9_.:-]{1,80}")) {
            // The body is not here (yet): still the sender's rejection, so its reader sees it.
            record(bodyId, text(request, "run_id", "none"), text(request, "episode_id", "none"), bodyId,
                    "rejected", "fabric_start", data);
        } else emitShared("rejected", "fabric_start", data);
    }

    private void admit(BodyRuntime.Inbound inbound) throws Exception {
        var request = inbound.json();
        if (request.get("schema_version").getAsInt() != 1) throw new IllegalArgumentException("schema_version");
        long sequence = request.get("sequence").getAsLong();
        String op = BodyRuntime.text(request, "op");
        if (inbound.admin() && com.vulpine.mcb.arena.ArenaRuntime.handles(op)) {
            // The arena runtime owns these ops: they need no body, and answer by request_id and sequence.
            var arena = com.vulpine.mcb.arena.ArenaRuntime.active();
            if (arena == null) {
                emitShared(op + "_failed", "fabric_start", Map.of("request_sequence", sequence, "reason", "arena_runtime_unavailable"));
                return;
            }
            arenaRequester = request.has("body_id") && request.get("body_id").isJsonPrimitive()
                    ? request.get("body_id").getAsString() : null;
            try { arena.handle(op, request, sequence); }
            finally { arenaRequester = null; }
            return;
        }
        if (inbound.admin() && ServerJobs.handles(op)) {
            // Jobs belong to no one body: they name theirs in the request and answer by sequence.
            jobs.handle(op, GSON.fromJson(request, JSON_MAP), sequence);
            return;
        }
        if (inbound.admin() && op.equals("spawn")) {
            spawn(request, sequence, inbound.receivedNanos());
            return;
        }
        var engine = bodies.get(BodyRuntime.text(request, "body_id"));
        if (engine == null) throw new IllegalArgumentException("wrong_identity");
        engine.admit(inbound, sequence, op);
    }

    /**
     * Adds a body, or replaces one: {@link BodyRegistry} decides which engine takes the spawn. A spawn is
     * {@code coexist: true} when it shares the server with other bodies (the companion host's); without it the body is the
     * single legacy one every older client assumes, replaced by {@code replace}. {@code companion: true} is a companion's
     * body, which a player's {@code /mcb stop} may reach. {@code crew} names the crew it shares containers with
     * ({@code all}, everyone's, when absent).
     */
    private void spawn(JsonObject request, long sequence, long receivedNanos) throws Exception {
        String bodyId = BodyRuntime.text(request, "body_id");
        String name = request.has("name") ? request.get("name").getAsString()
                : "Lab" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        if (!name.matches("[A-Za-z0-9_]{3,16}")) throw new IllegalArgumentException("invalid_name");
        request.addProperty("name", name);
        boolean coexist = request.has("coexist") && BodyRuntime.strictBoolean(request, "coexist");
        boolean companion = request.has("companion") && BodyRuntime.strictBoolean(request, "companion");
        boolean replace = request.has("replace") && request.get("replace").getAsBoolean();
        String crew = ServerCrews.crew(GSON.fromJson(request, JSON_MAP)); // everyone's when it names none
        // A companion names no position: the keeper picks where it was kept, the operator's spawn point or the world's.
        if (companion) request = tender.prepare(request);
        var decision = bodies.admitSpawn(bodyId, name, coexist, replace);
        var engine = decision.target() != null ? decision.target() : new BodyRuntime(server, this);
        boolean held = bodies.idOf(engine) != null;
        engine.received();
        try {
            engine.spawn(request, sequence, receivedNanos);
        } finally {
            // An engine takes its new identity part-way through a spawn, so the registry follows whatever identity it
            // ended with, however the spawn ended; a new engine that never got a body is not kept.
            // Publish state before binding so an HTTP /state or /policy poll during the spawn tick never observes the
            // uninitialized placeholder {"state": "idle"}.
            if (held || engine.live()) {
                engine.publishState();
                bodies.bind(engine.bodyId(), engine, coexist, companion);
            }
            if (engine.live()) crews.assign(engine.bodyId(), crew);
            if (companion && engine.live()) tender.started(engine);
        }
    }

    /** A body that is gone (despawned, every retired adapter finished) stops being held; its events linger a while. */
    private void sweep(int tick) {
        var live = new HashSet<String>();
        for (var engine : bodies.all()) {
            String id = bodies.idOf(engine);
            if (bodies.coexists(id) && engine.removable()) bodies.remove(id);
            else live.add(id);
        }
        events.sweep(tick, live, RING_LINGER_TICKS);
    }

    public void postTick() {
        bodies.all().forEach(BodyRuntime::postTick);
        // After each body's own tick: the companion keeper reads where the body ended up and brings back one that is gone.
        for (var id : bodies.companions()) {
            var engine = bodies.get(id);
            if (engine != null) tender.tick(engine);
        }
        blank.postTick();
        updateRoster();
    }

    /**
     * Every player online (the bodies' own fake players too, flagged fake), for GET /players: where they are, whether a
     * commanded attack can hurt them, and whether they are still there (a logout drops them). Built each tick on the
     * server thread; the HTTP thread reads the published copy.
     */
    private void updateRoster() {
        var out = new ArrayList<Map<String, Object>>();
        for (var player : server.getPlayerList().getPlayers()) {
            var entry = new LinkedHashMap<String, Object>();
            entry.put("name", player.getName().getString());
            entry.put("uuid", player.getUUID().toString());
            entry.put("position", List.of(player.getX(), player.getY(), player.getZ()));
            entry.put("dimension", LiveWorlds.name(player.level()));
            entry.put("mode", player.isSpectator() ? "spectator" : player.isCreative() ? "creative" : "survival");
            entry.put("invulnerable", player.isInvulnerable());
            entry.put("fake", CarpetBodyAdapter.isFakePlayer(player));
            entry.put("alive", !player.isDeadOrDying());  // false on the death screen: a match waits for the respawn
            // health, food and what is carried, for the lab's live panel (an arena match's bots hold no /state of their own)
            entry.put("health", player.getHealth());
            entry.put("food", player.getFoodData().getFoodLevel());
            var carried = new ArrayList<Map<String, Object>>();
            var held = player.getInventory();
            for (int slot = 0; slot < held.getContainerSize(); slot++) {
                var stack = held.getItem(slot);
                if (stack.isEmpty()) continue;
                var item = new LinkedHashMap<String, Object>();
                item.put("slot", slot);
                item.put("item", net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
                item.put("count", stack.getCount());
                if (stack.isDamageableItem()) item.put("damage", stack.getDamageValue());
                carried.add(Map.copyOf(item));
            }
            entry.put("inventory", List.copyOf(carried));
            out.add(Map.copyOf(entry));
        }
        roster = List.copyOf(out);
    }

    // ---- the world's callbacks (server thread)

    /**
     * A player's /mcb command: carried out here and now, without Python or a model, and recorded with its {@code answer} for
     * the log. Any body that is no companion's (a lab or build job's) goes on. On a lab server without companions the command
     * is the lab service's to answer ({@code allowed}: whether the player may command); null then, for "Sent.".
     */
    static String playerCommand(ServerPlayer player, String sub, Map<String, Object> args) {
        var hub = active;
        if (hub == null) return null;
        var data = new HashMap<String, Object>(args);
        data.put("player_uuid", player.getUUID().toString());
        data.put("player_name", player.getName().getString());
        data.put("command", sub);
        addSender(data, player);
        var actor = ServerOrders.actor("command", player);
        String answer = null;
        if (sub.equals("ready")) {
            com.vulpine.mcb.arena.ArenaRuntime.heardReady(player.getName().getString());
            answer = "Ready.";
        } else if (hub.labCommands && hub.companionsHere().isEmpty()) {
            data.put("allowed", hub.orders.authority().commands(actor));
        } else if (!sub.equals("ask")) {
            answer = hub.orders.commands().run(actor, sub, GSON.toJsonTree(args).getAsJsonObject());
        }
        if (answer != null) data.put("answer", answer);
        Runnable emit = () -> hub.emitShared("player_command", "fabric_start", data);
        if (sub.equals("ask")) hub.chat.heard(player, "command", (String) args.get("text"), data, emit);
        else emit.run();
        return answer;
    }

    PlaceBook places() { return places; }

    CompanionTender tender() { return tender; }

    /** A companion's body became ready: where it stands is its home when it has none in this dimension yet. */
    void appeared(BodyRuntime engine, String dimension, com.vulpine.mcb.core.world.Cell feet) {
        if (bodies.companions().contains(engine.bodyId())) PlaceOps.recordHome(places, engine.bodyId(), dimension, feet);
    }

    /** A companion's body died here: that is where it died, until it dies again. */
    void died(BodyRuntime engine, String dimension, com.vulpine.mcb.core.world.Cell where) {
        if (!companion(engine)) return;
        PlaceOps.recordDeath(places, engine.bodyId(), dimension, where);
        tender.died(engine, where);
    }

    private boolean companion(BodyRuntime engine) { return bodies.companions().contains(engine.bodyId()); }

    /** A companion's guard setting was changed in play: kept for its next start (CompanionTender). */
    void defenseChanged(BodyRuntime engine, Map<String, Object> changes) {
        if (companion(engine)) tender.defenseChanged(engine, changes);
    }

    /** A companion is being despawned on purpose: where it stood is kept. */
    void despawning(BodyRuntime engine) {
        if (!companion(engine)) return;
        tender.despawning(engine);
        orders.desk().gone(engine.name());
    }

    /** The companions with a body here, by the names players know them by, the first one first. */
    List<String> companionsHere() {
        return bodies.companions().stream().map(id -> bodies.get(id).name()).filter(java.util.Objects::nonNull).toList();
    }

    /** The companion of that name, in any case; null without one. */
    BodyRuntime companion(String name) {
        var body = bodyNamed(name);
        return body != null && companion(body) ? body : null;
    }

    /** What the companions carry, by item, for a command's tab completion. */
    static List<String> carriedNames() {
        var hub = active;
        return hub == null ? List.of() : hub.companionsHere().stream().map(hub::companion).filter(java.util.Objects::nonNull)
                .flatMap(body -> BodyLook.counts(body.snapshot().get("body") instanceof Map<?, ?> state ? state.get("inventory") : null).keySet().stream())
                .map(item -> item.replaceFirst("^minecraft:", "")).distinct().sorted().toList();
    }

    /** The places the companions know, for a command's tab completion. */
    static List<String> placeNames() {
        var hub = active;
        return hub == null ? List.of() : hub.companionsHere().stream().map(hub::companion).filter(java.util.Objects::nonNull)
                .flatMap(body -> hub.places.listAll(body.bodyId(), com.vulpine.mcb.core.companion.CompanionBook.OVERWORLD).stream())
                .map(PlaceBook.Place::name).distinct().sorted().toList();
    }

    /** The companions' names, for a command's tab completion. */
    static List<String> companionNames() {
        var hub = active;
        return hub == null ? List.of() : hub.companionsHere();
    }

    /**
     * Something died (Fabric AFTER_DEATH, server thread, inside die()). The body whose player has the kill credit
     * counts it: this is the one moment the victim reads dead, as a Carpet player is back at 20 health when die()
     * returns. A body's own player dying: Carpet then removes the fake player, so the state afterwards reads
     * disconnected_or_dead; the body that owns the player reports the cause, once per spawned body.
     */
    static void died(net.minecraft.world.entity.LivingEntity entity,
                     net.minecraft.world.damagesource.DamageSource source) {
        var hub = active;
        if (hub == null) return;
        if (entity.getKillCredit() instanceof ServerPlayer killer)
            for (var body : hub.bodies.all()) if (body.owns(killer)) { body.killed(killer, entity); break; }
        if (!(entity instanceof ServerPlayer player)) return;
        for (var body : hub.bodies.all()) if (body.owns(player)) { body.died(player, source); return; }
    }

    /** The sender's position and dimension, shared by player_command and player_chat. */
    static void addSender(Map<String, Object> data, ServerPlayer player) {
        data.put("position", List.of(player.getX(), player.getY(), player.getZ()));
        data.put("dimension", LiveWorlds.name(player.level()));
    }

    /**
     * A chat line from a real player, on the server thread. Carpet fake players are skipped so no body hears itself or
     * another. The text is the plain signed content, cut to 256 characters.
     */
    static void playerChat(ServerPlayer player, String text) {
        var hub = active;
        if (hub == null || !CompanionChat.heard(CarpetBodyAdapter.isFakePlayer(player))) return;
        var data = new HashMap<String, Object>();
        data.put("player_uuid", player.getUUID().toString());
        data.put("player_name", player.getName().getString());
        String line = CompanionChat.truncate(text);
        data.put("text", line);
        addSender(data, player);
        hub.chat.heard(player, "chat", line, data, () -> hub.emitShared("player_chat", "fabric_start", data));
        if (CompanionChat.saysReady(text)) com.vulpine.mcb.arena.ArenaRuntime.heardReady(player.getName().getString());
    }

    /** /say: speaks as a body (the one named, else the first; MCB with none), to one online player or to everyone. */
    void say(String text, String to, String speaker) { server.execute(() -> sayNow(text, to, speaker)); }

    void sayNow(String text, String to, String speaker) {
        String who = CompanionChat.speaker(speaker, bodies.all().stream().map(BodyRuntime::name)
                .filter(java.util.Objects::nonNull).toList());
        chat.said(who, text, to);
        if (to == null) {
            server.getPlayerList().broadcastSystemMessage(
                    net.minecraft.network.chat.Component.literal(CompanionChat.broadcast(who, text)), false);
            return;
        }
        var player = server.getPlayerList().getPlayerByName(to);
        if (player == null) return; // offline or unknown: accepted, nothing emitted
        player.sendSystemMessage(net.minecraft.network.chat.Component
                .literal(CompanionChat.whisper(who, text))
                .withStyle(net.minecraft.ChatFormatting.GRAY, net.minecraft.ChatFormatting.ITALIC));
    }

    /** The game as the companions' chat sees it, by the names players know the bots by. */
    private final class ChatGame implements ServerChat.Game {
        @Override public void onServerThread(Runnable task) { server.execute(task); }

        @Override public Map<String, Object> status(String bot) {
            var body = require(bot);
            return ServerChat.status(body.snapshot(), jobs.jobOf(body.bodyId()).flatMap(jobHub::snapshot).orElse(null),
                    guard.sleeping(body.bodyId()), guard.onChore(body.bodyId()), guard.snapshot(body.bodyId()).get("defending"));
        }

        @Override public void say(String bot, String text) {
            sayNow(text, null, require(bot).name());
            emitShared("bot_said", "fabric_start", Map.of("name", bot, "text", text));
        }

        @Override public void stop(String bot) { orders.desk().stop(bot); }

        @Override public boolean commands(com.vulpine.mcb.core.chat.Speaker who) { return orders.authority().commands(actor(who)); }

        @Override public com.google.gson.JsonArray tools(boolean trusted) { return com.vulpine.mcb.core.orders.Intents.tools(trusted); }

        @Override public JsonObject run(String bot, String intent, JsonObject args, com.vulpine.mcb.core.chat.Speaker who) {
            return orders.desk().call(actor(who), bot, intent, args, null);
        }

        private static com.vulpine.mcb.core.orders.Actor actor(com.vulpine.mcb.core.chat.Speaker who) {
            return new com.vulpine.mcb.core.orders.Actor(who.source(), who.name(), who.uuid(), who.position());
        }

        @Override public String job(String bot) {
            var body = bodyNamed(bot);
            return body == null ? null : jobs.jobOf(body.bodyId()).flatMap(jobHub::snapshot).map(job -> (String) job.get("kind")).orElse(null);
        }

        @Override public String teamOf(String name) { return teams.teamOf(name); }

        @Override public Map<String, Object> team(String bot) { return teams.snapshotFor(bot, server.getTickCount()); }

        @Override public Map<String, List<String>> foes(String name) {
            var out = new LinkedHashMap<String, List<String>>();
            var arenas = com.vulpine.mcb.arena.ArenaRuntime.active();
            var match = arenas != null && teams.metadata().get("arena") instanceof String arena ? arenas.matchView(arena) : null;
            var speaker = server.getPlayerList().getPlayerByName(name);
            if (match == null || speaker == null) return out;
            var here = new com.vulpine.mcb.core.combat.Point(speaker.getX(), speaker.getY(), speaker.getZ());
            for (String foe : com.vulpine.mcb.core.combat.TargetPicker.callable(match, name, here)) {
                var player = foe.contains(":") ? null : server.getPlayerList().getPlayerByName(foe);
                if (player == null) {
                    out.put(foe, List.of(foe.substring(foe.indexOf(':') + 1).replace('_', ' ')));
                    continue;
                }
                var carried = new java.util.HashSet<String>();
                for (var stack : player.getInventory()) if (!stack.isEmpty()) carried.add(itemName(stack));
                out.put(foe, ServerChat.words(player.getMainHandItem().isEmpty() ? "air" : itemName(player.getMainHandItem()), carried));
            }
            return out;
        }

        @Override public void order(String bot, com.vulpine.mcb.core.chat.TeamWord call, String by) {
            var args = new LinkedHashMap<String, Object>(Map.of("mode", call.mode(), "ttl_s", 0));
            if (call.target() != null) args.put("target", call.target());
            if (call.mode().equals("regroup") || call.mode().equals("protect")) args.put("ally", by);
            if (call.mode().equals("hold") && bodyPlayer(require(bot).bodyId()) instanceof ServerPlayer at)
                args.put("pos", List.of(at.getBlockX(), at.getBlockY(), at.getBlockZ()));
            teams.direct(bot, com.vulpine.mcb.core.combat.Directive.parse(args, by, teams.nowMs()));
        }

        private static String itemName(net.minecraft.world.item.ItemStack stack) {
            return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        }

        @Override public void teamNote(String team, String sender, String text, String channel) { teams.note(team, sender, text, channel); }

        @Override public void emit(String type, Map<String, Object> data) { emitShared(type, "fabric_start", data); }

        private BodyRuntime require(String bot) {
            var body = bodyNamed(bot);
            if (body == null) throw new IllegalStateException("not in the world: " + bot);
            return body;
        }
    }

    private static String text(JsonObject request, String key, String fallback) {
        try { return BodyRuntime.text(request, key); } catch (RuntimeException error) { return fallback; }
    }

    public static boolean owns(ServerPlayer player) {
        var hub = active;
        if (hub == null || player == null) return false;
        for (var body : hub.bodies.all()) if (body.owns(player)) return true;
        return false;
    }

    /** A player closes the menu they have open. What a person leaves in a chest is for the crews that build beside it to know. */
    public static void closing(ServerPlayer player) {
        var hub = active;
        if (hub == null || !hub.server.isSameThread() || player.containerMenu == player.inventoryMenu || owns(player)) return;
        LiveChests.open(player).ifPresent(box -> hub.crews.personLeft(LiveWorlds.name(player.level()), box.cell(),
                ServerCrews.totals(BodyContainer.contents(player, player.containerMenu, box.slots())), hub.server.getTickCount(),
                player.getGameProfile().name()));
    }

    /** Interaction packets and results for this mod's own bodies only. */
    public static void interaction(ServerPlayer player, String type, Supplier<Map<String, Object>> data) {
        var hub = active;
        if (hub == null || !hub.server.isSameThread()) return;
        for (var body : hub.bodies.all()) if (body.owns(player)) { body.interaction(type, data); return; }
    }

    @Override public void close() {
        active = null;
        chat.close();
        jobs.close();
        crews.save(crewsFile);
        ServerKept.save(jobHub, keptFile);
        placesFile.save();
        devicesFile.save();
        tender.save();
        walks.close();
        WorldWatch.clear();
        SiteChunks.clear();
        bodies.all().forEach(BodyRuntime::close);
        blank.close();
        http.stop(0);
        workers.shutdownNow();
    }
}
