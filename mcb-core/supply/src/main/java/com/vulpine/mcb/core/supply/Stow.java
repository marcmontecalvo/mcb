package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.supply.SupplyLedger.Container;
import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Puts away what the job no longer needs ({@link SupplyRules#junk}: tools, food, scaffold items
 * and shulker boxes stay; dirt goes only while scaffolding is carried): the end step of a job
 * and a mid-job "put leftovers away" step, the caller decides when. Deposits into the nearest
 * known container with room for all of it, else the roomiest given only what fits there; a chest
 * that turns out fuller than believed is peeked (the ledger learns what it holds) and asked again
 * for what fits, and left out if it refuses twice. DONE when nothing is left to stow or no
 * container takes it; FAILED only on {@code cancel}. A stow told what to give puts away those items
 * instead, whatever the job needs (a load another body is waiting for).
 */
public final class Stow implements Task {
    private static final int BOX_SLOTS = 27;
    /** Ops per stow: a backstop, like Fetch's. */
    private static final int MAX_OPS = 30;
    private static final int MAX_DECISIONS = 8;

    private final SupplyLedger ledger;
    private final Body body;
    private final Map<String, Integer> give;
    private final ContainerRun run;
    private final Set<Cell> excluded = new TreeSet<>();
    /** Chests whose deposit was refused once (the ledger was stale); a second refusal leaves them out. */
    private final Set<Cell> refused = new TreeSet<>();
    private final Map<String, Integer> stowed = new TreeMap<>();

    private Status status = Status.RUNNING;
    private String reason = "";
    private Cell cell;
    private Map<String, Integer> before = Map.of();
    private int ops;

    /** @param give what to put away, by item and count; null: whatever the job no longer needs */
    Stow(SupplyLedger ledger, Body body, Map<String, Integer> give) {
        this.ledger = ledger;
        this.body = body;
        this.give = give == null ? null : Map.copyOf(give);
        this.run = new ContainerRun(ledger, body);
    }

    @Override
    public Status tick(long tick) {
        for (int i = 0; i < MAX_DECISIONS && status == Status.RUNNING; i++) {
            if (run.idle() ? !plan() : !settle(tick)) break;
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
        run.cancel();
        status = Status.FAILED;
        reason = "cancelled";
    }

    /** Items deposited so far. */
    public Map<String, Integer> stowed() {
        return new TreeMap<>(stowed);
    }

    private Map<String, Integer> junk() {
        var inv = body.inventory();
        if (give != null) {
            Map<String, Integer> left = new TreeMap<>();
            give.forEach((item, n) -> {
                int k = Math.min(n - stowed.getOrDefault(item, 0), inv.count(item));
                if (k > 0) left.put(item, k);
            });
            return left;
        }
        return SupplyRules.junk(inv.counts(), ledger.need(), ledger.facts(), inv.count(ItemIds.SCAFFOLDING) > 0);
    }

    /** Starts the next deposit; false when it ended (nothing to stow, or nowhere to put it). */
    private boolean plan() {
        Map<String, Integer> junk = junk();
        if (ops >= MAX_OPS || junk.isEmpty()) {
            status = Status.DONE;
            return false;
        }
        Container into = box(junk);
        if (into == null && give != null) {
            Container unopened = ledger.containers().stream().filter(c -> !c.known() && !excluded.contains(c.cell()))
                .min(Comparator.comparingDouble((Container c) -> body.pose().distanceTo(c.cell()))
                    .thenComparing(Container::cell)).orElse(null);
            if (unopened != null) {
                cell = unopened.cell();
                before = Map.of();
                ops++;
                run.start(cell, ContainerOp.PEEK, Map.of());
                return true;
            }
        }
        if (into == null) {
            status = Status.DONE;
            return false;
        }
        ops++;
        cell = into.cell();
        before = new TreeMap<>(body.inventory().counts());
        // A box with room for only part gets that part: a body may refuse a request that does not fit whole.
        int room = BOX_SLOTS - ledger.facts().slots(into.contents());
        run.start(cell, ContainerOp.DEPOSIT, SupplyRules.fitSlots(junk, room, ledger.facts()));
        return true;
    }

    /** Nearest known container with room for all of it, else the one with the most room; null if none. */
    private Container box(Map<String, Integer> junk) {
        int needed = ledger.facts().slots(junk);
        Container roomiest = null;
        int most = 0;
        for (Container c : ledger.containers().stream().filter(c -> c.known() && !excluded.contains(c.cell()))
            .sorted(Comparator.comparingDouble((Container c) -> body.pose().distanceTo(c.cell()))
                .thenComparing(Container::cell)).toList()) {
            int room = BOX_SLOTS - ledger.facts().slots(c.contents());
            if (room >= needed) return c;
            if (room > most) {
                most = room;
                roomiest = c;
            }
        }
        return roomiest;
    }

    /** Takes the op's result; false while it is still running. */
    private boolean settle(long tick) {
        ContainerRun.Result r = run.tick(tick);
        if (r == null) return false;
        // A refused deposit may still have moved part of the request (the live body's ops are partial).
        before.forEach((item, n) -> {
            int gone = n - body.inventory().count(item);
            if (gone > 0) stowed.merge(item, gone, Integer::sum);
        });
        if (r.kind() == ContainerRun.Kind.STALE) {
            // The peek that follows corrects the ledger, so the next request is sized to what the chest
            // really has room for; a chest that refuses a second time is not asked again.
            if (!refused.add(cell)) excluded.add(cell);
            before = new TreeMap<>(body.inventory().counts()); // the peek moves nothing
            return true;
        }
        // A chest that took nothing (or could not be used) is not asked again; a peek takes nothing by nature.
        boolean tookNothing = r.op() != ContainerOp.PEEK && !r.moved();
        if (r.kind() != ContainerRun.Kind.OK || tookNothing) excluded.add(cell);
        return true;
    }
}
