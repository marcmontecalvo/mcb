package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.StallWatch;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;

final class FurnaceBatch extends WorkTask {
    private enum Phase { CLAIM, WALK, PEEK, FUEL, LOAD, COOK, RETURN, TAKE }

    private final GatherStep.Smelt step;
    private final Cell furnace;
    private final WalkRules rules;
    private final ClaimKey key;
    private final int cookTicks;
    private final int fuelTicks;
    private final int outputPerInput;
    private final int batchSize;
    private int before;
    private int loaded;
    private int nextLoad;
    private long readyTick;
    private long deadline;
    private Phase phase = Phase.CLAIM;

    FurnaceBatch(GatherOps ops, GatherStep.Smelt step, Cell furnace, GamePack pack, WalkRules rules) {
        super(ops);
        this.step = step;
        this.furnace = furnace;
        this.rules = rules;
        key = ClaimKey.zone("furnace:" + furnace.text());
        var recipe = pack.recipes().get(step.recipeId());
        cookTicks = recipe.cookTicks();
        outputPerInput = recipe.count();
        fuelTicks = pack.items().fuelTicks(step.fuel());
        batchSize = Math.min(Math.min(step.count(), pack.items().stackSize(step.ingredient())),
            pack.items().stackSize(step.result()) / outputPerInput);
    }

    long readyTick() { return readyTick; }
    boolean cooking() { return phase == Phase.COOK; }

    Map<String, Object> snapshot() {
        return Map.of("cell", furnace.text(), "owner", ops.body.id(), "item", step.result(), "count", loaded,
            "ready_tick", readyTick);
    }

    @Override void advance(long tick) {
        if (phase == Phase.CLAIM) {
            if (!ops.board.take(key, tick)) {
                ops.idle(tick, "furnace_claimed", false);
                return;
            }
            before = ops.body.inventory().count(step.result());
            walk(tick, Phase.WALK);
            return;
        }
        if (phase == Phase.COOK) {
            if (tick < readyTick) ops.idle(tick, "furnace_cooking", true);
            else walk(tick, Phase.RETURN);
            return;
        }
        var result = ops.poll(tick);
        if (result == null) return;
        if (!result.ok()) {
            ops.board.release(key);
            fail(result.reason());
            return;
        }
        if (phase == Phase.WALK) {
            action(tick, Phase.PEEK, FurnaceOrder.peek());
        } else if (phase == Phase.RETURN) {
            if (ops.board.take(key, tick)) action(tick, Phase.TAKE, FurnaceOrder.take());
            else fail("furnace_claim_lost");
        } else {
            var state = result.action().furnace().orElse(null);
            if (state == null) {
                fail("missing_furnace_state");
                return;
            }
            settled(tick, state);
        }
    }

    private void settled(long tick, FurnaceState state) {
        switch (phase) {
            case PEEK -> prepare(tick, state);
            case FUEL -> action(tick, Phase.LOAD, FurnaceOrder.load(step.ingredient(), nextLoad));
            case LOAD -> {
                loaded = state.input().count();
                if (loaded <= 0) {
                    fail("furnace_input_missing");
                    return;
                }
                readyTick = tick + (long) loaded * cookTicks;
                deadline = readyTick + 2L * cookTicks;
                ops.board.holdUntil(key, tick, deadline - tick + StallWatch.STALL_TICKS);
                phase = Phase.COOK;
                ops.wait = "furnace_cooking";
            }
            case TAKE -> {
                int got = ops.body.inventory().count(step.result()) - before;
                if (got > 0) {
                    ops.smelted += got;
                    before += got;
                }
                if (!state.input().empty() && state.lit() && tick < deadline) {
                    readyTick = tick + Math.max(1, (int) Math.ceil(cookTicks * (1 - state.progress())));
                    phase = Phase.COOK;
                } else {
                    ops.board.release(key);
                    if (state.output().empty() && state.input().empty() && got > 0) done();
                    else if (!state.output().empty()) fail("furnace_output_not_collected");
                    else fail("smelt_incomplete");
                }
            }
            default -> throw new IllegalStateException("unexpected furnace phase " + phase);
        }
    }

    private void prepare(long tick, FurnaceState state) {
        if (!state.output().empty() && state.output().item().equals(step.result())) {
            action(tick, Phase.TAKE, FurnaceOrder.take());
            return;
        }
        if (!state.input().empty() || !state.output().empty()) {
            fail("furnace_occupied");
            return;
        }
        int have = ops.body.inventory().count(step.ingredient());
        int fuel = ops.body.inventory().count(step.fuel());
        int fuelInSlot = step.fuel().equals(state.fuel().item()) ? state.fuel().count() : 0;
        long capacity = (long) (fuel + fuelInSlot) * fuelTicks / cookTicks;
        nextLoad = (int) Math.min(Math.min(batchSize, have), capacity);
        if (nextLoad == 0) {
            fail(have == 0 ? "missing_smelting_input" : "missing_fuel");
            return;
        }
        int needed = Math.max(0, Math.ceilDiv(nextLoad * cookTicks, fuelTicks) - fuelInSlot);
        if (needed == 0) action(tick, Phase.LOAD, FurnaceOrder.load(step.ingredient(), nextLoad));
        else action(tick, Phase.FUEL, FurnaceOrder.fuel(step.fuel(), needed));
    }

    private void walk(long tick, Phase next) {
        phase = next;
        ops.walk(tick, Goal.reachToUse(furnace), furnace, rules);
    }

    private void action(long tick, Phase next, FurnaceOrder order) {
        phase = next;
        ops.start(tick, "furnace_" + order.kind().name().toLowerCase(java.util.Locale.ROOT), furnace,
            () -> ops.body.furnace(furnace, order));
    }
}
