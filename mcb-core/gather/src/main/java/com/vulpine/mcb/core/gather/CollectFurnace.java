package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;

/** Takes a cooked batch. Whatever goes wrong on the way, the job keeps the record until the furnace is seen empty. */
final class CollectFurnace extends WorkTask {
    private enum Phase { START, WALK, TAKE }

    private final Batch batch;
    private final FurnaceBook book;
    private final int cookTicks;
    private final WalkRules rules;
    private int before;
    private Phase phase = Phase.START;

    CollectFurnace(GatherOps ops, Batch batch, FurnaceBook book, int cookTicks, WalkRules rules) {
        super(ops);
        this.batch = batch;
        this.book = book;
        this.cookTicks = cookTicks;
        this.rules = rules;
    }

    Batch batch() { return batch; }

    @Override void advance(long tick) {
        if (phase == Phase.START) {
            batch.busy = true;
            phase = Phase.WALK;
            ops.walk(tick, Goal.reachToUse(batch.cell), batch.cell, rules.withPurpose(WalkPurpose.SMELT));
            return;
        }
        var result = ops.poll(tick);
        if (result == null) return;
        if (!result.ok()) {
            retry(tick, result.reason());
        } else if (phase == Phase.WALK) {
            phase = Phase.TAKE;
            before = ops.body.inventory().count(batch.result);
            ops.start(tick, "furnace_take", batch.cell, () -> ops.body.furnace(batch.cell, FurnaceOrder.take()));
        } else {
            taken(tick, result.action().furnace().orElse(null));
        }
    }

    private void taken(long tick, FurnaceState state) {
        if (state == null) {
            retry(tick, "missing_furnace_state");
            return;
        }
        int got = ops.body.inventory().count(batch.result) - before;
        if (got > 0) ops.smelted += got;
        if (!state.output().empty()) {
            retry(tick, "furnace_output_not_collected");
        } else if (state.input().empty()) {
            book.close(batch.cell);
            if (got > 0) done();
            else fail("furnace_was_emptied");
        } else if (state.lit()) {
            batch.count = state.input().count();
            batch.readyTick = tick + Math.max(1, (long) Math.ceil(cookTicks * (batch.count - state.progress())));
            batch.busy = false;
            done();
        } else {
            book.occupied(batch.cell, tick);
            fail("smelt_incomplete");
        }
    }

    private void retry(long tick, String why) {
        batch.busy = false;
        batch.retryTick = tick + FurnaceBook.RETRY_TICKS;
        failUnlessHindered(why);
    }

    /**
     * Not yet at the furnace, it stops with the record kept: the batch is still to be taken later. Once the take has
     * begun, finishing is the clean point: what the furnace gives is in the inventory or the record says what is left.
     */
    @Override void wrapUp() {
        if (phase == Phase.TAKE) return;
        ops.cancel();
        batch.busy = false;
        stopShort();
    }

    @Override public void cancel() {
        batch.busy = false;
        super.cancel();
    }
}
