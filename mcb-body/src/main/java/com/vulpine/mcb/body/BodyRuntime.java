package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.log.LogLevel;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Supplier;
import java.util.concurrent.TimeUnit;

/**
 * One body of the bridge: spawn a Carpet body, apply controls, sense, report body events.
 * Knows nothing about courses, episodes or scoring (those live in mcb-lab), nor about the other bodies: {@link BodyHub}
 * owns the HTTP endpoint, the request inbox and the event log, routes each request to the engine of the body it names
 * and tags this engine's events with its identity. Everything here runs on the server thread.
 */
public final class BodyRuntime implements AutoCloseable {
    private static final Gson GSON = new Gson();
    private static final int MAX_RETIRED_BODIES = 32;
    /**
     * A queued request older than this many server ticks is refused: the world moved on under it.
     * Counted in ticks, not wall time, so one long tick (tick 6000, likely the autosave, took 2.25 s in run
     * 20261111T135214868983Z) cannot age a request against a world that did not change.
     */
    static final int STALE_QUEUED_TICKS = 40;
    /** The wall-time slice one navigator planning step may spend on the server thread. */
    static final long PLAN_SLICE_NANOS = 10_000_000L;
    private final MinecraftServer server;
    private final BodyHub hub;
    private volatile Map<String,Object> policySnapshot = Map.of();
    /** The tick of the last streamed snapshot (awareness.sample_tick); -100 before the first. */
    private int sensorTick = -100;
    private AwarenessConfig awareness = AwarenessConfig.standard();
    private boolean stream;
    /** How much of this body's activity is logged (docs/LOGGING_LEVELS.md); never changes what it does. */
    private volatile LogLevel logLevel = LogLevel.LAB;
    private boolean extendedObservation;
    private final String launchId;
    private final PriorityQueue<Scheduled> scheduled = new PriorityQueue<>(
            Comparator.comparingInt(Scheduled::tick));
    private final List<CarpetBodyAdapter> retired = new ArrayList<>();
    private final Set<String> actionIds = new HashSet<>();
    private volatile Map<String, Object> snapshot = Map.of("state", "idle");
    private long lastRequestSequence;
    private long lastContactNanos = System.nanoTime();
    private String runId = "none";
    private String episodeId = "none";
    private String bodyId = "none";
    private CarpetBodyAdapter body;
    private boolean diedReported; // body_died is emitted once per spawned body
    private String readyState = "idle";
    private int expiryTick = -1;
    private long received;
    private boolean everReady;
    private RouteMotor routeMotor;
    private StepMotor stepMotor;
    private LeapMotor leapMotor;
    /** Drives until the body is down, whatever was ordered since. */
    private LiveFlight flight;
    private LiveTide tide;
    private BreakTask breakTask;
    private BodyEntity.Task actionTask;
    /** The running action task (fight) is holding movement controls that tickAction must release. */
    private boolean actionControlled;

    public record Controls(String action_id, int observation_tick, int intended_apply_tick,
                           int expires_tick, int duration, double forward, double strafe,
                           double yaw_delta, double pitch_delta, boolean jump, boolean sneak,
                           boolean sprint, boolean mine, boolean attack_pulse,
                           boolean use_hold, boolean use_pulse, int hotbar_slot) {}
    public record Inbound(JsonObject json, boolean admin, long receivedNanos, int receivedTick) {}
    public record Scheduled(int tick, JsonObject request, Controls controls) {}

    BodyRuntime(MinecraftServer server, BodyHub hub) {
        this.server = server;
        this.hub = hub;
        this.launchId = hub.launchId();
    }

    // ---- what the hub asks of an engine

    String bodyId() { return bodyId; }
    String runId() { return runId; }
    String episodeId() { return episodeId; }
    /** The player name of the body, or null when none is spawned. */
    String name() { return body == null ? null : body.name(); }
    /** A body is spawned (alive or not: a dead one still needs a replacing spawn or a despawn). */
    boolean live() { return body != null; }
    boolean owns(ServerPlayer player) { return body != null && body.owns(player); }
    /** True when nothing of this engine remains: no body, no retired adapter still finishing. */
    boolean removable() { return body == null && retired.isEmpty() && readyState.equals("idle"); }
    void received() { received++; }
    Map<String, Object> snapshot() { return snapshot; }
    /** The /policy observation: the latest snapshot, read live and never consumed. */
    Map<String, Object> servePolicy() { return policySnapshot; }

    /** One event of this body, tagged with its identity; an op a job started also settles that job's action. */
    private void emit(String type, String phase, Map<String, Object> data) {
        if (!logLevel.keeps(type)) return;
        hub.emit(this, type, phase, data);
        if (!jobOps.isEmpty() && OpOutcome.settles(type) && data.get("request_sequence") instanceof Long sequence) {
            var handle = jobOps.remove(sequence);
            if (handle != null) OpOutcome.settle(handle, type, data);
        }
    }

    // ---- jobs: this body as an mcb-core Body (LiveBody); its ops run through the same dispatch as bridge requests

    /** Ops a body in a job still takes from the bridge: they read, keep it alive, or stop it (cancel always works). */
    static final Set<String> JOB_SAFE_OPS = Set.of("heartbeat", "log_level", "cancel_route", "release", "despawn",
            "dump_knowledge", "region_dump", "gather_plan",
            "team_set", "team_clear", "team_note", "defense_set", "defense_stop");
    /** Job-issued ops by their sequence: negative, so they never meet a client's (which are positive). */
    private final Map<Long, com.vulpine.mcb.core.body.ActionHandle> jobOps = new HashMap<>();
    private long jobSequence;
    private LiveBody liveBody;

    ServerPlayer player() { return body == null ? null : body.player(); }

    /** Where the body is in its life (preparing, ready, dead, ...): what the companion keeper decides on. */
    String readyState() { return readyState; }

    /** The sequence of the last request this body took: a respawn keeps it, so the client's next one is still in order. */
    long lastSequence() { return lastRequestSequence; }

    /** Nothing of the body's own is under way: no job, no walk, no motor, no edit. */
    boolean free() {
        return ready() && hub.jobs().jobOf(bodyId).isEmpty() && !hub.walks().driving(bodyId)
                && !routeActive() && breakTask == null && actionTask == null;
    }

    /**
     * The body puts its armour and shield on itself (the Python host asked for a {@code wear} whenever the gear it carried
     * changed). False when it could not: not free, or the wear failed; the keeper then asks again.
     */
    boolean dress() {
        if (!free()) return false;
        try {
            var result = BodyGear.wear(body.player());
            if (!((java.util.Collection<?>) result.get("put_on")).isEmpty()) emit("body_dressed", "fabric_end", result);
            return true;
        } catch (RuntimeException error) {
            emit("body_dress_failed", "fabric_end", Map.of("reason", String.valueOf(error.getMessage())));
            return false;
        }
    }

    /** Spawned, ready and with a player: what a job needs of a body it takes. */
    boolean ready() { return body != null && body.player() != null && readyState.equals("ready"); }

    /** Alive in the world, and set down by a teleport a moment ago: it takes orders again once it has stood still. */
    boolean settling() {
        return everReady && body != null && body.player() != null && body.player().isAlive() && readyState.equals("settling");
    }

    /** What its job's running op works on; see {@link LiveBody#workBlock}. */
    java.util.Optional<com.vulpine.mcb.core.world.Cell> workBlock() {
        return liveBody == null ? java.util.Optional.empty() : liveBody.workBlock();
    }

    LiveBody liveBody(Walks walks) {
        if (liveBody == null) liveBody = new LiveBody(this, walks);
        return liveBody;
    }

    // ---- nav walks (Walks): the navigator's orders run in the same motor slots

    /** The cells a nav order's motor reads (nav's own facts, so motor and planner agree). */
    private java.util.function.Supplier<RouteGeometry.Reader> walkFacts;
    private Set<net.minecraft.core.BlockPos> walkShut = Set.of();
    /** Works the switches of iron doors on the walk's routes; kept after a walk, to put a lever back. Null before the first. */
    private LiveDoors ironDoors;

    /** What drives this body now, "" when nothing: a goto must not take a body another driver holds. */
    String driver() {
        if (breakTask != null) return "break_block";
        if (actionTask != null) return actionTask.name();
        if (!scheduled.isEmpty()) return "controls";
        return "";
    }

    void walkRoute(RouteMotor motor, java.util.function.Supplier<RouteGeometry.Reader> facts, Set<net.minecraft.core.BlockPos> keepShut, LiveDoors iron) {
        walkStart(facts, keepShut);
        routeMotor = motor;
        ironDoors = iron;
    }

    void walkStep(StepMotor motor, java.util.function.Supplier<RouteGeometry.Reader> facts, Set<net.minecraft.core.BlockPos> keepShut) {
        walkStart(facts, keepShut);
        stepMotor = motor;
    }

    void walkLeap(LeapMotor motor, java.util.function.Supplier<RouteGeometry.Reader> facts, Set<net.minecraft.core.BlockPos> keepShut) {
        walkStart(facts, keepShut);
        leapMotor = motor;
    }

    void walkFlight(GlideMotor motor, java.util.function.Supplier<RouteGeometry.Reader> facts, Set<net.minecraft.core.BlockPos> keepShut) {
        walkStart(facts, keepShut);
        flight = new LiveFlight(motor, facts);
    }

    void walkTide(TideMotor motor, java.util.function.Supplier<RouteGeometry.Reader> facts, Set<net.minecraft.core.BlockPos> keepShut) {
        walkStart(facts, keepShut);
        tide = new LiveTide(motor, facts);
    }

