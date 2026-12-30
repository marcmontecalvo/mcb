package com.vulpine.mcb.lab;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * Lab bridge: natural sessions, kits and the death proof on named players. Every subject is a
 * named player; the lab never spawns or drives a body, so it scores a body, a human or another
 * client the same way. Handlers never touch world objects: requests queue for the server tick.
 */
public final class LabRuntime implements AutoCloseable {
    /** A kit may hold some thirty filled shulker boxes, at 3 kB each. */
    private static final int MAX_REQUEST_BYTES = 262_144;
    private static final Gson GSON = new Gson();
    private static final Set<String> OPS = Set.of("natural_start", "death_proof", "kit", "stop",
            "heartbeat", "natural_markers");
    private static volatile LabRuntime active;

    private final MinecraftServer server;
    private final Vec3 fixture;
    private final String launchId = System.getProperty("mclab.launch_id", "unmanaged");
    private final ArrayBlockingQueue<Inbound> inbox = new ArrayBlockingQueue<>(64);
    private final ArrayDeque<Event> events = new ArrayDeque<>();
    private final HttpServer http;
    private final ThreadPoolExecutor workers;
    private volatile Map<String, Object> snapshot = Map.of("state", "idle");
    private long eventSequence;
    private long lastRequestSequence;
    private String runId = "none";
    private String episodeId = "none";
    private String bodyId = "none";
    private String readyState = "idle";
    private NaturalRun natural;

    public record Inbound(JsonObject json, long receivedNanos, int receivedTick) {}
    public record Event(int schema_version, String launch_id, String run_id, String episode_id,
                        String body_id, long sequence, int tick, String phase, String type,
                        Map<String, Object> data) {}

