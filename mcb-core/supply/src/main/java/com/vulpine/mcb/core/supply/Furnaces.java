package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.crew.CrewFurnaces;
import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * One job's view of the crew's {@link CrewFurnaces}: the furnaces and batches its scope accepts, claimed in its
 * {@link ClaimTable} under {@link #owner}. It sees every batch in scope (a furnace another job cooks in is not free,
 * what it will give counts as {@link #pendingOutput}) but loads, collects and gives up only its own.
 */
public final class Furnaces {
    private final CrewFurnaces crew;
    private final String owner;
    private final ClaimTable claims;
    private final Predicate<Cell> inScope;
    /** Told of each furnace the job notes or loads: it stays in the job's scope. */
    private final Consumer<Cell> own;

    Furnaces(CrewFurnaces crew, String owner, ClaimTable claims, Predicate<Cell> inScope, Consumer<Cell> own) {
        this.crew = Objects.requireNonNull(crew);
        this.owner = Objects.requireNonNull(owner);
        this.claims = Objects.requireNonNull(claims);
        this.inScope = Objects.requireNonNull(inScope);
        this.own = Objects.requireNonNull(own);
    }

    /** A view of every furnace of {@code crew} (no scope), for a job with no {@link SupplyLedger} of its own. */
    public static Furnaces of(CrewFurnaces crew, String owner, ClaimTable claims) {
        return new Furnaces(crew, owner, claims, c -> true, c -> { });
    }

    /** The name the job's batches and furnace claims are held under. */
    public String owner() { return owner; }

    /** A furnace the job placed or found: the crew's from now on, in this job's scope whatever it says. */
    public void note(Cell cell) {
        own.accept(cell);
        crew.note(cell);
    }

    public List<Cell> cells() { return crew.cells(inScope); }

    /** A furnace in scope not taken up by someone else's work. */
    public Optional<Cell> any(long tick) { return crew.any(inScope, tick); }

    /** The nearest furnace in scope nothing cooks in and no one else holds. */
    public Optional<Cell> free(Cell near, long tick) { return crew.free(near, inScope, claims, owner, tick); }

    /** Every furnace in scope nothing cooks in and no one else holds. */
    public List<Cell> free(long tick) { return crew.free(inScope, claims, owner, tick); }

    /** What every batch in scope, any job's, is still to give. */
    public Map<String, Integer> pendingOutput() { return crew.pendingOutput(inScope); }

    public List<Batch> batches() { return crew.batches(owner, inScope); }

    /** Every batch in scope, any job's: what cooks for the crew, whoever loaded it. */
    public List<Batch> allBatches() { return crew.batches(null, inScope); }

    /** The batch at {@code cell}, whoever's. */
    public Optional<Batch> batch(Cell cell) { return crew.batch(cell); }

    /** A cooked batch of the job's kept by {@code body}, or by anyone when it is null. */
    public Optional<Batch> ready(String body, long tick) { return crew.ready(owner, body, inScope, tick); }

    public Optional<Batch> cooking(long tick) { return crew.cooking(owner, inScope, tick); }

    public Optional<Batch> unemptied(long tick) { return crew.unemptied(owner, inScope, tick); }

    /** Starts a batch of {@code recipe}'s first input. */
    public Batch open(Cell cell, Recipe recipe, String fuel, String keeper, long tick) {
        return open(cell, recipe, recipe.inputs().getFirst().options().getFirst(), fuel, keeper, tick);
    }

    /** Starts a batch of {@code ingredient} (busy until the body loading it says otherwise). */
    public Batch open(Cell cell, Recipe recipe, String ingredient, String fuel, String keeper, long tick) {
        own.accept(cell);
        return crew.open(cell, owner, recipe, ingredient, fuel, keeper, claims, tick);
    }

    /** Keeps the batch's furnace claimed in its owner's name while a body works it; false when someone else holds it. */
    public boolean hold(Batch batch, long tick) {
        return batch.owner() != null && claims.claim(CrewFurnaces.key(batch.cell), batch.owner(), tick);
    }

    public void close(Cell cell) { crew.close(cell); }

    public void occupied(Cell cell, long tick) { crew.occupied(cell, tick); }

    public void left(String body) { crew.left(owner, body); }

    public void adopt(String body) { crew.adopt(owner, body, inScope); }

    /** Each tick the job runs: prunes broken furnaces in scope, keeps the job's batches claimed. */
    public void tick(long tick) { crew.tick(owner, claims, inScope, tick); }

    /** Takes up the batches in scope nobody owns (a phase that ended left them cooking). */
    public List<Batch> inherit(long tick) { return crew.inherit(owner, claims, inScope, tick); }

    /** The job is over: its batches go, nobody else's. */
    public void releaseAll() { crew.releaseOwnedBy(owner); }

    /** The job is over but what it loaded cooks on for the next job of the crew to {@link #inherit}. */
    public void handOver() { crew.orphanOwnedBy(owner); }

    public List<Map<String, Object>> snapshot() { return crew.snapshot(inScope); }
}
