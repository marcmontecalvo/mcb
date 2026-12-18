package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Body;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/** The hub's {@link BodyAgendas}: one {@link HubAgenda} per attached body, ticked before the jobs. */
final class HubAgendas implements BodyAgendas {
    private final JobHub hub;
    private final Map<String, HubAgenda> agendas = new LinkedHashMap<>();
    private long now;
    private long ids;

    HubAgendas(JobHub hub) {
        this.hub = Objects.requireNonNull(hub, "hub");
    }

    long now() { return now; }

    String nextId() { return "stop-" + (++ids); }

    /** An agenda event: under the body's job when it has one, else under {@code none}. */
    void emit(String bodyId, String type, Map<String, Object> data) {
        hub.emit(hub.jobOf(bodyId).orElse("none"), type, data);
    }

    /** A call into the body's route: if it throws, the body's job ends loudly, as for any call into a job. */
    void routeCall(String bodyId, String where, Runnable call) {
        hub.routeCall(bodyId, where, call);
    }

    @Override
    public BodyAgenda attach(Body body) {
        Objects.requireNonNull(body, "body");
        HubAgenda existing = agendas.get(body.id());
        if (existing != null) {
            existing.replace(body);
            return existing;
        }
        HubAgenda made = new HubAgenda(this, body);
        agendas.put(body.id(), made);
        return made;
    }

    /** The agenda of {@code body}, attached now if it had none, and holding this very body. */
    HubAgenda ensure(Body body) {
        return (HubAgenda) attach(body);
    }

    @Override
    public void detach(String bodyId) {
        HubAgenda gone = agendas.remove(bodyId);
        if (gone != null) gone.close();
    }

    @Override
    public Optional<BodyAgenda> of(String bodyId) {
        return Optional.ofNullable(agendas.get(bodyId));
    }

    @Override
    public Set<String> bodies() {
        return Collections.unmodifiableSet(new TreeSet<>(agendas.keySet()));
    }

    @Override
    public void bind(String bodyId, Route route) {
        agenda(bodyId).bind(Objects.requireNonNull(route, "route"));
    }

    @Override
    public Body view(String bodyId) {
        return agenda(bodyId).view();
    }

    /** The guard takes {@code bodyId}: its running stop ends {@code preempted:<by>} and no stop starts until released. */
    void hold(String bodyId, String by) {
        HubAgenda agenda = agendas.get(bodyId);
        if (agenda != null) agenda.hold(by);
    }

    /** The guard handed {@code bodyId} back to its job: stops start again. */
    void release(String bodyId) {
        HubAgenda agenda = agendas.get(bodyId);
        if (agenda != null) agenda.release();
    }

    /** A stop holds {@code bodyId}: what the body does now belongs to that stop, not to the body's job. */
    boolean away(String bodyId) {
        HubAgenda agenda = agendas.get(bodyId);
        return agenda != null && agenda.away();
    }

    private HubAgenda agenda(String bodyId) {
        HubAgenda agenda = agendas.get(bodyId);
        if (agenda == null) throw new IllegalStateException("no_agenda: " + bodyId);
        return agenda;
    }

    @Override
    public void tick(long tick) {
        now = tick;
        for (HubAgenda agenda : List.copyOf(agendas.values())) {
            if (agendas.get(agenda.bodyId()) == agenda) agenda.tick(tick);
        }
    }
}
