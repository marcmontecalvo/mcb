package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.LongFunction;

/**
 * Drives one body through container trips until it carries its want (see API.md). The ledger
 * is only a belief: a chest that is not what it says makes this fetch re-plan, never fail.
 * It fails only when cancelled or when every chest holding what is missing is out of reach.
 * Container ops settle on the tick they are admitted, so a settled op hands over to the next
 * decision on the same tick (a ~400 tick round trip has no room for idle ticks).
 */
public final class Fetch implements Task {
    /** What the fetch brought ({@code got}: item -> count gained) and what it could not ({@code shortBy}). */
    public record Result(Map<String, Integer> got, Map<String, Integer> shortBy) {}

    private enum Phase { PLAN, RUN, CRAFT }

    /** Decisions per tick: bounds a loop of instantly settling ops that never make progress. */
    private static final int MAX_DECISIONS = 8;
    /** Ops per fetch: a backstop against ping-pong (deposit what the next plan loads again). */
    private static final int MAX_OPS = 40;
    /** Crafting runs per fetch, and how many of them may fail before the fetch ends short. */
    private static final int MAX_CRAFTS = 3;
    private static final int MAX_CRAFT_FAILURES = 2;

    private final SupplyLedger ledger;
    private final Body body;
    private final ContainerRun run;
    private final Map<String, Integer> want;
    private final Set<String> first = new LinkedHashSet<>();
    private final Set<String> keep = new LinkedHashSet<>();
    private final Map<String, Integer> spare = new LinkedHashMap<>();
    private LongFunction<Map<String, Integer>> spareSource = tick -> Map.of();
    /** Chests this fetch gave up on; the next fetch starts fresh (the world may have changed). */
    private final Set<Cell> skipped = new TreeSet<>();
    private final Set<Cell> noDeposit = new TreeSet<>();
    /** The containers {@link #onlyItems} come out of. */
    private final Set<Cell> only = new TreeSet<>();
    private final Set<String> onlyItems = new TreeSet<>();
    private final Map<Cell, String> blocked = new TreeMap<>();
    /** The chests it could not use that hold, or may hold, what it lacked. */
    private final Set<Cell> unreachable = new TreeSet<>();
    /** The blocked chests whose only way crosses other jobs' cells, with those cells. */
    private final Map<Cell, Set<Cell>> behindOthers = new TreeMap<>();

    private Status status = Status.RUNNING;
    private String reason = "";
    private Result ended;
    private Map<String, Integer> start;
    private Phase phase = Phase.PLAN;
    private Cell cell;
    private Crafting crafting;
    private int crafts;
    private int craftFailures;
    private boolean craftOff;
    private boolean uncapped;
    private boolean foodAlong;
    private int freeSlots;
    private int ops;
    private long now;
    private boolean wrappingUp;
    private boolean wrappedUp;

    Fetch(SupplyLedger ledger, Body body, Map<String, Integer> want) {
        this.ledger = ledger;
        this.body = body;
        this.run = new ContainerRun(ledger, body);
        this.want = new LinkedHashMap<>(want);
    }

    /** A fetch that only visits chests (Crafting's input trips, and a gather job, which crafts by its own plan). */
    public Fetch withoutCrafting() {
        craftOff = true;
        return this;
    }

    /**
     * Carries the want whole, not capped by the job's share of its need: Crafting's input trips, whose plan already
     * judged what is spare (the share would hold back stock a crewmate's carried share has covered).
     */
    Fetch uncapped() {
        uncapped = true;
        return this;
    }

    /** What to carry: the want, or the job's share of it. */
    private Map<String, Integer> target(long tick) {
        return uncapped ? want : ledger.share(body.id(), want, tick);
    }

    /** Chests this fetch neither takes from nor puts into (a gather job's delivery chest is no source). */
    public Fetch avoid(Collection<Cell> cells) {
        skipped.addAll(cells);
        return this;
    }

    /** Takes {@code items} out of these containers alone, where any are named: the others are not worth the way. Things that ride along come from any. */
    public Fetch only(Collection<Cell> cells, Collection<String> items) {
        if (!cells.isEmpty()) {
            only.addAll(cells);
            onlyItems.addAll(items);
            craftOff = true; // another box has it when these have run out
        }
        return this;
    }

    private int available(Cell cell, String item, long tick) {
        return onlyItems.contains(item) && !only.contains(cell) ? 0 : ledger.available(cell, item, body.id(), tick);
    }

    /** Items the body needs right now: loaded before the rest. */
    public Fetch first(Collection<String> items) {
        first.addAll(items);
        return this;
    }

    /**
     * At the chests anyway, a body low on food takes some along ({@link SupplyLedger#foodTopup}), as a player
     * would: only while the want still sends it to them, so food alone never makes or lengthens the trip.
     */
    public Fetch foodAlong() {
        foodAlong = true;
        return this;
    }

