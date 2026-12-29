package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.nav.GoToAction;
import com.vulpine.mcb.core.nav.NavPorts;
import com.vulpine.mcb.core.nav.NavTerrain;
import com.vulpine.mcb.core.nav.Navigator;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Each body's navigator (mcb-core/nav/API.md), hosted on the server thread: the walks of job bodies
 * ({@link LiveBody#goTo}) and of the {@code goto} op (docs/BODY_ACTION_OPS.md). {@link BodyHub#preTick} ticks every
 * navigator after the jobs and before the bodies' tails, so an order given this tick is stepped by the motors in the
 * same tick; block changes reach a navigator from a {@link WorldWatch} box kept around its body.
 * Holds no walk decisions: those are nav's. One driver per body: while an op walk runs, the bridge's own motor ops
 * are refused (BodyRuntime.admit), and an op walk is refused while a bridge op drives (BodyRuntime.driver).
 */
final class Walks implements AutoCloseable {
    private static final Gson GSON = new Gson();
    private static final java.lang.reflect.Type JSON_MAP = new com.google.gson.reflect.TypeToken<Map<String, Object>>() { }.getType();
    /** The watched box around a body: the planner's search reaches about this far, so a change outside cannot matter. */
    private static final int WATCH_XZ = 48, WATCH_Y = 24;
    /** The box follows the body once it has moved this far, keeping at least 32 blocks of margin on every side. */
    private static final int RECENTRE = 16;

    private final BodyHub hub;
    /** The jobs' claim table: a standing spot one body walks to is never another's, whether a job or a goto sent it. */
    private final ClaimTable claims;
    /** By body id, so bodies tick in a fixed order. */
    private final Map<String, Walker> walkers = new TreeMap<>();
    private final Flights flights = new Flights();
    private BlockTable blocks;

    Walks(BodyHub hub, ClaimTable claims) {
        this.hub = hub;
        this.claims = claims;
    }

    /** One body's navigator and what it walks for. */
    private final class Walker implements NavTerrain {
        final BodyRuntime runtime;
        /** Not final: the motors read its rules, so they are built before it (a final field could not be read there). */
        Navigator navigator;
        private ServerLevel level;
        private LiveWorld world;
        private WorldWatch.Subscription watch;
        private Cell watchCentre;
        /** The goto op's request sequence while an op walk runs; null for a job walk or none. */
        Long opSequence;
        GoToAction action;
        /** Why the host stopped the walk (cancel_route, release, body_not_ready, ...), for the op's reply. */
        String stopWhy;

        Walker(BodyRuntime runtime) {
            this.runtime = runtime;
            var sense = new LiveSense(runtime, hub::bodyIdOf);
            var motors = new LiveMotors(runtime, this, () -> navigator.rules().keepShut());
            var ports = new NavPorts(motors, sense, this, sense,
                    () -> System.nanoTime() + BodyRuntime.PLAN_SLICE_NANOS, claims,
                    (name, fields) -> hub.emit(runtime, name, "fabric_start", BodyRuntime.eventData(fields)),
                    new LiveMeals(runtime), new LiveDefense(runtime));
            this.navigator = new Navigator(runtime.bodyId(), ports);
            follow();
        }

        /** What a running job other than the body's own owns where the body is now: an op walk leaves it alone, live. */
        boolean ownedByOther(Cell cell) {
            return level != null && hub.jobs().ownedByOther(runtime.bodyId(), LiveWorlds.name(level), cell);
        }

        /** The body's level, and the watched box re-centred on it once it has moved {@link #RECENTRE} blocks. */
        void follow() {
            var p = runtime.player();
            if (p == null) return;
            var at = (ServerLevel) p.level();
            if (at != level) {
                level = at;
                world = new LiveWorld(at);
                watchCentre = null;
            }
            var here = new Cell(p.getBlockX(), p.getBlockY(), p.getBlockZ());
            if (watchCentre != null && Math.abs(here.x() - watchCentre.x()) < RECENTRE
                    && Math.abs(here.y() - watchCentre.y()) < RECENTRE && Math.abs(here.z() - watchCentre.z()) < RECENTRE) return;
            unwatch();
            watchCentre = here;
            watch = WorldWatch.watch(level, new Box(
                    new Cell(here.x() - WATCH_XZ, here.y() - WATCH_Y, here.z() - WATCH_XZ),
                    new Cell(here.x() + WATCH_XZ, here.y() + WATCH_Y, here.z() + WATCH_XZ)), navigator);
        }

        void unwatch() {
            if (watch != null) watch.close();
            watch = null;
        }

        @Override public WorldView world() { return world; }
        @Override public BlockShapes shapes() { return LiveShapes.INSTANCE; }
        @Override public BlockTable blocks() { return table(); }

        @Override public int top(int x, int z) { return LiveFlight.sky(level).top(x, z); }

        @Override
        public boolean waterBoils() {
            var p = runtime.player();
            return p != null && p.level().environmentAttributes()
                    .getValue(net.minecraft.world.attribute.EnvironmentAttributes.WATER_EVAPORATES, p.blockPosition());
        }
    }

    /** The knowledge pack's block table, built once per server from the live registries. */
    BlockTable table() {
        if (blocks == null) blocks = KnowledgeDump.blockTable(hub.server());
        return blocks;
    }

    private Walker walker(BodyRuntime runtime) {
        var w = walkers.get(runtime.bodyId());
        if (w != null && w.runtime == runtime) return w;
        if (w != null) forget(runtime.bodyId());
        w = new Walker(runtime);
        walkers.put(runtime.bodyId(), w);
        return w;
    }

    /** A creative body's flight to this goal, if it can fly there; walks and flights never run at once. */
    Action fly(BodyRuntime runtime, Goal goal) {
        stop(runtime.bodyId(), "replaced");
        return flights.fly(runtime, goal);
    }

    /** A job body's walk: the navigator's own action, which settles when the walk ends. A body that flew comes down for it. */
    GoToAction goTo(BodyRuntime runtime, Goal goal, WalkRules rules) {
        flights.cancel(runtime.bodyId(), "replaced");
        Flights.land(runtime.player());
        return start(walker(runtime), goal, rules, null);
    }

    /**
     * The goto op. A bad request, a body not ready or a body another driver holds is refused at once with
     * {@code goto_failed}; otherwise {@code goto_started} now and {@code goto_done} / {@code goto_failed} when the walk
     * ends. A new goto replaces the running one, which replies {@code goto_failed} cancelled.
     */
    void handle(BodyRuntime runtime, JsonObject request, long sequence) {
        Map<String, Object> raw = GSON.fromJson(request, JSON_MAP);
        GotoRequest parsed;
        try {
            parsed = GotoRequest.parse(raw);
        } catch (IllegalArgumentException bad) {
            String field = String.valueOf(bad.getMessage()).replaceFirst("^bad_request: ", "");
            refuse(runtime, sequence, "bad_request", field);
            return;
        }
        if (!runtime.ready()) {
            refuse(runtime, sequence, "body_not_ready", "");
            return;
        }
        String driver = runtime.driver();
        if (!driver.isEmpty()) {
            refuse(runtime, sequence, "body_busy", driver);
            return;
        }
        var data = new LinkedHashMap<String, Object>();
        data.put("request_sequence", sequence);
        data.put("goal", raw.get("goal"));
        hub.emit(runtime, "goto_started", "fabric_start", BodyRuntime.eventData(data));
        var w = walker(runtime);
        start(w, parsed.goal(), parsed.rules().withOthers(cell -> w.ownedByOther(cell)), sequence);
    }

    private void refuse(BodyRuntime runtime, long sequence, String reason, String detail) {
        hub.emit(runtime, "goto_failed", "fabric_start", BodyRuntime.eventData(GotoReply.refused(sequence, reason, detail)));
    }

    /** Ends the walk running (an op walk replies replaced), then starts this one under its rules. */
    private GoToAction start(Walker w, Goal goal, WalkRules rules, Long sequence) {
        end(w, "replaced");
        w.action = w.navigator.goTo(goal, rules);
        w.opSequence = sequence;
        return w.action;
    }

    /** Sends a job body's running walk to another place (Navigator.redirect). */
    boolean redirect(String bodyId, Goal.Near goal) {
        var w = walkers.get(bodyId);
        return w != null && w.opSequence == null && w.navigator.redirect(goal);
    }

    /** The stand this body's running walk (job or goto) heads for; empty when it has none. */
    java.util.Optional<Cell> stance(String bodyId) {
        var w = walkers.get(bodyId);
        return w == null ? java.util.Optional.empty() : w.navigator.stance();
    }

    /** The block this body's running walk is for; empty when it has none. */
    java.util.Optional<Cell> workBlock(String bodyId) {
        var w = walkers.get(bodyId);
        return w == null ? java.util.Optional.empty() : w.navigator.workBlock();
    }

    /** An op walk is running on this body: the bridge's motor ops are refused until it ends. */
    boolean driving(String bodyId) {
        var w = walkers.get(bodyId);
        return w != null && w.opSequence != null && w.navigator.busy();
    }

    /** Stops this body's walk, job or op; nothing if it has none. */
    void stop(String bodyId, String why) {
        flights.cancel(bodyId, why);
        var w = walkers.get(bodyId);
        if (w != null) end(w, why);
    }

    private void end(Walker w, String why) {
        if (!w.navigator.busy()) return;
        w.stopWhy = why;
        w.navigator.cancel(); // settles the action now, cancelled, and stops the motor
        reply(w);
    }

    /** The body is retired or gone: its walk ends and its navigator, claims and watch go with it. */
    void forget(String bodyId) {
        flights.cancel(bodyId, "retired");
        var w = walkers.remove(bodyId);
        if (w == null) return;
        end(w, "retired");
        w.unwatch();
    }

    void tick(long tick) {
        flights.tick();
        for (var w : new ArrayList<>(walkers.values())) {
            if (!w.runtime.ready()) {
                end(w, "body_not_ready");
                continue;
            }
            w.follow();
            w.navigator.tick(tick);
            reply(w);
        }
    }

    /** An op walk that has settled gets its reply, once; a job walk's action is the job's to read. */
    private void reply(Walker w) {
        if (w.opSequence == null || w.action == null || w.action.status() == Action.Status.RUNNING) {
            w.stopWhy = null;
            return;
        }
        var outcome = w.action.outcome();
        var data = new LinkedHashMap<>(GotoReply.finished(w.opSequence, outcome));
        if (w.stopWhy != null && !outcome.arrived()) data.put("detail", w.stopWhy + ": " + outcome.text());
        hub.emit(w.runtime, GotoReply.type(outcome), "fabric_start", BodyRuntime.eventData(data));
        w.opSequence = null;
        w.stopWhy = null;
    }

    @Override
    public void close() {
        flights.cancelAll("closed");
        for (var w : walkers.values()) w.unwatch();
        walkers.clear();
    }
}