    public LabRuntime(MinecraftServer server, Vec3 fixture) throws IOException {
        this.server = server;
        this.fixture = fixture;
        int port = Integer.parseInt(System.getProperty("mclab.lab_port", "8768"));
        String token = System.getProperty("mclab.bridge_token", "");
        if (token.length() < 32) throw new IllegalStateException("Missing private bridge token");
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 8);
        workers = new ThreadPoolExecutor(2, 4, 10, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(16), runnable -> {
                    var thread = new Thread(runnable, "mcb-lab-http");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
        http.setExecutor(workers);
        http.createContext("/", exchange -> handle(exchange, token));
        http.start();
        active = this;
    }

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
            if (exchange.getRequestMethod().equals("GET")) {
                if (path.equals("/state")) { respond(exchange, 200, snapshot); return; }
                if (path.equals("/events")) {
                    String query = exchange.getRequestURI().getRawQuery();
                    long after = query == null ? 0 : Long.parseLong(query.replace("after=", ""));
                    respond(exchange, 200, eventBatch(after));
                    return;
                }
            }
            if (exchange.getRequestMethod().equals("POST") && path.equals("/admin")) {
                var bytes = exchange.getRequestBody().readNBytes(MAX_REQUEST_BYTES + 1);
                if (bytes.length > MAX_REQUEST_BYTES) {
                    respond(exchange, 413, Map.of("error", "request_too_large"));
                    return;
                }
                var request = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
                if (!inbox.offer(new Inbound(request, System.nanoTime(), server.getTickCount()))) {
                    respond(exchange, 429, Map.of("error", "queue_full"));
                    return;
                }
                respond(exchange, 202, Map.of("status", "queued", "launch_id", launchId));
                return;
            }
            respond(exchange, 404, Map.of("error", "not_found"));
        } catch (RuntimeException error) {
            respond(exchange, 400, Map.of("error", "invalid_request"));
        } finally { exchange.close(); }
    }

    private static void respond(HttpExchange exchange, int code, Object payload) throws IOException {
        byte[] data = GSON.toJson(payload).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, data.length);
        exchange.getResponseBody().write(data);
    }

    private synchronized Map<String, Object> eventBatch(long after) {
        long first = events.isEmpty() ? eventSequence + 1 : events.getFirst().sequence();
        return Map.of("schema_version", 1, "launch_id", launchId,
                "gap", after < first - 1, "latest_sequence", eventSequence,
                "events", events.stream().filter(event -> event.sequence() > after).toList());
    }

    private synchronized void emit(String type, String phase, Map<String, Object> data) {
        if (events.size() == 2048) events.removeFirst();
        events.addLast(new Event(1, launchId, runId, episodeId, bodyId, ++eventSequence,
                server.getTickCount(), phase, type, Map.copyOf(data)));
    }

    private BiConsumer<String, Map<String, Object>> evaluator() {
        return (type, data) -> emit(type, "server_evaluator", data);
    }

    private static String text(JsonObject request, String key) {
        String value = request.get(key).getAsString();
        if (!value.matches("[A-Za-z0-9_.:-]{1,80}")) throw new IllegalArgumentException("invalid_" + key);
        return value;
    }

    public void preTick() {
        int tick = server.getTickCount();
        for (int budget = 0; budget < 8; budget++) {
            var request = inbox.poll();
            if (request == null) break;
            try {
                if (staleQueued(request.receivedTick(), tick)) {
                    throw new IllegalArgumentException("stale_queued_request");
                }
                admit(request);
            } catch (Exception error) {
                emit("rejected", "fabric_start", Map.of("request_sequence",
                        request.json().has("sequence") ? request.json().get("sequence").toString() : "missing",
                        "reason", error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage()));
            }
        }
    }

    /** Queued requests age in server ticks, as in BodyRuntime: a long tick (autosave) cannot age them. */
    static final int STALE_QUEUED_TICKS = 40;

    static boolean staleQueued(int receivedTick, int tick) { return tick - receivedTick > STALE_QUEUED_TICKS; }

    private boolean busy() { return natural != null; }

    /** Start-type requests open a new run identity; the sequence restarts with it. */
    private void adopt(JsonObject request, long sequence) {
        if (sequence < 1) throw new IllegalArgumentException("sequence_must_be_positive");
        runId = text(request, "run_id"); episodeId = text(request, "episode_id"); bodyId = text(request, "body_id");
        lastRequestSequence = sequence;
    }

    private void requireFreshIdentity(JsonObject request, long sequence, String reason) {
        if (sequence < 1 || text(request, "episode_id").equals(episodeId) || text(request, "body_id").equals(bodyId))
            throw new IllegalArgumentException(reason);
    }

    private void validateIdentity(JsonObject request, long sequence) {
        if (!text(request, "run_id").equals(runId) || !text(request, "episode_id").equals(episodeId)
                || !text(request, "body_id").equals(bodyId)) throw new IllegalArgumentException("wrong_identity");
        if (sequence <= lastRequestSequence) throw new IllegalArgumentException("duplicate_or_out_of_order_sequence");
        lastRequestSequence = sequence;
    }

    private void admit(Inbound inbound) {
        var request = inbound.json();
        if (request.get("schema_version").getAsInt() != 1) throw new IllegalArgumentException("schema_version");
        long sequence = request.get("sequence").getAsLong();
        String op = text(request, "op");
        // The allowlist precedes identity: unknown operations are never interpreted.
        if (!OPS.contains(op)) throw new IllegalArgumentException("unknown_admin_operation");
        switch (op) {
            case "natural_start" -> { naturalStart(request, sequence); return; }
            case "death_proof" -> { deathProof(request, sequence); return; }
            case "kit" -> { kit(request, sequence); return; }
            case "stop" -> {
                if (!busy()) {
                    // Idle stop needs no identity: there is nothing to end.
                    stopAll("stopped");
                    emit("stopped", "fabric_start", Map.of("request_sequence", sequence));
                    return;
                }
            }
            default -> { }
        }
        validateIdentity(request, sequence);
        emit("received", "fabric_start", Map.of("op", op, "request_sequence", sequence));
        switch (op) {
            case "heartbeat" -> { }
            case "natural_markers" -> {
                // Viewing aid: on/off only (the bodies publish where), dropped once the episode ends.
                if (natural.running()) natural.markers(request);
            }
            case "stop" -> {
                stopAll(request.has("reason") ? text(request, "reason") : "stopped");
                emit("stopped", "fabric_start", Map.of("request_sequence", sequence));
            }
            default -> throw new IllegalArgumentException("unknown_admin_operation");
        }
    }

    private void naturalStart(JsonObject request, long sequence) {
        if (natural != null && natural.terminal()) { natural.restoreDevelopmentFixture(); natural = null; }
        if (busy()) throw new IllegalStateException("lab_busy");
        requireFreshIdentity(request, sequence, "start_requires_fresh_episode_and_body");
        String kind = request.has("subject") ? text(request, "subject") : "human";
        natural = new NaturalRun(server, request, text(request, "player"), kind, evaluator());
        adopt(request, sequence);
        readyState = "natural_preparing";
        emit("natural_accepted", "fabric_start", Map.of("request_sequence", sequence));
    }

    /** Kills a named player through the real damage path; may target a running subject under its identity. */
    private void deathProof(JsonObject request, long sequence) {
        var player = LabFixture.named(server, text(request, "player"));
        if (busy()) validateIdentity(request, sequence);
        else adopt(request, sequence);
        LabFixture.deathProof(server, player);
        emit("received", "fabric_start", Map.of("op", "death_proof", "request_sequence", sequence));
    }

    /** Lab kit: inventory and nearby blocks for a named body, idle or inside a running natural session. */
    private void kit(JsonObject request, long sequence) {
        try {
            boolean naturalSession = natural != null && natural.running();
            if (busy() && !naturalSession) throw new IllegalStateException("lab_busy");
            var player = LabFixture.named(server, text(request, "player"));
            if (naturalSession) validateIdentity(request, sequence);
            else adopt(request, sequence);
            var data = new LinkedHashMap<String, Object>(LabKit.apply(server, player, request));
            data.put("request_sequence", sequence);
            emit("kit_done", "fabric_start", data);
        } catch (RuntimeException error) {
            emit("kit_failed", "fabric_start", Map.of("request_sequence", sequence,
                    "reason", String.valueOf(error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage())));
        }
    }

    /** Ends a running natural session, restores its development fixture, and returns to idle. */
    private void stopAll(String reason) {
        if (natural != null) { natural.finish("failed", reason); natural.restoreDevelopmentFixture(); }
        natural = null;
        readyState = "idle";
    }

    public void postTick() {
        if (natural != null) {
            natural.tick();
            if (natural.running()) readyState = "running";
            else if (natural.terminal()) readyState = "episode_terminal";
        }
        publishState();
    }

    private void publishState() {
        var status = new LinkedHashMap<String, Object>();
        status.put("schema_version", 1); status.put("launch_id", launchId);
        status.put("run_id", runId); status.put("episode_id", episodeId); status.put("body_id", bodyId);
        status.put("tick", server.getTickCount()); status.put("state", readyState);
        status.put("fixture", List.of(fixture.x, fixture.y, fixture.z));
        status.put("episode", natural != null ? natural.publicState() : Map.of());
        // Inventory-only pickup ledger, present only for natural development runs.
        if (natural != null) status.put("building_pickups", natural.buildingPickups());
        snapshot = Map.copyOf(status);
    }

    // ---- Hooks called from lab mixins (server thread). ----

    public static void naturalBreak(ServerPlayer p, boolean success) {
        var b = active;
        if (b != null && b.server.isSameThread() && b.natural != null) b.natural.broke(p, success);
    }
    public static void naturalPickup(ServerPlayer p, String kind, int before, int after) {
        var b = active;
        if (b != null && b.server.isSameThread() && b.natural != null) b.natural.pickup(p, kind, before, after);
    }
    public static void naturalHealthChanged(ServerPlayer p, float before, float after) {
        var b = active;
        if (b != null && b.server.isSameThread() && b.natural != null) b.natural.healthChanged(p, before, after);
    }

    @Override public void close() {
        active = null;
        http.stop(0);
        workers.shutdownNow();
    }
}
