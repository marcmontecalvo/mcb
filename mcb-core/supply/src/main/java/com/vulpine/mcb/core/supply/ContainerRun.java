package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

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

    private enum Phase { IDLE, WALK, ACT, CLEAR_WALK, CLEAR_BREAK, PUT_WALK, PUT_PLACE }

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
    /** The stances the chest could not be opened from, and why it was last refused; clear when nothing was refused. */
    private final Set<Cell> avoid = new TreeSet<>();
    private String refusal;
    /** The block on the lid being cleared, what it is, how many of it were held before, and where it goes next. */
    private Cell lid;
    private String lidItem;
    private int lidBefore;
    private boolean lidWasStation;
    private Cell spot;
    private final Set<Cell> taken = new TreeSet<>();

    ContainerRun(SupplyLedger ledger, Body body) {
        this.ledger = ledger;
        this.body = body;
    }

    /** Starts the walk to {@code at}; {@code want} is what to move (ignored for PEEK). */
    void start(Cell at, ContainerOp kind, Map<String, Integer> want) {
        cell = at;
        op = kind;
        items = want;
        avoid.clear();
        refusal = null;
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
            } else if (phase != Phase.ACT && phase != Phase.IDLE) {
                action = begin();
            } else {
                Result r = act(tick);
                if (r == WAIT) return null;
                if (r != null) return r;
            }
        }
    }

    /** The action the current step is: a walk or the work done where it ends. */
    private Action begin() {
        return switch (phase) {
            case WALK -> body.goTo(Goal.reachToUse(cell, avoid), ledger.walkRules());
            case CLEAR_WALK -> body.goTo(Goal.reachToBreak(lid), ledger.walkRules());
            case CLEAR_BREAK -> {
                lidBefore = body.inventory().count(lidItem);
                yield body.breakBlock(lid);
            }
            case PUT_WALK -> body.goTo(Goal.reachToPlace(spot, lidItem), ledger.walkRules());
            case PUT_PLACE -> body.placeBlock(spot, lidItem);
            default -> throw new IllegalStateException("unexpected phase " + phase);
        };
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
        if (phase != Phase.ACT && phase != Phase.IDLE) return settleStep(done, ok);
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
            case "cannot_open" -> {
                refusal = done.reason();
                return clearLid();
            }
            case "no_line_of_sight", "out_of_reach" -> {
                // Not seen or not reached from here: a player steps somewhere else and tries again.
                releaseClaim();
                refusal = done.reason();
                avoid.add(body.pose().cell());
                phase = Phase.WALK;
                return null;
            }
            default -> {
                return end(Kind.BLOCKED, done.reason(), false);
            }
        }
    }

    /** A block on the lid: it is broken and, if it came into the inventory, put down elsewhere; then the chest is tried again. */
    private Result clearLid() {
        releaseClaim();
        Cell up = cell.offset(0, 1, 0);
        String state = ledger.world() == null ? null : ledger.world().state(up);
        if (state == null || BlockState.isAir(state) || ledger.isProtected(up)) return end(Kind.BLOCKED, refusal, false);
        lid = up;
        lidItem = BlockState.name(state);
        // Breaking it makes the ledger forget the table; where it is put down is where the job's table now is.
        lidWasStation = ledger.station(Recipe.Station.CRAFTING_TABLE).filter(lid::equals).isPresent();
        taken.clear();
        taken.add(lid);
        taken.add(cell);
        phase = Phase.CLEAR_WALK;
        return null;
    }

    /** One of the steps that make the chest usable again: the walk to it, the clearing of its lid, the put-down. */
    private Result settleStep(Action done, boolean ok) {
        String reason = done.reason();
        boolean again = reason.equals("busy") || Action.hindered(reason); // asked again, not written off
        switch (phase) {
            case WALK -> {
                if (ok) {
                    // A walk that stood where the last try failed has no other stance to give.
                    if (refusal != null && avoid.contains(body.pose().cell())) return end(Kind.BLOCKED, refusal, false);
                    phase = Phase.ACT;
                } else if (again) deferred = true;
                else {
                    othersCells = done.othersCells();
                    return end(Kind.BLOCKED, refusal != null ? refusal : reason, false);
                }
            }
            case CLEAR_WALK -> {
                if (ok) phase = Phase.CLEAR_BREAK;
                else if (again) deferred = true;
                else return end(Kind.BLOCKED, refusal, false);
            }
            case CLEAR_BREAK -> {
                if (ok) {
                    if (body.inventory().count(lidItem) > lidBefore) putDown();
                    else phase = Phase.WALK;
                } else if (again) deferred = true;
                else return end(Kind.BLOCKED, refusal, false);
            }
            case PUT_WALK -> {
                if (ok) phase = Phase.PUT_PLACE;
                else if (again) deferred = true;
                else {
                    taken.add(spot);
                    putDown();
                }
            }
            case PUT_PLACE -> {
                if (ok) {
                    if (lidWasStation) ledger.noteStation(Recipe.Station.CRAFTING_TABLE, spot);
                    phase = Phase.WALK;
                } else if (again) deferred = true;
                else {
                    taken.add(spot);
                    putDown();
                }
            }
            default -> throw new IllegalStateException("unexpected phase " + phase);
        }
        return null;
    }

    /** Picks the next free spot for what was taken off the lid; with none left it stays in the inventory and the chest is tried. */
    private void putDown() {
        spot = null;
        for (int asks = 0; asks < 32 && spot == null; asks++) {
            Optional<Cell> found = ledger.spots().near(cell, body.pose().cell(), taken);
            if (found.isEmpty()) break;
            Cell c = found.get();
            if (ledger.isProtected(c)) taken.add(c);
            else spot = c;
        }
        phase = spot == null ? Phase.WALK : Phase.PUT_WALK;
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
