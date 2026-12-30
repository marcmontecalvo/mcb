package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Work several bodies (and humans) do together, driven by {@link JobHub#tick}. Membership
 * goes through the hub: a job that drops a worker (stalled) calls {@link JobHub#leave}, which
 * then calls {@link #leave}. A job another job runs on its own bodies (not started on the hub, {@link JobHub#runs}
 * false) drops them itself: their membership is the other job's.
 */
public interface Job {
    String id();

    /** The job type, such as {@code build}. */
    String kind();

    void tick(long tick);

    JobStatus status();

    /** Kind-specific progress (phase, done/total, per-body metrics...), JSON-shaped values only. */
    Map<String, Object> snapshot();

    void join(Body body);

    void leave(String bodyId);

    /**
     * A body is asked to work on this part of the job first ("roof"); null: wherever it is needed. For jobs that have parts.
     *
     * @throws IllegalArgumentException {@code code: detail} for a part it does not know, or when it has none
     */
    default void part(String bodyId, String part) { throw new IllegalArgumentException("no_parts: a " + kind() + " has none"); }

    /**
     * The body died ({@link JobHub#died}); its {@link #leave} follows at once. A job that reports how its bodies did says
     * the death here: the action it cut short has already failed, so its end can be told first. {@code killedBy} is the
     * type of what landed the last blow ({@code minecraft:player}, {@code minecraft:arrow}, {@code fall}...), or null
     * when nothing is known.
     */
    default void died(String bodyId, String killedBy) { }

    /** Stop all work; the status reads CANCELLED afterwards. */
    void cancel(String why);

    /**
     * A stop has this body for a while ({@link BodyAgenda}); told only to a job that gives no {@link #route} for it. Forget
     * the action it runs for the job (the agenda cancels it on the body afterwards), drive it no more and give back any
     * work only it held, as a worker that stalls does; keep its membership and every count the job keeps.
     *
     * @param stop the kind of the stop ({@code defend}, {@code eat}...)
     */
    default void suspend(String bodyId, String stop) { }

    /** The body is back: the job's next tick looks afresh for it, from the world as it is (its old step is not resumed half-way). */
    default void resume(String bodyId) { }

    /**
     * What the body's agenda deals with for this job's part of the body ({@link Route}): the worker of a job that has
     * one. Empty: the hub makes a plain route that is always BUSY (only an urgent stop takes the body) and tells the job
     * itself ({@link #suspend}, {@link #resume}).
     */
    default Optional<Route> route(String bodyId) { return Optional.empty(); }

    /** False while the job fights for this body itself (an attack in an arena): the guard stands down. */
    default boolean guarded(String bodyId) { return true; }

    /** The job sees to this body's hunger itself; else the guard layer has it eat what it carries. */
    default boolean feeds(String bodyId) { return false; }

    /** What this body guards for the job besides itself: the self-defence fights what threatens it too. */
    default Optional<Ward> ward(String bodyId) { return Optional.empty(); }

    /**
     * Cells that are this job's to change while it runs: what it builds, keeps or has put up for a while. Other jobs
     * ask {@link JobHub#ownedByOther} before they take a block away.
     */
    default boolean owns(Cell cell) { return false; }

    /**
     * A number that moves whenever the cells this job owns, or the blocks in them, change; never negative. A job waiting
     * on this one reads it through {@link JobHub#cellsStamp} and tries again when it differs from what it saw. 0 for a
     * job whose cells never change.
     */
    default long cellsVersion() { return 0; }

    /**
     * The cells that stay this job's after it ends {@link JobStatus#DONE}: the hub keeps them owned (no walk breaks or
     * places in them) until the owner releases them ({@link JobHub#release}). A finished build's walls, roof, floor and
     * glass; empty for a job that leaves nothing behind.
     */
    default Set<Cell> keeps() { return Set.of(); }

    /**
     * What a job needs besides its request to go on after a restart of the server.
     *
     * @param site     where it works: these cells stay its own while it waits to go on
     * @param progress what the world does not show, as plain data a file can hold (see {@link CellLists})
     */
    record Saved(Box site, Map<String, Object> progress) {
        public Saved {
            Objects.requireNonNull(site, "site");
            progress = Collections.unmodifiableMap(new LinkedHashMap<>(progress));
        }
    }

    /**
     * How far the job is, asked while it runs; its factory gets the progress back in {@link JobRequest#progress}. It is of
     * the work, never of the bodies: others may go on with it. Empty for a kind that cannot go on after a restart.
     */
    default Optional<Saved> saved() { return Optional.empty(); }
}