    private void walkStart(java.util.function.Supplier<RouteGeometry.Reader> facts, Set<net.minecraft.core.BlockPos> keepShut) {
        cancelRoute("replaced");
        scheduled.clear();
        if (body != null) body.release();
        expiryTick = -1;
        walkFacts = facts;
        walkShut = keepShut;
    }

    /** The navigator stops its order: the motor reads NEEDS_REPLAN with this reason. */
    void walkStop(String reason) {
        edge.begin();
        cancelRoute(reason);
        if (body != null) body.release();
        expiryTick = -1;
    }

    /** A motor slot's status (a stopped order stays readable), or null when the slot is empty. */
    Map<String, Object> walkStatus(com.vulpine.mcb.core.nav.MotorStatus.Kind kind) {
        return switch (kind) {
            case ROUTE -> routeMotor == null ? null : routeMotor.status();
            case STEP -> stepMotor == null ? null : stepMotor.status();
            case LEAP -> leapMotor == null ? null : leapMotor.status();
            case FLIGHT -> flight == null ? null : flight.status();
            case TIDE -> tide == null ? null : tide.status();
            case NONE -> null;
        };
    }

    private RouteGeometry.Reader motorReader(ServerPlayer p) { return walkFacts.get(); }

    private void switched(String why, com.vulpine.mcb.core.world.Cell by) {
        if (by != null) emit("switch_used", "fabric_start", Map.of("why", why, "pos", List.of(by.x(), by.y(), by.z())));
    }

    private void openDoors(ServerPlayer p) { BuildingMoves.openNear(p, walkShut); }

    /** Runs a job's op as an admin request would; {@code handle} settles from the op's own reply event. */
    void jobOp(String op, JsonObject request, com.vulpine.mcb.core.body.ActionHandle handle) {
        long sequence = -(++jobSequence);
        jobOps.put(sequence, handle);
        try {
            dispatch(request, sequence, op);
        } catch (Exception error) {
            if (jobOps.remove(sequence) != null) handle.fail("invalid_request", String.valueOf(error.getMessage()));
        }
    }

    /** A job stops this body's running action (its reply reads cancelled:job_cancel). */
    void cancelForJob() {
        cancelRoute("job_cancel");
        if (body != null) body.release();
        expiryTick = -1;
    }

    /**
     * An event's immutable data with null values left out (absent, not null). emit runs on the server tick, so a
     * Map.copyOf null throw there crashes the server (run 20261121T194310764564Z: a plug with no spare block).
     */
    static Map<String, Object> eventData(Map<String, Object> data) {
        var out = new LinkedHashMap<String, Object>();
        data.forEach((key, value) -> { if (value != null) out.put(key, value); });
        return Map.copyOf(out);
    }

    /** A player's /mcb stop: cancels whatever this body is doing; with no body spawned nothing is active, a no-op. */
    void cancelAll(String reason) {
        hub.walks().stop(bodyId, reason);
        cancelRoute(reason);
    }

    /**
     * This body's player died (Fabric AFTER_DEATH, server thread). Carpet then removes the fake player, so the state
     * afterwards reads disconnected_or_dead; this carries the cause, once per spawned body.
     */
    void died(ServerPlayer player, net.minecraft.world.damagesource.DamageSource source) {
        if (body == null || diedReported || !body.owns(player)) return;
        diedReported = true;
        var data = new HashMap<String, Object>();
        data.put("name", player.getName().getString());
        data.put("cause", player.getCombatTracker().getDeathMessage().getString());
        BodyHub.addSender(data, player);
        emit("body_died", "fabric_start", data);
        if (actionTask != null) actionTask.died(player, BodyEntity.hurtSource(player, source));
        actionDied(player);
        hub.jobs().bodyDied(bodyId, BodyEntity.hurtSource(player, source));
        hub.died(this, LiveWorlds.name(player.level()), feet(player));
    }

    /** {@code victim} died with this body's player as its killer: the running task (a fight) counts the kill. */
    void killed(ServerPlayer killer, net.minecraft.world.entity.LivingEntity victim) {
        if (body == null || !body.owns(killer)) return;
        if (actionTask != null) actionTask.killed(killer, victim);
    }

    static String text(JsonObject request, String key) {
        String value = request.get(key).getAsString();
        if (!value.matches("[A-Za-z0-9_.:-]{1,80}")) throw new IllegalArgumentException("invalid_" + key);
        return value;
    }

