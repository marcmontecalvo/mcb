package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.trees.Fell;
import com.vulpine.mcb.core.trees.Tree;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.job.Pause;
import com.vulpine.mcb.core.job.Route;
import com.vulpine.mcb.core.job.StallWatch;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.consume.Consumables;
import com.vulpine.mcb.core.consume.FoodSource;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.supply.Fetch;
import com.vulpine.mcb.core.supply.FinishSmelt;
import com.vulpine.mcb.core.supply.Peek;
import com.vulpine.mcb.core.supply.Stow;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * One body on a build job. Each tick with nothing in flight it starts the next action at once (the
 * Python request cycle left the bot idle 26-42% of every phase; inside the server tick that gap is
 * zero): the best task doable from where it stands, else a walk to the spot that reaches the most ready
 * work of its zone, else a fetch for that zone, else it helps elsewhere or waits. At most one body action
 * starts per tick. Nothing is remembered about the world: every choice reads the board and the live cells.
 */
final class Worker implements Route {
    /** How far from the middle of a cell (blocks) a body sees what a body in the middle sees: where a walk ends. */
    private static final double CENTRE = 0.06;
    /** A body this near (blocks on each axis) to where a walk left it has not moved since. */
    private static final double STILL = 0.01;

    /** How far from its feet (blocks on each axis) a walk puts up a block to stand on. */
    private static final int FOOTHOLD = 5;

    /**
     * The reasons a failed walk says its stand did not work: it could not be reached or the walk to it got nowhere. Every
     * other failure (ended by another, refused by a motor, no ground to start from) says nothing of the stand.
     */
    private static final Set<String> ABOUT_STAND = Set.of("unreachable", "no_spot", "no_progress", "stuck");
    /** A cell missed twice from arrived stands: the job sets the cell aside as a failure. */
    static final String MISSED_STAND = "missed_stand";

    private final Crew crew;
    private final Body body;
    private final String id;
    final WorkerStats stats;
    private final StallWatch stall = new StallWatch();
    private final WayOut wayOut;
    private final ShutIn shutIn;

    private Action action;
    private String op;
    private BuildTask task;
    private Scout.Walk walk;
    /** What the walk under way is for when it is one to get out, else null. */
    private ShutIn.Leg leg;
    /** Where the last walk to a stand ended: as near the middle of its cell as it gets. */
    private Pose arrived;
    /** The stand it walked to last and what for, until something else is begun; null once looked at. */
    private Scout.Walk reached;
    /** The walk was cancelled by this worker because nothing it was for is left to do, or no way leads there any more: not a failure. */
    private boolean abandoned;
    private long startTick;
    /** When the walk now under way (or just arrived) was chosen: its stand was judged on the board of that tick. */
    private long walkTick;
    private Pose startPose;
    private final WayWatch way = new WayWatch();
    private final WayLegs legs = new WayLegs();
    /** The stand of the walk in flight could be stood on when the walk began. */
    private boolean standWasFree;
    private Map<String, Integer> setOutWith = Map.of();
    private Fetch fetch;
    /** The gather errand for what the build lacks, while it is under way ({@link Restock}). */
    private Task restock;
    private Map<String, Integer> restockWant = Map.of();
    private Map<String, Integer> restockHad = Map.of();
    private Restocked restocked;
    /** An animal it brings to a finished build ({@link com.vulpine.mcb.core.build.herd.Herd}). */
    private Task chore;
    /** When it may next throw away what nobody needs: a throw that does not work is not tried on and on. */
    private long emptiesAt;
    private static final int EMPTIES_AGAIN = 600;
    /** A trip to the furnaces ({@link Smelting}): loading what the house will need, or collecting what cooked. */
    private Task smelt;
    private Stow stow;
    /** It sets boxes down for the crew, or takes some along. */
    private Task unpack;
    /** A walk to pick up fallen scaffolding. */
    private PickUp pickUp;
    private Peek survey;
    private Feller fell;
    private Cell surveyedChest;
    private Map<String, Integer> errand = Map.of();
    private Zone zone;
    /** The zones it found no stand in a moment ago ({@link Scout#next}). */
    private final Scout.Round missedZones = new Scout.Round();
    private Cell last;
    private String lastItem;
    private String stopReason;
    private long idleTicks;
    private Crew.Work idleWork;
    /** The kinds of items it last had on it when it decided what to do. */
    private Set<String> bag = Set.of();
    /** Nothing to do for this long: it goes and waits with the others at the meeting point, once until it has worked again. */
    static final int GATHER_AFTER = 100;
    private boolean gathered, toMeeting;
    /** What there was for it as it left for the meeting point, and the work that was last compared with. */
    private Set<Cell> meetingLeft = Set.of();
    private Crew.Work meetingWork;
    private Assignment idleAssignment;
    private Cell idleFeet;
    /** The cells its box met when it went idle: nudged over the edge of a cell something goes in, it decides again. */
    private List<Cell> idleBodyCells = List.of();
    /** What else the idle decision was made on: it is made again when this changes, and at no set time. */
    private List<Object> idleAround;
    /** The avoided (cell, stand) pairings this body's idle decision hit: it wakes when any one lapses or is unheld. */
    private Set<Deferrals.Pair> idleAvoids = Set.of();
    /** True when the last idle decision saw no unclaimed own-share ready work, no stock/body wait, and no avoids. */
    private boolean idleShareDone;
    /** The last decision found nothing to do and waits: drops anywhere on the site are worth the walk. */
    private boolean outOfWork;
    private final Pace pace;
    /** What it last decided may no longer hold, and it may not think again yet ({@link Pace}). */
    private boolean owesThought;
    /** The last tick on which what it does, or that it does nothing, rested on what there was to know. */
    private long decidedUntil;
    /** The last decision found the body shut in (the walk out of the site is closed): told with the idle reason. */
    private boolean shutInNow;
    /** Says why the body waits, once per change ({@code job_idle}). */
    private final IdleNote idleNote;
    /** What {@link #shutIn()} was last answered on, and the answer. */
    private List<Object> shutKey;
    private boolean shut;
    /** Stopped by the stall rule, with nothing left that it can put away. */
    private boolean retired;
    /** A stop of the body's agenda has the body: the worker drives it no more but keeps its claims, stall window and counts. */
    private boolean away;
    private long awayFrom;
    /** The stop was long: the crew planned without this body meanwhile, and plans with it again when it is back. */
    private boolean removed;
    /** Keeps this body fed: eats, else fetches food from a chest or a teammate, else ends the work saying why. */
    private final Consumables meals;

    Worker(Crew crew, Body body, WorkerStats stats) {
        this.crew = crew;
        this.body = body;
        this.id = body.id();
        this.idleNote = new IdleNote(id);
        this.stats = stats;
        crew.shares.track(id, stats);
        this.wayOut = new WayOut(crew);
        this.shutIn = new ShutIn(crew, body);
        this.pace = new Pace(crew.thinking);
        this.meals = new Consumables(body, crew.ledger().facts(), List.<FoodSource>of(
            (b, t) -> crew.ledger().fetchFood(b),
            crew.teammateFood()));
    }

    Body body() {
        return body;
    }

    /** Non-null once the stall rule said this worker cannot go on. */
    String stopReason() {
        return stopReason;
    }

    /** A chest that could not be reached can be tried again later. */
    boolean backingOff(long tick) {
        return crew.supplies.waitsForChest(id, tick);
    }

    /** How a gather errand ended: what it was for, whether it brought any of it home, and why not. */
    record Restocked(Map<String, Integer> want, boolean gained, String reason) {}

    /** Starts the errand for {@code want} (a body with nothing in flight). */
    void restock(Task errand, Map<String, Integer> want) {
        restock = errand;
        restockWant = want;
        restockHad = body.inventory().counts();
        setOutWith = restockHad;
        crew.supplies.away(id, true);
        stats.state = "gathering";
        stats.task = "gather " + want.keySet();
        reached = null;
        idleWork = null;
        idleAvoids = Set.of();
    }

    /** Sends a body with nothing in flight to bring an animal. */
    void chore(Task animal) {
        chore = animal;
        stats.state = "bringing animals";
        stats.task = null;
        reached = null;
        idleWork = null;
        idleAvoids = Set.of();
    }

    private void endChore(String why) {
        if (chore != null) chore.cancel(why);
        chore = null;
    }

    /** The errand that ended since this was last asked, once; null while none did. */
    Restocked takeRestocked() {
        Restocked r = restocked;
        restocked = null;
        return r;
    }

    boolean restocking() {
        return restock != null;
    }

    /**
     * Calls the body back from its gather errand when the build no longer lacks anything it went for ({@code wanted}):
     * the chests were refilled or the cells were built meanwhile. Not a failure: nothing is told. True if it was out.
     */
    boolean recall(Map<String, Integer> wanted) {
        if (restock == null || restockWant.keySet().stream().anyMatch(wanted::containsKey)) return false;
        restock.cancel();
        back();
        return true;
    }

    /** Back from the gather errand: on the site again, looking for work afresh. */
    private void back() {
        restock = null;
        crew.supplies.away(id, false);
        stats.state = "idle";
        idleWork = null;
        idleAvoids = Set.of();
    }

    /** Something is in flight (an action or a fetch). */
    Set<String> bag() {
        return bag;
    }

    boolean busy() {
        return away || restock != null || chore != null || meals.active() || action != null || fetch != null || stow != null || unpack != null || survey != null
            || fell != null || pickUp != null || smelt != null;
    }

