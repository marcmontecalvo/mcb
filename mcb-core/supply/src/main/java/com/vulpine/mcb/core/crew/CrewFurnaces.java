package com.vulpine.mcb.core.crew;

import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The crew's furnaces and what cooks in them. Every job of the crew reads the furnaces its scope accepts, so a
 * furnace one job placed serves the next. A batch belongs to the job that loaded it (its {@code owner}), not to a
 * body: it outlives the body and any body of that job can collect it. The furnace stays claimed
 * ({@link #key}) in the owner's name while the owner ticks. A job that ends either drops its batches
 * ({@link #releaseOwnedBy}) or leaves them cooking for the crew ({@link #orphanOwnedBy}); a later job takes those
 * up ({@link #inherit}), as it does a batch whose owner stopped ticking without a word (its claim lapsed).
 *
 * <p>{@code owner} null in a query means any job's batches. Ticks only.
 */
public final class CrewFurnaces {
    /** How long a furnace found holding someone else's work is left alone. */
    public static final long OCCUPIED_TICKS = 1200;
    /** How long a batch that could not be emptied waits before it is tried again. */
    public static final long RETRY_TICKS = 100;
    public static final String FURNACE = "minecraft:furnace";

    /** One load of one furnace: what goes in, what comes out, and where the job stands with it. */
    public static final class Batch {
        public final Cell cell;
        public final String recipeId;
        public final String ingredient;
        public final String fuel;
        public final String result;
        public final int outputPerInput;
        /** The body whose wants it counts towards; null once that body left. */
        public String keeper;
        /** Items in the input slot still to cook (all of them once loaded). */
        public int count;
        /** When the last of {@link #count} is cooked; {@code Long.MAX_VALUE} until loaded. */
        public long readyTick = Long.MAX_VALUE;
        /** Not to be tried again before this tick (a take that left the output in). */
        public long retryTick;
        /** A body is loading or emptying it right now. */
        public boolean busy = true;
        private String owner;
        private ClaimTable claims;

        private Batch(Cell cell, String owner, Recipe recipe, String ingredient, String fuel, String keeper,
                      ClaimTable claims) {
            this.cell = cell;
            this.owner = owner;
            this.recipeId = recipe.id();
            this.ingredient = ingredient;
            this.fuel = fuel;
            this.result = recipe.output();
            this.outputPerInput = recipe.count();
            this.keeper = keeper;
            this.claims = claims;
        }

        /** The job whose batch it is; null while it waits for one ({@link #orphanOwnedBy}). */
        public String owner() { return owner; }
        public int output() { return count * outputPerInput; }
        public boolean cooking() { return readyTick != Long.MAX_VALUE; }
        public long due() { return Math.max(readyTick, retryTick); }

        private boolean ownedBy(String job) { return job == null || job.equals(owner); }

        private void release() {
            if (owner != null && claims != null) claims.release(key(cell), owner);
        }
    }

    private final Supplier<WorldView> world;
    /** Furnace to the tick until which it holds someone else's work (0: it does not). */
    private final Map<Cell, Long> furnaces = new TreeMap<>();
    private final Map<Cell, Batch> batches = new LinkedHashMap<>();

    /** {@code world} may give null (not known yet): nothing is pruned then. */
    public CrewFurnaces(Supplier<WorldView> world) {
        this.world = Objects.requireNonNull(world);
    }

    /** The claim a batch keeps on its furnace. */
    public static ClaimKey key(Cell cell) {
        return ClaimKey.zone("furnace:" + cell.text());
    }

    public void note(Cell cell) {
        furnaces.putIfAbsent(cell, 0L);
    }

    public List<Cell> cells(Predicate<Cell> inScope) {
        return furnaces.keySet().stream().filter(inScope).toList();
    }

    /** A furnace in scope that is not taken up by someone else's work. */
    public Optional<Cell> any(Predicate<Cell> inScope, long tick) {
        return furnaces.entrySet().stream().filter(e -> e.getValue() <= tick && inScope.test(e.getKey()))
            .map(Map.Entry::getKey).findFirst();
    }

    /** The nearest furnace in scope nothing cooks in and nobody but {@code owner} holds. */
    public Optional<Cell> free(Cell near, Predicate<Cell> inScope, ClaimTable claims, String owner, long tick) {
        return free(inScope, claims, owner, tick).stream().min(Comparator.comparingLong(near::distanceSquared));
    }

    /** Every furnace in scope nothing cooks in and nobody but {@code owner} holds. */
    public List<Cell> free(Predicate<Cell> inScope, ClaimTable claims, String owner, long tick) {
        return furnaces.entrySet().stream()
            .filter(e -> e.getValue() <= tick && inScope.test(e.getKey()) && !batches.containsKey(e.getKey())
                && !claims.heldByOther(key(e.getKey()), owner, tick))
            .map(Map.Entry::getKey).toList();
    }

    /** The batch at {@code cell}, whoever's. */
    public Optional<Batch> batch(Cell cell) {
        return Optional.ofNullable(batches.get(cell));
    }

    /** {@code owner}'s batches in scope (anyone's for null), in the order they were opened. */
    public List<Batch> batches(String owner, Predicate<Cell> inScope) {
        return batches.values().stream().filter(b -> b.ownedBy(owner) && inScope.test(b.cell)).toList();
    }

    /** What the batches in scope, anyone's, are still to give: item to count, until each is collected. */
    public Map<String, Integer> pendingOutput(Predicate<Cell> inScope) {
        Map<String, Integer> out = new TreeMap<>();
        for (Batch b : batches(null, inScope)) if (b.output() > 0) out.merge(b.result, b.output(), Integer::sum);
        return out;
    }

    /** A cooked batch of {@code owner}'s, kept by {@code body} (anyone's batch / any keeper for null). */
    public Optional<Batch> ready(String owner, String body, Predicate<Cell> inScope, long tick) {
        return batches(owner, inScope).stream()
            .filter(b -> !b.busy && b.due() <= tick && (body == null || body.equals(b.keeper))).findFirst();
    }

    /** The one of {@code owner}'s batches still cooking that is done first. */
    public Optional<Batch> cooking(String owner, Predicate<Cell> inScope, long tick) {
        return cooking(batches(owner, inScope), tick);
    }

    /** The one of {@code owner}'s batches cooked but not emptied, to be tried again first. */
    public Optional<Batch> unemptied(String owner, Predicate<Cell> inScope, long tick) {
        return unemptied(batches(owner, inScope), tick);
    }

    /** The one of these still cooking that is done first; empty when none is. */
    public static Optional<Batch> cooking(Collection<Batch> batches, long tick) {
        return batches.stream().filter(b -> !b.busy && b.cooking() && b.readyTick > tick)
            .min(Comparator.comparingLong(b -> b.readyTick));
    }

    /** The one of these that is cooked but could not be emptied, to be tried again first; empty when none is. */
    public static Optional<Batch> unemptied(Collection<Batch> batches, long tick) {
        return batches.stream().filter(b -> !b.busy && b.cooking() && b.readyTick <= tick && b.retryTick > tick)
            .min(Comparator.comparingLong(b -> b.retryTick));
    }

    /** {@link #open(Cell, String, Recipe, String, String, String, ClaimTable, long)} with the recipe's first input. */
    public Batch open(Cell cell, String owner, Recipe recipe, String fuel, String keeper, ClaimTable claims, long tick) {
        return open(cell, owner, recipe, recipe.inputs().getFirst().options().getFirst(), fuel, keeper, claims, tick);
    }

    /** {@code owner} starts loading the furnace at {@code cell} with {@code ingredient} (busy): it is claimed and noted. */
    public Batch open(Cell cell, String owner, Recipe recipe, String ingredient, String fuel, String keeper,
                      ClaimTable claims, long tick) {
        note(cell);
        claims.claim(key(cell), owner, tick);
        Batch batch = new Batch(cell, owner, recipe, ingredient, fuel, keeper, claims);
        batches.put(cell, batch);
        return batch;
    }

    /** The batch at {@code cell} is over: its owner's claim goes with it. */
    public void close(Cell cell) {
        Batch b = batches.remove(cell);
        if (b != null) b.release();
    }

    /** The furnace holds someone else's work: the batch is dropped and the furnace left alone for a while. */
    public void occupied(Cell cell, long tick) {
        close(cell);
        furnaces.replace(cell, tick + OCCUPIED_TICKS);
    }

    /** {@code body} left {@code owner}'s job: its batches are nobody's to count towards until adopted. */
    public void left(String owner, String body) {
        for (Batch b : batches.values()) if (b.ownedBy(owner) && body.equals(b.keeper)) b.keeper = null;
    }

    /** Gives {@code owner}'s batches in scope that nobody keeps to {@code body}. */
    public void adopt(String owner, String body, Predicate<Cell> inScope) {
        for (Batch b : batches(owner, inScope)) if (b.keeper == null) b.keeper = body;
    }

    /** Drops what in scope is no longer a furnace (with its batch) and keeps {@code owner}'s batches claimed. */
    public void tick(String owner, ClaimTable claims, Predicate<Cell> inScope, long tick) {
        WorldView w = world.get();
        if (w != null) {
            furnaces.keySet().removeIf(cell -> {
                if (!inScope.test(cell)) return false;
                String state = w.state(cell);
                boolean gone = state != null && !BlockState.name(state).equals(FURNACE);
                if (gone) close(cell);
                return gone;
            });
        }
        for (Batch b : batches(owner, inScope)) {
            claims.claim(key(b.cell), owner, tick);
            b.claims = claims;
        }
    }

    /**
     * {@code owner} takes up the batches in scope nobody owns: those a job that ended left cooking, and those whose
     * owner's claim lapsed (it stopped ticking). Returns the ones taken.
     */
    public List<Batch> inherit(String owner, ClaimTable claims, Predicate<Cell> inScope, long tick) {
        List<Batch> taken = new ArrayList<>();
        for (Batch b : batches(null, inScope)) {
            if (owner.equals(b.owner)) continue;
            boolean lapsed = b.owner == null || b.claims == null || b.claims.owner(key(b.cell), tick).isEmpty();
            if (!lapsed || !claims.claim(key(b.cell), owner, tick)) continue;
            b.owner = owner;
            b.claims = claims;
            taken.add(b);
        }
        return taken;
    }

    /** {@code owner}'s job is over and so are its batches; nobody else's are touched. */
    public void releaseOwnedBy(String owner) {
        for (Batch b : batches(Objects.requireNonNull(owner), c -> true)) close(b.cell);
    }

    /**
     * {@code owner}'s job is over, what it loaded cooks on: those batches lose their claims and the next job of the
     * crew inherits them. One never loaded is dropped.
     */
    public void orphanOwnedBy(String owner) {
        for (Batch b : batches(Objects.requireNonNull(owner), c -> true)) {
            if (!b.cooking()) {
                close(b.cell);
                continue;
            }
            b.release();
            b.owner = null;
            b.claims = null;
            b.busy = false;
        }
    }

    public List<Map<String, Object>> snapshot(Predicate<Cell> inScope) {
        return batches(null, inScope).stream().map(b -> Map.<String, Object>of("cell", b.cell.text(),
            "job", b.owner == null ? "" : b.owner, "owner", b.keeper == null ? "" : b.keeper, "item", b.result,
            "count", b.count, "ready_tick", b.cooking() ? b.readyTick : 0L)).toList();
    }
}
