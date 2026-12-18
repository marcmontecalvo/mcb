package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.world.Cell;
import java.util.Locale;

/** Fuels and loads one furnace. It is over once the batch cooks; {@link CollectFurnace} empties it. */
final class LoadFurnace extends WorkTask {
    private enum Phase { START, WALK, PEEK, FUEL, LOAD }

    private final GatherStep.Smelt step;
    private final Cell furnace;
    private final FurnaceBook book;
    private final WalkRules rules;
    private final int cookTicks;
    private final int fuelTicks;
    private final int batchSize;
    private Batch batch;
    private int nextLoad;
    private Phase phase = Phase.START;

    LoadFurnace(GatherOps ops, GatherStep.Smelt step, Cell furnace, FurnaceBook book, GamePack pack, WalkRules rules) {
        super(ops);
        this.step = step;
        this.furnace = furnace;
        this.book = book;
        this.rules = rules;
        var recipe = pack.recipes().get(step.recipeId());
        cookTicks = recipe.cookTicks();
        fuelTicks = pack.items().fuelTicks(step.fuel());
        batchSize = Math.min(Math.min(step.count(), pack.items().stackSize(step.ingredient())),
            pack.items().stackSize(step.result()) / recipe.count());
    }

    @Override void advance(long tick) {
        if (phase == Phase.START) {
            batch = book.open(furnace, step, ops.body.id(), tick);
            phase = Phase.WALK;
            ops.walk(tick, Goal.reachToUse(furnace), furnace, rules.withPurpose(WalkPurpose.SMELT));
            return;
        }
        var result = ops.poll(tick);
        if (result == null) return;
        if (!result.ok()) {
            stop(result.reason());
            return;
        }
        if (phase == Phase.WALK) {
            action(tick, Phase.PEEK, FurnaceOrder.peek());
            return;
        }
        var state = result.action().furnace().orElse(null);
        if (state == null) {
            stop("missing_furnace_state");
            return;
        }
        switch (phase) {
            case PEEK -> prepare(tick, state);
            case FUEL -> load(tick);
            default -> loaded(tick, state);
        }
    }

    private void prepare(long tick, FurnaceState state) {
        if (!state.input().empty() || !state.output().empty()) {
            book.occupied(furnace, tick);
            fail("furnace_occupied");
            return;
        }
        int have = ops.body.inventory().count(step.ingredient());
        int fuel = ops.body.inventory().count(step.fuel());
        int inSlot = step.fuel().equals(state.fuel().item()) ? state.fuel().count() : 0;
        long capacity = (long) (fuel + inSlot) * fuelTicks / cookTicks;
        nextLoad = (int) Math.min(Math.min(batchSize, have), capacity);
        if (nextLoad == 0) {
            stop(have == 0 ? "missing_smelting_input" : "missing_fuel");
            return;
        }
        int needed = Math.max(0, Math.ceilDiv(nextLoad * cookTicks, fuelTicks) - inSlot);
        if (needed == 0) load(tick);
        else action(tick, Phase.FUEL, FurnaceOrder.fuel(step.fuel(), needed));
    }

    private void load(long tick) {
        // From here the input may be in the furnace even if the body is taken away before it says so.
        cooks(tick, nextLoad);
        action(tick, Phase.LOAD, FurnaceOrder.load(step.ingredient(), nextLoad));
    }

    private void loaded(long tick, FurnaceState state) {
        if (state.input().empty()) {
            stop("furnace_input_missing");
            return;
        }
        cooks(tick, state.input().count());
        batch.busy = false;
        done();
    }

    private void cooks(long tick, int count) {
        batch.count = count;
        batch.readyTick = tick + (long) count * cookTicks;
    }

    private void action(long tick, Phase next, FurnaceOrder order) {
        phase = next;
        ops.start(tick, "furnace_" + order.kind().name().toLowerCase(Locale.ROOT), furnace, () -> ops.body.furnace(furnace, order));
    }

    /**
     * Before the input is touched (the walk, the look) it stops and gives the furnace back. From the fuel on, finishing
     * is the clean point: the fuel is in, and the batch is booked as cooking for {@link CollectFurnace}.
     */
    @Override void wrapUp() {
        if (phase == Phase.FUEL || phase == Phase.LOAD) return;
        ops.cancel();
        if (batch != null) book.close(furnace);
        stopShort();
    }

    private void stop(String why) {
        book.close(furnace);
        failUnlessHindered(why);
    }

    @Override public void cancel() {
        if (batch != null && batch.cooking()) batch.busy = false;
        else if (batch != null) book.close(furnace);
        super.cancel();
    }
}