    /**
     * Totals to carry on top of the job's share of its need (a build's footholds): taken like the want, but never
     * capped by what the job still places, and never reported short. Asked at each step until it names some (a chest
     * is read only once opened), then held to: the stock taken does not stop the trip halfway.
     */
    public Fetch spare(LongFunction<Map<String, Integer>> totals) {
        spareSource = totals;
        return this;
    }

    /** Items never deposited to make room (on top of the want and the essentials). */
    public Fetch keep(Collection<String> items) {
        keep.addAll(items);
        return this;
    }

    /** Empty slots to leave free after withdrawing (by depositing non-kept items when a chest has room). */
    public Fetch freeSlots(int slots) {
        this.freeSlots = Math.max(0, slots);
        return this;
    }

    @Override
    public Status tick(long tick) {
        if (status != Status.RUNNING) return status;
        now = tick;
        if (start == null) start = new TreeMap<>(body.inventory().counts());
        ledger.renew(body.id(), tick);
        for (int i = 0; i < MAX_DECISIONS; i++) {
            if (!step(tick)) return status;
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
        if (crafting != null) crafting.cancel();
        finish(Status.FAILED, "cancelled");
    }

    /** True while walking toward a chest (including walking to break a lid block) so callers can stop cleanly. */
    public boolean walking() {
        return status == Status.RUNNING && phase == Phase.RUN && run.walking();
    }

    /** The chest it walks to; null when it is not under way to one. */
    public Cell toward() {
        return walking() ? cell : null;
    }

    /** Stops cleanly at the first clean point (immediately if walking/planning; after finishing any put-down/transfer), releasing reservations with no shortfall. */
    public void wrapUp() {
        if (status != Status.RUNNING) return;
        wrappingUp = true;
        if (phase == Phase.PLAN || (phase == Phase.RUN && run.stopIfClean())) {
            wrappedUp = true;
            finish(Status.DONE, "");
        }
    }

    /** True once {@link #wrapUp()} brought this fetch to a clean early stop. */
    public boolean wrappedUp() {
        return wrappedUp;
    }

    /**
     * The chests this fetch could not use that hold, or may hold, what it lacked: it ended FAILED on them, or it
     * gained something from other chests and ended DONE short. Empty when it was cancelled or lacked nothing. Whether
     * they hold what it lacked is unknown when the ledger never read them.
     */
    public Set<Cell> unreachable() {
        Set<Cell> out = new TreeSet<>(unreachable);
        out.removeAll(behindOthers.keySet());
        return Collections.unmodifiableSet(out);
    }

    /**
     * The cells of other running jobs that the only way to some unusable chest edits (see {@link Action#OTHERS_CELLS}).
     * Those chests are not in {@link #unreachable}: nothing is wrong with them, the job waits for the other one.
     */
    public Set<Cell> othersCells() {
        Set<Cell> out = new TreeSet<>();
        for (Cell c : unreachable) if (behindOthers.containsKey(c)) out.addAll(behindOthers.get(c));
        return Collections.unmodifiableSet(out);
    }

    /** Final once the task ended; before that, progress so far. */
    public Result result() {
        if (ended != null) return ended;
        return new Result(gained(), TripPlan.remaining(target(now), body.inventory()));
    }

    // ---- deciding ----

    /** Takes the next step; false when the tick must stop (ended, or waiting for the next tick). */
    private boolean step(long tick) {
        return switch (phase) {
            case PLAN -> plan(tick);
            case RUN -> run(tick);
            case CRAFT -> craft(tick);
        };
    }

    private boolean plan(long tick) {
        if (wrappingUp) {
            wrappedUp = true;
            finish(Status.DONE, "");
            return false;
        }
        Map<String, Integer> target = target(tick);
        Map<String, Integer> carry = new LinkedHashMap<>(target);
        if (spare.isEmpty()) spare.putAll(spareSource.apply(tick));
        spare.forEach((item, n) -> carry.merge(item, n, Math::max));
        boolean lacks = !TripPlan.remaining(carry, body.inventory()).isEmpty();
        if (!lacks && body.inventory().freeSlots() >= freeSlots) {
            finish(Status.DONE, "");
            return false;
        }
        if (foodAlong && lacks) ledger.foodTopup(body).forEach((item, n) -> carry.merge(item, n, Math::max));
        List<CrewStock.Container> boxes = ledger.containers().stream().filter(c -> !skipped.contains(c.cell())).toList();
        TripPlan.Step step = ops >= MAX_OPS ? TripPlan.Step.END : only.isEmpty() ? null
            : TripPlan.putAway(TripPlan.over(carry, body.inventory(), keep, freeSlots, ledger.facts()), c -> ledger.ways().far(body.pose(), c), boxes, noDeposit, ledger.facts(), ledger::room);
        if (step == null) step = TripPlan.next(carry, body.inventory(), c -> ledger.ways().far(body.pose(), c), boxes, noDeposit,
            first, keep, freeSlots, ledger.facts(), ledger::room, (cell, item) -> available(cell, item, tick));
        if (step.end()) return endShort(target, tick);
        ops++;
        cell = step.cell();
        if (step.op() == ContainerOp.WITHDRAW) ledger.reserve(body.id(), cell, step.items(), tick);
        run.start(cell, step.op(), step.items());
        phase = Phase.RUN;
        return true;
    }

    /**
     * Nothing more can be had from chests: craft what stock can make, else DONE short (unless chests
     * with stock were all out of reach and nothing came). True when crafting started.
     */
    private boolean endShort(Map<String, Integer> target, long tick) {
        Map<String, Integer> missing = TripPlan.remaining(target, body.inventory());
        if (!missing.isEmpty() && canCraft()) {
            Crafting c = Crafting.start(ledger, body, missing, want.keySet(), mustKeepForCrafting(), ledger.need().keySet(), tick);
            if (c != null) {
                crafting = c;
                phase = Phase.CRAFT;
                return true;
            }
        }
        String why = markUnreachable(missing);
        if (why != null && gained().isEmpty()) {
            finish(Status.FAILED, why);
            return false;
        }
        // Even when an unread chest could not be reached, still report what is missing alongside naming it.
        if (!missing.isEmpty()) ledger.reportShortfall(ledger.unobtainable(body.id(), missing, tick, canCraft()), tick);
        finish(Status.DONE, "");
        return false;
    }

    /**
     * Names the chests this fetch could not use that hold, or may hold, what it still lacks (whatever it gained
     * on the way). Returns why the first of them failed, null when there is none.
     */
    private String markUnreachable(Map<String, Integer> missing) {
        String why = null;
        for (Map.Entry<Cell, String> b : blocked.entrySet()) {
            var box = ledger.container(b.getKey());
            if (box.isPresent() && (!box.get().known()
                || missing.keySet().stream().anyMatch(i -> box.get().contents().containsKey(i)))) {
                unreachable.add(b.getKey());
                if (why == null) why = b.getValue();
            }
        }
        return why;
    }

    private boolean canCraft() {
        return crafts < MAX_CRAFTS && craftFailures < MAX_CRAFT_FAILURES && !craftOff;
    }

    /** What a crafting trip must never deposit: this fetch's own want and explicit keeps. */
    private Set<String> mustKeepForCrafting() {
        Set<String> out = new LinkedHashSet<>(want.keySet());
        out.addAll(keep);
        return out;
    }

    private boolean craft(long tick) {
        Status s = crafting.tick(tick);
        if (s == Status.RUNNING) return false;
        String why = crafting.reason();
        crafting = null;
        crafts++;
        if (s == Status.FAILED) {
            craftFailures++;
            if (why.equals(Crafting.NO_SPOT) || why.equals(Crafting.NO_PLAN)) craftOff = true;
        }
        phase = Phase.PLAN;
        return true;
    }

    // ---- container ops ----

    private boolean run(long tick) {
        ContainerRun.Result r = run.tick(tick);
        if (r == null) return false;
        switch (r.kind()) {
            case STALE -> {
                if (r.reason().equals("container_full")) noDeposit.add(cell);
                // A full inventory that took nothing would fail the same way again: leave this chest.
                if (r.reason().equals("inventory_full") && !r.moved()) skipped.add(cell);
                return true; // the run goes on as a peek
            }
            case BLOCKED -> {
                blocked.putIfAbsent(cell, r.reason());
                if (r.reason().equals(Action.OTHERS_CELLS)) behindOthers.putIfAbsent(cell, run.othersCells());
                skipped.add(cell);
            }
            case OK -> {
                if (r.op() == ContainerOp.WITHDRAW && !r.moved()) skipped.add(cell); // loop guard
            }
            default -> { }
        }
        ledger.release(body.id(), cell);
        phase = Phase.PLAN;
        return true;
    }

    private void finish(Status to, String why) {
        ledger.releaseAll(body.id());
        Map<String, Integer> got = gained();
        // The share is final here: a later change of the need must not rewrite what this fetch lacked.
        Map<String, Integer> shortBy = TripPlan.remaining(target(now), body.inventory());
        ended = new Result(got, shortBy);
        status = to;
        reason = why;
    }

    private Map<String, Integer> gained() {
        Map<String, Integer> out = new TreeMap<>();
        if (start == null) return out;
        body.inventory().counts().forEach((item, n) -> {
            int d = n - start.getOrDefault(item, 0);
            if (d > 0) out.put(item, d);
        });
        return out;
    }
}
