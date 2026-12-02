package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.supply.SupplyRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** Moves an exact selection of items into or out of one chest, sized again at the open chest. */
final class Delivery extends WorkTask {
    enum Why { DELIVER, BRING_HELP, MAKE_ROOM, FETCH_HELP }
    private enum Phase { WALK, CLAIM, PEEK, MOVE, VERIFY }
    private final SupplyLedger supply;
    private final Why why;
    private final Cell cell;
    private final Supplier<Map<String, Integer>> requested;
    /** What the trip set out with: its reason, whatever the share asks for when it gets there. */
    private final Set<String> carried;
    private final WalkRules rules;
    private final ClaimKey key;
    private final int sign;
    private Phase phase = Phase.WALK;
    private Map<String, Integer> before;
    private Map<String, Integer> order = Map.of();
    private Map<String, Integer> moved = Map.of();

    Delivery(GatherOps ops, SupplyLedger supply, Why why, Cell cell, Supplier<Map<String, Integer>> requested, WalkRules rules) {
        super(ops);
        this.supply = supply;
        this.why = why;
        this.cell = cell;
        this.requested = requested;
        this.carried = Set.copyOf(requested.get().keySet());
        this.rules = rules;
        this.key = ClaimKey.container(cell);
        this.sign = why == Why.FETCH_HELP ? 1 : -1;
        supply.addContainer(cell);
    }

    Why why() { return why; }
    Cell cell() { return cell; }
    Map<String, Integer> moved() { return moved; }
    boolean arrived() { return phase != Phase.WALK; }

    /**
     * On the way to the chest it stops, the items stay held. Once at the chest (claimed, looked into, moving, checking)
     * finishing is the clean point: a half-made move is settled by the census, and what moved is counted.
     */
    @Override void wrapUp() {
        if (phase != Phase.WALK) return;
        ops.cancel();
        stopShort();
    }

    /**
     * A trip that brings carries what the share needs, all of it: with one item no longer the share's, the cargo is
     * not what the trip was made for. A trip that makes room puts away what the share does not need, so it stops once
     * the share needs any of it. A trip for the help of others has nothing to do with the share.
     */
    @Override boolean serves(Set<String> sought) {
        if (why == Why.FETCH_HELP) return true;
        return why == Why.MAKE_ROOM ? carried.stream().noneMatch(sought::contains) : sought.containsAll(carried);
    }

    @Override void advance(long tick) {
        if (phase == Phase.CLAIM) {
            if (ops.board.take(key, tick)) peek(tick, Phase.PEEK);
            else defer("delivery_chest_claimed");
            return;
        }
        if (!ops.active()) {
            ops.walk(tick, Goal.reachToUse(cell), cell, rules);
            return;
        }
        var result = ops.poll(tick);
        if (result == null) return;
        if (phase == Phase.MOVE) {
            census();
            if (!result.ok() && !moved.isEmpty()) {
                peek(tick, Phase.VERIFY);
                return;
            }
        }
        if (!result.ok()) {
            if (result.reason().equals("not_a_container")) supply.forget(cell);
            // Another body in the way, cells another job took, a motor out of time: the chest is fine, ask again.
            if (phase == Phase.WALK && Action.hindered(result.reason())) defer(result.reason());
            else fail(result.reason());
            return;
        }
        switch (phase) {
            case WALK -> {
                phase = Phase.CLAIM;
                if (ops.board.take(key, tick)) peek(tick, Phase.PEEK);
            }
            case PEEK -> move(tick, result.action().items());
            case MOVE, VERIFY -> {
                supply.observe(cell, result.action().items(), tick, ops.body.id());
                if (moved.isEmpty()) fail("delivery_no_change");
                else done();
            }
            default -> throw new IllegalStateException("unexpected delivery phase " + phase);
        }
    }

    private void peek(long tick, Phase next) {
        phase = next;
        ops.start(tick, "delivery_peek", cell, () -> ops.body.container(cell, ContainerOp.PEEK, Map.of()));
    }

    private void move(long tick, Map<String, Integer> stock) {
        supply.observe(cell, stock, tick, ops.body.id());
        before = ops.body.inventory().counts();
        var facts = supply.facts();
        boolean out = why == Why.FETCH_HELP;
        var present = new LinkedHashMap<String, Integer>();
        var source = out ? stock : before;
        requested.get().forEach((item, count) -> {
            int n = Math.min(count, source.getOrDefault(item, 0));
            if (n > 0) present.put(item, n);
        });
        int slots = BoxSlots.of(supply.world().state(cell));
        if (slots == 0) {
            supply.forget(cell);
            fail("not_a_container");
            return;
        }
        var into = out ? ops.body.inventory() : new Inventory(stock, Math.max(0, slots - facts.slots(stock)));
        order = SupplyRules.fitFree(present, into, facts);
        if (order.isEmpty()) {
            fail(present.isEmpty() ? "delivery_items_missing" : out ? "inventory_full" : "delivery_container_full");
            return;
        }
        phase = Phase.MOVE;
        ops.start(tick, out ? "fetch_help" : "deliver", cell,
            () -> ops.body.container(cell, out ? ContainerOp.WITHDRAW : ContainerOp.DEPOSIT, order));
    }

    private void census() {
        var found = new LinkedHashMap<String, Integer>();
        order.forEach((item, n) -> {
            int change = sign * (ops.body.inventory().count(item) - before.getOrDefault(item, 0));
            if (Math.min(n, change) > 0) found.put(item, Math.min(n, change));
        });
        moved = Map.copyOf(found);
    }
}
