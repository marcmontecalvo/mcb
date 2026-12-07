package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The job's furnaces and what cooks in them. The job, not a body, owns a batch, so it outlives the body
 * that loaded it and any other can collect it; the furnace stays claimed in the job's name until then.
 */
final class FurnaceBook {
    /** How long a furnace found holding someone else's work is left alone. */
    static final long OCCUPIED_TICKS = 1200;
    static final long RETRY_TICKS = 100;
    private static final String FURNACE = "minecraft:furnace";

    static final class Batch {
        final Cell cell;
        final GatherStep.Smelt step;
        private final int outputPerInput;
        /** The body whose wants it counts towards; null once that body left. */
        String keeper;
        int count;
        long readyTick = Long.MAX_VALUE;
        long retryTick;
        /** A body is loading or emptying it right now. */
        boolean busy = true;

        private Batch(Cell cell, GatherStep.Smelt step, String keeper, int outputPerInput) {
            this.cell = cell;
            this.step = step;
            this.keeper = keeper;
            this.outputPerInput = outputPerInput;
        }

        int output() { return count * outputPerInput; }
        boolean cooking() { return readyTick != Long.MAX_VALUE; }
        long due() { return Math.max(readyTick, retryTick); }
    }

    private final String jobId;
    private final ClaimTable claims;
    private final WorldView world;
    private final GamePack pack;
    /** Furnace to the tick until which it holds someone else's work (0: it does not). */
    private final Map<Cell, Long> furnaces = new TreeMap<>();
    private final Map<Cell, Batch> batches = new LinkedHashMap<>();

    FurnaceBook(String jobId, ClaimTable claims, WorldView world, GamePack pack) {
        this.jobId = jobId;
        this.claims = claims;
        this.world = world;
        this.pack = pack;
    }

    void note(Cell cell) { furnaces.putIfAbsent(cell, 0L); }

    /** Keeps the claims of what cooks and drops what is no longer a furnace. */
    void tick(long tick) {
        furnaces.keySet().removeIf(cell -> {
            String state = world.state(cell);
            boolean gone = state != null && !BlockState.name(state).equals(FURNACE);
            if (gone) close(cell);
            return gone;
        });
        batches.keySet().forEach(cell -> claims.claim(key(cell), jobId, tick));
    }

    List<Cell> cells() { return List.copyOf(furnaces.keySet()); }

    /** A furnace of the job's that is not taken up by someone else's work. */
    Optional<Cell> any(long tick) {
        return furnaces.entrySet().stream().filter(e -> e.getValue() <= tick).map(Map.Entry::getKey).findFirst();
    }

    /** The nearest furnace nothing cooks in and nobody holds. */
    Optional<Cell> free(Cell near, long tick) {
        return furnaces.entrySet().stream().filter(e -> e.getValue() <= tick && !batches.containsKey(e.getKey())
            && !claims.heldByOther(key(e.getKey()), jobId, tick)).map(Map.Entry::getKey)
            .min(Comparator.comparingLong(near::distanceSquared));
    }

    Batch open(Cell cell, GatherStep.Smelt step, String keeper, long tick) {
        claims.claim(key(cell), jobId, tick);
        var batch = new Batch(cell, step, keeper, pack.recipes().get(step.recipeId()).count());
        batches.put(cell, batch);
        return batch;
    }

    void close(Cell cell) {
        batches.remove(cell);
        claims.release(key(cell), jobId);
    }

    void occupied(Cell cell, long tick) {
        close(cell);
        furnaces.replace(cell, tick + OCCUPIED_TICKS);
    }

    List<Batch> batches() { return List.copyOf(batches.values()); }
    List<Batch> keptBy(String body) { return batches.values().stream().filter(b -> body.equals(b.keeper)).toList(); }

    /** A cooked batch of {@code body}'s, or of anyone's when it is null. */
    Optional<Batch> ready(String body, long tick) {
        return batches.values().stream().filter(b -> !b.busy && b.due() <= tick && (body == null || body.equals(b.keeper))).findFirst();
    }

    /** The one of these still cooking that is done first; empty when none is. */
    static Optional<Batch> cooking(List<Batch> batches, long tick) {
        return batches.stream().filter(b -> !b.busy && b.cooking() && b.readyTick > tick).min(Comparator.comparingLong(b -> b.readyTick));
    }

    /** The one of these that is cooked but could not be emptied, to be tried again first; empty when none is. */
    static Optional<Batch> unemptied(List<Batch> batches, long tick) {
        return batches.stream().filter(b -> !b.busy && b.cooking() && b.readyTick <= tick && b.retryTick > tick)
            .min(Comparator.comparingLong(b -> b.retryTick));
    }

    void left(String body) {
        batches.values().stream().filter(b -> body.equals(b.keeper)).forEach(b -> b.keeper = null);
    }

    /** Gives the batches nobody keeps to this body. */
    void adopt(String body) {
        batches.values().stream().filter(b -> b.keeper == null).forEach(b -> b.keeper = body);
    }

    void releaseAll() { List.copyOf(batches.keySet()).forEach(this::close); }

    List<Map<String, Object>> snapshot() {
        return batches.values().stream().map(b -> Map.<String, Object>of("cell", b.cell.text(), "owner", b.keeper == null ? "" : b.keeper,
            "item", b.step.result(), "count", b.count, "ready_tick", b.cooking() ? b.readyTick : 0)).toList();
    }

    private static ClaimKey key(Cell cell) { return ClaimKey.zone("furnace:" + cell.text()); }
}