    /** It is under way and may be putting up {@code state} beside it to get there: it set out with the item in hand. */
    boolean laying(Cell c, String state) {
        if (!walking()) return false;
        Cell feet = body.pose().cell();
        int far = Math.max(Math.abs(c.y() - feet.y()), Math.max(Math.abs(c.x() - feet.x()), Math.abs(c.z() - feet.z())));
        Set<String> items = Materials.cost(state, crew.board.facts()).keySet();
        return far <= FOOTHOLD && !items.isEmpty() && setOutWith.keySet().containsAll(items);
    }

    /** On a walk: to a stand, to a chest or to a tree. */
    boolean walking() {
        return !away && busy() && (action == null || op.equals(StallWatch.WALK));
    }

    StallWatch stallWatch() {
        return stall;
    }

    /** Advances the worker by one tick; returns what the tick went on. */
    WorkerStats.Use tick(long tick) {
        stats.phase(crew.phase());
        owesThought = false;
        WorkerStats.Use use = away ? awayTick(tick) : step(tick);
        if (!owesThought) decidedUntil = tick;
        crew.moving(id, walking());
        crew.active(id, busy() && !away);
        crew.askThrough(id);
        stats.count(use);
        if (use == WorkerStats.Use.IDLE) stall.waited();
        if (owesThought && !outOfWork) return use;
        if (use == WorkerStats.Use.IDLE) {
            idleTicks++;
        } else {
            idleTicks = 0;
            idleShareDone = false;
            idleNote.working();
        }
        return use;
    }

    /** How many ticks in a row this worker had nothing to do. */
    long idleTicks() {
        return idleTicks;
    }

    /** It has had nothing to do for {@code ticks} in a row, and is not just standing aside for another body. */
    boolean idleFor(long ticks) {
        return idleTicks >= ticks && !"waiting_for_body".equals(stats.task);
    }

    /** Idle for {@link BuildJob#WAIT_TICKS} with no unclaimed own-share work, stock wait, body wait, or avoid pending. */
    boolean shareDone() {
        return !busy() && stopReason == null && idleShareDone && idleFor(BuildJob.WAIT_TICKS);
    }

