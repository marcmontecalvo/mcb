package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.Deque;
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

    private enum Phase {
        IDLE, WALK, ACT, CLEAR_WALK, CLEAR_BREAK, PUT_WALK, PUT_PLACE, GRAB_WALK, GRAB_BREAK, GRAB_PICKUP, GRAB_WAIT
    }

    private static final long CLAIM_TTL = 20;
    /** Taken off a lid it stays in the bag: it was only there to climb. */
    private static final String SCAFFOLDING = "minecraft:scaffolding";
    private static final int MAX_GRAB_ROUNDS = 2;
    private static final int MAX_GRABS = 24;
    private static final int ROUND_TWO_TARGET = 12;
    private static final int ROUND_TWO_STEP = 6;
    private static final long GRAB_WAIT_TICKS = 15;
    private static final Result WAIT = new Result(Kind.OK, ContainerOp.PEEK, "wait", false);

    private final SupplyLedger ledger;
    private final Body body;

    private Phase phase = Phase.IDLE;
    private Cell cell;
    private ContainerOp op;
    private Map<String, Integer> items = Map.of();
    private Action action;
    private Map<String, Integer> before = Map.of();
    /** Stands on the way to the chest that are still to be walked to. */
    private final Deque<Cell> legs = new ArrayDeque<>();
    /** So near to the end of a leg the next one begins: a stand is centred on, and that took a fifth of a far walk. */
    private static final double PASSING = 1.5;
    private Cell claimed;
    private boolean deferred;
    private Set<Cell> othersCells = Set.of();
    /** The stances the chest could not be opened from, and why it was last refused; clear when nothing was refused. */
    private final Set<Cell> avoid = new TreeSet<>();
    private String refusal;
    /** The block on the lid being cleared, what it is, how many of it were held before, and where it goes next. */
    private Cell lid;
    private String lidState;
    private String lidItem;
    private int lidBefore;
    private boolean lidWasStation;
    private int lidDrownRetries;
    private Cell spot;
    private final Set<Cell> taken = new TreeSet<>();
    private final Set<Cell> clearedLids = new TreeSet<>();
    private final Set<Cell> grabSkip = new TreeSet<>();
    private FootholdGrab.Candidate grab;
    private int grabGoal;
    private int grabRounds;
    private int grabbed;
    private int grabStartSpendable;
    private int grabBefore;
    private long grabWaitUntil = -1;
    private boolean stopping;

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
        clearedLids.clear();
        grabSkip.clear();
        resetGrab();
        othersCells = Set.of();
        refusal = null;
        lidDrownRetries = 0;
        stopping = false;
        legs.clear();
        legs.addAll(ledger.ways().legs(body.pose().cell(), at));
        phase = Phase.WALK;
    }

    /** True while a walk is currently running and can be cancelled cleanly. */
    boolean walking() {
        return action != null && action.status() == Action.Status.RUNNING
            && (phase == Phase.WALK || phase == Phase.CLEAR_WALK
                || phase == Phase.GRAB_WALK || phase == Phase.GRAB_PICKUP);
    }

    /**
     * Stops now if in a clean state (idle, walking, or between steps), returning true; otherwise marks that this run
     * should stop at its first clean point after finishing any block clear/put-down or active container transfer.
     */
    boolean stopIfClean() {
        if (phase == Phase.IDLE || phase == Phase.WALK || phase == Phase.CLEAR_WALK
            || phase == Phase.GRAB_WALK || phase == Phase.GRAB_BREAK
            || phase == Phase.GRAB_PICKUP || phase == Phase.GRAB_WAIT
            || (phase == Phase.ACT && action == null)) {
            cancel();
            return true;
        }
        stopping = true;
        return false;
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
        stopping = false;
        resetGrab();
        grabSkip.clear();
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
            } else if (phase == Phase.GRAB_WAIT) {
                if (stopping) return end(Kind.EMPTY, "wrapped_up", moved());
                int now = FootholdGrab.spendable(body.inventory(), ledger.walkRules().reserved());
                if (now > grabBefore) {
                    afterGrab(now);
                } else if (tick >= grabWaitUntil) {
                    grabSkip.add(grab.cell());
                    Result r = nextGrabOrWalk();
                    if (r != null) return r;
                } else {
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
            case WALK -> body.goTo(legs.isEmpty() ? Goal.reachToUse(cell, avoid) : Goal.near(legs.getFirst(), PASSING, 1), walkRules());
            case CLEAR_WALK -> body.goTo(Goal.reachToBreak(lid), walkRules());
            case CLEAR_BREAK -> {
                lidBefore = body.inventory().count(lidItem);
                yield body.breakBlock(lid, ChestLids.breakTool(lidState, body.inventory()));
            }
            case PUT_WALK -> body.goTo(Goal.reachToPlace(spot, lidItem), walkRules());
            case PUT_PLACE -> body.placeBlock(spot, lidItem);
            case GRAB_WALK -> body.goTo(Goal.reachToBreak(grab.cell()), walkRules());
            case GRAB_BREAK -> {
                grabBefore = FootholdGrab.spendable(body.inventory(), ledger.walkRules().reserved());
                yield body.breakBlock(grab.cell(), grab.tool());
            }
            case GRAB_PICKUP -> body.goTo(Goal.near(FootholdGrab.landing(ledger.world(), grab.cell()), 0), walkRules());
            default -> throw new IllegalStateException("unexpected phase " + phase);
        };
    }

    /** The job's rules at this moment, the walk tagged as a chest trip. */
    private WalkRules walkRules() {
        return ledger.walkRules().withPurpose(WalkPurpose.CHEST);
    }

    /** On arrival: claim the chest for the op, size the op to what is still there, start it. */
    private Result act(long tick) {
        if (stopping) return end(Kind.EMPTY, "wrapped_up", moved());
        var found = ledger.container(cell);
        if (found.isEmpty()) return end(Kind.GONE, "", false); // broken while walking
        if (!ledger.claims().claim(ClaimKey.container(cell), body.id(), tick, CLAIM_TTL)) return WAIT;
        claimed = cell;
        if (op == ContainerOp.WITHDRAW && !found.get().known()) {
            // A double chest split or doubted mid-walk has unknown contents: re-read on arrival before withdrawing.
            op = ContainerOp.PEEK;
            items = Map.of();
        }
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
        if (phase != Phase.ACT && phase != Phase.IDLE) return settleStep(done, ok, tick);
        if (ok) {
            ledger.observe(cell, done.items(), tick, body.id());
            return end(Kind.OK, "", moved());
        }
        switch (done.reason()) {
            case "busy" -> {
                releaseClaim();
                if (stopping) return end(Kind.EMPTY, "wrapped_up", false);
                deferred = true;
                return null;
            }
            case "not_a_container" -> {
                ledger.forget(cell);
                return end(Kind.GONE, "", false);
            }
            case "missing_item", "inventory_full", "container_full" -> {
                if (op == ContainerOp.PEEK) return end(Kind.BLOCKED, done.reason(), false);
                if (stopping) return end(Kind.EMPTY, "wrapped_up", moved());
                Result stale = new Result(Kind.STALE, op, done.reason(), moved());
                op = ContainerOp.PEEK; // look again right now, we are standing at it
                items = Map.of();
                phase = Phase.ACT;
                return stale;
            }
            case "cannot_open" -> {
                if (stopping) return end(Kind.EMPTY, "wrapped_up", false);
                refusal = done.reason();
                return clearLid();
            }
            case "no_line_of_sight", "out_of_reach" -> {
                // Not seen or not reached from here: a player steps somewhere else and tries again.
                releaseClaim();
                if (stopping) return end(Kind.EMPTY, "wrapped_up", false);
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
        var walkRules = ledger.walkRules();
        ChestLids.Blocker blocker = ChestLids.blocker(ledger.world(), cell,
            c -> ledger.isProtected(c) || walkRules.protectedCells().contains(c),
            walkRules.others(), clearedLids);
        if (blocker == null) return end(Kind.BLOCKED, refusal, false);
        if (blocker.othersOwned()) {
            othersCells = Set.of(blocker.cell());
            return end(Kind.BLOCKED, Action.OTHERS_CELLS, false);
        }
        lid = blocker.cell();
        lidState = blocker.state();
        lidItem = BlockState.name(lidState);
        lidDrownRetries = 0;
        // Breaking it makes the ledger forget the table; where it is put down is where the job's table now is.
        lidWasStation = ledger.station(Recipe.Station.CRAFTING_TABLE).filter(lid::equals).isPresent();
        taken.clear();
        taken.add(lid);
        taken.add(cell);
        taken.add(cell.offset(0, 1, 0));
        BoxSlots.otherHalf(cell, ledger.world()::state).ifPresent(other -> {
            taken.add(other);
            taken.add(other.offset(0, 1, 0));
        });
        phase = Phase.CLEAR_WALK;
        return null;
    }

    /** One of the steps that make the chest usable again: the walk to it, the clearing of its lid, the put-down. */
    private Result settleStep(Action done, boolean ok, long tick) {
        String reason = done.reason();
        boolean again = reason.equals("busy") || Action.hindered(reason); // asked again, not written off
        switch (phase) {
            case WALK -> {
                if (!legs.isEmpty()) {
                    if (ok) legs.removeFirst();
                    else if (again) deferred = true;
                    else legs.clear(); // from here on it looks for the way by itself
                } else if (ok) {
                    // A walk that stood where the last try failed has no other stance to give.
                    if (refusal != null && avoid.contains(body.pose().cell())) return end(Kind.BLOCKED, refusal, false);
                    phase = Phase.ACT;
                } else if (again) deferred = true;
                else {
                    Result grabStart = maybeGrabFootholds(reason, done.detail());
                    if (grabStart == null) {
                        othersCells = done.othersCells();
                        return end(Kind.BLOCKED, refusal != null ? refusal : reason, false);
                    }
                }
            }
            case CLEAR_WALK -> {
                if (ok) phase = Phase.CLEAR_BREAK;
                else if (again) deferred = true;
                else if (reason.equals(Action.OTHERS_CELLS)) {
                    othersCells = done.othersCells();
                    return end(Kind.BLOCKED, Action.OTHERS_CELLS, false);
                } else return end(Kind.BLOCKED, refusal, false);
            }
            case CLEAR_BREAK -> {
                if (ok) {
                    clearedLids.add(lid);
                    if (body.inventory().count(lidItem) > lidBefore && !lidItem.equals(SCAFFOLDING)) putDown();
                    else phase = Phase.WALK;
                } else if (!stopping && reason.equals("drowning") && lidDrownRetries < 1) {
                    lidDrownRetries++;
                    phase = Phase.CLEAR_WALK;
                } else if (again && !stopping) deferred = true;
                else return stopping ? end(Kind.EMPTY, "wrapped_up", false) : end(Kind.BLOCKED, refusal, false);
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
            case GRAB_WALK -> {
                if (ok) phase = Phase.GRAB_BREAK;
                else if (again) deferred = true;
                else {
                    grabSkip.add(grab.cell());
                    Result r = nextGrabOrWalk();
                    if (r != null) return r;
                }
            }
            case GRAB_BREAK -> {
                if (ok) {
                    grabbed++;
                    int now = FootholdGrab.spendable(body.inventory(), ledger.walkRules().reserved());
                    if (now > grabBefore) afterGrab(now);
                    else phase = Phase.GRAB_PICKUP;
                } else if (again && !stopping) deferred = true;
                else if (stopping) return end(Kind.EMPTY, "wrapped_up", moved());
                else {
                    grabSkip.add(grab.cell());
                    Result r = nextGrabOrWalk();
                    if (r != null) return r;
                }
            }
            case GRAB_PICKUP -> {
                int now = FootholdGrab.spendable(body.inventory(), ledger.walkRules().reserved());
                if (now > grabBefore) afterGrab(now);
                else if (ok) {
                    grabWaitUntil = tick + GRAB_WAIT_TICKS;
                    phase = Phase.GRAB_WAIT;
                } else if (again) deferred = true;
                else {
                    grabSkip.add(grab.cell());
                    Result r = nextGrabOrWalk();
                    if (r != null) return r;
                }
            }
            default -> throw new IllegalStateException("unexpected phase " + phase);
        }
        if (stopping && phase == Phase.WALK) return end(Kind.EMPTY, "wrapped_up", false);
        return null;
    }

    private Result maybeGrabFootholds(String reason, String detail) {
        if (detail != null && detail.contains("too_deep_to_dive")) return null;
        boolean noWay = reason.equals("unreachable") || reason.equals("no_spot");
        if (!noWay || refusal != null || grabRounds >= MAX_GRAB_ROUNDS || grabbed >= MAX_GRABS) {
            return null;
        }
        int spendable = FootholdGrab.spendable(body.inventory(), ledger.walkRules().reserved());
        if (reason.equals("no_spot") && spendable > 0) return null;
        int need = FootholdGrab.targetFor(body.pose().cell(), cell);
        if (spendable >= Math.max(ROUND_TWO_TARGET, need)) return null;
        int wantGoal;
        if (grabRounds == 0) {
            if (spendable >= need) return null;
            wantGoal = need;
        } else {
            wantGoal = Math.min(MAX_GRABS, spendable + ROUND_TWO_STEP);
        }
        FootholdGrab.Candidate first = findGrab();
        if (first == null) return null;
        grabRounds++;
        grabStartSpendable = spendable;
        grabGoal = wantGoal;
        grab = first;
        phase = Phase.GRAB_WALK;
        return WAIT;
    }

    private void afterGrab(int now) {
        grabSkip.add(grab.cell());
        if (now >= grabGoal || grabbed >= MAX_GRABS) {
            grab = null;
            phase = Phase.WALK;
            return;
        }
        FootholdGrab.Candidate next = findGrab();
        if (next == null) {
            grab = null;
            phase = Phase.WALK;
        } else {
            grab = next;
            phase = Phase.GRAB_WALK;
        }
    }

    private Result nextGrabOrWalk() {
        FootholdGrab.Candidate next = grabbed < MAX_GRABS ? findGrab() : null;
        if (next != null) {
            grab = next;
            phase = Phase.GRAB_WALK;
            return null;
        }
        int now = FootholdGrab.spendable(body.inventory(), ledger.walkRules().reserved());
        grab = null;
        if (now > grabStartSpendable) {
            phase = Phase.WALK;
            return null;
        }
        return end(Kind.BLOCKED, "unreachable", false);
    }

    private FootholdGrab.Candidate findGrab() {
        return FootholdGrab.find(ledger.world(), body.pose().cell(), cell, body.inventory(), ledger.walkRules(),
            ledger::isProtected, ledger.containerCells(), grabSkip);
    }

    private void resetGrab() {
        grab = null;
        grabGoal = 0;
        grabRounds = 0;
        grabbed = 0;
        grabStartSpendable = 0;
        grabBefore = 0;
        grabWaitUntil = -1;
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
        stopping = false;
        phase = Phase.IDLE;
        return new Result(kind, op, reason, moved);
    }

    private void releaseClaim() {
        if (claimed != null) ledger.claims().release(ClaimKey.container(claimed), body.id());
        claimed = null;
    }
}
