package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.crew.CrewFurnaces;
import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.supply.Furnaces;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The job's furnaces and what cooks in them: its view of the crew's {@link CrewFurnaces}, so a furnace a build or
 * another gather placed serves it too. The job, not a body, owns a batch, so it outlives the body that loaded it and any
 * other can collect it; the furnace stays claimed in the job's name ({@link #owner}) until then. Each batch remembers
 * the {@link GatherStep.Smelt} it was loaded for.
 */
final class FurnaceBook {
    /** How long a furnace found holding someone else's work is left alone. */
    static final long OCCUPIED_TICKS = CrewFurnaces.OCCUPIED_TICKS;
    static final long RETRY_TICKS = CrewFurnaces.RETRY_TICKS;

    private final Furnaces furnaces;
    private final GamePack pack;
    /** The step each batch the job loaded was for, by identity: a batch reopened on the same furnace is another. */
    private final Map<Batch, GatherStep.Smelt> steps = new IdentityHashMap<>();

    FurnaceBook(Furnaces furnaces, GamePack pack) {
        this.furnaces = Objects.requireNonNull(furnaces);
        this.pack = Objects.requireNonNull(pack);
    }

    /** A job of its own over a crew of one (tests and a job with no crew to share). */
    FurnaceBook(String jobId, ClaimTable claims, WorldView world, GamePack pack) {
        this(Furnaces.of(new CrewFurnaces(() -> world), owner(jobId), claims), pack);
    }

    /**
     * The name a gather job holds its batches under. A build's gather errand runs under the build's own job id, so the
     * gather's batches need a name of their own: ending the errand must not end the build's.
     */
    static String owner(String jobId) { return "gather:" + jobId; }

    void note(Cell cell) { furnaces.note(cell); }

    /** Keeps the claims of what cooks and drops what is no longer a furnace. */
    void tick(long tick) {
        furnaces.tick(tick);
        forget();
    }

    List<Cell> cells() { return furnaces.cells(); }

    /** A furnace of the job's that is not taken up by someone else's work. */
    Optional<Cell> any(long tick) { return furnaces.any(tick); }

    /** The nearest furnace nothing cooks in and nobody holds. */
    Optional<Cell> free(Cell near, long tick) { return furnaces.free(near, tick); }

    Batch open(Cell cell, GatherStep.Smelt step, String keeper, long tick) {
        var batch = furnaces.open(cell, pack.recipes().get(step.recipeId()), step.ingredient(), step.fuel(), keeper, tick);
        steps.put(batch, step);
        return batch;
    }

    /** The step {@code batch} was loaded for; one the job did not load is described from the batch itself. */
    GatherStep.Smelt step(Batch batch) {
        var step = steps.get(batch);
        if (step != null) return step;
        String station = CostModel.stationName(pack.recipes().get(batch.recipeId).station());
        return new GatherStep.Smelt(batch.recipeId, batch.count, batch.fuel, 0, station, batch.result, batch.ingredient,
            batch.output());
    }

    void close(Cell cell) {
        furnaces.close(cell);
        forget();
    }

    void occupied(Cell cell, long tick) {
        furnaces.occupied(cell, tick);
        forget();
    }

    List<Batch> batches() { return furnaces.batches(); }
    List<Batch> keptBy(String body) { return batches().stream().filter(b -> body.equals(b.keeper)).toList(); }

    /** A cooked batch of {@code body}'s, or of anyone's when it is null. */
    Optional<Batch> ready(String body, long tick) { return furnaces.ready(body, tick); }

    /** The one of these still cooking that is done first; empty when none is. */
    static Optional<Batch> cooking(Collection<Batch> batches, long tick) { return CrewFurnaces.cooking(batches, tick); }

    /** The one of these that is cooked but could not be emptied, to be tried again first; empty when none is. */
    static Optional<Batch> unemptied(Collection<Batch> batches, long tick) { return CrewFurnaces.unemptied(batches, tick); }

    void left(String body) { furnaces.left(body); }

    /** Gives the batches nobody keeps to this body. */
    void adopt(String body) { furnaces.adopt(body); }

    /** The job is over: its batches go, no other job's (not those of a build it gathers for). */
    void releaseAll() {
        furnaces.releaseAll();
        steps.clear();
    }

    List<Map<String, Object>> snapshot() { return furnaces.snapshot(); }

    /** Drops the steps of batches the crew no longer has. */
    private void forget() {
        var live = batches();
        steps.keySet().removeIf(b -> live.stream().noneMatch(l -> l == b));
    }
}
