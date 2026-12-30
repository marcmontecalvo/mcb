package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Chores;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.StopRequest;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.job.Urgency;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A body with nothing to do looks after what is near it ({@link Chores}), as a player does between two jobs. The guard runs
 * this for a body it has nothing to defend from and that is not in bed; an order, a threat or a stop ends the chore at once.
 */
final class Handyman {
    /** A body in no job starts once it has had nothing to do this long. */
    static final long IDLE_TICKS = 200;
    /** Between two looks for something to do. */
    static final long LOOK_TICKS = 20;
    /** Told to stop: no chore for this long. */
    static final long STOPPED_TICKS = 12_000;

    private static final class State {
        Chores.Chore chore;
        /** The stop it does the chore in. */
        StopTicket stop;
        long idleSince = -1, notBefore;
    }

    /** A chore takes a while: more than a short stop. */
    private static final long CHORE_TICKS = 1200;

    private final JobHub hub;
    private final Chores chores;
    private final GuardLayer.Events events;
    private final Map<String, State> states = new HashMap<>();

    Handyman(JobHub hub, Chores chores, GuardLayer.Events events) {
        this.hub = Objects.requireNonNull(hub, "hub");
        this.chores = Objects.requireNonNull(chores, "chores");
        this.events = Objects.requireNonNull(events, "events");
    }

    /** One tick of a body with nothing to fear. */
    void tick(Body body, long tick) {
        State s = states.computeIfAbsent(body.id(), id -> new State());
        if (hub.jobOf(body.id()).isPresent()) {
            drop(body.id(), "new_order");
            return;
        }
        if (s.chore != null) return; // the stop it does it in goes on by itself
        if (body.busy()) {
            s.idleSince = -1;
            return;
        }
        if (s.idleSince < 0) s.idleSince = tick;
        if (tick - s.idleSince < IDLE_TICKS || tick < s.notBefore) return;
        s.notBefore = tick + LOOK_TICKS;
        chores.due(body, tick).ifPresent(chore -> {
            s.chore = chore;
            events.emit(body.id(), "chore", chore.about());
            s.stop = hub.agendas().attach(body).post(new StopRequest("chore", "guard", "guard", Urgency.WHEN_IDLE,
                StopRequest.NO_DEADLINE, CHORE_TICKS, (hand, now) -> turn(body.id(), s, now)));
        });
    }

    /** Something else has the body now. */
    void drop(String bodyId, String why) {
        State s = states.get(bodyId);
        if (s == null) return;
        s.idleSince = -1;
        if (s.chore == null) return;
        s.chore.cancel(why);
        release(bodyId, s, why, "");
        s.stop.cancel();
    }

    private Turn turn(String id, State s, long now) {
        return new Turn(now) {
            @Override
            boolean goesOn(long tick) {
                if (s.chore.tick(tick)) return true;
                release(id, s, "done", s.chore.outcome());
                return false;
            }

            @Override
            void dropped(String why) {
                if (s.chore != null) drop(id, gone(why) ? "died" : "threat");
            }
        };
    }

    /** The operator's stop. */
    void stop(String bodyId, long tick) {
        if (!holds(bodyId)) return;
        drop(bodyId, "stopped");
        states.get(bodyId).notBefore = tick + STOPPED_TICKS;
    }

    /** The body is no longer there. */
    void gone(String bodyId) {
        drop(bodyId, "died");
        states.remove(bodyId);
    }

    boolean holds(String bodyId) {
        State s = states.get(bodyId);
        return s != null && s.chore != null;
    }

    private void release(String id, State s, String end, String outcome) {
        Map<String, Object> data = new LinkedHashMap<>(s.chore.about());
        data.put("end", end);
        data.put("outcome", outcome);
        s.chore = null;
        s.idleSince = -1;
        events.emit(id, "chore_end", data);
    }
}
