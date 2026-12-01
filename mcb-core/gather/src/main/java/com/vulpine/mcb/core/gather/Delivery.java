package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.supply.SupplyRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;

/** Deposits an exact selection of items, including equipment when the requested product is a tool. */
final class Delivery extends WorkTask {
    private enum Phase { WALK, CLAIM, PEEK, DEPOSIT, VERIFY }
    private final SupplyLedger supply;
    private final Cell cell;
    private final Map<String, Integer> requested;
    private final WalkRules rules;
    private final ClaimKey key;
    private Phase phase = Phase.WALK;
    private Map<String, Integer> before;
    private Map<String, Integer> sent = Map.of();

    Delivery(GatherOps ops, SupplyLedger supply, Cell cell, Map<String, Integer> requested, WalkRules rules) {
        super(ops);
        this.supply = supply;
        this.cell = cell;
        this.requested = requested;
        this.rules = rules;
        this.key = ClaimKey.container(cell);
        supply.addContainer(cell);
    }

    Map<String, Integer> sent() { return sent; }

    @Override void advance(long tick) {
        if (phase == Phase.CLAIM) {
            if (ops.board.take(key, tick)) peek(tick, Phase.PEEK);
            else ops.idle(tick, "delivery_chest_claimed", false);
            return;
        }
        if (!ops.active()) {
            ops.walk(tick, Goal.reachToUse(cell), cell, rules);
            return;
        }
        var result = ops.poll(tick);
        if (result == null) return;
        if (phase == Phase.DEPOSIT) {
            census();
            if (!result.ok() && !sent.isEmpty()) {
                peek(tick, Phase.VERIFY);
                return;
            }
        }
        if (!result.ok()) {
            if (result.reason().equals("not_a_container")) supply.forget(cell);
            fail(result.reason());
            return;
        }
        switch (phase) {
            case WALK -> {
                phase = Phase.CLAIM;
                if (ops.board.take(key, tick)) peek(tick, Phase.PEEK);
            }
            case PEEK -> deposit(tick, result.action().items());
            case DEPOSIT, VERIFY -> {
                supply.observe(cell, result.action().items(), tick);
                if (sent.isEmpty()) fail("delivery_no_change");
                else done();
            }
            default -> throw new IllegalStateException("unexpected delivery phase " + phase);
        }
    }

    private void peek(long tick, Phase next) {
        phase = next;
        ops.start(tick, "delivery_peek", cell, () -> ops.body.container(cell, ContainerOp.PEEK, Map.of()));
    }

    private void deposit(long tick, Map<String, Integer> stock) {
        supply.observe(cell, stock, tick);
        before = ops.body.inventory().counts();
        var present = new LinkedHashMap<String, Integer>();
        requested.forEach((item, count) -> {
            int left = Math.min(count, before.getOrDefault(item, 0));
            if (left > 0) present.put(item, left);
        });
        var facts = supply.facts();
        int slots = Math.max(0, 27 - facts.slots(stock));
        var order = SupplyRules.fitFree(present, new Inventory(stock, slots), facts);
        if (order.isEmpty()) {
            fail(present.isEmpty() ? "delivery_items_missing" : "delivery_container_full");
            return;
        }
        phase = Phase.DEPOSIT;
        ops.start(tick, "deliver", cell, () -> ops.body.container(cell, ContainerOp.DEPOSIT, order));
    }

    private void census() {
        var moved = new LinkedHashMap<String, Integer>();
        requested.forEach((i, n) -> {
            int sentCount = Math.min(n, before.getOrDefault(i, 0) - ops.body.inventory().count(i));
            if (sentCount > 0) moved.put(i, sentCount);
        });
        sent = Map.copyOf(moved);
    }
}
