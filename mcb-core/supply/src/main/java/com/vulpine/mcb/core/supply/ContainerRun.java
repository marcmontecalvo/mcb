package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * One container op end to end, shared by Fetch and Stow: walk to the chest, take its claim for
 * the op only, size the op to what is really there, run it, tell the ledger what the chest now
 * holds. A stale ledger is never a failure: an op that finds the chest not as believed turns
 * into a peek at once (reported as STALE so the caller can note it) and the peek's result
 * corrects the ledger. The claim is released whenever a result other than STALE is returned.
 */
final class ContainerRun {
    enum Kind {
        /** The op settled and the ledger was updated. */
        OK,
        /** Nothing left to move by the time the body stood at the chest. */
        EMPTY,
        /** The chest is gone (broken while walking, or not a container any more). */
        GONE,
        /** A stale ledger: the run goes on as a peek of the same chest; call {@link #tick} again. */
        STALE,
        /** The chest cannot be used now (walk or reach failure); {@code reason} says why. */
        BLOCKED
    }

    /** {@code op} is the op that settled (a stale op ends as a PEEK); {@code moved} says items changed hands. */
    record Result(Kind kind, ContainerOp op, String reason, boolean moved) {}

    private enum Phase { IDLE, WALK, ACT }

    private static final long CLAIM_TTL = 20;
    private static final Result WAIT = new Result(Kind.OK, ContainerOp.PEEK, "wait", false);

    private final SupplyLedger ledger;
    private final Body body;

    private Phase phase = Phase.IDLE;
    private Cell cell;
    private ContainerOp op;
    private Map<String, Integer> items = Map.of();
    private Action action;
    private Map<String, Integer> before = Map.of();
    private Cell claimed;
    private boolean deferred;
    private Set<Cell> othersCells = Set.of();

    ContainerRun(SupplyLedger ledger, Body body) {
        this.ledger = ledger;
        this.body = body;
    }

    /** Starts the walk to {@code at}; {@code want} is what to move (ignored for PEEK). */
    void start(Cell at, ContainerOp kind, Map<String, Integer> want) {
        cell = at;
        op = kind;
        items = want;
        phase = Phase.WALK;
    }

    /** When the last walk failed {@link Action#OTHERS_CELLS}: the cells of other jobs its only way edits; else empty. */
    Set<Cell> othersCells() {
        return othersCells;
    }

    boolean idle() {
        return phase == Phase.IDLE;
    }

    void cancel() {
        if (action != null && action.status() == Action.Status.RUNNING) body.cancel();
        action = null;
        releaseClaim();
        phase = Phase.IDLE;
    }

    /** Advances the op; null while it is running, waiting for the claim or retrying next tick. */
    Result tick(long tick) {
        while (true) {
            if (action != null) {
                if (action.status() == Action.Status.RUNNING) return null;
                Action done = action;
                action = null;
                Result r = settle(done, tick);
                if (r != null) return r;
                if (deferred) {
                    deferred = false;
                    return null;
                }
            } else if (phase == Phase.WALK) {
                action = body.goTo(Goal.reachToUse(cell), ledger.walkRules());
            } else {
                Result r = act(tick);
                if (r == WAIT) return null;
                if (r != null) return r;
            }
        }
    }

    /** On arrival: claim the chest for the op, size the op to what is still there, start it. */
    private Result act(long tick) {
        if (ledger.container(cell).isEmpty()) return end(Kind.GONE, "", false); // broken while walking
        if (!ledger.claims().claim(ClaimKey.container(cell), body.id(), tick, CLAIM_TTL)) return WAIT;
        claimed = cell;
        Map<String, Integer> request = new LinkedHashMap<>();
        if (op != ContainerOp.PEEK) {
            // Another body's result may have changed the ledger during the walk.
            items.forEach((item, n) -> {
                int most = op == ContainerOp.WITHDRAW ? ledger.available(cell, item, body.id(), tick)
                    : body.inventory().count(item);
                if (Math.min(n, most) > 0) request.put(item, Math.min(n, most));
            });
            if (request.isEmpty()) return end(Kind.EMPTY, "", false);
        }
        before = new TreeMap<>(body.inventory().counts());
        action = body.container(cell, op, request);
        return null;
    }

    private Result settle(Action done, long tick) {
        boolean ok = done.status() == Action.Status.DONE;
        if (phase == Phase.WALK) {
            if (ok) phase = Phase.ACT;
            else if (done.reason().equals("busy") || Action.hindered(done.reason())) deferred = true; // asked again, not written off
            else {
                othersCells = done.othersCells();
                return end(Kind.BLOCKED, done.reason(), false);
            }
            return null;
        }
        if (ok) {
            ledger.observe(cell, done.items(), tick, body.id());
            return end(Kind.OK, "", moved());
        }
        switch (done.reason()) {
            case "busy" -> {
                releaseClaim();
                deferred = true;
                return null;
            }
            case "not_a_container" -> {
                ledger.forget(cell);
                return end(Kind.GONE, "", false);
            }
            case "missing_item", "inventory_full", "container_full" -> {
                if (op == ContainerOp.PEEK) return end(Kind.BLOCKED, done.reason(), false);
                Result stale = new Result(Kind.STALE, op, done.reason(), moved());
                op = ContainerOp.PEEK; // look again right now, we are standing at it
                items = Map.of();
                phase = Phase.ACT;
                return stale;
            }
            default -> {
                return end(Kind.BLOCKED, done.reason(), false); // out_of_reach, no_line_of_sight, cannot_open, ...
            }
        }
    }

    private boolean moved() {
        return items.keySet().stream().anyMatch(i -> body.inventory().count(i) != before.getOrDefault(i, 0));
    }

    private Result end(Kind kind, String reason, boolean moved) {
        releaseClaim();
        phase = Phase.IDLE;
        return new Result(kind, op, reason, moved);
    }

    private void releaseClaim() {
        if (claimed != null) ledger.claims().release(ClaimKey.container(claimed), body.id());
        claimed = null;
    }
}
