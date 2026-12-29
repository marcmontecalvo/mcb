package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Body;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** One body's agenda ({@link BodyAgenda}); kept by {@link HubAgendas}, driven by the hub's tick and the route's breaks. */
final class HubAgenda implements BodyAgenda {
    private static final Comparator<Ticket> ORDER = Comparator
        .comparingInt((Ticket t) -> t.request.urgency().ordinal())
        .thenComparingLong(t -> t.request.deadline())
        .thenComparingLong(t -> t.seq);

    private final HubAgendas owner;
    private final String bodyId;
    private final Body view;
    private final List<Ticket> pending = new ArrayList<>();
    private Body plain;
    private Route route = Route.NONE;
    private Ticket current;
    private Task task;
    private long seq;
    /** The last tick the route was at a break (or free), for {@value BodyAgenda#STARVED}. */
    private long lastBreak;
    private long absenceStart;
    private Pause absencePause = Pause.BUSY;
    private boolean letGoDone;
    /** The current stop started in this tick's start phase, so its task is ticked in the same tick. */
    private boolean runNow;
    private boolean gone;
    /** Who holds the body outside the agenda (the guard, until slice 4 makes it a stop), or null: no stop starts meanwhile. */
    private String heldBy;

    HubAgenda(HubAgendas owner, Body body) {
        this.owner = owner;
        this.bodyId = body.id();
        this.plain = body;
        this.lastBreak = owner.now();
        this.view = new GuardedBody(() -> plain, () -> current, this::conflict);
    }

    @Override public String bodyId() { return bodyId; }

    Body view() { return view; }

    Body plain() { return plain; }

    boolean gone() { return gone; }

    // ---- posting and reading ------------------------------------------------------------------------------------

    @Override
    public StopTicket post(StopRequest request) {
        Ticket same = find(request);
        if (same != null) {
            same.raise(request);
            return same;
        }
        Ticket t = new Ticket(owner.nextId(), request, seq++, owner.now());
        event(REQUESTED, t, Map.of());
        if (gone) {
            decline(t, "body_gone");
        } else if (request.urgency() == Urgency.NOW && !guarded()) {
            decline(t, "unguarded");
        } else {
            pending.add(t);
        }
        return t;
    }

    private Ticket find(StopRequest request) {
        if (current != null && same(current, request)) return current;
        for (Ticket t : pending) if (same(t, request)) return t;
        return null;
    }

    private static boolean same(Ticket t, StopRequest r) {
        return t.request.kind().equals(r.kind()) && t.request.key().equals(r.key());
    }

    @Override public Optional<StopTicket> current() { return Optional.ofNullable(current); }

    @Override
    public List<StopTicket> pending() {
        return List.copyOf(sorted());
    }

    private List<Ticket> sorted() {
        List<Ticket> list = new ArrayList<>(pending);
        list.sort(ORDER);
        return list;
    }

