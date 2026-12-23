package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.supply.ChestLids;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.supply.SupplyRules;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

/** Moves an exact selection of items into or out of one chest, sized again at the open chest. */
final class Delivery extends WorkTask {
    enum Why { DELIVER, BRING_HELP, MAKE_ROOM, FETCH_HELP }
    private enum Phase {
        WALK, CLAIM, PEEK, MOVE, VERIFY, CLEAR_WALK, CLEAR_BREAK, PUT_WALK, PUT_PLACE;

        boolean recovering() { return ordinal() >= CLEAR_WALK.ordinal(); }
    }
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
    /** The stances the chest could not be opened from, and why it was last refused; null when nothing was refused. */
    private final Set<Cell> avoid = new TreeSet<>();
    private String refusal;
    /** The block on the lid being cleared, what it is, how many of it were held before, and where it goes next. */
    private Cell lid;
    private String lidState;
    private String lidItem;
    private int lidBefore;
    private boolean lidWasStation;
    private Cell spot;
    private final Set<Cell> taken = new TreeSet<>();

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
            startStep(tick);
            return;
        }
        var result = ops.poll(tick);
        if (result == null) return;
        if (phase.recovering()) {
            recover(result, tick);
            return;
        }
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
            else if (phase != Phase.WALK && refused(result.reason())) return;
            else fail(phase == Phase.WALK && refusal != null ? refusal : result.reason());
            return;
        }
        switch (phase) {
            case WALK -> {
                // A walk that stood where the last try failed has no other stance to give.
                if (refusal != null && avoid.contains(ops.body.pose().cell())) {
                    fail(refusal);
                    return;
                }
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

    private void startStep(long tick) {
        switch (phase) {
            case CLEAR_WALK -> ops.walk(tick, Goal.reachToBreak(lid), lid, rules.withPurpose(WalkPurpose.CHEST));
            case CLEAR_BREAK -> ops.start(tick, "delivery_clear", lid, () -> {
                lidBefore = ops.body.inventory().count(lidItem);
                return ops.body.breakBlock(lid, ChestLids.breakTool(lidState, ops.body.inventory()));
            });
            case PUT_WALK -> ops.walk(tick, Goal.reachToPlace(spot, lidItem), spot, rules.withPurpose(WalkPurpose.CHEST));
            case PUT_PLACE -> ops.start(tick, "delivery_put", spot, () -> ops.body.placeBlock(spot, lidItem));
            default -> ops.walk(tick, Goal.reachToUse(cell, avoid), cell, rules.withPurpose(WalkPurpose.CHEST));
        }
    }

    /**
     * The chest would not open. A block on its lid is broken (and put down elsewhere if it came into the inventory); a
     * chest not seen or not reached is tried from another stance. False when nothing can be done: the reason stands.
     */
    private boolean refused(String reason) {
        switch (reason) {
            case "cannot_open" -> {
                refusal = reason;
                ChestLids.Blocker blocker = ChestLids.blocker(supply.world(), cell,
                    c -> supply.isProtected(c) || rules.protectedCells().contains(c),
                    rules.others(), Set.of());
                if (blocker == null) return false;
                if (blocker.othersOwned()) {
                    defer(Action.OTHERS_CELLS);
                    return true;
                }
                lid = blocker.cell();
                lidState = blocker.state();
                lidItem = BlockState.name(lidState);
                // Breaking it makes the ledger forget the table; where it is put down is where the job's table now is.
                lidWasStation = supply.station(Recipe.Station.CRAFTING_TABLE).filter(lid::equals).isPresent();
                taken.clear();
                taken.add(lid);
                taken.add(cell);
                taken.add(cell.offset(0, 1, 0));
                BoxSlots.otherHalf(cell, supply.world()::state).ifPresent(other -> {
                    taken.add(other);
                    taken.add(other.offset(0, 1, 0));
                });
                phase = Phase.CLEAR_WALK;
                return true;
            }
            case "no_line_of_sight", "out_of_reach" -> {
                refusal = reason;
                avoid.add(ops.body.pose().cell());
                phase = Phase.WALK;
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    /** One step of making the chest usable again settled. */
    private void recover(GatherOps.Result result, long tick) {
        String reason = result.reason();
        if (!result.ok() && (reason.equals("busy") || Action.hindered(reason))) {
            ops.hindered(tick, reason); // asked again, nothing written off
            return;
        }
        switch (phase) {
            case CLEAR_WALK -> {
                if (result.ok()) phase = Phase.CLEAR_BREAK;
                else if (reason.equals(Action.OTHERS_CELLS)) defer(Action.OTHERS_CELLS);
                else fail(refusal);
            }
            case CLEAR_BREAK -> {
                if (!result.ok()) fail(refusal);
                else if (ops.body.inventory().count(lidItem) > lidBefore) putDown();
                else phase = Phase.WALK;
            }
            case PUT_WALK -> {
                if (result.ok()) phase = Phase.PUT_PLACE;
                else {
                    taken.add(spot);
                    putDown();
                }
            }
            case PUT_PLACE -> {
                if (result.ok()) {
                    if (lidWasStation) supply.noteStation(Recipe.Station.CRAFTING_TABLE, spot);
                    phase = Phase.WALK;
                } else {
                    taken.add(spot);
                    putDown();
                }
            }
            default -> throw new IllegalStateException("unexpected delivery phase " + phase);
        }
    }

    /** The next free spot for what was taken off the lid; with none left it stays in the inventory. */
    private void putDown() {
        spot = null;
        for (int asks = 0; asks < 32 && spot == null; asks++) {
            var found = supply.spots().near(cell, ops.body.pose().cell(), taken);
            if (found.isEmpty()) break;
            if (supply.isProtected(found.get())) taken.add(found.get());
            else spot = found.get();
        }
        phase = spot == null ? Phase.WALK : Phase.PUT_WALK;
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
        var source = out ? ItemKey.byId(stock) : before;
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
