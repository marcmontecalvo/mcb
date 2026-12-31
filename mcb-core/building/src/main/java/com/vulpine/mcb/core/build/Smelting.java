package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.supply.FinishSmelt;
import com.vulpine.mcb.core.supply.Furnaces;
import com.vulpine.mcb.core.supply.SmeltPlan;
import com.vulpine.mcb.core.supply.StartSmelt;
import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The build's furnaces, as a player uses them: what the house needs smelted (glass from sand) goes in while the walls
 * go up, and comes out when it is cooked, so nobody stands at the furnace while there is building to do. One body of the
 * crew starts a smelt at a time ({@link SmeltPlan} counts what cooks already, so the next one starts what is still short);
 * a start that failed is not tried again for {@link #RETRY_TICKS}. What cooks for the house is no reason to fetch it
 * from elsewhere ({@link #waitFor}) and holds a job that ends with its structure until it is collected ({@link #ready}).
 */
final class Smelting {
    /** A smelt that could not be started is looked at again after this long, unless something it rests on changed. */
    static final long RETRY_TICKS = 200;
    /** Ticks until a crew on a wide site that found nothing to smelt looks again: there something changes on every tick. */
    static final long LOOK_AGAIN_TICKS = 100;
    /** The structure cells a job that ends with its structure has still to place for a smelt to be worth starting. */
    static final int STRUCTURE_AHEAD = 100;
    static final String COOKING = "furnace_cooking";

    private final Crew crew;
    /** The body starting a smelt now, or null. */
    private String starting;
    /** No smelt is started before this tick: the last one failed. */
    private long retryAt;
    /** A crew on a wide site that found nothing to smelt does not look again before this tick. */
    private long lookAt;
    /** What the last plan for each body found nothing to smelt on: it is made again when that changes. */
    private final Map<String, List<Object>> nothing = new HashMap<>();
    /** The batch each body is collecting, and why the last try at a batch failed (until it is collected). */
    private final Map<String, Cell> collecting = new HashMap<>();
    private final Map<Cell, String> uncollected = new HashMap<>();
    /** The waits the host was told of: (body, furnace, ready tick). */
    private final Set<List<Object>> told = new HashSet<>();

    Smelting(Crew crew) {
        this.crew = crew;
    }

    private Furnaces furnaces() {
        return crew.ledger().furnaces();
    }

    /**
     * Nobody goes down a tower to the furnace while its structure goes up: two bots at a time climbed 200 blocks down for it after each
     * restart, and one fell on the way (live tower, December 30). Who is down there for boxes does it, or the crew once the structure is done.
     */
    private boolean tooFarDown(Cell feet, long tick) {
        return crew.haul.up(tick) && furnaces().cells().stream().allMatch(c -> Trips.far(feet, c))
            && crew.ledger().containerCells().stream().mapToInt(Cell::y).min().orElse(feet.y()) < feet.y() - Trips.FLOOR;
    }

    /** What {@code body} does at the furnaces now: collect what cooked, else start what the house will need; or nothing. */
    Optional<Task> next(Body body, long tick) {
        if (tooFarDown(body.pose().cell(), tick)) return Optional.empty();
        Optional<Batch> cooked = furnaces().ready(body.id(), tick).or(() -> furnaces().ready(null, tick));
        if (cooked.isPresent()) {
            collecting.put(body.id(), cooked.get().cell);
            return Optional.of(new FinishSmelt(crew.ledger(), body, cooked.get()));
        }
        if (starting != null || tick < retryAt || tick < lookAt || crew.supplies.unopened() || !worthStarting(tick)) return Optional.empty();
        Map<String, Integer> unbuilt = crew.work(tick).plan().unbuilt();
        List<Object> key = List.of(unbuilt, crew.ledger().stored(), furnaces().pendingOutput(), furnaces().free(tick).size());
        if (key.equals(nothing.get(body.id()))) return Optional.empty();
        Optional<SmeltPlan.Order> order = SmeltPlan.plan(crew.ledger(), body.id(), unbuilt, tick);
        if (order.isEmpty()) {
            nothing.put(body.id(), key);
            if (crew.wide()) lookAt = tick + LOOK_AGAIN_TICKS;
            return Optional.empty();
        }
        nothing.clear();
        starting = body.id();
        return Optional.of(new StartSmelt(crew.ledger(), body, order.get()));
    }

    /**
     * Smelting is started ahead of need: always while the details go in, and while the structure goes up unless the job
     * ends with the structure and there is too little of it left for what cooks to matter before then.
     */
    boolean worthStarting(long tick) {
        return switch (crew.phase()) {
            case DETAILS -> true;
            case STRUCTURE -> crew.options.until() == null
                || crew.work(tick).plan().places().stream().filter(PlaceCell::structure).count() >= STRUCTURE_AHEAD;
            default -> false;
        };
    }

    /**
     * The smelt {@code task} of {@code body} ended: a start that failed waits {@link #RETRY_TICKS} before the next. A
     * batch that could not be collected for the same reason twice in a row is given up: its furnace is left alone as one
     * holding someone else's work ({@link Furnaces#occupied}), and what it was to give is short again.
     */
    void ended(String body, Task task, boolean done, long tick) {
        if (task instanceof FinishSmelt) {
            Cell cell = collecting.remove(body);
            if (cell == null) return;
            if (done || furnaces().batch(cell).isEmpty()) {
                uncollected.remove(cell);
            } else if (task.reason().equals(uncollected.put(cell, task.reason()))) {
                uncollected.remove(cell);
                furnaces().occupied(cell, tick);
            }
            return;
        }
        if (!(task instanceof StartSmelt) || !body.equals(starting)) return;
        starting = null;
        if (!done) retryAt = tick + RETRY_TICKS;
    }

    /** The body left (or was stopped mid-trip): another may start the smelt or collect the batch. */
    void gone(String body) {
        if (body.equals(starting)) starting = null;
        collecting.remove(body);
        nothing.remove(body);
    }

    /**
     * Some batch of the crew's in scope, whoever loaded it, cooks (or is cooked and not yet collected) an item of
     * {@code items} or one they are made of: the ingots of a lantern's nuggets.
     */
    private Optional<Batch> cookingFor(Map<String, Integer> items) {
        if (items.isEmpty()) return Optional.empty();
        return furnaces().allBatches().stream()
            .filter(b -> b.cooking() && SmeltPlan.feeds(crew.ledger().recipes(), b.result, items.keySet()))
            .min(Comparator.comparingLong(b -> b.readyTick));
    }

    /** A batch of the job's is cooked and waits to be collected. */
    boolean ready(long tick) {
        return furnaces().ready(null, tick).isPresent();
    }

    /**
     * The idle bodies wait for what cooks for {@code items}: the host is told once for each body and batch, with when it
     * is done and where. False when nothing cooks for them.
     */
    boolean waitFor(Map<String, Integer> items, Iterable<String> idle, long tick) {
        Optional<Batch> batch = cookingFor(items);
        if (batch.isEmpty()) return false;
        Batch b = batch.get();
        if (b.readyTick <= tick) return true;
        Cell cell = b.cell;
        for (String body : idle) {
            if (!told.add(List.of(body, cell, b.readyTick))) continue;
            crew.ctx.hub().emit(crew.jobId, "job_wait", Map.of("body", body, "reason", COOKING, "end", b.readyTick,
                "cell", cell.text()));
        }
        return true;
    }
}
