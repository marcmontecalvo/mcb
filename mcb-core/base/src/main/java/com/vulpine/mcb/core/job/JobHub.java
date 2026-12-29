package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.FixedCells;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Owns the running jobs: starts them by kind, ticks them in start order, keeps the latest snapshot of
 * every job (the last {@code keepFinished} finished ones too), a numbered event list and the one
 * {@link ClaimTable} jobs and walks share. A body is in at most one job.
 *
 * <p>An exception from a job's own code ends that job FAILED, loudly: a {@code job_error} event, the
 * {@link ErrorListener} and the error in its state. The other jobs never notice. The job's bodies stop
 * what they were doing and are free again. A job that can lose one body's part and go on drops just that body with
 * {@link #dropBroken}.
 */
public final class JobHub {
    /** Finished jobs whose snapshot stays readable. */
    public static final int KEEP_FINISHED = 64;
    /** At least this many of the newest events stay readable. */
    public static final int KEEP_EVENTS = 4096;

    /** Told of every exception out of a job, with the call it came from. */
    @FunctionalInterface
    public interface ErrorListener {
        void broke(String jobId, String where, RuntimeException error);
    }

    /**
     * What a job that ended DONE leaves owned: its {@link Job#keeps} cells in {@code dimension}, until released.
     * {@code stamp} is what {@link #cellsStamp} reads while it is kept: never negative, constant.
     */
    public record Kept(String id, String kind, String dimension, Set<Cell> cells, long tick, long stamp) {
        public Kept {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(dimension, "dimension");
            cells = FixedCells.copyOf(cells);
            if (stamp < 0) throw new IllegalArgumentException("stamp: " + stamp);
        }
    }

    /**
     * A job set aside to go on later ({@link #park}): its request and how far it got. Its {@code site} stays its own in
     * {@code dimension} meanwhile.
     */
    public record Parked(String id, String kind, String dimension, Box site, Map<String, Object> payload,
                         Map<String, Object> progress) {
        public Parked {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(site, "site");
            payload = Collections.unmodifiableMap(new LinkedHashMap<>(payload));
            progress = Collections.unmodifiableMap(new LinkedHashMap<>(progress));
        }
    }

    /** What the snapshot of a parked job says for its status. */
    public static final String PARKED = "PARKED";

    private final Map<String, Parked> parked = new LinkedHashMap<>();
    private final Map<String, JobFactory> kinds = new TreeMap<>();
    private final Map<String, Entry> running = new LinkedHashMap<>();
    private final Map<String, String> jobOfBody = new HashMap<>();
    private final Map<String, Map<String, Object>> snapshots = new HashMap<>();
    private final Set<String> finished = new LinkedHashSet<>();
    private final Map<String, Kept> kept = new LinkedHashMap<>();
    private final JobLog log = new JobLog(KEEP_EVENTS);
    private final ClaimTable claims = new ClaimTable();
    private final HubAgendas agendas = new HubAgendas(this);
    private final Handoffs handoffs = new Handoffs();
    private final int keepFinished;
    private ErrorListener onError = (jobId, where, error) -> { };
    private Runnable onKeptChange = () -> { };
    private long tick;

    public JobHub() {
        this(KEEP_FINISHED);
    }

    public JobHub(int keepFinished) {
        if (keepFinished < 1) throw new IllegalArgumentException("keep at least the job that just finished: " + keepFinished);
        this.keepFinished = keepFinished;
    }

    /** Who hears of a broken job (a log); one listener. */
    public JobHub onError(ErrorListener listener) {
        onError = Objects.requireNonNull(listener, "listener");
        return this;
    }

    /** Told whenever a kept entry is added or released (so the kept file can be written); one listener. */
    public JobHub onKeptChange(Runnable listener) {
        onKeptChange = Objects.requireNonNull(listener, "listener");
        return this;
    }

    /** Plugs in a job kind; a kind is registered once. */
    public void register(String kind, JobFactory factory) {
        if (kinds.putIfAbsent(kind, Objects.requireNonNull(factory, "factory")) != null) {
            throw new IllegalStateException("kind_exists: " + kind);
        }
    }

    /** The registered kinds, sorted. */
    public Set<String> kinds() {
        return Collections.unmodifiableSet(new TreeSet<>(kinds.keySet()));
    }

    /**
     * Makes and starts the requested job in {@code feed}'s world.
     *
     * @throws IllegalArgumentException {@code unknown_kind} or the factory's {@code bad_request}; nothing changed
     * @throws IllegalStateException the id was used or a body is busy elsewhere; nothing changed
     */
    public void start(JobRequest request, WorldFeed feed, Collection<? extends Body> bodies) {
        requireFree(bodies);
        begin(made(request, feed), bodies);
    }

    /**
     * As {@link #start}, but a body that is in another job is taken out of it first ({@link #stop}). A request that cannot
     * be started stops nothing.
     */
    public void replace(JobRequest request, WorldFeed feed, Collection<? extends Body> bodies, String why) {
        Entry entry = made(request, feed);
        for (Body b : bodies) stop(b.id(), why);
        begin(entry, bodies);
    }

    private Entry made(JobRequest request, WorldFeed feed) {
        JobFactory factory = kinds.get(request.kind());
        if (factory == null) throw new IllegalArgumentException("unknown_kind: " + request.kind());
        requireNew(request.id());
        Entry entry = new Entry(Objects.requireNonNull(feed, "feed").dimension(), feed);
        entry.request = request;
        try {
            entry.job = factory.create(request, entry);
            if (!entry.job.id().equals(request.id())) {
                throw new IllegalStateException("factory of " + request.kind() + " made " + entry.job.id() + " for " + request.id());
            }
        } catch (RuntimeException e) {
            entry.close();
            throw e;
        }
        return entry;
    }

    /**
     * Starts a job made elsewhere, working in {@code dimension}: the one the caller's bodies are in (a body does not know
     * its own). Refused (nothing changes) if the id was used or a body is busy elsewhere.
     */
    public void start(Job job, String dimension, Collection<? extends Body> bodies) {
        Objects.requireNonNull(dimension, "dimension");
        requireNew(job.id());
        requireFree(bodies);
        Entry entry = new Entry(dimension, null);
        entry.job = job;
        begin(entry, bodies);
    }

    public void join(String jobId, Body body) {
        Entry entry = running.get(jobId);
        if (entry == null) throw new IllegalStateException("no_running_job: " + jobId);
        requireFree(body.id());
        admit(entry, body);
        settle(entry);
    }

    /**
     * This very job is running here, not just one under its id: a job another job runs on its own bodies (a build's
     * restock gather, under the build's id) is not, and its bodies' membership is that other job's, not the hub's.
     */
    public boolean runs(Job job) {
        Entry entry = running.get(job.id());
        return entry != null && entry.job == job;
    }

    /** Takes the body out of the job; false when it was not in it. */
    public boolean leave(String jobId, String bodyId) {
        Entry entry = running.get(jobId);
        Body body = entry == null ? null : entry.bodies.remove(bodyId);
        if (body == null) return false;
        entry.suspended.remove(bodyId);
        free(bodyId);
        if (run(entry, "leave", () -> entry.job.leave(bodyId))) emit(jobId, "job_left", Map.of("body", bodyId));
        else halt(body); // it left a job that could not tidy up after it
        settle(entry);
        return true;
    }

    /**
     * The body left the server (despawned, retired, dead): it leaves its job, and its agenda goes with it, so a stop
     * waiting for it ends {@code body_gone} now and its partner hears why. A body that comes back joins with a new agenda.
     */
    public void depart(String bodyId) {
        jobOf(bodyId).ifPresent(jobId -> {
            emit(jobId, "job_body_gone", Map.of("body", bodyId));
            leave(jobId, bodyId);
        });
        agendas.detach(bodyId);
    }

    /**
     * The body died: as {@link #depart}, but its job hears the death first ({@link Job#died}) and {@code job_body_gone}
     * says {@code died} and, when known, {@code killed_by}. A job that breaks on the news ends with its error; the body
     * is free either way.
     */
    public void died(String bodyId, String killedBy) {
        jobOf(bodyId).ifPresent(jobId -> {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("body", bodyId);
            data.put("died", true);
            if (killedBy != null) data.put("killed_by", killedBy);
            emit(jobId, "job_body_gone", data);
            Entry entry = running.get(jobId);
            if (entry == null || run(entry, "died", () -> entry.job.died(bodyId, killedBy))) leave(jobId, bodyId);
        });
        agendas.detach(bodyId);
    }

    /**
     * The guard takes the body from its job for a while: the job forgets what the body does and gives back the work only it
     * held ({@link Job#suspend}), then the body's action is cancelled. The body stays a member. False when the body is in
     * no job or already suspended.
     */
    public boolean suspend(String bodyId, String reason) {
        Entry entry = entryOf(bodyId);
        if (entry == null || entry.suspended.containsKey(bodyId)) return false;
        entry.suspended.put(bodyId, reason);
        guardHolds(bodyId);
        if (!run(entry, "suspend", () -> entry.job.suspend(bodyId, reason))) {
            guardReleases(bodyId);
            return false;
        }
        halt(entry.bodies.get(bodyId));
        emit(entry.job.id(), "job_suspended", Map.of("body", bodyId, "reason", reason));
        settle(entry);
        return true;
    }

    /** The body is back in its job's hands ({@link Job#resume}); false when it was not suspended. */
    public boolean resume(String bodyId) {
        guardReleases(bodyId);
        Entry entry = entryOf(bodyId);
        if (entry == null || entry.suspended.remove(bodyId) == null) return false;
        if (!run(entry, "resume", () -> entry.job.resume(bodyId))) return false;
        emit(entry.job.id(), "job_resumed", Map.of("body", bodyId));
        settle(entry);
        return true;
    }

    /**
     * The guard drives the body from now on: the stop that has it ends {@code preempted:guard} and no stop starts until
     * {@link #guardReleases}. {@link #suspend} does this for a body in a job; the guard calls it itself for an idle body.
     */
    public void guardHolds(String bodyId) {
        agendas.hold(bodyId, "guard");
    }

    /** The guard is done with the body: stops start again. {@link #resume} does this too; calling it twice is harmless. */
    public void guardReleases(String bodyId) {
        agendas.release(bodyId);
    }

    /** The guard has this body for now. */
    public boolean suspended(String bodyId) {
        Entry entry = entryOf(bodyId);
        return entry != null && entry.suspended.containsKey(bodyId);
    }

    /** The guard may defend this body: true for a body in no job, else the job's say ({@link Job#guarded}). */
    public boolean guarded(String bodyId) {
        Entry entry = entryOf(bodyId);
        if (entry == null) return true;
        boolean[] guarded = {true};
        run(entry, "guarded", () -> guarded[0] = entry.job.guarded(bodyId));
        return guarded[0];
    }

    /** The body's job sees to its hunger ({@link Job#feeds}); false for a body in no job. */
    public boolean feeds(String bodyId) {
        Entry entry = entryOf(bodyId);
        if (entry == null) return false;
        boolean[] feeds = {false};
        run(entry, "feeds", () -> feeds[0] = entry.job.feeds(bodyId));
        return feeds[0];
    }

    /** What the body guards besides itself ({@link Job#ward}); empty for a body in no job. */
    public Optional<Ward> ward(String bodyId) {
        Entry entry = entryOf(bodyId);
        if (entry == null) return Optional.empty();
        List<Ward> ward = new ArrayList<>(1);
        run(entry, "ward", () -> entry.job.ward(bodyId).ifPresent(ward::add));
        return ward.stream().findFirst();
    }

    private Entry entryOf(String bodyId) {
        String jobId = jobOfBody.get(bodyId);
        return jobId == null ? null : running.get(jobId);
    }

    /**
     * A body whose part of the job threw: told as loudly as a broken job (a {@code job_worker_error} event and the
     * error listener), stopped, and out of the job, which goes on with the others. The job calls this from its own code.
     */
    public void dropBroken(String jobId, String bodyId, String where, RuntimeException error) {
        emit(jobId, "job_worker_error", Map.of("body", bodyId, "where", where, "error", error.toString()));
        onError.broke(jobId, where, error);
        Entry entry = running.get(jobId);
        Body body = entry == null ? null : entry.bodies.get(bodyId);
        if (body == null) return;
        halt(body);
        leave(jobId, bodyId);
    }

    /** False when the job is not running. */
    public boolean cancel(String jobId, String why) {
        Entry entry = running.get(jobId);
        if (entry == null) return false;
        emit(jobId, "job_cancelled", Map.of("why", why));
        run(entry, "cancel", () -> entry.job.cancel(why));
        settle(entry);
        return true;
    }

    /**
     * How a running job stands, for a file: what {@link #restore} takes back after a crash. Empty for one that is not
     * running, was not asked for by a request, or cannot go on later ({@link Job#saved}).
     */
    public Optional<Parked> saved(String jobId) {
        Entry entry = running.get(jobId);
        if (entry == null || entry.request == null) return Optional.empty();
        List<Job.Saved> saved = new ArrayList<>(1);
        run(entry, "saved", () -> entry.job.saved().ifPresent(saved::add));
        return saved.stream().findFirst().map(s -> new Parked(jobId, entry.request.kind(), entry.dimension, s.site(),
            entry.request.payload(), s.progress()));
    }

    /**
     * Sets a running job aside: its bodies are free, its site stays its own, and {@link #unpark} goes on with it under the
     * same id. False (it runs on) for a job that cannot go on later.
     */
    public boolean park(String jobId, String why) {
        Optional<Parked> saved = saved(jobId);
        if (saved.isEmpty()) return false;
        Entry entry = running.remove(jobId);
        Map<String, Object> state = new LinkedHashMap<>();
        try {
            state.putAll(entry.job.snapshot());
            entry.job.cancel(why);
        } catch (RuntimeException e) {
            onError.broke(jobId, "park", e); // what it saved stands; it goes on from that
        }
        List.copyOf(entry.bodies.values()).forEach(this::halt);
        entry.close();
        entry.bodies.keySet().forEach(this::free);
        entry.bodies.clear();
        entry.suspended.clear();
        emit(jobId, "job_parked", Map.of("why", why));
        setAside(saved.get(), state);
        return true;
    }

    /** Takes back a job saved in an earlier run of the server; it waits for {@link #unpark}. Says nothing: this is startup. */
    public void restore(Parked job) {
        requireNew(job.id());
        setAside(job, Map.of());
    }

    private void setAside(Parked job, Map<String, Object> state) {
        parked.put(job.id(), job);
        record(job.id(), job.kind(), List.of(), PARKED, state, Map.of());
    }

    /** The jobs set aside, oldest first. */
    public List<Parked> parked() {
        return List.copyOf(parked.values());
    }

    /**
     * Goes on with a parked job: a new job of its request and progress, in {@code feed}'s world. {@code changes} replaces
     * fields of the request (the bodies it names are other ones now).
     *
     * @throws IllegalStateException {@code no_parked_job}, or a body is busy elsewhere; it stays parked
     * @throws RuntimeException its factory refused it: it is over, FAILED with the reason
     */
    public void unpark(String jobId, Map<String, Object> changes, WorldFeed feed, Collection<? extends Body> bodies) {
        Parked job = parked.get(jobId);
        if (job == null) throw new IllegalStateException("no_parked_job: " + jobId);
        requireFree(bodies);
        parked.remove(jobId);
        snapshots.remove(jobId);
        Map<String, Object> payload = new LinkedHashMap<>(job.payload());
        payload.putAll(changes);
        JobRequest request = new JobRequest(job.id(), job.kind(), payload, job.progress());
        Entry entry;
        try {
            entry = made(request, feed);
        } catch (RuntimeException e) {
            unstarted(request, JobStatus.FAILED, "cannot_go_on", String.valueOf(e.getMessage()));
            throw e;
        }
        emit(jobId, "job_unparked", Map.of());
        begin(entry, bodies);
    }

    /** Gives a parked job up: it ends CANCELLED and its site is no one's. False when none of that id is parked. */
    public boolean unparked(String jobId, String why) {
        Parked job = parked.remove(jobId);
        if (job == null) return false;
        snapshots.remove(jobId);
        emit(jobId, "job_cancelled", Map.of("why", why));
        unstarted(new JobRequest(job.id(), job.kind(), job.payload()), JobStatus.CANCELLED, why, why);
        return true;
    }

    /** {@link Job#part} of the job the body is in. */
    public void part(String bodyId, String part) {
        String jobId = jobOfBody.get(bodyId);
        if (jobId == null) throw new IllegalStateException("no_job: " + bodyId);
        running.get(jobId).job.part(bodyId, part);
    }

    /** Ends what the body does: its job is cancelled when nobody else is in it, else goes on without it. The job's id. */
    public Optional<String> stop(String bodyId, String why) {
        String jobId = jobOfBody.get(bodyId);
        if (jobId == null) return Optional.empty();
        if (running.get(jobId).bodies.size() == 1) cancel(jobId, why);
        else leave(jobId, bodyId);
        return Optional.of(jobId);
    }

    /** A job that ended before it started; how it ended stays readable as any finished job's end does. */
    void unstarted(JobRequest request, JobStatus status, String reason, String detail) {
        requireNew(request.id());
        finish(request.id(), status);
        record(request.id(), request.kind(), List.of(), status, Map.of("stage", "ended", "reason", reason, "detail", detail));
    }

    /** Every body's agenda: who gets the body when, ticked before the jobs so a NOW stop wins the tick it is due in. */
    public BodyAgendas agendas() {
        return agendas;
    }

    /** What bodies have thrown to teammates and nobody else may pick up ({@link Handoffs}). */
    public Handoffs handoffs() {
        return handoffs;
    }

    /**
     * A call from a body's agenda into the body's route: the route is its job's code, so a throw ends the job loudly like
     * any other; a body in no job has no route to break and the error only reaches the listener.
     */
    void routeCall(String bodyId, String where, Runnable call) {
        Entry entry = entryOf(bodyId);
        if (entry != null) {
            run(entry, where, call);
            settle(entry);
            return;
        }
        try {
            call.run();
        } catch (RuntimeException e) {
            emit("none", "job_worker_error", Map.of("body", bodyId, "where", where, "error", e.toString()));
            onError.broke("none", where, e);
        }
    }

    public void tick(long tick) {
        this.tick = tick;
        claims.expire(tick);
        handoffs.expire(tick);
        agendas.tick(tick);
        for (Entry entry : List.copyOf(running.values())) {
            if (!running.containsKey(entry.job.id())) continue; // ended by another job's tick
            run(entry, "tick", () -> entry.job.tick(tick));
            settle(entry);
        }
    }

    /**
     * Hub fields (id, kind, status, bodies, tick) plus the job's own snapshot under "state", with
     * "error" in it when the job broke. Empty for a job never started or forgotten since.
     */
    public Optional<Map<String, Object>> snapshot(String jobId) {
        return Optional.ofNullable(snapshots.get(jobId));
    }

    public Optional<String> jobOf(String bodyId) {
        return Optional.ofNullable(jobOfBody.get(bodyId));
    }

    /**
     * The cell of {@code dimension} is another running job's ({@link Job#owns}); a job that cannot say breaks, and the cell
     * is left alone. A job works in one dimension ({@link JobContext#dimension}, or the one it was started with by
     * {@link #start(Job, String, Collection)}): its cells are not owned in another. {@code jobId} is the asker's own job,
     * whose cells are never another's; null for a walk that belongs to no job, which keeps off every running job's.
     */
    public boolean ownedByOther(String jobId, String dimension, Cell cell) {
        boolean owned = false;
        for (Entry entry : List.copyOf(running.values())) {
            if (entry.job.id().equals(jobId)) continue;
            if (!entry.dimension.equals(dimension)) continue;
            boolean[] owns = {true};
            run(entry, "owns", () -> owns[0] = entry.job.owns(cell));
            owned |= owns[0];
        }
        for (Kept k : kept.values()) {
            if (k.id().equals(jobId) || !k.dimension().equals(dimension)) continue;
            owned |= k.cells().contains(cell);
        }
        for (Parked p : parked.values()) {
            owned |= !p.id().equals(jobId) && p.dimension().equals(dimension) && p.site().contains(cell);
        }
        return owned;
    }

    /**
     * Which other running jobs own which of the cells ({@link Job#owns}): job id to the cells of {@code cells} it owns,
     * in start order, only the jobs that own any. Same rules as {@link #ownedByOther}: the asker's own and other
     * dimensions' jobs are left out; a job that cannot say owns none.
     */
    public Map<String, Set<Cell>> ownersOf(String jobId, String dimension, Collection<Cell> cells) {
        Map<String, Set<Cell>> owners = new LinkedHashMap<>();
        for (Entry entry : List.copyOf(running.values())) {
            if (entry.job.id().equals(jobId) || !entry.dimension.equals(dimension)) continue;
            Set<Cell> owned = new TreeSet<>();
            run(entry, "owns", () -> {
                for (Cell cell : cells) if (entry.job.owns(cell)) owned.add(cell);
            });
            if (!owned.isEmpty()) owners.put(entry.job.id(), owned);
        }
        idleOwners(jobId, dimension, cells, owners);
        return owners;
    }

    /**
     * As {@link #ownersOf} with no asker, but only the finished jobs' kept cells and the sites of parked jobs: a job that
     * must never overlap them (a build, whose site preparation would clear them) asks this, since it may wait on a running
     * job but not on a house, or on one nobody is working at.
     */
    public Map<String, Set<Cell>> keptOwnersOf(String dimension, Collection<Cell> cells) {
        Map<String, Set<Cell>> owners = new LinkedHashMap<>();
        idleOwners(null, dimension, cells, owners);
        return owners;
    }

    /** Which of the cells jobs that are not running own: the finished ones' kept cells and the parked ones' sites. */
    private void idleOwners(String jobId, String dimension, Collection<Cell> cells, Map<String, Set<Cell>> owners) {
        for (Kept k : kept.values()) {
            if (!k.id().equals(jobId) && k.dimension().equals(dimension)) add(owners, k.id(), cells, k.cells()::contains);
        }
        for (Parked p : parked.values()) {
            if (!p.id().equals(jobId) && p.dimension().equals(dimension)) add(owners, p.id(), cells, p.site()::contains);
        }
    }

    private static void add(Map<String, Set<Cell>> owners, String id, Collection<Cell> cells, Predicate<Cell> owns) {
        Set<Cell> owned = new TreeSet<>();
        for (Cell cell : cells) if (owns.test(cell)) owned.add(cell);
        if (!owned.isEmpty()) owners.put(id, owned);
    }

    /** The finished jobs whose cells stay owned, oldest first. */
    public List<Kept> kept() {
        return List.copyOf(kept.values());
    }

    /** The owner lets go of a finished job's cells; false when nothing of that id is kept. */
    public boolean release(String jobId) {
        Kept k = kept.remove(jobId);
        if (k == null) return false;
        emit(jobId, "job_released", Map.of("cells", k.cells().size()));
        onKeptChange.run();
        return true;
    }

    /** The kept entries as plain data, for a file: what {@link #loadKept} reads back. */
    public Map<String, Object> saveKept() {
        List<Map<String, Object>> entries = new ArrayList<>();
        for (Kept k : kept.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", k.id());
            m.put("kind", k.kind());
            m.put("dimension", k.dimension());
            m.put("tick", k.tick());
            m.put("runs", runs(k.cells()));
            entries.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", 1);
        out.put("kept", entries);
        return out;
    }

    /**
     * Restores what {@link #saveKept} wrote (numbers may be doubles, as a JSON reader gives them). An entry it cannot read
     * is skipped; one of an id already kept replaces it. Says nothing and tells no listener: this is startup.
     */
    public void loadKept(Map<String, ?> saved) {
        if (!(saved.get("kept") instanceof List<?> entries)) return;
        for (Object o : entries) {
            Kept k = readKept(o);
            if (k != null) kept.put(k.id(), k);
        }
    }

    /** The cells as rows along z, [x, y, z, how many]: a base of four million cells is some ten thousand of them. */
    private static List<List<Integer>> runs(Set<Cell> cells) {
        List<List<Integer>> out = new ArrayList<>();
        Cell from = null;
        int n = 0;
        for (Cell c : cells) {
            if (from != null && c.x() == from.x() && c.y() == from.y() && c.z() == from.z() + n) {
                n++;
                continue;
            }
            if (from != null) out.add(List.of(from.x(), from.y(), from.z(), n));
            from = c;
            n = 1;
        }
        if (from != null) out.add(List.of(from.x(), from.y(), from.z(), n));
        return out;
    }

    private static Kept readKept(Object o) {
        if (!(o instanceof Map<?, ?> m) || !(m.get("id") instanceof String id) || !(m.get("dimension") instanceof String dim)
                || !((m.containsKey("runs") ? m.get("runs") : m.get("cells")) instanceof List<?> raw)) return null;
        int width = m.containsKey("runs") ? 4 : 3; // a file from before December 23 lists every cell
        List<Cell> cells = new ArrayList<>();
        for (Object r : raw) {
            if (!(r instanceof List<?> xyz) || xyz.size() != width
                    || !(xyz.get(0) instanceof Number x) || !(xyz.get(1) instanceof Number y) || !(xyz.get(2) instanceof Number z)) {
                return null;
            }
            int n = 1;
            if (width == 4) {
                if (!(xyz.get(3) instanceof Number many)) return null;
                n = many.intValue();
            }
            for (int i = 0; i < n; i++) cells.add(new Cell(x.intValue(), y.intValue(), z.intValue() + i));
        }
        if (cells.isEmpty()) return null;
        String kind = m.get("kind") instanceof String s ? s : "unknown";
        long tick = m.get("tick") instanceof Number n ? n.longValue() : 0;
        return new Kept(id, kind, dim, FixedCells.copyOf(cells), tick, 0);
    }

    /** What {@link #cellsStamp} reads for a job that is not running (ended, or never started): it differs from any running job's. */
    public static final long ENDED = -1;

    /**
     * Moves whenever the cells of the running job {@code jobId} (or their blocks) change, so a job waiting on it
     * compares it with the one it saw ({@link Job#cellsVersion}). A job that ended DONE and is kept reads the last version
     * it had, constant while kept; {@link #ENDED} once the job is no longer running and not kept (or released).
     */
    public long cellsStamp(String jobId) {
        Entry entry = running.get(jobId);
        if (entry == null) {
            if (parked.containsKey(jobId)) return 0;
            Kept k = kept.get(jobId);
            return k == null ? ENDED : k.stamp();
        }
        long[] stamp = {ENDED};
        run(entry, "cellsVersion", () -> stamp[0] = entry.job.cellsVersion());
        return stamp[0];
    }

    /** Ids of running jobs in start order. */
    public List<String> running() {
        return List.copyOf(running.keySet());
    }

    /** Ids of the finished jobs still readable, the oldest first. */
    public List<String> finished() {
        return List.copyOf(finished);
    }

    /** The claims of every body in every job and walk; a body's are released when it leaves its job. */
    public ClaimTable claims() {
        return claims;
    }

    /** Events with seq greater than {@code after}; pass {@link #cursor()} to read only new ones later. */
    public List<JobEvent> events(long after) {
        return log.after(after);
    }

    /** Seq of the newest event, 0 before any. */
    public long cursor() {
        return log.cursor();
    }

    /** Appends a job's own event (milestones, failures); types start with {@code job_}. */
    public void emit(String jobId, String type, Map<String, Object> data) {
        log.add(tick, jobId, type, data);
    }

    private void requireNew(String jobId) {
        if (snapshots.containsKey(jobId) || kept.containsKey(jobId)) throw new IllegalStateException("job_exists: " + jobId);
    }

    private void requireFree(Collection<? extends Body> bodies) {
        for (Body b : bodies) requireFree(b.id());
    }

    private void requireFree(String bodyId) {
        String in = jobOfBody.get(bodyId);
        if (in != null) throw new IllegalStateException("body_in_job: " + bodyId + " in " + in);
    }

    private void begin(Entry entry, Collection<? extends Body> bodies) {
        Job job = entry.job;
        running.put(job.id(), entry);
        emit(job.id(), "job_started", Map.of("kind", job.kind()));
        for (Body b : bodies) {
            if (entry.over) break; // it broke on an earlier body
            admit(entry, b);
        }
        settle(entry);
    }

    private void admit(Entry entry, Body body) {
        String jobId = entry.job.id();
        entry.bodies.put(body.id(), body);
        jobOfBody.put(body.id(), jobId);
        HubAgenda agenda = agendas.ensure(body);
        // The job drives the body through its agenda's view; the entry keeps the plain body (halting, claims, snapshots).
        if (!run(entry, "join", () -> entry.job.join(agenda.view()))) return;
        emit(jobId, "job_joined", Map.of("body", body.id()));
        run(entry, "route", () -> agendas.bind(body.id(), entry.job.route(body.id()).orElseGet(() -> new JobRoute(body.id()))));
    }

    /** The route of a job that has no worker of its own to take the body from: it never says it is at a break. */
    private final class JobRoute implements Route {
        private final String bodyId;

        JobRoute(String bodyId) { this.bodyId = bodyId; }

        @Override public Pause pause() { return Pause.BUSY; }
        @Override public void yieldBody(StopTicket stop) { }
        @Override public void letGo(String reason) { }
        @Override public void rejoin(StopTicket last) { }
        @Override public void end(String reason) { stop(bodyId, reason); }
        @Override public boolean guarded() { return JobHub.this.guarded(bodyId); }
    }

    /** Calls into a job; false when it threw, and the job is then over. */
    private boolean run(Entry entry, String where, Runnable call) {
        try {
            call.run();
            return true;
        } catch (RuntimeException e) {
            broke(entry, where, e);
            return false;
        }
    }

    /** Records the job's snapshot; a job that reached a terminal status leaves the running set and frees its bodies. */
    private void settle(Entry entry) {
        if (entry.broken) return; // its last word is the error
        JobStatus status;
        Map<String, Object> state;
        String where = "status";
        try {
            status = entry.job.status();
            where = "snapshot";
            state = entry.job.snapshot();
        } catch (RuntimeException e) {
            broke(entry, where, e);
            return;
        }
        if (status.terminal() && !entry.over) end(entry, status);
        record(entry, status, state);
    }

    private void broke(Entry entry, String where, RuntimeException error) {
        if (entry.broken) return;
        entry.broken = true;
        String message = where + ": " + error;
        List<Body> bodies = List.copyOf(entry.bodies.values());
        // Out of the running set first: nothing its own cancel does can reach the hub as a live job again.
        boolean wasRunning = running.remove(entry.job.id()) != null;
        suppress(error, () -> entry.job.cancel("job_error"));
        bodies.forEach(this::halt);
        emit(entry.job.id(), "job_error", Map.of("where", where, "error", error.toString()));
        if (wasRunning) end(entry, JobStatus.FAILED);
        Map<String, Object> state = new LinkedHashMap<>();
        if (!where.equals("snapshot")) suppress(error, () -> state.putAll(entry.job.snapshot()));
        state.put("error", message);
        record(entry, JobStatus.FAILED, state);
        onError.broke(entry.job.id(), where, error);
    }

    private static void suppress(RuntimeException first, Runnable call) {
        try {
            call.run();
        } catch (RuntimeException e) {
            if (e != first) first.addSuppressed(e);
        }
    }

    /** Stops what a job's body does, unless a stop holds the body: then the action is the stop's, not the job's. */
    private void halt(Body body) {
        if (body.busy() && !agendas.away(body.id())) body.cancel();
    }

    private void end(Entry entry, JobStatus status) {
        String jobId = entry.job.id();
        running.remove(jobId);
        if (status == JobStatus.DONE) keep(entry);
        entry.close();
        entry.bodies.keySet().forEach(this::free);
        entry.bodies.clear();
        entry.suspended.clear();
        finish(jobId, status);
    }

    /** A job that ended DONE leaves its {@link Job#keeps} cells owned. */
    private void keep(Entry entry) {
        List<Set<Cell>> kept = new ArrayList<>();
        long[] version = {0};
        boolean ok = run(entry, "keeps", () -> {
            kept.add(FixedCells.copyOf(entry.job.keeps()));
            version[0] = entry.job.cellsVersion();
        });
        if (!ok || kept.get(0).isEmpty()) return;
        Job job = entry.job;
        Kept k = new Kept(job.id(), job.kind(), entry.dimension, kept.get(0), tick, Math.max(0, version[0]));
        this.kept.put(k.id(), k);
        emit(k.id(), "job_kept", Map.of("cells", k.cells().size()));
        onKeptChange.run();
    }

    private void finish(String jobId, JobStatus status) {
        emit(jobId, "job_ended", Map.of("status", status.name()));
        finished.add(jobId);
        while (finished.size() > keepFinished) {
            String oldest = finished.iterator().next();
            finished.remove(oldest);
            snapshots.remove(oldest);
        }
    }

    private void free(String bodyId) {
        jobOfBody.remove(bodyId);
        claims.releaseAll(bodyId);
        if (agendas.of(bodyId).isPresent()) agendas.bind(bodyId, Route.NONE);
    }

    private void record(Entry entry, JobStatus status, Map<String, Object> state) {
        String jobId = entry.job.id();
        if (entry.over && !finished.contains(jobId)) return; // forgotten already
        record(jobId, entry.job.kind(), List.copyOf(entry.bodies.keySet()), status.name(), state, entry.suspended);
    }

    private void record(String jobId, String kind, List<String> bodies, JobStatus status, Map<String, Object> state) {
        record(jobId, kind, bodies, status.name(), state, Map.of());
    }

    private void record(String jobId, String kind, List<String> bodies, String status, Map<String, Object> state,
                        Map<String, String> suspended) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("id", jobId);
        snap.put("kind", kind);
        snap.put("status", status);
        snap.put("bodies", bodies);
        snap.put("tick", tick);
        if (!suspended.isEmpty()) snap.put("suspended", Collections.unmodifiableMap(new LinkedHashMap<>(suspended)));
        snap.put("state", state);
        snapshots.put(jobId, Collections.unmodifiableMap(snap));
    }

    /** One job, the bodies in it and the watches it opened; what its factory sees as its context. */
    private final class Entry implements JobContext {
        final Map<String, Body> bodies = new LinkedHashMap<>();
        /** Bodies the guard has, with why. */
        final Map<String, String> suspended = new LinkedHashMap<>();
        private final WorldFeed feed;
        private final List<WorldFeed.Watch> watches = new ArrayList<>();
        /** The one dimension the job works in; never null. */
        final String dimension;
        /** What asked for it; null for a job made elsewhere. */
        JobRequest request;
        Job job;
        /** No longer running: ended, or never started. */
        boolean over;
        boolean broken;

        /** {@code feed} is null only for a job made elsewhere, which is never given a context. */
        Entry(String dimension, WorldFeed feed) {
            this.dimension = Objects.requireNonNull(dimension, "dimension");
            this.feed = feed;
        }

        @Override public String dimension() { return dimension; }
        @Override public WorldView world() { return feed.world(); }
        @Override public EntityView entities() { return feed.entities(); }
        @Override public DropView drops() { return handoffs.hide(feed.drops()); }
        @Override public WorldScan scan() { return feed.scan(); }
        @Override public JobHub hub() { return JobHub.this; }

        @Override
        public void watch(Box box, WorldChanges changes) {
            if (over) throw new IllegalStateException("job_over: a finished job cannot watch " + box);
            watches.add(feed.watch(box, changes));
        }

        @Override
        public void hold(Box box) {
            if (over) throw new IllegalStateException("job_over: a finished job cannot hold " + box);
            watches.add(feed.hold(box));
        }

        void close() {
            over = true;
            watches.forEach(WorldFeed.Watch::close);
            watches.clear();
        }
    }
}