    /**
     * What is left in the pool as this body says its share is done: the open cells whose layer is ready, and whose
     * they are (the body that pays for each, or the ground it is on when nobody pays). A body that stands idle while
     * ready cells wait on a teammate's hands is the tail of a structure, and this names it in the log.
     */
    Map<String, Object> shareDoneLeft(long tick) {
        Crew.Work work = crew.work(tick);
        Map<String, Integer> whose = new TreeMap<>();
        List<String> sample = new ArrayList<>();
        int ready = 0;
        for (BuildTask t : open(work, tick)) {
            if (!LocalOrder.layerOk(work, t)) continue;
            ready++;
            Assignment.Due d = idleAssignment == null ? null : idleAssignment.due(t.cell());
            whose.merge(d != null ? d.body() + ":" + d.how() : "ground:" + crew.supplies.owner(t.cell()), 1, Integer::sum);
            if (sample.size() < SHARE_SAMPLE) sample.add(t.kind() + " " + t.cell());
        }
        Map<String, Integer> kept = new TreeMap<>();
        BreakCheck mine = new BreakCheck(crew.reach(), () -> List.of(body.inventory()));
        for (BuildTask t : work.pool().tasks()) {
            String why = keptFrom(t, crew.guarded(), crew.claims(), mine, tick);
            if (why != null) kept.merge(t.kind() + " " + why, 1, Integer::sum);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("why", String.valueOf(stats.task));
        out.put("ready", ready);
        out.put("pool", work.pool().tasks().size());
        out.put("kept", kept);
        out.put("whose", whose);
        out.put("sample", sample);
        return out;
    }

    private static final int SHARE_SAMPLE = 6;

    // ---- the body's agenda: a stop takes the body at the worker's break points -------------------------------------------

    @Override public boolean declaresBreaks() {
        return true;
    }

    /**
     * Where it stands for a stop that does not wait (NOW): a plain walk is a break (A1), so is the moment between two
     * units and any wait with nothing in flight; placing, breaking, climbing and bridging are not.
     */
    @Override public Pause pause() {
        if (away || stopReason != null || retired) return Pause.BUSY;
        if (plainWalk()) return Pause.BREAK;
        if (!busy()) return outOfWork ? Pause.IDLE : Pause.BREAK;
        return Pause.BUSY;
    }

    /**
     * On a walk to a stand, a chest or a tree, with nothing it is laying under its feet: standing on a scaffold column
     * or on the foothold it puts up on the way is no place to leave a body.
     */
    private boolean plainWalk() {
        if (away || restock != null || chore != null || smelt != null || survey != null || stow != null || unpack != null || pickUp != null || meals.active()) return false;
        if (fell != null) return fell.walking();
        if (action != null) {
            if (action.status() != Action.Status.RUNNING || leg != null || walk == null || !StallWatch.WALK.equals(op)) return false;
            for (BuildTask t : walk.covers()) {
                if (t.state() != null && laying(t.cell(), t.state())) return false;
            }
            return !onScaffold();
        }
        return fetch != null && fetch.walking() && !onScaffold();
    }

    private boolean onScaffold() {
        Cell below = body.pose().cell().offset(0, -1, 0);
        return crew.scaffolding.ownerOf(below) != null || crew.board.scaffolds().containsKey(below);
    }

    /** Whether a stop took the body at this break (or has it): the worker then does nothing more this tick. */
    private boolean breakAt(Pause pause, long tick) {
        return crew.ctx.hub().agendas().of(id).map(a -> a.atBreak(pause, tick)).orElse(false);
    }

    /**
     * A stop has the body: what the worker was on is dropped, not judged (no failure, no deferral, no missed stand, no
     * empty fetch), its claims stay until {@link #letGo}. The agenda cancels the body's own action.
     */
    @Override public void yieldBody(StopTicket stop) {
        away = true;
        awayFrom = stop.startedAt();
        String why = "preempted:" + stop.request().kind();
        meals.cancel(why);
        if (restock != null) restock.cancel(why);
        restock = null;
        endChore(why);
        crew.supplies.away(id, false);
        if (smelt != null) smelt.cancel(why);
        smelt = null;
        crew.smelting.gone(id);
        if (fetch != null) fetch.cancel();
        endFetch();
        if (stow != null) stow.cancel();
        stow = null;
        if (unpack != null) unpack.cancel();
        unpack = null;
        crew.supplies.dropped(id);
        if (survey != null) {
            survey.cancel();
            crew.claims().release(Supplies.surveyKey(surveyedChest), id);
        }
        survey = null;
        surveyedChest = null;
        if (pickUp != null) pickUp.cancel();
        pickUp = null;
        crew.fallen.release(id);
        crew.siteDrops.release(id);
        if (fell != null) fell.end();
        fell = null;
        action = null;
        task = null;
        walk = null;
        leg = null;
        abandoned = false;
        crew.walking(id, null);
        reached = null;
        idleWork = null;
        idleAvoids = Set.of();
        idleShareDone = false;
        stats.state = "away";
        stats.task = "stop:" + stop.request().kind();
    }

    /** The stop is long: what only this body held goes back to the job, as when a worker stalls or is parked. */
    @Override public void letGo(String reason) {
        stop("away");
        crew.remove(id);
        removed = true;
    }

    /** The body is back: its time away is nobody's stall, and it decides afresh from where it stands now. */
    @Override public void rejoin(StopTicket last) {
        long back = last.endedAt() >= 0 ? last.endedAt() : awayFrom;
        away = false;
        if (removed) {
            crew.add(body);
            removed = false;
        }
        stall.reset(back);
        releaseSpot(back);
        reached = null;
        idleWork = null;
        idleAvoids = Set.of();
        idleShareDone = false;
        outOfWork = false;
        stats.state = "idle";
        stats.task = null;
    }

    /** A requester ended the body's part in the job: it stops as when the stall rule ends it. */
    @Override public void end(String reason) {
        if (stopReason == null) stopReason = reason;
    }

    /** A tick of a body a stop has: nothing to drive, the claims it keeps stay held. */
    private WorkerStats.Use awayTick(long tick) {
        if (!removed) renew(tick);
        return WorkerStats.Use.AWAY;
    }

    private WorkerStats.Use step(long tick) {
        if (restock != null) {
            Task.Status r = restock.tick(tick);
            if (r == Task.Status.RUNNING) {
                renew(tick);
                return WorkerStats.Use.FETCH;
            }
            boolean gained = restockWant.keySet().stream()
                .anyMatch(i -> body.inventory().count(i) > restockHad.getOrDefault(i, 0));
            String why = r == Task.Status.DONE ? (gained ? "" : "nothing_gathered") : restock.reason();
            restocked = new Restocked(restockWant, r == Task.Status.DONE && gained, why);
            back();
            if (gained) stall.progress(tick, body.pose());
        }
        if (chore != null) {
            if (chore.tick(tick) == Task.Status.RUNNING) {
                renew(tick);
                return WorkerStats.Use.FETCH;
            }
            chore = null;
            stats.state = "idle";
            stall.progress(tick, body.pose());
        }
        if (smelt != null) {
            Task.Status s = smelt.tick(tick);
            if (s == Task.Status.RUNNING) {
                renew(tick);
                return WorkerStats.Use.FETCH;
            }
            settleSmelt(s, tick);
        }
        if (survey != null) {
            Task.Status result = survey.tick(tick);
            if (result == Task.Status.RUNNING) {
                renew(tick);
                return WorkerStats.Use.FETCH;
            }
            settleSurvey(tick, result);
            if (stopReason != null) return WorkerStats.Use.FETCH;
        }
        if (stow != null) {
            if (stow.tick(tick) == Task.Status.RUNNING) return WorkerStats.Use.FETCH;
            boolean moved = !stow.stowed().isEmpty();
            crew.supplies.end(id, errand, moved, tick);
            stow = null;
            if (moved) stall.progress(tick, body.pose());
        }
        if (unpack != null) {
            Task.Status s = unpack.tick(tick);
            if (s == Task.Status.RUNNING) {
                renew(tick);
                return WorkerStats.Use.FETCH;
            }
            if (s == Task.Status.DONE) stall.progress(tick, body.pose());
            else {
                stats.failure("unpack_" + unpack.reason());
                if (unpack instanceof Unpack && !crew.haul.up(tick)) crew.noRoomForBoxes(body);
                else crew.haul.later(id, tick);
            }
            unpack = null;
        }
        if (stopReason != null) return retire(tick);
        if (pickUp != null) {
            if (pickUp.source() == crew.siteDrops && !crew.collectSiteDrops(tick)) {
                pickUp.cancel();
                crew.siteDrops.ended(id, pickUp.drop(), false);
                pickUp = null;
                idleWork = null;
                idleAvoids = Set.of();
                stats.state = "idle";
            } else {
                Task.Status s = pickUp.tick(tick);
                if (s == Task.Status.RUNNING) {
                    renew(tick);
                    return WorkerStats.Use.WALK;
                }
                pickUp.source().ended(id, pickUp.drop(), pickUp.failedWalk());
                if (s == Task.Status.DONE) stall.progress(tick, body.pose());
                else stats.failure("pickup_" + pickUp.reason());
                pickUp = null;
                idleWork = null;
                idleAvoids = Set.of();
                stats.state = "idle";
            }
        }
        if (fell != null) return felling(tick);
        if (action != null) {
            if (action.status() == Action.Status.RUNNING) {
                if (plainWalk() && breakAt(Pause.BREAK, tick)) return WorkerStats.Use.AWAY;
                if (walkPointless(tick) || walkCutOff() || walkStandTaken() || calledBack(tick)) {
                    abandoned = true;
                    body.cancel();
                    return WorkerStats.Use.WALK;
                }
                renew(tick);
                return op.equals(StallWatch.WALK) ? WorkerStats.Use.WALK : WorkerStats.Use.ACT;
            }
            settle(tick);
            if (stopReason != null) return retire(tick);
            if (action != null) { // led on: it walks the next leg
                renew(tick);
                return WorkerStats.Use.WALK;
            }
        }
        if (fetch != null) {
            if (plainWalk() && breakAt(Pause.BREAK, tick)) return WorkerStats.Use.AWAY;
            crew.lately(tick);
            if (shutInMeanwhile(tick)) {
                fetch.cancel();
                endFetch();
                crew.supplies.end(id, errand, false, tick);
                stats.failure("fetch_shut_in");
                return decideOrPickUp(tick);
            }
            Task.Status s = fetch.tick(tick);
            if (s == Task.Status.RUNNING) {
                crew.errand(id, fetch.toward());
                renew(tick);
                return WorkerStats.Use.FETCH;
            }
            settleFetch(tick, s);
            if (stopReason != null) return WorkerStats.Use.FETCH;
            List<Cell> along = s == Task.Status.DONE ? crew.haul.choose(body, tick) : List.of();
            if (!along.isEmpty()) return takeBoxes(along, tick);
        }
        // A body mid-cell finishes the cell, then eats between cells: as a player would.
        boolean midCell = task != null && !meals.active();
        // Between two units (or waiting for work) a stop that wants the body takes it; a body mid-cell or eating keeps it.
        if (!midCell && !meals.active() && breakAt(outOfWork ? Pause.IDLE : Pause.BREAK, tick)) return WorkerStats.Use.AWAY;
        switch (midCell ? Consumables.State.FREE
            : meals.tick(tick, () -> crew.supplies.surveyChest(id, body.pose().cell(), tick) == null)) {
            case BUSY -> {
                renew(tick);
                reached = null;
                stats.state = "eating";
                return WorkerStats.Use.FETCH;
            }
            case FAILED -> {
                stopReason = meals.reason();
                return retire(tick);
            }
            case FREE -> { }
        }
        // the boxes of a site that is done come down together: one at a time each was a way of 300 blocks there and back
        List<Cell> down = midCell ? List.of() : crew.haul.left(body, tick);
        if (!down.isEmpty() && (crew.wide() || !crew.hasBoxes(body))) return takeBoxes(down, tick);
        // what it was handed in boxes is set down first: until then nobody has any of it
        // up in the building not by one that is shut in: on a ledge outside the wall it looked for a way to a spot inside and nothing else
        if (!midCell && crew.hasBoxes(body) && crew.haul.here(body, tick) && !(crew.haul.up() && wayOut.marooned(body.pose().cell()))) {
            releaseSpot(tick);
            reached = null;
            idleWork = null;
            unpack = new Unpack(crew, body);
            begin(tick, "set down boxes");
            stats.state = "unpacking";
            return WorkerStats.Use.FETCH;
        }
        // somebody brings an animal in: whoever shut the gates meanwhile would shut it out
        if (!midCell && crew.herd.busy()) {
            stats.state = "idle";
            return WorkerStats.Use.IDLE;
        }
        if (!midCell) {
            // what fell is the crew's to pick up as a player would: before it despawns, in passing (decide), and
            // across the site once out of work (decideOrPickUp)
            Drop own = crew.lostBags.next(body, tick, carries());
            if (own != null) return startPickUp(crew.fallen, own, tick);
            if (crew.lostBags.waits(id)) {
                idleShareDone = false;
                stats.state = "idle";
                stats.task = "waiting_for_its_things";
                return WorkerStats.Use.IDLE;
            }
            Drop due = tick < digsUntil ? null : crew.fallen.claimDue(id, body.pose(), tick, carries());
            if (due != null) return startPickUp(crew.fallen, due, tick);
            if (crew.collectSiteDrops(tick)) {
                Predicate<String> fits = item -> crew.hasRoom(body.inventory(), item);
                Drop filler = crew.siteDrops.claim(id, body.pose(), tick, fits);
                if (filler != null) return startPickUp(crew.siteDrops, filler, tick);
                if (crew.siteDrops.waitingFor(tick, fits)) {
                    idleShareDone = false;
                    stats.state = "idle";
                    stats.task = "waiting_for_drops";
                    return WorkerStats.Use.IDLE;
                }
            }
            Optional<Task> furnace = crew.smelting.next(body, tick);
            if (furnace.isPresent()) return smelt(furnace.get(), tick);
        }
        crew.moving(id, walking());
        crew.active(id, busy());
        if (!body.inventory().counts().isEmpty()) bag = body.inventory().counts().keySet();
        return decideOrPickUp(tick);
    }

    /**
     * A body with nothing to do goes for the nearest drop wherever it lies; from there, the next nearest. Out of work
     * means waiting: an IDLE that only made a scaffold plan acts on it next tick. A stop the decision itself posted (a
     * share it asked for) has the body first: a pickup walk is no break, and its partner would stand at the hand-off
     * until the walk was over (live 2-bot house-large, tick 12557: 150 ticks).
     */
    private WorkerStats.Use decideOrPickUp(long tick) {
        if (tick >= emptiesAt && crew.wide() && body.inventory().freeSlots() < Supplies.SPARE_SLOTS && !crew.supplies.surplus(body).isEmpty()) {
            emptiesAt = tick + EMPTIES_AGAIN;
            chore = new ThrowAway(crew, body);
            stats.state = "working";
            stats.task = "throw away what is not needed";
            return WorkerStats.Use.ACT;
        }
        WorkerStats.Use use = decide(tick);
        if (!outOfWork || pickUp != null || stopReason != null) return use;
        if (!away && breakAt(Pause.IDLE, tick)) return WorkerStats.Use.AWAY;
        Drop any = crew.fallen.claim(id, body.pose(), tick, carries());
        if (any != null) return startPickUp(crew.fallen, any, tick);
        boolean waits = use == WorkerStats.Use.IDLE && idleTicks >= GATHER_AFTER && !String.valueOf(stats.task).startsWith("waiting_for");
        return waits && !gathered && !shutInNow ? gather(use, tick) : use;
    }

    /**
     * A body with nothing to do and nothing to pick up walks to where the others wait ({@link Crew#meetingStand}), as a
     * player does: one that stops where its last block was stares at a wall on the roof as if it were broken, and stands in
     * the way there. It puts nothing up to get there, and turns back for work.
     */
    private WorkerStats.Use gather(WorkerStats.Use idle, long tick) {
        gathered = true;
        Cell feet = body.pose().cell(), stand = crew.meetingStand(id, feet, tick);
        if (stand == null) return idle;
        meetingWork = crew.work(tick);
        meetingLeft = forIt(meetingWork, tick);
        toMeeting = true;
        WorkerStats.Use use = walk(new Scout.Walk(Zones.zoneOf(crew.board.template(), stand),
            new WorkReach.Spot(stand, Math.sqrt(feet.distanceSquared(stand)), List.of()), List.of()), tick);
        gathered = true;
        if (action == null) toMeeting = false;
        return use;
    }

    /** The cells of the work this body could do now. A door it opens on its way out is no such work: turning back to shut it, it never gets outside. */
    private Set<Cell> forIt(Crew.Work work, long tick) {
        Assignment a = crew.supplies.assignment(work, tick);
        return open(work, tick).stream().filter(t -> t.kind() != BuildTask.Kind.USE).filter(t -> crew.supplies.mine(a, t, id) || crew.supplies.canHelp(a, t, id))
            .map(BuildTask::cell).collect(java.util.stream.Collectors.toSet());
    }

    /** On its way to the meeting point: something for it to do has turned up since it left. */
    private boolean calledBack(long tick) {
        if (!toMeeting || abandoned) return false;
        Crew.Work work = crew.work(tick);
        if (work == meetingWork) return false;
        meetingWork = work;
        return !meetingLeft.containsAll(forIt(work, tick));
    }

    /** What there is room for in its bag; in a house whose crew has always gone for all of it, anything. */
    private Predicate<String> carries() {
        return item -> !crew.wide() || crew.hasRoom(body.inventory(), item);
    }

    /** Leaves any arrived spot and starts walking to pick up a watched drop. */
    private WorkerStats.Use startPickUp(Fallen source, Drop drop, long tick) {
        releaseSpot(tick);
        reached = null;
        idleWork = null;
        idleAvoids = Set.of();
        idleShareDone = false;
        gathered = false;
        setOutWith = body.inventory().counts();
        WalkRules rules = crew.walkRules(tick);
        // a scaffold is not worth the ones a way to it would take, which come down on the same ledges again
        if (Fallen.ITEM.equals(drop.item())) {
            Map<String, Integer> kept = new LinkedHashMap<>(rules.reserved());
            kept.put(Fallen.ITEM, body.inventory().count(Fallen.ITEM));
            rules = rules.withReserved(kept);
        }
        Cell feet = body.pose().cell();
        boolean far = crew.wide() && feet.distanceSquared(drop.cell()) > FAR_OFF * FAR_OFF;
        pickUp = new PickUp(body, source, drop, rules, far ? new BoxWays(crew).legs(feet, drop.cell()) : List.of());
        stats.state = "picking_up";
        pickUp.tick(tick);
        return WorkerStats.Use.WALK;
    }

    /** Between cells, as a player would: what cooked is collected, and what the house will need goes in to cook. */
    private WorkerStats.Use smelt(Task trip, long tick) {
        releaseSpot(tick);
        reached = null;
        smelt = trip;
        stats.state = "smelting";
        stats.task = trip instanceof FinishSmelt ? "collect_furnace" : "load_furnace";
        idleWork = null;
        idleAvoids = Set.of();
        setOutWith = body.inventory().counts();
        Task.Status s = trip.tick(tick);
        if (s != Task.Status.RUNNING) settleSmelt(s, tick);
        return WorkerStats.Use.FETCH;
    }

    private void settleSmelt(Task.Status s, long tick) {
        Task trip = smelt;
        smelt = null;
        crew.smelting.ended(id, trip, s == Task.Status.DONE, tick);
        if (s == Task.Status.DONE) stall.progress(tick, body.pose());
        else stats.failure((trip instanceof FinishSmelt ? "collect_" : "smelt_") + trip.reason());
        stats.state = "idle";
        stats.task = null;
        idleWork = null;
        idleAvoids = Set.of();
    }

    /**
     * A body on its way to a spot learns on the way that every cell it walks for is done, held by an
     * edit of another body or set aside (the nearer body took them): the walk is of no use any more.
     */
    private boolean walkPointless(long tick) {
        if (walk == null || abandoned || walk.covers().isEmpty()) return false;
        Crew.Work work = crew.lately(tick);
        for (BuildTask t : walk.covers()) {
            if (work.poolCells().contains(t.cell()) && !crew.claims().heldByOther(ClaimKey.cell(t.cell()), id, tick)
                && !crew.deferrals.deferred(t.cell(), tick)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The way was open when it decided and another body's block closed it before it set out: the planner would look
     * for another through all the country round the house (300 ticks) before it gave up.
     */
    private boolean walkCutOff() {
        if (walk == null || abandoned) return false;
        if (Pillars.climbed(crew, id, walk.spot().stand()) != null) return false; // no walk leads up there: it is built on the way
        Cell feet = body.pose().cell();
        if (!feet.equals(startPose.cell())) return false;
        return way.cut(crew.reach(), crew.board.world(), feet, walk.spot().stand(), crew.board.version());
    }

    /**
     * A body filled the cell this walk is for (or the one under it) while it was on its way: with the stand
     * solid the planner would dig the block out to reach it, undoing the fill the pool still counts on.
     */
    private boolean walkStandTaken() {
        if (walk == null || abandoned || !standWasFree) return false;
        return !crew.reach().world().walkable(walk.spot().stand());
    }

    /** Its own code threw: it stops what it can and goes no further; leaving does not stop it again. */
    void broke(RuntimeException error) {
        stopReason = BuildJob.WORKER_ERROR;
        try {
            stop("error");
        } catch (RuntimeException again) {
            if (again != error) error.addSuppressed(again);
        }
    }

    /** Stops whatever is in flight and lets go of every claim (leaving, cancelled, job over). */
    void stop(String state) {
        crew.moving(id, false);
        crew.active(id, false);
        crew.clearWants(id);
        meals.cancel();
        if (restock != null) restock.cancel();
        restock = null;
        endChore(state);
        crew.supplies.away(id, false);
        if (smelt != null) smelt.cancel();
        smelt = null;
        crew.smelting.gone(id);
        if (fetch != null) fetch.cancel();
        if (stow != null) stow.cancel();
        if (unpack != null) unpack.cancel();
        unpack = null;
        if (pickUp != null) pickUp.cancel();
        pickUp = null;
        crew.fallen.release(id);
        crew.siteDrops.release(id);
        if (survey != null) survey.cancel();
        if (fell != null) fell.end();
        if (action != null && action.status() == Action.Status.RUNNING) body.cancel();
        endFetch();
        stow = null;
        survey = null;
        surveyedChest = null;
        fell = null;
        action = null;
        walk = null;
        reached = null;
        leg = null;
        crew.walking(id, null);
        crew.claims().releaseAll(id);
        stats.state = state;
        stats.task = null;
        idleShareDone = false;
    }

    /** Cells read for one decision that the log tells of: one of a crew of ten stands still for a second and a half to pay for it. */
    private static final long MUCH = 3 * Pace.READS_PER_TICK;

    /** The next decision, once the last one is paid for ({@link Pace}); until then a body that waited goes on waiting. */
    private WorkerStats.Use decide(long tick) {
        if (stillIdle(tick)) return WorkerStats.Use.IDLE; // outOfWork stands
        // one that set cells aside looks again at once at what that opened: only a wait without news is paid for first
        if (!pace.free(outOfWork && idleWork != null, tick)) {
            owesThought = true;
            if (!outOfWork) {
                idleShareDone = false;
                stats.state = "idle";
                stats.task = "thinking";
            }
            return WorkerStats.Use.IDLE;
        }
        long before = crew.reach().effort().reads();
        String from = String.valueOf(stats.task);
        try {
            crew.siteWalks.at(tick);
            return crew.reach().inOneWorld(crew.siteWalks::reckoned, () -> decide(tick, true));
        } finally {
            long reads = crew.reach().effort().reads() - before;
            pace.spent(reads, crew.members().size(), tick);
            if (reads >= MUCH) {
                crew.ctx.hub().emit(crew.jobId, "job_thought", Map.of("body", id, "reads", reads, "after", from, "then", stats.state + " " + stats.task,
                    "shut_in", shutInNow, "feet", body.pose().cell().text()));
            }
        }
    }

    /** Nothing its last decision, to wait, was made on has changed. */
    private boolean stillIdle(long tick) {
        return idleWork != null && crew.work(tick) == idleWork && crew.supplies.assignment(idleWork, tick) == idleAssignment
            && body.pose().cell().equals(idleFeet) && !"waiting_for_body".equals(stats.task)
            && Crew.bodyCells(body.pose()).equals(idleBodyCells)
            && crew.deferrals.allAvoided(idleAvoids, tick) && crew.around(id, tick).equals(idleAround);
    }

    /** It has looked at how things are now; one that has not does so on its next tick. */
    boolean looked() {
        if (owesThought) pace.forgive();
        return !owesThought;
    }

    /** It has dug in, and until then does what it came for before it picks up what it took out on the way. */
    private long digsUntil;
    private static final int FIRST = 20;
    /** What lies further off than this is gone for by the way the crew knows. */
    private static final int FAR_OFF = 16;
    /** The way in it has been brought to the beginning of. */
    private BreakOuts.Hold broughtTo;

    /** The tick up to which it is known whether there was work for it. */
    long decidedUntil() {
        return decidedUntil;
    }

    /** {@code again}: a scaffold plan made during this decision gets one more look at the pool that now holds it. */
    private WorkerStats.Use decide(long tick, boolean again) {
        Cell dugFor = crew.digIns.arrived(id, body.pose().cell());
        if (dugFor != null) { // it is where the cell can be done from
            crew.deferrals.release(dugFor);
            digsUntil = tick + FIRST;
        }
        BreakOuts.Hold breakOut = crew.breakOuts.of(id);
        if (dugFor != null || breakOut == null || breakOut.in == null) crew.digIns.over(id);
        Crew.Work work = crew.work(tick);
        Assignment assignment = crew.supplies.assignment(work, tick);
        Cell feet = body.pose().cell();
        outOfWork = false;
        Set<Deferrals.Pair> hitAvoids = new HashSet<>();
        // its own way out through the job's blocks comes before anything else: nobody puts them back meanwhile
        if (breakOut != null && !(breakOut.in != null && dugFor != null)) {
            if (breakOut.in != null && broughtTo != breakOut) return toItsWayIn(breakOut, tick);
            return follow(shutIn.carryOut(breakOut, tick), assignment, feet, crew.deferrals.generation(), hitAvoids, tick, again);
        }
        Optional<Tree> next = crew.felling.take(crew.trees(), id, feet, tick);
        if (next.isPresent()) return fell(next.get(), tick);
        boolean marooned = wayOut.marooned(feet);
        shutInNow = marooned;
        crew.marooned(id, marooned, tick);
        if (!marooned) shutIn.free();
        Cell pane = marooned || stall.stuckIn(feet) > 0 ? crew.openings.squeezing(body.pose()) : null;
        if (pane != null) return edit(Openings.breaking(pane), tick);
        boolean more = work.pool().tasks().stream()
            .anyMatch(t -> !wayDown(t) && !crew.deferrals.deferred(t.cell(), tick) && !crew.guarded().contains(t.cell()));
        boolean cameIn = crew.breakOuts.in(id, feet) || tick < digsUntil;
        if (!marooned && !cameIn) crew.digIns.out(id);
        Cell hole = marooned ? shutIn.itsHole(feet) : null;
        Cell wanted = hole == null && !cameIn ? dugFor : crew.digIns.wanted(id);
        // a fall it survives comes before scaffolding; it is taken once nothing is left to do in here (ShutIn.stuck)
        if (marooned && hole == null && again && Pillars.down(crew, body, tick) == null && !shutIn.falls() && ScaffoldMoves.climbOut(crew, id, feet, body.inventory(), tick)) {
            return decide(tick, false);
        }
        List<BuildTask> open = open(work, tick);
        // what it took out on its way in goes back in from the hole it came by, and that column last
        if (hole != null) {
            boolean there = hole.x() == feet.x() && hole.z() == feet.z();
            if (!there) open.removeIf(t -> t.kind() == BuildTask.Kind.BREAK && crew.board.scaffolds().containsKey(t.cell())); // it goes back over these
            open.removeIf(t -> t.structure() && t.kind() == BuildTask.Kind.PLACE && !t.cell().equals(wanted) && (!there || t.cell().x() == hole.x() && t.cell().z() == hole.z()));
        }
        if (marooned && shutIn.inItsHole(feet)) open.removeIf(t -> t.kind() == BuildTask.Kind.PLACE && t.cell().x() == feet.x() && t.cell().z() == feet.z() && t.cell().y() > feet.y());
        // a shut-in body's way out comes down last: until then it would only have to go up again
        if (more) open.removeIf(this::wayDown);
        ScaffoldPlans.Plan climb = crew.scaffolding.of(id);
        // first the way out, then the work: what it builds next could close over the place the way out needs
        if (marooned && climb != null) open.removeIf(t -> !climb.cells().contains(t.cell()) || climb.out() && t.kind() == BuildTask.Kind.PLACE);
        if (wanted != null) { // it dug in for this one: whoever's it is, and whatever else there is to do in here
            Optional<BuildTask> it = open.stream().filter(t -> t.cell().equals(wanted) && LocalOrder.affordable(t, body.inventory())
                && crew.reach().check(body.pose(), t) == null).findFirst();
            if (it.isPresent()) return edit(it.get(), tick);
            BuildTask hides = inItsWay(open, wanted);
            if (hides != null) return edit(hides, tick);
            if (dugFor != null) { // set free only now, the next plan has it
                stats.state = "working";
                stats.task = "look at what it dug in for";
                return WorkerStats.Use.ACT;
            }
        }
        List<BuildTask> own = open.stream().filter(t -> crew.supplies.mine(assignment, t, id)).toList();
        BuildTask here = local(work, own, feet, hitAvoids, tick);
        if (here == null) {
            List<BuildTask> help = open.stream().filter(t -> crew.supplies.canHelp(assignment, t, id)
                || crew.claims().owner(Scout.cover(t.cell()), tick).filter(id::equals).isPresent()
                || crew.wide() && (cameFor(t.cell()) || t.scoop())).toList(); // a source is everybody's
            here = local(work, help, feet, hitAvoids, tick);
        }
        if (here != null) return edit(here, tick);
        if (filling(work, tick)) {
            stats.state = "working";
            stats.task = "fill buckets";
            return WorkerStats.Use.ACT;
        }
        ShutIn.Step back = hole == null ? null : shutIn.stuck(true, null, tick); // up its hole again, before any other work in there
        if (back != null) return follow(back, assignment, feet, crew.deferrals.generation(), hitAvoids, tick, again);
        // nothing in reach: what lies a few steps off is picked up in passing, before the walk to the next cell
        Drop onTheWay = crew.fallen.claimBetweenCells(id, body.pose(), tick, carries());
        if (onTheWay != null) return startPickUp(crew.fallen, onTheWay, tick);
        return away(work, open, assignment, feet, marooned, hitAvoids, tick, again);
    }

    /**
     * The scaffolding it stands in, when that is what hides the click for the cell it came in for: its upper plate lies before the eyes of who looks
     * down past his feet. The bot stood in it, looked, and went away again, a dozen times (live base, January 1).
     */
    private BuildTask inItsWay(List<BuildTask> open, Cell wanted) {
        Cell feet = body.pose().cell();
        for (Cell c : List.of(feet, feet.offset(0, 1, 0))) {
            if (!crew.board.scaffolds().containsKey(c)) continue;
            WorkReach without = crew.reach().with(Map.of(c, BlockState.AIR));
            if (!without.world().standable(feet)) continue; // it is what it stands on
            if (open.stream().anyMatch(t -> t.cell().equals(wanted) && LocalOrder.affordable(t, body.inventory()) && without.check(body.pose(), t) == null)) return Openings.breaking(c);
        }
        return null;
    }

    /**
     * It has just filled a bucket, and has more of them than full ones for the water that waits: the source is there again in a moment. Each bucket by
     * itself was a walk of 30 blocks there and back for every one of 1,350 stairs (live base, December 31).
     */
    private boolean filling(Crew.Work work, long tick) {
        int empty = body.inventory().count(BuildTask.BUCKET);
        if (!crew.wide() || tick - filledAt > REFILL || empty == 0 || empty > 1 && body.inventory().freeSlots() == 0) return false;
        int full = body.inventory().count("minecraft:water_bucket");
        return work.pool().tasks().stream().filter(t -> t.bucket() && !t.scoop() && t.item().equals("minecraft:water_bucket")).limit(full + 1L).count() > full;
    }

    /** Ticks in which water runs together to a source again, and a few more. */
    private static final long REFILL = 20;
    private long filledAt = -REFILL - 1;

    /**
     * Its walk was for this cell, whoever else has his eye on it: it set out since it was nearer ({@link Scout}), and the one further off kept the claim. It
     * stood there, might not place the block, and went to the next stand for it and back again (live tower, December 31).
     */
    private boolean cameFor(Cell c) {
        return reached != null && reached.covers().stream().anyMatch(t -> t.cell().equals(c));
    }

    private BuildTask local(Crew.Work work, List<BuildTask> tasks, Cell feet, Set<Deferrals.Pair> hitAvoids, long tick) {
        Pose at = body.pose();
        BuildTask here = LocalOrder.best(crew, work, tasks, at, body.inventory(), last, lastItem, tick, hitAvoids);
        while (here != null && !wayOut.keeps(feet, here, body.vitals().health())) {
            crew.deferrals.avoid(here.cell(), feet, tick); // from here it would shut this body in
            hitAvoids.add(new Deferrals.Pair(here.cell(), feet));
            here = LocalOrder.best(crew, work, tasks, at, body.inventory(), last, lastItem, tick, hitAvoids);
        }
        return here;
    }

    private WorkerStats.Use away(Crew.Work work, List<BuildTask> open, Assignment assignment, Cell feet, boolean marooned,
                                 Set<Deferrals.Pair> hitAvoids, long tick, boolean again) {
        // Nothing left here for this body (done, out of items, or not reachable after all): the cells
        // its spot covered go back to the others now, not when the claims run out.
        releaseSpot(tick);
        long generation = crew.deferrals.generation();
        missed(open, tick, hitAvoids);
        open.removeIf(t -> crew.deferrals.deferred(t.cell(), tick));
        Scout.Move move = Scout.next(crew, work, open, body, zone, assignment,
            tasks -> local(work, tasks, feet, hitAvoids, tick), offCentre(), hitAvoids, missedZones, tick);
        if (!(move instanceof Scout.Planned)) missedZones.over();
        if (!(move instanceof Scout.Walk || move instanceof Scout.Edit || move instanceof Scout.Planned)) {
            // nothing to walk to or to do from here: a body that is shut in gets out before it waits, whether or not
            // there is work left for it (a job does not end with a body in a pocket it can leave)
            ShutIn.Step step = shutIn.stuck(marooned, move, tick);
            if (step != null) return follow(step, assignment, feet, generation, hitAvoids, tick, again);
            if (again && move instanceof Scout.Idle && crew.entrance.plan(body, tick)) return decide(tick, false);
            if (move instanceof Scout.Idle) {
                for (Cell mouth : crew.breakOuts.mouth(id, feet)) {
                    if (toStand(mouth, tick) != WorkerStats.Use.WALK) continue; // a teammate stands there
                    crew.breakOuts.sent(id, feet);
                    return WorkerStats.Use.WALK;
                }
            }
        }
        switch (move) {
            case Scout.Walk w -> {
                return walk(w, tick);
            }
            case Scout.Edit e -> {
                return edit(e.task(), tick);
            }
            case Scout.Load l -> {
                return load(l, tick);
            }
            case Scout.Store s -> {
                return store(s.give(), tick);
            }
            case Scout.Share s -> {
                crew.shares.start(body, s.plan(), tick);
                return waiting("waiting_for_share", false, assignment, feet, generation, hitAvoids, tick);
            }
            case Scout.Survey s -> {
                return survey(s.chest(), tick);
            }
            case Scout.Dig d -> {
                BreakOuts.Hold in = crew.breakOuts.of(id);
                if (in != null) {
                    shutIn.begin();
                    return toItsWayIn(in, tick);
                }
                return escape(new ShutIn.Move(d.goal(), d.rules(), ShutIn.Leg.LOOK, "dig in for " + d.target().text()), tick);
            }
            case Scout.Planned p -> {
                if (again) return decide(tick, false);
                idleShareDone = false;
                return WorkerStats.Use.IDLE;
            }
            case Scout.Idle i -> {
                return waiting(i.why(), i.shareDone(), assignment, feet, generation, hitAvoids, tick);
            }
        }
    }

    private WorkerStats.Use follow(ShutIn.Step step, Assignment assignment, Cell feet, long generation,
                                   Set<Deferrals.Pair> hitAvoids, long tick, boolean again) {
        return switch (step) {
            case ShutIn.Edit e -> edit(e.task(), tick);
            case ShutIn.Move m -> escape(m, tick);
            case ShutIn.Wait w -> {
                releaseSpot(tick);
                yield waiting(w.why(), false, assignment, feet, generation, hitAvoids, tick);
            }
            case ShutIn.Again a -> {
                if (again) yield decide(tick, false);
                idleShareDone = false;
                yield WorkerStats.Use.IDLE;
            }
        };
    }

    /** A walk to get out: to no stand and for no cell, so that its failing says nothing of either. */
    private WorkerStats.Use escape(ShutIn.Move m, long tick) {
        releaseSpot(tick);
        walk = null;
        reached = null;
        task = null;
        leg = m.leg();
        crew.walking(id, null);
        op = StallWatch.WALK;
        begin(tick, m.what());
        stats.state = "walking";
        action = body.goTo(m.goal(), m.rules().withPurpose(WalkPurpose.ESCAPE));
        if (action.status().terminal()) settle(tick);
        return WorkerStats.Use.WALK;
    }

    private void settleEscape(long tick) {
        Action a = action;
        action = null;
        ShutIn.Leg done = leg;
        leg = null;
        boolean given = abandoned;
        abandoned = false;
        if (a.status() == Action.Status.DONE) {
            arrived = body.pose();
            judge(tick, body.pose().cell(), true);
        } else if (!given) {
            stats.failure(a.reason());
            shutIn.failed(done, tick); // each way out is tried once: failing at it is no stall
        }
    }

    private WorkerStats.Use waiting(String why, boolean shareDone, Assignment assignment, Cell feet, long generation,
                                    Set<Deferrals.Pair> hitAvoids, long tick) {
        // Cells it just set aside as no_stance open the layer above them in the new plan: look at
        // that next tick (a roof of unreachable layers took 20 ticks a layer, and the job read
        // "blocked" before the last of them was seen)
        idleWork = crew.deferrals.generation() == generation ? crew.work(tick) : null;
        idleAssignment = assignment;
        idleFeet = feet;
        idleBodyCells = Crew.bodyCells(body.pose());
        idleAround = crew.around(id, tick);
        idleAvoids = idleWork == null ? Set.of() : Set.copyOf(hitAvoids);
        idleShareDone = shareDone;
        outOfWork = true;
        stats.state = "idle";
        stats.task = why;
        tellIdle(why, tick);
        return WorkerStats.Use.IDLE;
    }

    /** Lab-level log line: why the body waits, with the cells left and set aside (see {@link IdleNote}). */
    private void tellIdle(String why, long tick) {
        Crew.Work work = crew.work(tick);
        Map<String, Object> told = idleNote.changed(why, work.plan().places().size(), crew.deferrals.active(tick).size(), shutInNow);
        if (told != null) crew.ctx.hub().emit(crew.jobId, "job_idle", told);
    }

    /**
     * Nothing can be done from here: what it walked here for and does not reach is not walked here for again. A stand
     * is judged from the middle of its cell and a walk ends some centimetres off it, which is enough to lose the one
     * point of a face that could be clicked (a body went to and fro between such a stand and the chest).
     */
    private void missed(List<BuildTask> open, long tick, Set<Deferrals.Pair> hitAvoids) {
        if (reached == null) return;
        Cell stand = reached.spot().stand();
        List<BuildTask> covers = reached.covers();
        reached = null;
        if (arrived != null && movedFrom(arrived, body.pose())) return;
        for (BuildTask t : covers) {
            if (open.contains(t) && crew.reach().check(body.pose(), t) != null) {
                crew.deferrals.missed(t.cell(), stand, tick);
                hitAvoids.add(new Deferrals.Pair(t.cell(), stand));
                // A wall a teammate placed since the walk began closed the line: the stand is spent, the cell is not at fault.
                if (!crew.deferrals.changedBetween(t.cell(), stand, walkTick)) crew.deferrals.failed(t.cell(), MISSED_STAND, tick);
            }
        }
    }

    /** The body has left where its last walk put it down (a detour, push or knockback), so that stand is not blamed. */
    private static boolean movedFrom(Pose a, Pose b) {
        return Math.abs(b.x() - a.x()) > 0.5 || Math.abs(b.y() - a.y()) > 0.5 || Math.abs(b.z() - a.z()) > 0.5;
    }

    /** The body is in its cell but not where a walk to it would end: what a stand reaches was judged from there. */
    private boolean offCentre() {
        Pose p = body.pose();
        double dx = p.x() - Math.floor(p.x()) - 0.5, dz = p.z() - Math.floor(p.z()) - 0.5;
        if (dx * dx + dz * dz <= CENTRE * CENTRE) return false;
        return arrived == null || Math.abs(p.x() - arrived.x()) > STILL || Math.abs(p.z() - arrived.z()) > STILL
            || Math.abs(p.y() - arrived.y()) > STILL;
    }

    /** Pool tasks this worker may take: not held by another body, not protected, not set aside. */
    private List<BuildTask> open(Crew.Work work, long tick) {
        ClaimTable claims = crew.claims();
        Set<Cell> guarded = crew.guarded();
        List<BuildTask> out = new ArrayList<>();
        boolean siting = crew.phase() == Phase.SITE;
        BreakCheck mine = new BreakCheck(crew.reach(), () -> List.of(body.inventory()));
        for (BuildTask t : work.pool().tasks()) {
            if (keptFrom(t, guarded, claims, mine, tick) != null) continue;
            out.add(t);
        }
        if (siting && crew.siteBorrowing()) {
            if (crew.borrowing(id, body)) {
                if (out.stream().anyMatch(t -> t.kind() == BuildTask.Kind.BREAK)) {
                    out.removeIf(t -> t.kind() != BuildTask.Kind.BREAK && t.kind() != BuildTask.Kind.SCAFFOLD);
                }
            } else if (out.stream().anyMatch(t -> t.kind() == BuildTask.Kind.PLACE && LocalOrder.affordable(t, body.inventory()))) {
                out.removeIf(t -> t.kind() == BuildTask.Kind.BREAK);
            }
        }
        return out;
    }

    /** Why this worker may not take the task now, or null. */
    private String keptFrom(BuildTask t, Set<Cell> guarded, ClaimTable claims, BreakCheck mine, long tick) {
        if (guarded.contains(t.cell())) return "protected";
        if (crew.deferrals.deferred(t.cell(), tick)) return "set_aside";
        if (claims.heldByOther(ClaimKey.cell(t.cell()), id, tick)) return "claimed";
        // a door a body is going through is not shut in its face
        if (t.kind() == BuildTask.Kind.USE && crew.doorwayBusy(t.cell(), id)) return "doorway";
        // a scaffold a busy peer is on or climbing is not pulled down from under it
        if (t.kind() == BuildTask.Kind.BREAK && crew.scaffoldBusy(t.cell(), id)) return "stood_on";
        // a block the hand does not break is for a body that carries the tool (or gets it); the rest never try it
        if (t.kind() == BuildTask.Kind.BREAK && !mine.can(t.cell())) return "no_tool";
        return null;
    }

    private boolean wayDown(BuildTask t) {
        return t.kind() == BuildTask.Kind.BREAK && crew.scaffolding.way(t.cell());
    }

    private WorkerStats.Use edit(BuildTask t, long tick) {
        if (!crew.claims().claim(ClaimKey.cell(t.cell()), id, tick)) {
            idleShareDone = false;
            return WorkerStats.Use.IDLE;
        }
        if (t.kind() == BuildTask.Kind.USE && !t.scoop() && alreadyDone(t)) {
            // a use toggles: on a door another body just shut (the board has yet to hear) it would open it again
            crew.board.reread(t.cell());
            crew.claims().release(ClaimKey.cell(t.cell()), id);
            task = null;
            idleShareDone = false;
            return WorkerStats.Use.IDLE;
        }
        task = t;
        missedZones.over();
        begin(tick, t.kind().name().toLowerCase(java.util.Locale.ROOT) + " " + t.cell().text());
        switch (t.kind()) {
            case PLACE -> {
                op = "placeBlock";
                crew.board.expect(t.cell(), t.state(), id, tick);
                action = t.item() != null && ItemKey.exact(t.item()) ? body.placeBlock(t.cell(), t.state(), t.item())
                    : body.placeBlock(t.cell(), t.state());
            }
            case SCAFFOLD -> {
                op = "placeBlock";
                // the planner owns its scaffold (any body may stand on it); a permanent fill is part of the build
                String owner = crew.scaffolding.ownerOf(t.cell());
                if (t.permanent()) crew.board.expect(t.cell(), t.state(), id, tick);
                else crew.board.expectScaffold(t.cell(), t.state(), owner == null ? id : owner, tick);
                action = body.placeBlock(t.cell(), t.state());
            }
            case BREAK -> {
                op = "breakBlock";
                crew.board.expect(t.cell(), BlockState.AIR, id, tick);
                String tool = Tools.breakTool(crew.reach(), crew.board.world().state(t.cell()), body.inventory());
                action = body.breakBlock(t.cell(), tool);
            }
            case USE -> {
                op = "useBlock";
                action = body.useBlock(t.cell(), t.item());
            }
            case FILL -> {
                op = t.fixture() != null ? "furnish" : t.sign() == null ? "fill" : "write";
                action = t.fixture() != null ? body.furnish(t.fixture()) : t.sign() == null ? body.fill(t.cell(), t.slots())
                    : body.write(t.cell(), t.sign().front(), t.sign().text());
            }
        }
        stats.state = "working";
        if (action.status().terminal()) settle(tick); // place, use: settled on the tick they are made
        return WorkerStats.Use.ACT;
    }

    /** The world, as it is now, already has what the template wants at the cell. */
    private boolean alreadyDone(BuildTask t) {
        Cell c = t.cell();
        int index = crew.board.index(c);
        // somebody else has put the last candle on meanwhile, or the plant has grown
        if (t.tend() && !t.state().equals(crew.board.world().state(c))) return true;
        return index >= 0 && States.classify(crew.board.target(index), crew.board.world().state(c), false) == Verdict.OK;
    }

    private void releaseSpot(long tick) {
        ClaimTable claims = crew.claims();
        for (ClaimKey k : claims.keysOf(id, tick)) if (!k.kind().equals(ClaimKey.ZONE)) claims.release(k, id);
    }

    private WorkerStats.Use walk(Scout.Walk w, long tick) {
        if (crew.wide() && crew.siteWalks.closed(body.pose().cell(), w.spot().stand())) return WorkerStats.Use.IDLE; // it chooses again by the new map
        ClaimTable claims = crew.claims();
        if (!claims.claim(ClaimKey.stand(w.spot().stand()), id, tick)) {
            idleShareDone = false;
            return WorkerStats.Use.IDLE;
        }
        holdZone(w.zone(), tick);
        for (BuildTask t : w.covers()) claims.claim(Scout.cover(t.cell()), id, tick);
        walk = w;
        walkTick = tick;
        standWasFree = crew.reach().world().walkable(w.spot().stand());
        reached = null;
        crew.walking(id, new Crew.Walking(body.pose().cell(), w.spot().stand(), w.spot().walk()));
        task = null;
        op = StallWatch.WALK;
        begin(tick, "walk " + w.spot().stand().text() + " for " + w.covers().size());
        stats.state = "walking";
        legs.none();
        Cell feet = body.pose().cell(), stand = w.spot().stand();
        boolean ahead = crew.wide() && Pillars.climbed(crew, id, stand) == null && legs.ahead(crew.reach(), feet, stand, crew.siteWalks.across(feet, stand));
        setOut(ahead ? legs.next() : stand, tick);
        return WorkerStats.Use.WALK;
    }

    /** To where its way in begins it goes as to any stand, by the way the crew knows: from the other end of a site no search of its own gets there. */
    private WorkerStats.Use toItsWayIn(BreakOuts.Hold in, long tick) {
        broughtTo = in;
        return toStand(in.in.getFirst(), tick);
    }

    private WorkerStats.Use toStand(Cell from, long tick) {
        Cell feet = body.pose().cell();
        return walk(new Scout.Walk(Zones.zoneOf(crew.board.template(), from), new WorkReach.Spot(from, Math.sqrt(feet.distanceSquared(from)), List.of()), List.of()), tick);
    }

    /** Sends the body to the stand of its walk, or to the end of the next leg of the way there. */
    private void setOut(Cell to, long tick) {
        WalkRules rules = crew.walkRules(tick);
        if (Pillars.climbed(crew, id, walk.spot().stand()) != null) rules = Pillars.rules(crew, body.inventory(), rules);
        if (toMeeting) rules = rules.withReserved(body.inventory().counts());
        // the end of a leg is passed, not stood on: a stand is centred on, and that took a fifth of a far walk
        Goal goal = to.equals(walk.spot().stand()) ? Goal.standOn(to) : Goal.near(to, PASSING, 1);
        action = body.goTo(goal, rules.withPurpose(WalkPurpose.BUILD));
        if (action.status().terminal()) settle(tick);
    }

    /** So near to the end of a leg the next one begins. */
    private static final double PASSING = 1.5;

    private boolean led(Cell feet, Cell stand) {
        List<Cell> known = crew.wide() ? crew.siteWalks.way(feet, stand) : null;
        boolean led = legs.lead(crew.reach(), feet, stand, known);
        crew.ctx.hub().emit(crew.jobId, "job_led", Map.of("body", id, "to", stand.text(), "cells", known == null ? 0 : known.size(), "led", led));
        return led;
    }

    /** Whether the walk goes on: another leg of it, or the crew's way after the body's own search was out of nodes. */
    private boolean nextLeg(Action a, boolean ok, long tick) {
        if (abandoned) return false;
        if (ok) stall.progress(tick, body.pose());
        else if (!a.reason().equals("unreachable") || !a.detail().contains("last_plan=incomplete")
            || Pillars.climbed(crew, id, walk.spot().stand()) != null || !led(body.pose().cell(), walk.spot().stand())) return false;
        Cell to = legs.next();
        if (to == null) return false;
        setOut(to, tick);
        return true;
    }

    private WorkerStats.Use load(Scout.Load l, long tick) {
        holdZone(l.zone(), tick);
        errand = l.want();
        crew.supplies.begin(id, errand, l.from());
        fetch = (l.spareOnly()
            ? crew.ledger().fetch(body, Map.of()).spare(now -> l.want())
            : crew.ledger().fetch(body, l.want()).spare(now -> crew.supplies.footholds(body, l.want(), now))
        ).only(l.from().keySet(), l.want().keySet()).foodAlong().keep(Unpack.boxes(crew, body)).freeSlots(Supplies.SPARE_SLOTS);
        stats.fetching();
        begin(tick, "fetch for zone " + l.zone().text());
        stats.state = "fetching";
        Task.Status s = fetch.tick(tick);
        crew.errand(id, fetch.toward());
        if (s != Task.Status.RUNNING) settleFetch(tick, s);
        return WorkerStats.Use.FETCH;
    }

    private WorkerStats.Use takeBoxes(List<Cell> boxes, long tick) {
        releaseSpot(tick);
        reached = null;
        idleWork = null;
        unpack = new TakeBoxes(crew, body, boxes);
        begin(tick, "take boxes along " + boxes.getFirst().text());
        stats.state = "unpacking";
        return WorkerStats.Use.FETCH;
    }

    private WorkerStats.Use store(Map<String, Integer> give, long tick) {
        reached = null;
        errand = give;
        stow = crew.ledger().stow(body, give);
        begin(tick, "stow");
        stats.state = "stowing";
        return WorkerStats.Use.FETCH;
    }

    private WorkerStats.Use survey(Cell chest, long tick) {
        if (!crew.claims().claim(Supplies.surveyKey(chest), id, tick)) {
            idleShareDone = false;
            return WorkerStats.Use.IDLE;
        }
        surveyedChest = chest;
        survey = crew.ledger().peek(body, chest);
        begin(tick, "survey " + chest.text());
        stats.state = "surveying";
        Task.Status s = survey.tick(tick);
        if (s != Task.Status.RUNNING) settleSurvey(tick, s);
        return WorkerStats.Use.FETCH;
    }

    private WorkerStats.Use fell(Tree t, long tick) {
        releaseSpot(tick);
        reached = null;
        begin(tick, "fell " + t.base().text());
        stats.state = "felling";
        fell = new Feller(crew, body, stats, t, tick);
        return felling(tick);
    }

    /** One tick of the tree: every op of it is judged by the stall rule like an op of the worker's own. */
    private WorkerStats.Use felling(long tick) {
        if (plainWalk() && breakAt(Pause.BREAK, tick)) return WorkerStats.Use.AWAY;
        WorkerStats.Use use = fell.tick(tick);
        Fell.Ended e = fell.ended();
        if (e != null) {
            judgeOp(tick, e.op(), e.target(), e.ok(), false, null);
            startTick = tick;
            startPose = body.pose();
        }
        if (stopReason == null && use != WorkerStats.Use.IDLE) {
            renew(tick);
            return use;
        }
        fell.end();
        fell = null;
        return stopReason != null ? retire(tick) : decideOrPickUp(tick);
    }

    private WorkerStats.Use retire(long tick) {
        crew.supplies.leaving(id);
        releaseSpot(tick);
        Map<String, Integer> give = crew.supplies.needed(body);
        if (!give.isEmpty()) return store(give, tick);
        retired = true;
        return WorkerStats.Use.IDLE;
    }

    /** Not before its load is put away: an edit is refused on the tick it is made, and the body was gone with it. */
    boolean readyToLeave() {
        return retired;
    }

    boolean storeLeftovers(long tick) {
        if (busy()) return true;
        Map<String, Integer> give = crew.supplies.leftovers(body);
        if (give.isEmpty() || shutIn()) return false; // a shut-in body gets out first
        store(give, tick);
        return true;
    }

    /**
     * The body is shut in a pocket ({@link Egress#trap}): no walk leads it out, and there is ground out there that it
     * is kept from. The job does not end well while it is.
     */
    boolean shutIn() {
        Cell feet = body.pose().cell();
        List<Object> now = List.of(feet, crew.board.version());
        if (!now.equals(shutKey)) {
            shutKey = now;
            shut = wayOut.marooned(feet) && new Egress(crew).trap(feet) != null;
        }
        return shut;
    }

    /** Shut in and idle: the walks out that failed are tried again ({@link ShutIn#retry}). */
    boolean retryWayOut(boolean changed) {
        if (busy() || !shutIn() || !shutIn.retry(changed)) return false;
        idleWork = null; // it decides again though nothing else has changed
        return true;
    }

    /** Holds the zone it works (only if nobody else does); lets go of the one it leaves. */
    private void holdZone(Zone z, long tick) {
        if (z.equals(zone)) return;
        ClaimTable claims = crew.claims();
        if (claims.heldByOther(ClaimKey.zone(z.text()), id, tick)) return; // helping: the holder keeps it
        if (zone != null) claims.release(ClaimKey.zone(zone.text()), id);
        claims.claim(ClaimKey.zone(z.text()), id, tick);
        zone = z;
        stats.zone = z.text();
    }

    private void begin(long tick, String what) {
        startTick = tick;
        startPose = body.pose();
        way.begin(crew.board.version());
        setOutWith = body.inventory().counts();
        gathered = false;
        stats.task = what;
        idleWork = null;
        idleAvoids = Set.of();
        idleShareDone = false;
    }

    private void renew(long tick) {
        ClaimTable claims = crew.claims();
        for (ClaimKey k : claims.keysOf(id, tick)) claims.renew(k, id, tick);
    }

    private void settle(long tick) {
        if (leg != null) {
            settleEscape(tick);
            return;
        }
        Action a = action;
        action = null;
        boolean ok = a.status() == Action.Status.DONE;
        // called off because somebody else, a person say, did what it was for or closed the way: no failure of this body
        boolean calledOff = (abandoned || toMeeting) && !ok; // nor does it matter that it waits elsewhere
        toMeeting = false;
        Cell target;
        if (op.equals(StallWatch.WALK)) {
            if (nextLeg(a, ok, tick)) return;
            target = walk.spot().stand();
            if (ok) {
                arrived = body.pose();
                reached = walk;
            }
            ScaffoldPlans.Plan pillar = Pillars.climbed(crew, id, target);
            if (pillar != null && (ok || !abandoned)) Pillars.settle(crew, pillar, ok, tick);
            if (calledOff) { // or no work was behind the walk: nobody waits for whoever owns the cells in its way
                crew.claims().release(ClaimKey.stand(target), id);
            } else if (!ok) {
                if (a.reason().equals(Action.OTHERS_CELLS) && waitOnOthersForStand(a, target)) {
                    // the way crosses another job's cells: not a failure of the stand, the cells wait for that job
                    crew.claims().release(ClaimKey.stand(target), id);
                } else {
                    stats.failure(a.reason());
                    if (ABOUT_STAND.contains(a.reason()) && !shutOff(target)) {
                        // that stand did not work for these cells: try them from elsewhere for a while
                        for (BuildTask t : walk.covers()) crew.deferrals.avoid(t.cell(), target, tick);
                        // a walk for no cell (stepping off, surveying) goes elsewhere until something changes
                        if (walk.covers().isEmpty()) crew.deadEnd(id, target);
                    }
                    crew.claims().release(ClaimKey.stand(target), id);
                }
            }
            walk = null;
            crew.walking(id, null);
            abandoned = false;
        } else {
            target = task.cell();
            Edits.Outcome out = Edits.settle(crew, stats, body, id, task, a, ok, tick);
            if (out.landed()) {
                last = task.cell();
                if (task.scoop()) filledAt = tick;
                if (task.kind() != BuildTask.Kind.BREAK) lastItem = task.item();
                if (task.kind() == BuildTask.Kind.PLACE) crew.supplies.placed(last);
            }
            ok = out.ok();
            task = null;
        }
        judgeOp(tick, op, target, ok, calledOff, a.status() == Action.Status.DONE ? null : a.reason());
    }

    /**
     * The body is shut in and the stand is not in there with it: it was walled off, and the walk that failed says
     * nothing of the stand. What the body does about it is the next decision's: it gets out ({@link ShutIn}).
     */
    private boolean shutOff(Cell stand) {
        Cell feet = body.pose().cell();
        return wayOut.marooned(feet) && crew.reach().wayOut(feet, Set.of(), stand::equals) == null;
    }

    /**
     * A walk to a stand failed because its only way edits cells another job owns: the stand is left alone for the
     * tasks it covered until that job ends or its cells change. False when nobody owns them any more.
     */
    private boolean waitOnOthersForStand(Action a, Cell stand) {
        List<Cell> pairs = walk.covers().stream().map(BuildTask::cell).toList();
        boolean waiting = crew.waits.add("stand:" + stand.text(), a.othersCells(), () -> {
            for (Cell c : pairs) crew.deferrals.unhold(c, stand);
        });
        if (waiting) for (Cell c : pairs) crew.deferrals.hold(c, stand);
        return waiting;
    }

    /** Ticks between two looks whether a body on a fetch can still get out of where it is. */
    private static final int LOOK_ROUND = 200;

    /** On the way to the boxes of a wide site it came to a place no walk leads out of: it gets out first, and tries no box after the other from in there. */
    private boolean shutInMeanwhile(long tick) {
        long on = tick - startTick;
        if (!crew.wide() || on == 0 || on % LOOK_ROUND != 0) return false;
        Cell feet = body.pose().cell();
        return wayOut.marooned(feet) && !shutIn.boxInside(feet);
    }

    private void endFetch() {
        fetch = null;
        crew.errand(id, null);
    }

    private void settleFetch(long tick, Task.Status s) {
        Fetch f = fetch;
        endFetch();
        boolean gained = !f.result().got().isEmpty();
        crew.supplies.end(id, errand, gained, tick);
        if (!gained) stats.emptyFetches++;
        // a chest whose only way crosses another job's cells is waited for, not given up on
        boolean waiting = !f.othersCells().isEmpty() && crew.supplies.waitOnOthers(id, f.othersCells());
        if (s == Task.Status.FAILED) {
            if (!waiting) stats.failure("fetch_" + f.reason());
            if (!gained && !waiting) crew.supplies.unreachable(id, tick);
        }
        // a fetch that gained something and then could not reach a chest names it too
        f.unreachable().forEach(chest -> crew.supplies.unreachableChest(chest, tick));
        // a trip that brought items is progress however long it took (Python: refills call watch.progress)
        if (gained) stall.progress(tick, body.pose());
    }

    private void settleSurvey(long tick, Task.Status s) {
        Peek p = survey;
        Cell chest = surveyedChest;
        survey = null;
        surveyedChest = null;
        crew.claims().release(Supplies.surveyKey(chest), id);
        if (s == Task.Status.DONE) {
            stall.progress(tick, body.pose());
            return;
        }
        boolean waiting = !p.othersCells().isEmpty() && crew.supplies.waitOnOthers(id, p.othersCells());
        if (!waiting) stats.failure("survey_" + p.reason());
        if (p.unreachable() && !waiting) {
            crew.supplies.unreachable(id, tick);
            crew.supplies.unreachableChest(chest, tick);
        }
    }

    private void judge(long tick, Cell target, boolean ok) {
        judgeOp(tick, op, target, ok, false, null);
    }

    /** {@code failure}: the failed op's own reason, named in a stop (null when it succeeded or gave none). */
    private void judgeOp(long tick, String name, Cell target, boolean ok, boolean calledOff, String failure) {
        StallWatch.Verdict v = stall.check(tick, name, target, ok, calledOff, failure, startTick, startPose, body.pose());
        if (v.kind() == StallWatch.Kind.STALL || v.kind() == StallWatch.Kind.STOP) stats.stalled();
        // A worker has no recovery of its own: trying other cells and stands (the avoid pairs) is
        // what it already did before the watch ran out, so a stop reason ends it.
        if (v.stops(false)) stopReason = v.stopReason();
    }

    /** Ticks of every finished op, kept for the snapshot's long stops. */
    List<Map<String, Object>> longStops() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (StallWatch.LongStop s : stall.longStops()) {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("body", id);
            m.put("kind", s.kind());
            m.put("op", s.op());
            m.put("target", s.target() == null ? "-" : s.target().text());
            m.put("ticks", s.ticks());
            m.put("ok", s.ok());
            // how the stall ended (pending, succeeded, failed, not_tried): build_stats counts it
            if (!s.recovery().isEmpty()) m.put("recovery", s.recovery());
            out.add(m);
        }
        return out;
    }
}