    static int exactInt(com.google.gson.JsonElement value, String field) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(field);
        double number = value.getAsDouble();
        if (!Double.isFinite(number) || number != Math.rint(number) || number < Integer.MIN_VALUE || number > Integer.MAX_VALUE)
            throw new IllegalArgumentException(field);
        return (int)number;
    }

    static boolean strictBoolean(JsonObject value, String field) {
        var entry = value.get(field);
        if (entry == null || !entry.isJsonPrimitive() || !entry.getAsJsonPrimitive().isBoolean())
            throw new IllegalArgumentException(field);
        return entry.getAsBoolean();
    }

    static boolean staleQueued(int receivedTick, int tick) { return tick - receivedTick > STALE_QUEUED_TICKS; }

    /** Two seconds of real silence from the client. */
    static boolean watchdogDue(long lastContactNanos, long nowNanos) {
        return nowNanos - lastContactNanos > TimeUnit.SECONDS.toNanos(2);
    }

    /** The start of this body's tick, before the hub admits the tick's requests. */
    void preTickHead() {
        // A retired body whose entity is gone is done: a companion that dies and respawns for
        // hours must not run into MAX_RETIRED_BODIES.
        retired.removeIf(previous -> { previous.pollReady(); return previous.finished(); });
        if (body != null && readyState.equals("spawn_timeout")) body.pollReady();
    }

    /** The rest of this body's tick, after the hub drained the inbox: a request queued during a long tick counts as contact. */
    void preTickTail() {
        int tick = server.getTickCount();
        // A body in a job or on a goto is driven inside the server: a silent client is no reason to stop it.
        if (body != null && hub.jobs().jobOf(bodyId).isEmpty() && !hub.walks().driving(bodyId)
                && watchdogDue(lastContactNanos, System.nanoTime())) {
            cancelRoute("watchdog");
            body.release();
            if (expiryTick >= 0) emit("released", "fabric_start", Map.of("reason", "watchdog"));
            expiryTick = -1;
        }
        while (!scheduled.isEmpty() && scheduled.peek().tick() <= tick) {
            var action = scheduled.remove();
            try {
                validateIdentity(action.request());
                validateTiming(action.controls(), tick);
                if (!readyState.equals("ready")) throw new IllegalStateException("body_not_ready");
                body.controls(action.controls());
                expiryTick = action.controls().expires_tick();
                emit("applied", "fabric_start", Map.of("action_id", action.controls().action_id(),
                        "actual_apply_tick", tick, "request_sequence", action.request().get("sequence").getAsLong()));
            } catch (Exception error) {
                emit("rejected_at_execution", "fabric_start", Map.of("action_id", action.controls().action_id(),
                        "reason", error.getMessage(), "request_sequence", action.request().get("sequence").getAsLong()));
            }
        }
        // A valid replacement at this same boundary renews a held button atomically.
        // Otherwise expiry releases before Carpet, including after a rejected replacement.
        if (body != null && expiryTick >= 0 && tick >= expiryTick) {
            body.release();
            emit("released", "fabric_start", Map.of("reason", "expiry", "expires_tick", expiryTick));
            expiryTick = -1;
        }
        if (body != null && body.guardReach()) {
            emit("interaction_rejected", "fabric_start", Map.of("reason", "real_player_reach_guard"));
        }
        if (body != null && body.player() != null && body.player().isAlive()) {
            BuildingMoves.closeBehind(body.player());
            if (ironDoors != null) switched("put_back", ironDoors.behind(body.player()));
            var offhand = totem.tick(body.player());
            if (offhand != null) emit("off_hand", "fabric_start", Map.of("item", offhand, "health", body.player().getHealth()));
        }
        if (flying()) tickFlight();
        else if (riding()) tickTide();
        else { tickRoute(); tickStep(); tickLeap(); }
        tickBreak();
        tickLeak();
        tickAction();
        if (body != null && body.player() != null && body.player().isAlive()) {
            var sent = Fireballs.sendBack(body.player());
            if (sent != null) {
                body.still();
                emit("fireball_sent_back", "fabric_start", sent);
            }
        }
        tickRecorder();
        tellOrder();
    }

    private final BodyTotem totem = new BodyTotem();
    private com.vulpine.mcb.core.combat.Directive order = com.vulpine.mcb.core.combat.Directive.AUTO;

    /** Says ({@code tactic}) what order this bot holds whenever that changes: by its host, a player's call, a match's end or its own time. */
    private void tellOrder() {
        if (name() == null) return;
        var now = hub.teams().directive(name());
        if (now.equals(order)) return;
        order = now;
        emit("tactic", "fabric_start", now.toMap(hub.teams().nowMs()));
    }

    /** The recorder's playlist, when one runs: held for this tick as a motor would (docs/MOVEMENT_RULES.md, script format). */
    private void tickRecorder() {
        if (recorder == null || !recorder.playing() || body == null || body.player() == null) return;
        var before = body.held();
        var held = recorder.next();
        // A playlist is raw keys, and a fresh jump in the air opens a player's wings. Carpet's held jump never asks for them.
        if (com.vulpine.mcb.core.body.InputStage.opensWings(held.jump(), before.jump(), body.player().onGround(), body.player().onClimbable()))
            body.player().tryToStartFallFlying();
        int tick = server.getTickCount();
        body.controls(new Controls("move_record", tick - 1, tick, tick + 2, 1, held.forward(), held.strafe(), held.turn(), held.tilt(),
                held.jump(), held.sneak(), held.sprint(), false, false, held.use(), false, 0));
        expiryTick = tick + 2;
        // After the controls, so an act sees this tick's look; before the body's tick, as the replay applies it.
        if (held.act() != null) {
            try { ItemActs.perform(body.player(), ItemActs.parse(held.act())); }
            catch (RuntimeException error) {
                recorder = null;
                emit("move_record_failed", "fabric_start", Map.of("request_sequence", recorderSequence, "reason", String.valueOf(error.getMessage())));
            }
        }
    }

    /** {@code move_record}: {@code yaw} and {@code pitch} (degrees, pitch positive looks down) set the look before the start is read; the header's setup is
     *  read from the live body, so a request {@code script} is only the driver's note of what the scene wears. {@code path} and optionally {@code play} ([{ticks, forward, strafe, turn, tilt, jump, sprint, sneak, use, act}]; {@code act} is the sim's item-action string, recorded as given and done to the body by {@link ItemActs}) begin a
     *  recording; {@code stop: true} (or the end of a playlist) writes it. */
    private void moveRecord(JsonObject request, long sequence) {
        try {
            if (request.has("stop") && request.get("stop").getAsBoolean()) { finishRecording(); return; }
            if (!readyState.equals("ready") || body.player() == null) throw new BodyActions.Fail("body_not_ready");
            var playlist = new java.util.ArrayList<com.vulpine.mcb.core.body.MoveScript.Held>();
            if (request.has("play")) for (var element : request.getAsJsonArray("play")) {
                var step = element.getAsJsonObject();
                var held = new com.vulpine.mcb.core.body.MoveScript.Held(num(step, "forward"), num(step, "strafe"), num(step, "turn"),
                        flag(step, "jump"), flag(step, "sprint"), flag(step, "sneak"), flag(step, "use"),
                        num(step, "tilt"), step.has("act") ? step.get("act").getAsString() : null);
                playlist.addAll(held.over(step.has("ticks") ? step.get("ticks").getAsInt() : 1));
            }
            if (request.has("yaw")) body.player().setYRot((float) request.get("yaw").getAsDouble());
            if (request.has("pitch")) body.player().setXRot((float) request.get("pitch").getAsDouble());
            recorder = MoveRecorder.start(body.player(), request, playlist);
            recorderSequence = sequence;
            emit("move_record_started", "fabric_start", Map.of("request_sequence", sequence, "play", playlist.size()));
        } catch (RuntimeException | java.io.IOException error) {
            emit("move_record_failed", "fabric_start", Map.of("request_sequence", sequence, "reason", String.valueOf(error.getMessage())));
        }
    }

    private static double num(JsonObject o, String key) { return o.has(key) ? o.get(key).getAsDouble() : 0; }

    private static boolean flag(JsonObject o, String key) { return o.has(key) && o.get(key).getAsBoolean(); }

    private void finishRecording() throws java.io.IOException {
        if (recorder == null) throw new BodyActions.Fail("not_recording");
        var done = recorder;
        recorder = null;
        if (body != null) { body.release(); expiryTick = -1; }
        var written = done.write();
        emit("move_record_done", "fabric_start", Map.of("request_sequence", recorderSequence, "path", written.toString(), "ticks", done.ticks()));
    }

    private MoveRecorder recorder;
    private long recorderSequence;

    private Map<String,Object> routeStatus() {
        return routeMotor == null ? Map.of("state", "idle") : routeMotor.status();
    }

    private void cancelRoute(String reason) {
        if (routeMotor != null) routeMotor.release();
        if (actionTask != null) {
            var task = actionTask;
            actionTask = null;
            if (body != null && body.player() != null) task.stop(body.player());
            if (actionControlled && body != null) { body.release(); expiryTick = -1; }
            actionControlled = false;
            emit(task.name() + "_failed", "fabric_start", Map.of("request_sequence", task.requestSequence(), "reason", "cancelled:" + reason));
        }
        if (breakTask != null) {
            emit("break_block_failed", "fabric_start", Map.of("request_sequence", breakTask.requestSequence,
                    "reason", "cancelled:" + reason));
            breakTask = null;
        }
        if (flight != null && flight.active()) {
            flight.stop(reason);
            emit("flight_stopped", "fabric_start", flight.status());
        }
        if (riding()) {
            tide.stop(reason, body == null ? null : body.player());
            emit("tide_stopped", "fabric_start", tide.status());
        }
        if (leapMotor != null && leapMotor.active()) {
            leapMotor.stop(reason); emit("leap_stopped","fabric_start",leapMotor.status());
        }
        if (stepMotor != null && stepMotor.active()) {
            stepMotor.stop(reason);
            emit("step_stopped", "fabric_start", stepMotor.status());
        }
        if (routeMotor != null && routeMotor.active()) {
            routeMotor.stop(reason);
            emit("route_stopped", "fabric_start", routeMotor.status());
        }
    }

    private RouteGeometry.Reader localReader(ServerPlayer p) {
        return (x,y,z) -> {
            var pos = new net.minecraft.core.BlockPos(x,y,z);
            var at = p.blockPosition();
            if (!p.level().isInsideBuildHeight(pos) || !awareness.reaches((long) x - at.getX(),
                    (long) y - at.getY(), (long) z - at.getZ())) return null;
            return BuildingMoves.view(PolicySensor.cell(p,server.getTickCount(),pos), false, true);
        };
    }

    private void tickStep() {
        if (stepMotor == null || !stepMotor.active()) return;
        if (body == null || !readyState.equals("ready") || body.player() == null || !body.player().isAlive()) {
            cancelRoute("body_not_ready"); if (body != null) body.release(); return;
        }
        var previous = stepMotor.status();
        try {
            openDoors(body.player());
            var controls = stepMotor.tick(body.player(),server.getTickCount(),motorReader(body.player()));
            if (stepMotor.active()) { body.controls(controls); expiryTick=server.getTickCount()+2; }
            else { body.release(); expiryTick=-1; }
            if (!previous.get("state").equals(stepMotor.status().get("state"))
                    || !previous.get("operation").equals(stepMotor.status().get("operation")))
                emit("step_progress","fabric_start",stepMotor.status());
        } catch (RuntimeException error) {
            cancelRoute("step_motor_error:"+error.getClass().getSimpleName()); body.release(); expiryTick=-1;
        }
    }

    private void tickLeap() {
        if (leapMotor == null || !leapMotor.driving()) return;
        if (body == null || !readyState.equals("ready") || body.player() == null || !body.player().isAlive()) {
            cancelRoute("body_not_ready"); if(body!=null) body.release(); return;
        }
        var previous=leapMotor.status();
        try {
            openDoors(body.player());
            var controls=LiveHands.leap(leapMotor,body.player(),server.getTickCount(),motorReader(body.player()));
            if(leapMotor.driving()) { body.controls(controls); expiryTick=server.getTickCount()+2; }
            else { body.release(); expiryTick=-1; }
            if(!previous.get("state").equals(leapMotor.status().get("state"))
                    || !previous.get("phase").equals(leapMotor.status().get("phase")))
                emit("leap_progress","fabric_start",leapMotor.status());
        } catch(RuntimeException error) {
            cancelRoute("leap_motor_error:"+error.getClass().getSimpleName()); body.release(); expiryTick=-1;
        }
    }

    /** A walk's leap or flight has the body in the air: it lands before anything else takes it. */
    boolean aloft() { return leapMotor != null && leapMotor.committed() || flight != null && flight.committed(); }

    private boolean flying() { return flight != null && flight.driving(); }

    private void tickFlight() {
        if (body == null || !readyState.equals("ready") || body.player() == null || !body.player().isAlive()) {
            flight = null; // nothing is left to land
            cancelRoute("body_not_ready");
            if (body != null) body.release();
            return;
        }
        var previous = flight.status();
        try {
            var controls = flight.tick(body.player(), server.getTickCount());
            if (flying()) { body.controls(controls); expiryTick = server.getTickCount() + 2; }
            else { body.release(); expiryTick = -1; }
            var now = flight.status();
            if (!previous.get("state").equals(now.get("state")) || !previous.get("phase").equals(now.get("phase")))
                emit("flight_progress", "fabric_start", now);
        } catch (RuntimeException error) {
            flight = null;
            cancelRoute("flight_motor_error:" + error.getClass().getSimpleName());
            emit("flight_motor_error", "fabric_start", Map.of("reason", String.valueOf(error)));
            body.release();
            expiryTick = -1;
        }
    }

    private boolean riding() { return tide != null && tide.active(); }

    /** A flight or a ride has the body. */
    private boolean carried() { return flying() || riding(); }

    private void tickTide() {
        if (body == null || !readyState.equals("ready") && !RouteMotor.mayTread(readyState, body.player() != null && body.player().isInWater())
                || body.player() == null || !body.player().isAlive()) {
            cancelRoute("body_not_ready");
            if (body != null) body.release();
            return;
        }
        var previous = tide.status();
        try {
            var controls = tide.tick(body.player(), server.getTickCount());
            if (riding()) { body.controls(controls); expiryTick = server.getTickCount() + 2; }
            else { body.release(); expiryTick = -1; }
            var now = tide.status();
            if (!previous.get("state").equals(now.get("state")) || !previous.get("throws").equals(now.get("throws")))
                emit("tide_progress", "fabric_start", now);
        } catch (RuntimeException error) {
            cancelRoute("tide_motor_error:" + error.getClass().getSimpleName());
            emit("tide_motor_error", "fabric_start", Map.of("reason", String.valueOf(error)));
            body.release();
            expiryTick = -1;
        }
    }

    private int treadExpiry = -1;
    /** True when submerged air drops near or below the depth-aware ascent reserve. */
    private boolean drowning(ServerPlayer player, RouteGeometry geometry) {
        return player.isUnderWater() && RouteMotor.drowning(true, LiveSense.breathBody(player),
                geometry.airEscapeTicks(player.getBlockX(), player.getBlockY(), player.getBlockZ()));
    }

    /** With no motor, playlist or scheduled control: holds jump while the head is under water, or
     *  after a route ended on a water surface until it is cancelled or replaced. A playing recording
     *  owns the body from its first tick, or this levels the pitch the scene asked for before it. */
    private void treadWater() {
        boolean ours = expiryTick >= 0 && expiryTick == treadExpiry;
        boolean hold = false;
        if (body != null && body.player() != null && body.player().isAlive()
                && RouteMotor.mayTread(readyState, body.player().isInWater())
                && scheduled.isEmpty() && (ours || expiryTick < 0)
                && (recorder == null || !recorder.playing())
                && (stepMotor == null || !stepMotor.active()) && (leapMotor == null || !leapMotor.driving()) && !carried()) {
            var p = body.player();
            boolean busy = breakTask != null || actionTask != null;
            RouteGeometry geometry = p.isUnderWater() || !busy ? new RouteGeometry(localReader(p)) : null;
            // Do not pull the body off a block it is mining or using unless air runs low for this depth.
            if (!busy || drowning(p, geometry)) {
                var pose = new RouteMotor.Pose(p.getX(), p.getY(), p.getZ(), 0, 0, p.getYRot(), p.onGround(),
                        p.getFoodData().getFoodLevel(), p.isInWater());
                // ponytail: BFS of <=400 cells each tick, no cache; cache per head cell if it shows in profiles.
                var way = RouteMotor.treadWay(routeMotor, pose, p.isUnderWater(), p.getEyeY(), geometry);
                hold = way != null;
                if (hold) {
                    int tick = server.getTickCount();
                    body.controls(new Controls("native-route", tick, tick, tick + 2, 2, way.forward(), 0, way.yaw(),
                            RouteMotor.levelPitch(p.getXRot()), way.jump(), way.sneak(), false, false, false, false, false, 0));
                    expiryTick = treadExpiry = tick + 2;
                }
            }
        }
        if (!hold && ours) { body.release(); expiryTick = -1; }
    }

    private final EdgeCatch edge = new EdgeCatch();
    private int edgeExpiry = -1;

    /** After a walk that was called off, with nothing else at the keys: the body stays on the block it is on or comes down on. */
    private void comeToRest() {
        boolean ours = expiryTick >= 0 && expiryTick == edgeExpiry;
        boolean hold = false;
        if (edge.live() && body != null && body.player() != null && body.player().isAlive() && readyState.equals("ready")
                && scheduled.isEmpty() && (ours || expiryTick < 0)
                && breakTask == null && actionTask == null
                && (recorder == null || !recorder.playing())
                && (stepMotor == null || !stepMotor.active()) && (leapMotor == null || !leapMotor.driving())
                && !body.player().isFallFlying() && !carried()) {
            var p = body.player();
            var v = p.getDeltaMovement();
            var in = edge.next(new RouteMotor.Pose(p.getX(), p.getY(), p.getZ(), v.x, v.z, p.getYRot(), p.onGround(),
                    p.getFoodData().getFoodLevel(), p.isInWater()), new RouteGeometry(localReader(p)));
            hold = in != null;
            if (hold) {
                int tick = server.getTickCount();
                body.controls(new Controls("native-route", tick, tick, tick + 2, 2, in.forward(), 0, in.yaw(),
                        RouteMotor.levelPitch(p.getXRot()), in.jump(), in.sneak(), false, false, false, false, false,
                        p.getInventory().getSelectedSlot()));
                expiryTick = edgeExpiry = tick + 2;
            }
        } else edge.end();
        if (!hold && ours) { body.release(); expiryTick = -1; }
    }

    private static final long ESCAPE_SEQUENCE = -1;
    private int escapeExpiry = -1;

    private EntombedLogic.Kind entombedKind(ServerPlayer p, int x, int y, int z) {
        var pos = new net.minecraft.core.BlockPos(x, y, z);
        var level = p.level();
        if (!level.isInsideBuildHeight(pos) || !level.hasChunkAt(pos)) return EntombedLogic.Kind.BLOCKED;
        var state = level.getBlockState(pos);
        if (!state.getFluidState().isEmpty() && state.getFluidState().is(net.minecraft.tags.FluidTags.LAVA))
            return EntombedLogic.Kind.BLOCKED;
        if (!state.isSuffocating(level, pos)) return EntombedLogic.Kind.OPEN;
        return state.getDestroySpeed(level, pos) < 0 ? EntombedLogic.Kind.BLOCKED : EntombedLogic.Kind.SOLID;
    }

    /** With no motor or job: a body whose feet or head sit inside a solid block walks out through an open
     *  side, or digs the cheapest way out, so it never suffocates in the wall a pearl or teleport left it in. */
    private void escapeSolid() {
        boolean ours = expiryTick >= 0 && expiryTick == escapeExpiry;
        boolean hold = false;
        if (body != null && body.player() != null && body.player().isAlive() && readyState.equals("ready")
                && scheduled.isEmpty() && (ours || expiryTick < 0)
                && breakTask == null && actionTask == null
                && (recorder == null || !recorder.playing())
                && (stepMotor == null || !stepMotor.active()) && (leapMotor == null || !leapMotor.driving()) && !carried()) {
            var p = body.player();
            var feet = p.blockPosition();
            var decision = EntombedLogic.decide((x, y, z) -> entombedKind(p, x, y, z),
                    feet.getX(), feet.getY(), feet.getZ());
            int tick = server.getTickCount();
            if (decision.type() == EntombedLogic.Type.DIG) {
                try {
                    breakTask = BreakTask.start(p, EntombedLogic.digRequest(decision.x(), decision.y(), decision.z()),
                            ESCAPE_SEQUENCE);
                } catch (RuntimeException error) {
                    // Out of reach or no line of sight from inside the block: push toward it instead.
                    hold = walkToward(p, decision.x(), decision.z(), decision.y() > feet.getY(), tick);
                }
            } else if (decision.type() == EntombedLogic.Type.WALK) {
                hold = walkToward(p, decision.x(), decision.z(), decision.y() > feet.getY(), tick);
            }
        }
        if (!hold && ours) { body.release(); expiryTick = -1; }
    }

    private boolean walkToward(ServerPlayer p, int x, int z, boolean jump, int tick) {
        double dx = x + 0.5 - p.getX(), dz = z + 0.5 - p.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        boolean planar = dx * dx + dz * dz > 1.0e-4;
        body.controls(new Controls("native-route", tick, tick, tick + 2, 2, planar ? 1 : 0, 0, planar ? yaw : p.getYRot(),
                RouteMotor.levelPitch(p.getXRot()), jump || !planar, false, false, false, false, false, false, 0));
        expiryTick = escapeExpiry = tick + 2;
        return true;
    }

    private int cloudExpiry = -1, cloudHeading = -1;

    /** With no motor and no job but eating: a body standing in a damaging cloud (dragon's breath) walks out of it. */
    private void leaveCloud() {
        boolean ours = expiryTick >= 0 && expiryTick == cloudExpiry;
        boolean hold = false;
        if (body != null && body.player() != null && body.player().isAlive() && readyState.equals("ready")
                && scheduled.isEmpty() && (ours || expiryTick < 0)
                && breakTask == null && (actionTask == null || actionTask instanceof ConsumeTask)
                && (recorder == null || !recorder.playing())
                && (stepMotor == null || !stepMotor.active()) && (leapMotor == null || !leapMotor.driving()) && !carried()) {
            var p = body.player();
            var clouds = CloudLogic.leaving(p.getX(), p.getY(), p.getZ(), BodyClouds.harmful(p), ours);
            boolean jump = false, sprint = true;
            if (clouds.isEmpty()) {
                cloudHeading = -1;
            } else if (p.onGround()) {  // mid-jump it holds the heading taken off on
                var steer = EscapeTask.out(p, new RouteGeometry(localReader(p)), clouds, cloudHeading);
                cloudHeading = steer.heading();
                jump = steer.jump();
                sprint = steer.sprint();
            }
            if (cloudHeading >= 0) {
                int tick = server.getTickCount();
                body.controls(new Controls("native-route", tick, tick, tick + 2, 2, 1, 0,
                        FightLogic.yaw(EscapeLogic.DX[cloudHeading], EscapeLogic.DZ[cloudHeading]),
                        RouteMotor.levelPitch(p.getXRot()), jump, false, sprint && !p.isUsingItem(),
                        false, false, false, false, p.getInventory().getSelectedSlot()));
                expiryTick = cloudExpiry = tick + 2;
                hold = true;
            }
        }
        if (!hold && ours) { body.release(); expiryTick = -1; }
        if (!hold) cloudHeading = -1;
    }

    private void tickRoute() {
        if (routeMotor == null || !routeMotor.active()) { treadWater(); escapeSolid(); leaveCloud(); comeToRest(); return; }
        edge.end();
        if (body == null || !readyState.equals("ready") || body.player() == null || !body.player().isAlive()) {
            cancelRoute("body_not_ready");
            if (body != null) body.release();
            return;
        }
        var p = body.player();
        var prior = routeMotor.status();
        try {
            openDoors(p);
            if (ironDoors != null) switched("opens", ironDoors.ahead(p, (Integer) prior.get("next_index"), server.getTickCount()));
            var geometry = new RouteGeometry(motorReader(p));
            var velocity = p.getDeltaMovement();
            var pose = new RouteMotor.Pose(p.getX(),p.getY(),p.getZ(),velocity.x,velocity.z,
                    p.getYRot(),p.onGround(),p.getFoodData().getFoodLevel(),p.isInWater());
            // A walk-only route pushed under water: air first, the route waits (P1-13).
            var air = routeMotor.airRecovery(pose,p.isUnderWater(),p.getEyeY(),geometry);
            routeMotor.others(playersNear(p));
            var input = air != null ? air : routeMotor.tick(pose,geometry,LiveSense.fallBody(p));
            if (!routeMotor.active()) {
                body.release(); expiryTick = -1;
            } else {
                int tick = server.getTickCount();
                body.controls(new Controls("native-route",tick,tick,tick+2,2,input.forward(),0,input.yaw(),
                        RouteMotor.levelPitch(p.getXRot()),input.jump(),input.sneak(),input.sprint(),false,false,false,false,0));
                expiryTick = tick + 2;
            }
            if (!prior.get("state").equals(routeMotor.status().get("state"))
                    || !prior.get("next_index").equals(routeMotor.status().get("next_index")))
                emit("route_progress", "fabric_start", routeMotor.status());
        } catch (RuntimeException error) {
            cancelRoute("motor_error:" + error.getClass().getSimpleName());
            body.release(); expiryTick = -1;
        }
    }

    private void validateIdentity(JsonObject request) {
        if (!text(request, "run_id").equals(runId) || !text(request, "episode_id").equals(episodeId)
                || !text(request, "body_id").equals(bodyId)) throw new IllegalArgumentException("wrong_identity");
    }

    /**
     * Admits a request the hub routed here by body id (schema, op, arena and spawn ops are already handled by the
     * hub). The identity is checked again, whole: run, episode and body.
     */
    void admit(Inbound inbound, long sequence, String op) throws Exception {
        received++;
        var request = inbound.json();
        validateIdentity(request);
        if (sequence <= lastRequestSequence) throw new IllegalArgumentException("duplicate_or_out_of_order_sequence");
        lastRequestSequence = sequence;
        if (body == null) {
            // Without a body only liveness and an idempotent despawn are meaningful.
            if (inbound.admin() && op.equals("dump_knowledge")) { dumpKnowledge(request, sequence); return; }
            if (inbound.admin() && op.equals("region_dump")) { regionDump(request, sequence); return; }
            if (inbound.admin() && op.equals("gather_plan")) { gatherPlan(request, sequence); return; }
            if (inbound.admin() && (op.equals("heartbeat") || op.equals("despawn"))) {
                emit("received", "fabric_start", Map.of("op", op, "request_sequence", sequence));
                if (op.equals("despawn")) emit("despawned", "fabric_start", Map.of("request_sequence", sequence));
                return;
            }
            throw new IllegalStateException("no_body");
        }
        lastContactNanos = inbound.receivedNanos();
        emit("received", "fabric_start", Map.of("op", op, "request_sequence", sequence,
                "queue_delay_ms", (System.nanoTime() - inbound.receivedNanos()) / 1_000_000.0));
        var job = hub.jobs().jobOf(bodyId);
        if (job.isPresent() && !(inbound.admin() && JOB_SAFE_OPS.contains(op)))
            throw new IllegalStateException("body_in_job:" + job.get());
        // One driver per body: a goto's walk owns the motors until it ends or is cancelled; a new goto replaces it.
        if (hub.walks().driving(bodyId) && !(inbound.admin() && (JOB_SAFE_OPS.contains(op) || op.equals("goto"))))
            throw new IllegalStateException("body_in_goto");
        if (!inbound.admin()) {
            if (!op.equals("controls")) throw new IllegalArgumentException("controls_endpoint_only");
            if ((routeMotor != null && routeMotor.active()) || (stepMotor != null && stepMotor.active())
                    || (leapMotor != null && leapMotor.active()) || carried()
                    || breakTask != null || actionTask != null)
                throw new IllegalArgumentException("route_active");
            var controls = GSON.fromJson(request.getAsJsonObject("controls"), Controls.class);
            validateControls(controls);
            if (!actionIds.add(controls.action_id())) throw new IllegalArgumentException("duplicate_action_id");
            if (actionIds.size() > 10000) throw new IllegalStateException("qualification_action_budget");
            if (scheduled.size() >= 16) throw new IllegalStateException("scheduled_queue_full");
            if (scheduled.stream().anyMatch(s -> s.tick() == controls.intended_apply_tick())) {
                throw new IllegalArgumentException("one_action_per_apply_tick");
            }
            // Admission and execution are both before Carpet at this boundary.
            // An action received before START(t+1) may apply at that same START.
            if (controls.intended_apply_tick() < server.getTickCount()
                    || controls.intended_apply_tick() > server.getTickCount() + 5) {
                throw new IllegalArgumentException("late_or_distant_action");
            }
            scheduled.add(new Scheduled(controls.intended_apply_tick(), request, controls));
            return;
        }
        dispatch(request, sequence, op);
    }

    /** One admin op of a spawned body: a bridge request (already admitted) or a job's ({@link #jobOp}). */
    private void dispatch(JsonObject request, long sequence, String op) throws Exception {
        switch (op) {
            case "heartbeat" -> { }
            case "log_level" -> {
                // Raise one body to full detail (or back) at runtime. Logging only; takes effect from the next event.
                logLevel = LogLevel.parse(request.has("level") ? text(request, "level") : null);
                emit("log_level_set", "fabric_start", Map.of("request_sequence", sequence, "level", logLevel.wire()));
            }
            case "plug_keep" -> {
                plugKeep = LeakPlug.keep(request);
                emit("plug_keep_accepted", "fabric_start", Map.of("request_sequence", sequence, "kinds", plugKeep.size()));
            }
            case "dump_knowledge" -> dumpKnowledge(request, sequence);
            case "region_dump" -> regionDump(request, sequence);
            case "move_record" -> moveRecord(request, sequence);
            case "gather_plan" -> gatherPlan(request, sequence);
            case "team_set", "team_clear", "team_note" -> teamOp(op, request, sequence);
            case "defense_set", "defense_stop" -> defenseOp(op, request, sequence);
            case "craft" -> bodyAction("craft", sequence, player -> BodyActions.craft(server, player, request));
            case "furnace" -> bodyAction("furnace", sequence, player -> BodyActions.furnace(server, player, request));
            case "equip" -> bodyAction("equip", sequence, player -> BodyActions.equip(player, request));
            case "place_block" -> bodyAction("place_block", sequence, player -> {
                requirePlaceFree();
                if (routeMotor != null && routeMotor.active()) {
                    float yaw0 = player.getYRot(), pitch0 = player.getXRot();
                    try { return BodyBuild.place(player, request); }
                    finally { BodyBuild.aim(player, yaw0, pitch0); }
                }
                return BodyBuild.place(player, request);
            });
            case "use_block" -> bodyAction("use_block", sequence, player -> { requireFree(); return BodyBuild.use(player, request); });
            case "break_block" -> startBreak(request, sequence);
            case "attack_entity" -> startAction("attack_entity", sequence, player -> BodyEntity.AttackTask.start(player, request, sequence));
            case "fight" -> startAction("fight", sequence, player -> BodyEntity.FightTask.start(player, request, sequence, this::localReader));
            case "wind_lift" -> startAction("wind_lift", sequence, player -> WindLiftTask.start(player, request, sequence));
            case "dive" -> startAction("dive", sequence, player -> DiveTask.start(player, request, sequence));
            case "glide_boost" -> startAction("glide_boost", sequence, player -> GlideBoostTask.start(player, request, sequence));
            case "sleep" -> startAction("sleep", sequence, player -> SleepTask.start(player, request, sequence));
            case "pearl_close" -> startAction("pearl_close", sequence, player -> PearlCloseTask.start(player, request, sequence));
            case "riptide" -> startAction("riptide", sequence, player -> RiptideTask.start(player, request, sequence));
            case "escape" -> startAction("escape", sequence, player -> EscapeTask.start(player, request, sequence, this::localReader));
            case "trial" -> bodyAction("trial", sequence, player -> { requireFree(); return BodyTrial.run(server, player, request); });
            case "boss_scene" -> bodyAction("boss_scene", sequence, player -> { requireFree(); return BodyTrial.bossScene(server, player, request); });
            case "wear" -> bodyAction("wear", sequence, player -> { requireFree(); return BodyGear.wear(player); });
            case "eat" -> startAction("eat", sequence, player -> ConsumeTask.eat(player, request, sequence));
            case "drink" -> startAction("drink", sequence, player -> ConsumeTask.drink(player, request, sequence));
            case "throw_potion" -> bodyAction("throw_potion", sequence, player -> { requireFree(); return BodyPotion.throwPotion(player, request); });
            case "drop" -> bodyAction("drop", sequence, player -> { requireFree(); return BodyActions.drop(player, request); });
            case "use_entity" -> bodyAction("use_entity", sequence, player -> { requireFree(); return BodyEntity.use(player, request); });
            // every container op, a job's or a client's, tells the body's crew what it saw
            case "container" -> bodyAction("container", sequence, player -> { requireFree(); return BodyContainer.run(player, request,
                    hub.crews().eyes(bodyId, LiveWorlds.name(player.level()), server.getTickCount())); });
            // what is put into a build's own containers is part of the build: no crew hears of it as stock
            case "fill" -> bodyAction("fill", sequence, player -> { requireFree(); return BodyFill.run(player, request); });
            case "write" -> bodyAction("write", sequence, player -> { requireFree(); return BodySign.run(player, request); });
            case "hatch" -> bodyAction("hatch", sequence, player -> { requireFree(); return BodyHatch.run(player, request); });
            case "furnish" -> bodyAction("furnish", sequence, player -> { requireFree(); return BodyFixture.run(player, request); });
            case "goto" -> hub.walks().handle(this, request, sequence);
            case "cancel_route" -> {
                hub.walks().stop(bodyId, "cancel_route");
                cancelRoute("explicit");
                body.release(); expiryTick = -1;
                emit("route_cancelled", "fabric_start", Map.of("request_sequence",sequence,"route",routeStatus()));
            }
            case "release" -> {
                hub.walks().stop(bodyId, "release");
                cancelRoute("explicit_release");
                scheduled.clear(); body.release(); expiryTick = -1;
                emit("released", "fabric_start", Map.of("reason", "explicit", "request_sequence", sequence));
            }
            case "despawn" -> {
                hub.despawning(this);
                retireBody();
                readyState = "idle";
                emit("despawned", "fabric_start", Map.of("request_sequence", sequence));
            }
            default -> throw new IllegalArgumentException("unknown_admin_operation");
        }
    }

    /** How much it logs; {@code next}, unless null, changes that, and its bridge hears of it. */
    String logLevel(String next) {
        if (next != null) {
            logLevel = LogLevel.parse(next);
            emit("log_level_set", "fabric_start", Map.of("level", logLevel.wire()));
        }
        return logLevel.wire();
    }

    /** Changes its guard's settings and keeps them. @throws IllegalArgumentException on a bad value, before anything changes */
    void defend(Map<String, Object> changes) {
        hub.guard().policy(bodyId, hub.guard().policy(bodyId).with(changes));
        hub.defenseChanged(this, changes);
    }

    /** Writes knowledge/&lt;pack_id&gt;/ (one server tick); needs no body. */
    private void dumpKnowledge(JsonObject request, long sequence) {
        try {
            var root = KnowledgeDump.resolveRoot(request.get("dir").getAsString());
            var result = new LinkedHashMap<String, Object>(new KnowledgeDump(server, body == null ? null : body.player()).run(root));
            result.put("request_sequence", sequence);
            emit("knowledge_dumped", "fabric_start", result);
        } catch (Exception error) {
            emit("knowledge_failed", "fabric_start", Map.of("request_sequence", sequence, "reason",
                    String.valueOf(error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage())));
        }
    }

    /** The gather planner's answer ({@link GatherPlanOp}); needs no body. */
    private void gatherPlan(JsonObject request, long sequence) {
        GatherPlanOp.run(request, sequence, (type, data) -> emit(type, "fabric_start", data));
    }

    /** The hub's team book over the bridge ({@link TeamOps}); the tick is the server's. */
    private void teamOp(String op, JsonObject request, long sequence) {
        TeamOps.run(op, request, sequence, hub.teams(), server.getTickCount(),
                (type, data) -> emit(type, "fabric_start", data));
        // What a bot tells its team alone, its team mates among the bots hear.
        var spoken = op.equals("team_note") ? TeamOps.spoken(request) : null;
        if (spoken != null) hub.chat().teamSaid(spoken.team(), spoken.sender(), spoken.text());
    }

    /**
     * defense_set {floor_health?, threat_radius?, ally_radius?, base_radius?, enabled?} changes this body's guard settings;
     * defense_stop {} ends a defence in progress. Both reply {@code <op>_done {defense, request_sequence}} or
     * {@code <op>_failed {reason: bad_request, detail}}; a refused set changes nothing.
     */
    private void defenseOp(String op, JsonObject request, long sequence) {
        var guard = hub.guard();
        try {
            if (op.equals("defense_stop")) {
                guard.stop(bodyId, server.getTickCount());
            } else {
                var changes = new LinkedHashMap<String, Object>();
                for (var key : List.of("floor_health", "threat_radius", "ally_radius", "base_radius")) {
                    var value = request.get(key);
                    if (value == null || value.isJsonNull()) continue;
                    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
                        throw new IllegalArgumentException(key + " must be a number");
                    }
                    changes.put(key, value.getAsDouble());
                }
                var enabled = request.get("enabled");
                if (enabled != null && !enabled.isJsonNull()
                        && !(enabled.isJsonPrimitive() && enabled.getAsJsonPrimitive().isBoolean())) {
                    throw new IllegalArgumentException("enabled must be true or false");
                }
                defend(changes);
                if (enabled != null && !enabled.isJsonNull()) guard.enabled(bodyId, enabled.getAsBoolean());
            }
            var defense = new LinkedHashMap<>(guard.snapshot(bodyId));
            defense.put("enabled", guard.enabled(bodyId));
            emit(op + "_done", "fabric_start", Map.of("request_sequence", sequence, "defense", defense));
        } catch (IllegalArgumentException error) {
            emit(op + "_failed", "fabric_start", Map.of("request_sequence", sequence, "reason", "bad_request",
                    "detail", String.valueOf(error.getMessage())));
        }
    }

    static com.vulpine.mcb.core.world.Cell feet(ServerPlayer player) {
        var at = player.blockPosition();
        return new com.vulpine.mcb.core.world.Cell(at.getX(), at.getY(), at.getZ());
    }

    /** A box's blocks and containers in stage-file shape ({@link RegionDump}); needs no body. */
    private void regionDump(JsonObject request, long sequence) {
        RegionDump.run(server, request, sequence, (type, data) -> emit(type, "fabric_start", data));
    }

    /** Legal actions of the body (craft, furnace, equip, place, use); emits &lt;name&gt;_done or &lt;name&gt;_failed. */
    private void bodyAction(String name, long sequence, java.util.function.Function<ServerPlayer, Map<String, Object>> work) {
        try {
            if (!readyState.equals("ready") || body.player() == null) throw new BodyActions.Fail("body_not_ready");
            var data = new LinkedHashMap<String, Object>(work.apply(body.player()));
            data.put("request_sequence", sequence);
            data.put("inventory", body.observe().get("inventory"));
            emit(name + "_done", "fabric_start", data);
        } catch (RuntimeException error) {
            emitFailed(name, sequence, error);
        }
    }

    private void emitFailed(String name, long sequence, RuntimeException error) {
        var data = new LinkedHashMap<String, Object>();
        data.put("request_sequence", sequence);
        data.put("reason", error instanceof BodyActions.Fail || error instanceof BodyBuild.PlacedWrong
                ? error.getMessage() : "invalid_request:" + error.getClass().getSimpleName());
        if (error instanceof BodyBuild.PlacedWrong wrong) data.put("placed", wrong.placed);
        if (error instanceof BodyFill.Partly partly) data.putAll(partly.now);
        if (error instanceof BodyBuild.Unplaceable why) data.put("diagnosis", why.diagnosis);
        if (error instanceof BodyBuild.Occluded o) {
            data.put("blocker", List.of(o.blocker.getX(), o.blocker.getY(), o.blocker.getZ()));
            data.put("blocker_state", o.state);
        }
        if (body != null && body.player() != null) data.put("inventory", body.observe().get("inventory"));
        emit(name + "_failed", "fabric_start", data);
    }

    /** Where the other players stand that a step or two of this one could shove. */
    private static java.util.List<double[]> playersNear(ServerPlayer p) {
        var near = new java.util.ArrayList<double[]>();
        for (var other : p.level().players()) {
            if (other != p && other.isAlive() && !other.isSpectator() && other.distanceToSqr(p) < 16) near.add(new double[] {other.getX(), other.getY(), other.getZ()});
        }
        return near;
    }

    /** Only a running motor blocks body actions (a finished route does not). */
    private boolean routeActive() {
        return (routeMotor != null && routeMotor.active()) || (stepMotor != null && stepMotor.active())
                || (leapMotor != null && leapMotor.active()) || carried();
    }

    private void requireFree() {
        if (routeActive()) throw new BodyActions.Fail("route_active");
        if (breakTask != null || actionTask != null) throw new BodyActions.Fail("busy");
    }

    /** place_block may fire in motion during routeMotor (on_pass), never during edits or leaps. */
    private void requirePlaceFree() {
        if ((stepMotor != null && stepMotor.active()) || (leapMotor != null && leapMotor.active()) || carried())
            throw new BodyActions.Fail("route_active");
        if (breakTask != null || actionTask != null) throw new BodyActions.Fail("busy");
    }

    private void startAction(String name, long sequence, java.util.function.Function<ServerPlayer, BodyEntity.Task> starter) {
        try {
            if (!readyState.equals("ready") || body.player() == null) throw new BodyActions.Fail("body_not_ready");
            requireFree();
            actionTask = starter.apply(body.player());
        } catch (RuntimeException error) {
            emitFailed(name, sequence, error);
        }
    }

    /**
     * The body died with a task running (on its death, before Carpet removes the player): the task fails "died"
     * with its counters so far and what killed it (a fight's killed_by), so a lost fight says how it was lost.
     */
    private void actionDied(ServerPlayer player) {
        var task = actionTask;
        if (task == null) return;
        actionTask = null;
        if (actionControlled) { body.release(); expiryTick = -1; actionControlled = false; }
        task.stop(player);
        var data = new LinkedHashMap<String, Object>(task.failure(player));
        data.put("request_sequence", task.requestSequence());
        data.put("reason", "died");
        emit(task.name() + "_failed", "fabric_start", data);
    }

    /** Ticks attack_entity / eat: the task acts on the player each tick and reports done or a reason. */
    private void tickAction() {
        if (actionTask == null) return;
        var task = actionTask;
        var player = body == null ? null : body.player();
        if (player != null && player.isDeadOrDying()) { actionDied(player); return; }
        if (player == null || !player.isAlive() || !(readyState.equals("ready") || (task.teleports() && readyState.equals("settling")))) {
            actionTask = null;
            if (player != null) task.stop(player);
            emit(task.name() + "_failed", "fabric_start", Map.of("request_sequence", task.requestSequence(), "reason", "body_not_ready"));
            return;
        }
        String outcome = task.step(player);
        if (outcome == null) {
            int tick = server.getTickCount();
            var controls = task.controls(player, tick);
            if (controls != null) {
                body.controls(controls);
                expiryTick = tick + 2;
                actionControlled = true;
            } else if (actionControlled) {
                body.release(); expiryTick = -1; actionControlled = false;
            }
            return;
        }
        actionTask = null;
        if (actionControlled) { body.release(); expiryTick = -1; actionControlled = false; }
        // done or not: a shield still up after a won fight slowed every walk that followed to a crawl
        task.stop(player);
        var data = new LinkedHashMap<String, Object>();
        data.put("request_sequence", task.requestSequence());
        data.put("inventory", body.observe().get("inventory"));
        if (outcome.equals("done")) {
            data.putAll(task.result(player));
            emit(task.name() + "_done", "fabric_start", data);
        } else {
            data.putAll(task.failure(player));
            data.put("reason", outcome);
            emit(task.name() + "_failed", "fabric_start", data);
        }
    }

    private void startBreak(JsonObject request, long sequence) {
        try {
            if (!readyState.equals("ready") || body.player() == null) throw new BodyActions.Fail("body_not_ready");
            requireFree();
            breakTask = BreakTask.start(body.player(), request, sequence);
        } catch (RuntimeException error) {
            emitFailed("break_block", sequence, error);
        }
    }

    private void tickBreak() {
        if (breakTask == null) return;
        var task = breakTask;
        var player = body == null ? null : body.player();
        if (player == null || !player.isAlive() || !readyState.equals("ready")) {
            breakTask = null;
            if (body != null) body.release();
            expiryTick = -1;
            emit("break_block_failed", "fabric_start", Map.of("request_sequence", task.requestSequence, "reason", "body_not_ready"));
            return;
        }
        // Its controls would override treadWater every tick (no jump): run 20261116T134201634342Z
        // stood in a flooded pit mining until it drowned. Give up the dig; treadWater surfaces.
        String outcome = player.isUnderWater() && drowning(player, new RouteGeometry(localReader(player)))
                ? "drowning" : task.step(player);
        int tick = server.getTickCount();
        if (outcome == null) {
            // An entity on every ray: hold the attack so the mob or player in the way is never struck.
            body.controls(new Controls("native-break", tick, tick, tick + 2, 2, 0, 0, 0, 0, false, false, false,
                    task.clear, false, false, false, player.getInventory().getSelectedSlot()));
            expiryTick = tick + 2;
            return;
        }
        if (outcome.equals("done") && LeakPlug.shouldWatch(player.isCreative(), task.original)) {
            // A fluid beside the cell may arrive within a few ticks (water: 5): hold the report for it.
            if (LeakPlug.leaks(player, task.pos)) outcome = plugBreak(player, task);
            else if (task.settle < LeakPlug.SETTLE && !LeakPlug.fluidAt(player, task.pos) && LeakPlug.fluidBeside(player, task.pos)) {
                task.settle++;
                body.release(); expiryTick = -1;
                return;
            }
            if (outcome.equals("done")) watchLeak(task.pos, tick);
        }
        breakTask = null;
        body.release();
        expiryTick = -1;
        var data = new LinkedHashMap<String, Object>();
        data.put("request_sequence", task.requestSequence);
        data.put("pos", task.posList());
        data.put("inventory", body.observe().get("inventory"));
        if (outcome.equals("done")) {
            data.put("broken", BodyBuild.render(task.original));
            data.put("ticks", task.ticks);
            emit("break_block_done", "fabric_start", data);
        } else {
            data.put("reason", outcome);
            // The leak-plug reflex refilled the cell: say with what, so the caller's map holds the block.
            var plugged = player.level().getBlockState(task.pos);
            if ((outcome.equals("water") || outcome.equals("lava")) && !plugged.isAir() && plugged.getFluidState().isEmpty()) {
                data.put("plugged", BodyBuild.render(plugged));
                data.put("collision_boxes", PolicySensor.collisionBoxes(player.level(), task.pos));
            }
            emit("break_block_failed", "fabric_start", data);
        }
    }

    /** Cells just broken -> the tick their watch ends; StepMotor cells already seen this step. */
    private final Map<net.minecraft.core.BlockPos, Integer> leakWatch = new LinkedHashMap<>();
    private final Set<net.minecraft.core.BlockPos> leakSeen = new HashSet<>();
    private StepMotor leakStep;

    /** Blocks the plug must not spend (what the build still has to place), set by {@code plug_keep}. */
    private Map<String, Integer> plugKeep = Map.of();

    private void watchLeak(net.minecraft.core.BlockPos pos, int tick) { leakWatch.put(pos, tick + LeakPlug.WINDOW); }

    /** Plugs the cell of a finished break; the break reports the fluid as its failure reason. */
    private String plugBreak(ServerPlayer player, BreakTask task) {
        var result = LeakPlug.plug(player, task.pos, plugKeep);
        leakWatch.remove(task.pos);
        emit("leak_plugged", "fabric_start", result);
        return (String) result.get("fluid");
    }

    /** Plug reflex: a fluid in a cell broken within WINDOW ticks (any break: break_block or a step edit). */
    private void tickLeak() {
        if (body == null || body.player() == null || !body.player().isAlive() || !readyState.equals("ready")) return;
        var player = body.player();
        int tick = server.getTickCount();
        if (stepMotor != leakStep) { leakStep = stepMotor; leakSeen.clear(); }
        if (stepMotor != null) for (var cut : stepMotor.issuedBreaks()) {
            if (leakSeen.contains(cut)) continue;
            var state = player.level().getBlockState(cut);
            if (state.isAir() || !state.getFluidState().isEmpty()) { leakSeen.add(cut); watchLeak(cut, tick); }
        }
        if (leakWatch.isEmpty()) return;
        leakWatch.values().removeIf(end -> end < tick);
        var wet = new ArrayList<net.minecraft.core.BlockPos>();
        for (var pos : leakWatch.keySet()) if (LeakPlug.leaks(player, pos)) wet.add(pos);
        // Lava first.
        wet.sort(Comparator.comparing(pos -> LeakPlug.fluidName(player, pos).equals("lava") ? 0 : 1));
        for (var pos : wet) {
            leakWatch.remove(pos);
            var result = LeakPlug.plug(player, pos, plugKeep);
            emit("leak_plugged", "fabric_start", result);
            // The edit is not done: stop what is running so Python replans from the real position.
            if ((routeMotor != null && routeMotor.active()) || (stepMotor != null && stepMotor.active())
                    || (leapMotor != null && leapMotor.active()) || breakTask != null) {
                cancelRoute("leak_plugged"); body.release(); expiryTick = -1;
            }
        }
    }

    /**
     * Spawn a fresh body with a new identity. replace=true retires the current body first
     * (the controller has usually already moved to the next episode's identity).
     */
    void spawn(JsonObject request, long sequence, long receivedNanos) throws Exception {
        // A spawn opens a new identity, so its sequence may restart (a new controller process).
        if (sequence < 1) throw new IllegalArgumentException("sequence_must_be_positive");
        boolean replace = request.has("replace") && request.get("replace").getAsBoolean();
        if (body != null && !replace) throw new IllegalStateException("body_already_active");
        if (retired.size() + (body == null ? 0 : 1) >= MAX_RETIRED_BODIES)
            throw new IllegalStateException("restart_after_32_qualification_bodies");
        var nextAwareness = request.has("awareness")
                ? AwarenessConfig.parse(request.getAsJsonObject("awareness")) : AwarenessConfig.standard();
        var nextLogLevel = LogLevel.parse(request.has("log_level") ? text(request, "log_level") : null);
        var position = request.getAsJsonArray("position");
        var at = new Vec3(position.get(0).getAsDouble(), position.get(1).getAsDouble(), position.get(2).getAsDouble());
        if (!Double.isFinite(at.x) || !Double.isFinite(at.y) || !Double.isFinite(at.z))
            throw new IllegalArgumentException("invalid_position");
        float yaw = request.has("yaw") ? request.get("yaw").getAsFloat() : 0;
        float pitch = request.has("pitch") ? request.get("pitch").getAsFloat() : 0;
        // The controller may choose the name so it can tell the lab which player to score.
        String name = request.has("name") ? request.get("name").getAsString()
                : "Lab" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        if (!name.matches("[A-Za-z0-9_]{3,16}")) throw new IllegalArgumentException("invalid_name");
        boolean keepState = BodyReset.parseKeepState(request);
        var candidate = new CarpetBodyAdapter(server, LiveWorlds.level(server, request.has("dimension") ? text(request, "dimension") : null), at, name, yaw, pitch);
        candidate.keepState(keepState);
        retireBody();
        // A retired body of this name that never saw its entity cannot tell it from the new
        // one; the name is the new body's now.
        retired.removeIf(previous -> previous.name().equals(name) && !previous.bound());
        leakWatch.clear();
        liveBody = null; jobOps.clear(); // a new identity is a new job body
        runId = text(request, "run_id"); episodeId = text(request, "episode_id"); bodyId = text(request, "body_id");
        lastRequestSequence = sequence; lastContactNanos = receivedNanos; actionIds.clear();
        resetAwareness(nextAwareness);
        stream = request.has("stream") && request.get("stream").getAsBoolean();
        logLevel = nextLogLevel;
        extendedObservation = request.has("extended_observation") && request.get("extended_observation").getAsBoolean();
        body = candidate;
        diedReported = false;
        readyState = "preparing";
        everReady = false;
        long started = System.nanoTime();
        boolean viaCommand = request.has("via_command") && request.get("via_command").getAsBoolean();
        int acknowledged = body.spawn(viaCommand);
        emit("spawn_requested", "fabric_start", Map.of("acknowledged", acknowledged,
                "request_sequence", sequence, "name", body.name(),
                "spawn_call_ms", (System.nanoTime() - started) / 1_000_000.0));
    }

    private void retireBody() {
        if (body != null) hub.jobs().bodyGone(bodyId);
        hub.walks().forget(bodyId); // a new identity starts with no navigator, claims or op walk
        cancelRoute("retired"); routeMotor = null; stepMotor = null; leapMotor = null; flight = null; tide = null;
        scheduled.clear(); expiryTick = -1;
        if (body != null) { body.retire(); retired.add(body); body = null; }
    }

    static void validateControls(Controls c) {
        if (c == null || c.action_id() == null || !c.action_id().matches("[A-Za-z0-9_.:-]{1,80}")) {
            throw new IllegalArgumentException("action_id");
        }
        if (!Double.isFinite(c.forward()) || Math.abs(c.forward()) > 1
                || !Double.isFinite(c.strafe()) || Math.abs(c.strafe()) > 1
                || !Double.isFinite(c.yaw_delta()) || Math.abs(c.yaw_delta()) > 45
                || !Double.isFinite(c.pitch_delta()) || Math.abs(c.pitch_delta()) > 45
                || c.hotbar_slot() < 0 || c.hotbar_slot() > 8 || c.duration() < 1 || c.duration() > 5
                || c.expires_tick() != c.intended_apply_tick() + c.duration()
                || (c.mine() && c.attack_pulse()) || (c.use_hold() && c.use_pulse())
                || (c.sneak() && c.sprint())) throw new IllegalArgumentException("invalid_controls");
    }

    private static void validateTiming(Controls c, int tick) {
        if (tick != c.intended_apply_tick() || tick >= c.expires_tick()
                || c.observation_tick() >= tick || tick - c.observation_tick() > 5) {
            throw new IllegalArgumentException("stale_or_mistimed_action");
        }
    }

    void postTick() {
        if (body != null && !readyState.equals("spawn_timeout")) {
            String state = body.pollReady();
            if (state.equals("ready")) everReady = true;
            if (!state.equals(readyState)) {
                readyState = state;
                if (state.equals("ready") && body.player() != null) hub.appeared(this, LiveWorlds.name(body.player().level()), feet(body.player()));
                emit("body_state", "fabric_end", Map.of("state", state));
                if (!state.equals("ready")) { scheduled.clear(); body.release(); expiryTick = -1; }
            }
            if (!everReady && (state.equals("resolving_profile") || state.equals("settling")) && body.age() > 600) {
                body.retire(); readyState = "spawn_timeout";
                emit("infrastructure_failure", "fabric_end", Map.of("reason", "spawn_timeout"));
            }
        }
        // A body that dies takes the recording with it: say so now, not when the driver times out.
        if (recorder != null && (body == null || body.player() == null || !body.player().isAlive())) {
            recorder = null;
            emit("move_record_failed", "fabric_start", Map.of("request_sequence", recorderSequence, "reason", "body_died"));
        }
        if (recorder != null) {
            recorder.sample(body.player(), body.held());
            if (recorder.finished()) {
                try { finishRecording(); } catch (java.io.IOException | RuntimeException error) {
                    emit("move_record_failed", "fabric_start", Map.of("request_sequence", recorderSequence, "reason", String.valueOf(error.getMessage())));
                }
            }
        }
        updatePolicySnapshot();
        publishSnapshot();
    }

    /** Publishes both /policy and /state snapshots (used before binding a newly spawned engine). */
    void publishState() {
        updatePolicySnapshot();
        publishSnapshot();
    }

    private void publishSnapshot() {
        snapshot = statusSnapshot(launchId, runId, episodeId, bodyId, server.getTickCount(), readyState,
                body == null ? Map.of() : body.observe(), received,
                policySnapshot.getOrDefault("visible_entities", List.of()), awarenessState(), routeStatus(),
                stepMotor == null ? Map.of("state", "idle") : stepMotor.status(),
                leapMotor == null ? Map.of("state", "idle") : leapMotor.status());
        var withDefense = new LinkedHashMap<>(snapshot);
        withDefense.put("flight_follower", flight == null ? Map.of("state", "idle") : flight.status());
        withDefense.put("tide_follower", tide == null ? Map.of("state", "idle") : tide.status());
        withDefense.put("defense", hub.guard().snapshot(bodyId)); // the guard's state, beside the followers'
        // not Map.copyOf: an idle guard reports "defending": null, which /state serves as JSON null
        snapshot = java.util.Collections.unmodifiableMap(withDefense);
    }

    static boolean snapshotReady(Map<?, ?> map) {
        return map != null && !map.isEmpty() && !Map.of("state", "idle").equals(map);
    }

    static Map<String, Object> statusSnapshot(
            String launchId, String runId, String episodeId, String bodyId, int tick, String state,
            Map<String, Object> body, long received, Object visibleEntities, Map<String, Object> awareness,
            Map<String, Object> routeFollower, Map<String, Object> stepFollower,
            Map<String, Object> leapFollower) {
        var status = new LinkedHashMap<String, Object>(Map.of("schema_version", 1, "launch_id", launchId,
                "run_id", runId, "episode_id", episodeId, "body_id", bodyId,
                "tick", tick, "state", state, "body", body, "requests_received", received));
        status.put("visible_entities", visibleEntities); // small: lets Python skip /policy
        status.put("awareness", awareness);
        status.put("route_follower", routeFollower);
        status.put("step_follower", stepFollower);
        status.put("leap_follower", leapFollower);
        return Map.copyOf(status);
    }

    private boolean streaming() {
        return stream && body != null && body.player() != null && readyState.equals("ready");
    }

    private void resetAwareness(AwarenessConfig next) {
        awareness=next; sensorTick=-100; policySnapshot=Map.of();
    }

    /**
     * The body's awareness as /state serves it. sample_tick is the tick of the last streamed snapshot: the
     * client waits for it to pass the tick it started streaming at before reading a sampled stream.
     */
    private Map<String,Object> awarenessState() {
        return Map.of("config",awareness.payload(),"revision",episodeId,"sample_tick",sensorTick);
    }

    private void updatePolicySnapshot() {
        var filtered=new LinkedHashMap<String,Object>();
        boolean streaming=streaming();
        if(body!=null && body.player()!=null) {
            var observed=body.observe();
            for(String key:List.of("position","velocity","yaw","pitch","on_ground","health","food","time_of_day",
                    "mode","pose","alive","sprinting","inventory","ray","block_reach","entity_reach","attack_strength"))
                filtered.put(key,observed.get(key));
            // Development bodies also report survival state. Qualified course bodies keep
            // their frozen observation contract.
            if(extendedObservation) {
                var player=body.player();
                // potion, absorption and fire state; the frozen course contract above does not carry them
                for(String key:List.of("effects","absorption","saturation","fire_ticks"))
                    filtered.put(key,observed.get(key));
                filtered.put("survival",Map.of("eye_height",player.getEyeHeight(),
                        "air",player.getAirSupply(),"max_air",player.getMaxAirSupply(),
                        "in_water",player.isInWater(),"eye_in_water",player.isUnderWater(),
                        "on_climbable",player.onClimbable()));
            }
            if(streaming) sensorTick=server.getTickCount();
        }
        var resources=Map.of("average_mspt",server.getAverageTickTimeNanos()/1_000_000.0,
                "smoothed_mspt",server.getCurrentSmoothedTickTime());
        // Build locally and publish once: the HTTP thread reads policySnapshot at any
        // moment, and a partly built one (no *_follower fields) aborted natural run
        // 20261029T135915643474Z R2 and R5 with "lost its accepted identity".
        Map<String,Object> observation=Map.ofEntries(Map.entry("schema_version",1),Map.entry("launch_id",launchId),
                Map.entry("run_id",runId),Map.entry("episode_id",episodeId),Map.entry("body_id",bodyId),
                Map.entry("tick",server.getTickCount()),Map.entry("state",readyState),
                Map.entry("body",Map.copyOf(filtered)),Map.entry("awareness",awarenessState()),
                Map.entry("visible_entities",streaming?PolicySensor.entities(body.player(),awareness):List.of()),
                Map.entry("resources",resources));
        if (extendedObservation) {
            var routed = new LinkedHashMap<String,Object>(observation);
            routed.put("route_follower",routeStatus());
            routed.put("step_follower",stepMotor==null?Map.of("state","idle"):stepMotor.status());
            routed.put("leap_follower",leapMotor==null?Map.of("state","idle"):leapMotor.status());
            observation=Map.copyOf(routed);
        }
        policySnapshot=observation;
        // The sample is the per-tick bulk of a run's log; a live level never builds it: the level changes
        // what is logged, never what the body senses.
        if(streaming && logLevel.keeps("policy_sample")) emit("policy_sample","fabric_end_observation",observation);
    }

    /** An interaction packet or result of this body's player. */
    void interaction(String type, Supplier<Map<String, Object>> data) {
        emit(type, "server_interaction", data.get());
    }

    @Override public void close() {
        if (body != null) body.retire();
        retired.forEach(CarpetBodyAdapter::retire);
    }
}