    @Override
    public Map<String, Object> snapshot() {
        long now = owner.now();
        Map<String, Object> out = new LinkedHashMap<>();
        if (current != null) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("kind", current.request.kind());
            c.put("key", current.request.key());
            c.put("from", current.request.from());
            c.put("ticks", now - current.startedAt);
            out.put("current", c);
        }
        List<Map<String, Object>> waiting = new ArrayList<>();
        for (Ticket t : sorted()) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("kind", t.request.kind());
            p.put("urgency", t.request.urgency().name());
            p.put("waited", now - t.postedAt);
            waiting.add(p);
        }
        out.put("pending", waiting);
        return out;
    }

    // ---- the route's side ---------------------------------------------------------------------------------------

    void bind(Route next) {
        route = next;
        if (current != null) guard("yieldBody", () -> next.yieldBody(current));
    }

    /**
     * Something outside the agenda takes the body ({@code guard}): the stop that has it ends {@code preempted:<by>} as a
     * NOW stop would end it, its partner told why, and no stop starts until {@link #release}. The route is not given the
     * body back: whoever took it hands it to the job itself.
     */
    void hold(String by) {
        heldBy = by;
        Ticket old = current;
        if (old == null) return;
        Task oldTask = task;
        String why = "preempted:" + by;
        current = null;
        task = null;
        old.end(StopTicket.State.FAILED, why, owner.now());
        event(PREEMPTED, old, Map.of("by", by));
        event(ENDED, old, endedData(old));
        if (oldTask != null) oldTask.cancel(why);
    }

    /** The body is back with its job: stops start again at its next pause. */
    void release() {
        heldBy = null;
    }

    boolean held() {
        return heldBy != null;
    }

    @Override
    public boolean atBreak(Pause pause, long tick) {
        lastBreak = tick;
        if (gone || heldBy != null) return false;
        if (current != null) return true;
        Ticket next = admitted(pause);
        if (next == null) return false;
        begin(next, pause, tick, true, false);
        return true;
    }

    @Override
    public void endRoute(String reason, String from) {
        for (Ticket t : sorted()) {
            pending.remove(t);
            t.end(StopTicket.State.CANCELLED, "cancelled", owner.now());
            event(ENDED, t, endedData(t));
        }
        event("stop_route_ended", null, Map.of("from", from, "reason", reason));
        guard("end", () -> route.end(reason));
    }

    // ---- the hub's tick -----------------------------------------------------------------------------------------

    void tick(long tick) {
        expire(tick);
        if (heldBy == null && !route.declaresBreaks()) {
            Pause pause = pause();
            if (pause != Pause.BUSY) lastBreak = tick;
        }
        starve(tick);
        startPhase(tick);
        runPhase(tick);
    }

    private void expire(long tick) {
        for (Ticket t : sorted()) {
            if (tick <= t.request.deadline()) continue;
            pending.remove(t);
            t.end(StopTicket.State.EXPIRED, "deadline", tick);
            event(ENDED, t, endedData(t));
        }
    }

    private void starve(long tick) {
        for (Ticket t : pending) {
            if (t.starved || t.request.urgency() != Urgency.AT_BREAK) continue;
            if (tick - Math.max(t.postedAt, lastBreak) < STARVED_TICKS) continue;
            t.starved = true;
            event(STARVED, t, Map.of("waited", tick - t.postedAt));
        }
    }

    private void startPhase(long tick) {
        if (heldBy != null) return;
        for (Ticket t : sorted()) {
            if (t.request.urgency() == Urgency.NOW && !guarded()) {
                pending.remove(t);
                decline(t, "unguarded");
            }
        }
        if (current != null) {
            if (!letGoDone && tick - absenceStart > SHORT_TICKS) letGo(current);
            Ticket urgent = first(Urgency.NOW);
            if (urgent != null && current.request.urgency() != Urgency.NOW && !plain.aloft()) preempt(urgent, tick);
            return;
        }
        if (plain.aloft()) return; // it lands first
        Pause pause = route.declaresBreaks() ? Pause.BUSY : pause();
        Ticket next = route.declaresBreaks() ? first(Urgency.NOW) : admitted(pause);
        if (next != null && heldBy == null && !gone) begin(next, pause, tick, true, true);
    }

    private void runPhase(long tick) {
        Ticket t = current;
        if (t != null && task != null && (runNow || t.startedAt < tick)) {
            Task.Status s;
            String why = "";
            try {
                s = task.tick(tick);
                if (s == Task.Status.FAILED) why = task.reason().isEmpty() ? "failed" : task.reason();
            } catch (RuntimeException e) {
                s = Task.Status.FAILED;
                why = "error:" + e;
            }
            if (s == Task.Status.DONE) finish(t, StopTicket.State.DONE, "");
            else if (s == Task.Status.FAILED) finish(t, StopTicket.State.FAILED, why);
        }
        runNow = false;
    }

    // ---- starting and ending stops ------------------------------------------------------------------------------

    private Ticket first(Urgency urgency) {
        for (Ticket t : sorted()) if (t.request.urgency() == urgency) return t;
        return null;
    }

    private Ticket admitted(Pause pause) {
        for (Ticket t : sorted()) {
            if (pause.admits(t.request.urgency()) && !(t.request.urgency() == Urgency.NOW && !guarded())) return t;
        }
        return null;
    }

    /**
     * @param fresh  the route is giving up the body (not a chained stop or a preemption inside one absence)
     * @param ticked its task is ticked in this very tick: only for a stop started in the agenda's own start phase
     */
    private void begin(Ticket t, Pause pause, long tick, boolean fresh, boolean ticked) {
        pending.remove(t);
        if (fresh) {
            absenceStart = tick;
            absencePause = pause;
            letGoDone = false;
        }
        current = t;
        runNow = ticked;
        t.state = StopTicket.State.RUNNING;
        t.startedAt = tick;
        event(STARTED, t, Map.of());
        if (fresh) {
            guard("yieldBody", () -> route.yieldBody(t));
            if (plain.busy()) plain.cancel();
        }
        if (!t.request.isShort() && !letGoDone) letGo(t);
        try {
            task = t.request.work().start(plain, tick);
        } catch (RuntimeException e) {
            task = null;
            finish(t, StopTicket.State.FAILED, "error:" + e);
        }
    }

    private void letGo(Ticket t) {
        letGoDone = true;
        guard("letGo", () -> route.letGo("stop:" + t.request.kind()));
    }

    private void preempt(Ticket by, long tick) {
        Ticket old = current;
        Task oldTask = task;
        String why = "preempted:" + by.request.kind();
        current = null;
        task = null;
        old.end(StopTicket.State.FAILED, why, tick);
        event(PREEMPTED, old, Map.of("by", by.request.kind()));
        event(ENDED, old, endedData(old));
        if (oldTask != null) oldTask.cancel(why);
        begin(by, absencePause, tick, false, true);
    }

    /** The running stop is over: the next due one takes the body, or the route gets it back. */
    private void finish(Ticket t, StopTicket.State state, String reason) {
        long tick = owner.now();
        Task over = task;
        current = null;
        task = null;
        t.end(state, reason, tick);
        event(ENDED, t, endedData(t));
        if (over != null && state != StopTicket.State.DONE && state != StopTicket.State.FAILED) over.cancel(reason);
        chain(t);
    }

    private void chain(Ticket last) {
        if (gone || heldBy != null) return;
        Ticket next = admitted(absencePause);
        if (next != null) {
            begin(next, absencePause, owner.now(), false, false);
            return;
        }
        lastBreak = owner.now();
        guard("rejoin", () -> route.rejoin(last));
    }

    void cancel(Ticket t) {
        if (t.state.terminal()) return;
        if (t.state == StopTicket.State.PENDING) {
            pending.remove(t);
            t.end(StopTicket.State.CANCELLED, "cancelled", owner.now());
            event(ENDED, t, endedData(t));
            return;
        }
        finish(t, StopTicket.State.CANCELLED, "cancelled");
    }

    private void decline(Ticket t, String why) {
        t.end(StopTicket.State.DECLINED, why, owner.now());
        event(DECLINED, t, Map.of("reason", why));
    }

    // ---- the body changes under it ------------------------------------------------------------------------------

    /** The same body id came back with a new body (a respawn): what ran on the old one ends, the route stays. */
    void replace(Body body) {
        if (body == plain && !gone) return;
        gone = false;
        if (current != null) {
            Ticket old = current;
            Task oldTask = task;
            current = null;
            task = null;
            if (oldTask != null) oldTask.cancel("body_replaced");
            plain = body;
            old.end(StopTicket.State.FAILED, "body_replaced", owner.now());
            event(ENDED, old, endedData(old));
            chain(old);
        } else {
            plain = body;
        }
    }

    /** The body left: its stops end, its route is not given a body back. */
    void close() {
        gone = true;
        Ticket old = current;
        Task oldTask = task;
        current = null;
        task = null;
        if (old != null) {
            old.end(StopTicket.State.FAILED, "body_gone", owner.now());
            event(ENDED, old, endedData(old));
            if (oldTask != null) oldTask.cancel("body_gone");
        }
        for (Ticket t : sorted()) {
            pending.remove(t);
            decline(t, "body_gone");
        }
    }

    // ---- events ------------------------------------------------------------------------------------------------

    private void conflict(StopTicket stop, String action) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("body", bodyId);
        data.put("kind", stop.request().kind());
        data.put("key", stop.request().key());
        data.put("action", action);
        owner.emit(bodyId, CONFLICT, data);
    }

    private Map<String, Object> endedData(Ticket t) {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("status", t.state.name());
        extra.put("reason", t.reason);
        extra.put("ticks", t.startedAt < 0 ? 0L : t.endedAt - t.startedAt);
        extra.put("shortTicks", SHORT_TICKS);
        return extra;
    }

    private void event(String type, Ticket t, Map<String, Object> extra) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("body", bodyId);
        if (t != null) {
            data.put("kind", t.request.kind());
            data.put("key", t.request.key());
            data.put("from", t.request.from());
            data.put("urgency", t.request.urgency().name());
        }
        data.putAll(extra);
        owner.emit(bodyId, type, data);
    }

    /** A route's own code throwing is the job's fault: the hub ends the job loudly and the agenda goes on. */
    private void guard(String where, Runnable call) {
        owner.routeCall(bodyId, "route." + where, call);
    }

    /** The route's pause, read through {@link #guard}: a route that throws is BUSY while its job is ended. */
    private Pause pause() {
        Pause[] out = {Pause.BUSY};
        guard("pause", () -> out[0] = route.pause());
        return out[0] == null ? Pause.BUSY : out[0];
    }

    /** Whether the route keeps its own body safe, read through {@link #guard}: a route that throws counts as guarded. */
    private boolean guarded() {
        boolean[] out = {true};
        guard("guarded", () -> out[0] = route.guarded());
        return out[0];
    }

    // ---- the ticket -------------------------------------------------------------------------------------------

    private final class Ticket implements StopTicket {
        private final String id;
        private final long seq;
        private final long postedAt;
        private StopRequest request;
        private State state = State.PENDING;
        private String reason = "";
        private long startedAt = -1;
        private long endedAt = -1;
        private boolean starved;

        Ticket(String id, StopRequest request, long seq, long postedAt) {
            this.id = id;
            this.request = request;
            this.seq = seq;
            this.postedAt = postedAt;
        }

        void end(State to, String why, long tick) {
            state = to;
            reason = why;
            endedAt = tick;
        }

        void raise(StopRequest again) {
            if (state.terminal()) return;
            request = new StopRequest(request.kind(), request.key(), request.from(), request.urgency().max(again.urgency()),
                Math.min(request.deadline(), again.deadline()), request.expectTicks(), request.work());
        }

        @Override public String id() { return id; }
        @Override public String bodyId() { return bodyId; }
        @Override public StopRequest request() { return request; }
        @Override public State state() { return state; }
        @Override public String reason() { return reason; }
        @Override public long startedAt() { return startedAt; }
        @Override public long endedAt() { return endedAt; }
        @Override public void cancel() { HubAgenda.this.cancel(this); }

        @Override
        public void escalate(Urgency urgency) {
            raise(new StopRequest(request.kind(), request.key(), request.from(), urgency, request.deadline(),
                request.expectTicks(), request.work()));
        }
    }
}
