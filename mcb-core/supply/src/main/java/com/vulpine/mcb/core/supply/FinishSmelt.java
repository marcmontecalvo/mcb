package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.crew.CrewFurnaces;
import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.job.Task;
import java.util.Map;
import java.util.Optional;

/**
 * Comes back to a batch of the job's ({@link StartSmelt}) and takes what cooked, then puts it in the chests
 * ({@link SupplyLedger#stow}) like any other stock. A batch the take emptied is closed; one still cooking stays the
 * job's with what is left; one gone cold with input in it is someone else's furnace now and is left alone. A furnace
 * the body could not reach or use is tried again after {@link CrewFurnaces#RETRY_TICKS}.
 */
public final class FinishSmelt implements Task {
    public static final String EMPTIED = "furnace_was_emptied";
    public static final String INCOMPLETE = "smelt_incomplete";
    public static final String NOT_COLLECTED = "furnace_output_not_collected";
    private static final int DEFAULT_COOK_TICKS = 200;

    private enum Phase { WALK, TAKE, STOW }

    private final SupplyLedger ledger;
    private final Body body;
    private final Batch batch;
    private Status status = Status.RUNNING;
    private String reason = "";
    private Phase phase = Phase.WALK;
    private Action action;
    private Stow stow;
    private int got;
    /** What the body carried of the result before the take. */
    private int carried;
    /** Set once the take is settled: how the task ends after the stow. */
    private Status after = Status.DONE;
    private String afterReason = "";

    public FinishSmelt(SupplyLedger ledger, Body body, Batch batch) {
        this.ledger = ledger;
        this.body = body;
        this.batch = batch;
    }

    /** The cooked batch {@code body} should collect: its own first, else any of the job's. */
    public static Optional<FinishSmelt> next(SupplyLedger ledger, Body body, long tick) {
        Furnaces furnaces = ledger.furnaces();
        return furnaces.ready(body.id(), tick).or(() -> furnaces.ready(null, tick))
            .map(b -> new FinishSmelt(ledger, body, b));
    }

    /** What the take brought out (0 until it did). */
    public int got() {
        return got;
    }

    @Override
    public Status tick(long tick) {
        for (int i = 0; i < 4 && status == Status.RUNNING; i++) {
            if (!step(tick)) break;
        }
        return status;
    }

    @Override
    public String reason() {
        return reason;
    }

    @Override
    public void cancel() {
        if (status != Status.RUNNING) return;
        if (action != null && action.status() == Action.Status.RUNNING) body.cancel();
        if (stow != null) stow.cancel();
        if (phase != Phase.STOW) batch.busy = false;
        end(Status.FAILED, "cancelled");
    }

    private boolean step(long tick) {
        if (phase == Phase.STOW) return stow(tick);
        if (!ledger.furnaces().hold(batch, tick)) return retry(tick, CrewFurnaces.FURNACE + "_claimed");
        batch.busy = true;
        if (action == null) {
            carried = body.inventory().count(batch.result);
            action = phase == Phase.WALK ? body.goTo(Goal.reachToUse(batch.cell), ledger.walkRules().withPurpose(WalkPurpose.SMELT))
                : body.furnace(batch.cell, FurnaceOrder.take());
        }
        if (action.status() == Action.Status.RUNNING) return false;
        Action done = action;
        action = null;
        if (done.status() == Action.Status.FAILED) {
            if (done.reason().equals("busy") || Action.hindered(done.reason())) return false;
            return retry(tick, done.reason());
        }
        if (phase == Phase.WALK) {
            phase = Phase.TAKE;
            return true;
        }
        return took(done, tick);
    }

    /** Settles the batch by what the take left in the furnace, then stows what came out. */
    private boolean took(Action take, long tick) {
        got = Math.max(0, body.inventory().count(batch.result) - carried);
        FurnaceState state = take.furnace().orElse(null);
        if (state == null || !state.output().empty()) return retry(tick, NOT_COLLECTED);
        if (state.input().empty()) {
            ledger.furnaces().close(batch.cell);
            if (got == 0) settle(Status.FAILED, EMPTIED);
        } else if (state.lit() && batch.ingredient.equals(state.input().item())) {
            int cook = cookTicks();
            batch.count = state.input().count();
            batch.readyTick = tick + Math.max(1, (long) Math.ceil(cook * (batch.count - state.progress())));
            batch.busy = false;
        } else {
            ledger.furnaces().occupied(batch.cell, tick);
            settle(Status.FAILED, INCOMPLETE);
        }
        if (got == 0) return end(after, afterReason);
        stow = ledger.stow(body, Map.of(batch.result, got));
        phase = Phase.STOW;
        return true;
    }

    private boolean stow(long tick) {
        Status s = stow.tick(tick);
        if (s == Status.RUNNING) return false;
        // What did not fit stays carried: the build's next fetch counts it like any carried stock.
        return end(after, afterReason);
    }

    /** The batch could not be emptied now: it is tried again after a while. */
    private boolean retry(long tick, String why) {
        batch.busy = false;
        batch.retryTick = tick + CrewFurnaces.RETRY_TICKS;
        return end(Status.FAILED, why);
    }

    private void settle(Status to, String why) {
        after = to;
        afterReason = why;
    }

    private int cookTicks() {
        return ledger.recipes().producing(batch.result).stream().filter(r -> r.id().equals(batch.recipeId))
            .findFirst().map(Recipe::cookTicks).filter(t -> t > 0).orElse(DEFAULT_COOK_TICKS)
            / Station.FURNACE.cookSpeed();
    }

    /** Always false: the tick loop stops when the task ended. */
    private boolean end(Status to, String why) {
        status = to;
        reason = why;
        return false;
    }
}
