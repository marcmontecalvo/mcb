package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.reach.Spots;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Mines blocks until the step's items are held: everything that can be worked from where the body stands,
 * then one walk to whichever of the next blocks the navigator finds cheapest. A body that dug a deposit also ends
 * when nothing is left of its side of it.
 */
final class MineBlocks extends WorkTask {
    private enum Phase { CHOOSE, WALK, BREAK }

    /** Cells around the body that may be in reach; what really is, reach says. */
    private static final int STAND_REACH = 8;
    private static final int NEAR_DROP = 12;
    /** A walk that ends like this has looked at every place to work its targets from. */
    private static final Set<String> NO_WAY = Set.of("unreachable", "no_spot", Action.OTHERS_CELLS);
    private final GatherJob job;
    private final ToolPolicy tools;
    private final GatherStep.Gather step;
    private final WalkRules rules;
    private final MineTargets targets;
    private final int targetCount;
    private final DropWatch watch;
    private boolean last;
    /** The tool the last break was started with, and whether it wore out. */
    private String brokeWith;
    private boolean outOfTool;
    private int broken;
    /** Blocks broken since anything was gained or appeared: what they give is still to come. */
    private int unseen;
    private long appear;
    private int gain;
    private Cell target;
    /** The blocks a walk claimed that are still this body's: all of them under way, then those in reach of the stand. */
    private List<Cell> walked = List.of();
    /** Where this body works, or most likely will: others go elsewhere if they can. */
    private ClaimKey patch;
    private Cell aim;
    private Phase phase = Phase.CHOOSE;
    private CollectDrops drops;
    private Predicate<Drop> worth;
    private FellTree felling;

    MineBlocks(GatherOps ops, GatherJob job, GatherStep.Gather step, WalkRules rules) {
        super(ops);
        this.job = job;
        this.tools = new ToolPolicy(job.pack);
        this.step = step;
        this.rules = rules;
        this.targets = new MineTargets(ops, job, step.sources(), job.rawWant(step.outputs()).orElse(null));
        this.targetCount = held() + step.itemCount();
        // What sinks is neither got nor walked to; the worker keeps it for when it floats up.
        this.watch = new DropWatch(job.context.drops(), step.outputs(), job::reach, ops.sunk, job.strays);
        this.gain = held();
    }

    @Override void advance(long tick) {
        if (felling != null && !felled(tick)) return;
        if (drops != null && !collected(tick)) return;
        look(tick);
        if (phase != Phase.CHOOSE) {
            var result = ops.poll(tick);
            if (result == null || settled(tick, result)) return;
        }
        boolean finishing = job.pool.finishing(ops.body.id());
        if (last || outOfTool || !finishing && (gain + unseen >= targetCount || broken >= step.count())) {
            letGo(c -> false);
            if (!collecting(tick, held() < targetCount)) done();
        } else if (!StepRules.room(step.outputs(), ops.body.inventory(), tools.items())) fail("inventory_full");
        else choose(tick);
    }

    @Override Optional<Cell> aim() { return Optional.ofNullable(aim); }

    @Override boolean keepsSeat() { return true; }

    /**
     * A break under way, a tree being felled and what lies about are brought in; a walk has begun nothing at its
     * target, so it stops where it is.
     */
    @Override void wrapUp() {
        last = true;
        if (phase != Phase.WALK) return;
        ops.cancel();
        letGo(c -> false);
        phase = Phase.CHOOSE;
        aim = null;
    }

    private void look(long tick) {
        watch.look(tick, ops.body.pose());
        int got = held() + watch.count();
        if (got > gain || tick >= appear) unseen = 0;
        gain = got;
    }

    /** True when the tick is used up. */
    private boolean settled(long tick, GatherOps.Result result) {
        Phase ended = phase;
        phase = Phase.CHOOSE;
        if (ended == Phase.WALK) {
            if (result.ok()) {
                keepServed();
                return false;
            }
            letGo(c -> false);
            // Any other end is the walk's own trouble and says nothing about the blocks: ask again later.
            if (!NO_WAY.contains(result.reason())) failUnlessHindered(result.reason());
            else targets.rejectChosen();
            return !NO_WAY.contains(result.reason());
        }
        if (result.ok()) {
            broken++;
            ops.mined++;
            unseen++;
            ops.board.release(ClaimKey.cell(target));
            appear = tick + DropWatch.APPEAR_TICKS;
            watch.at(target, tick);
            return false;
        }
        if (result.reason().equals("missing_tool")) {
            toolGone();
            return true;
        }
        targets.reject(target);
        ops.board.release(ClaimKey.cell(target));
        return false;
    }

    private boolean collected(long tick) {
        if (drops.tick(tick) == Status.RUNNING) return false;
        drops = null;
        // What it did not bring in is out of reach, or not worth another thought.
        watch.lying().stream().filter(worth).forEach(d -> watch.leave(d.uuid()));
        unseen = 0;
        return true;
    }

    /** Starts to collect what is worth it; false when nothing is. */
    private boolean collecting(long tick, boolean lacking) {
        return collecting(tick, lacking ? targets.nearest(tick) : 0);
    }

    /** A deposit finished past the count is all kept: whatever lies from it is worth the walk. */
    private boolean collectingAll(long tick) {
        return collecting(tick, Double.MAX_VALUE);
    }

    private boolean collecting(long tick, double other) {
        Pose from = ops.body.pose();
        worth = d -> closeBy(d, from) || from.distanceTo(d.cell()) <= other;
        if (unseen == 0 && watch.lying().stream().noneMatch(worth)) return false;
        drops = new CollectDrops(ops, watch, step.outputs(), rules, appear, worth);
        collected(tick);
        return true;
    }

    /** Worth the few steps whatever else there is. */
    static boolean closeBy(Drop drop, Pose body) { return closeBy(drop.cell(), body); }

    static boolean closeBy(Cell cell, Pose body) { return body.distanceTo(cell) <= NEAR_DROP; }

    private boolean felled(long tick) {
        if (felling.tick(tick) == Status.RUNNING) return false;
        broken += felling.broken();
        felling.left().forEach(targets::reject);
        felling = null;
        return true;
    }

    private void choose(long tick) {
        var here = inReach(tick);
        if (here.isPresent()) {
            work(tick, here.get());
            return;
        }
        if (collecting(tick, true)) return;
        switch (targets.next(tick, targetCount - held())) {
            case FOUND -> walk(tick);
            // Whoever else chooses in this tick sees the seat, so each walk claims blocks of its own side only.
            case SEATED -> ops.waiting(tick, "taking_side");
            // Nothing is left of its side: the piece of work is done, and what else is wanted is for the next plan.
            case SPENT -> {
                if (job.pool.finishing(ops.body.id()) && collectingAll(tick)) return;
                watch.leaveStrays();
                done();
            }
            case WIDEN -> ops.waiting(tick, "widening_block_scan");
            case CLAIMED -> {
                defer("candidate_claimed");
                job.pool.idle(ops.body.id());
            }
            // Its share is done while the others' deposits cover the rest: asked again, it takes what they leave short.
            case IN_HAND -> defer(GatherJob.SHARE_DONE);
            case NONE -> fail(targets.anyRejected() ? "no_reachable_source" : "no_source_in_view");
        }
    }

    /**
     * The nearest block that can be broken from here, by the same rule the navigator ends a walk with: after a
     * walk these are the targets it served, and whatever else its place reaches.
     */
    private Optional<Cell> inReach(long tick) {
        Pose pose = ops.body.pose();
        var near = targets.around(pose.cell(), STAND_REACH, tick);
        if (!pose.onGround() || near.isEmpty()) return Optional.empty();
        return new Spots(job.reach()).served(pose, Goal.reachToBreakAny(Set.copyOf(near))).stream()
            .min(Comparator.comparingLong(pose.cell()::distanceSquared).thenComparing(c -> c));
    }

    private void walk(long tick) {
        if (!job.walks.take(tick)) {
            ops.waiting(tick, "planning_turn");
            return;
        }
        var chosen = targets.chosen();
        goingTo(chosen.getFirst(), tick);
        claim(targets.claims(), tick);
        phase = Phase.WALK;
        ops.walk(tick, Goal.reachToBreakAny(Set.copyOf(chosen)), chosen.getFirst(), rules);
    }

    /**
     * Every block the walk may end at is this body's from the start, so that nobody else sets out for one: those it
     * had before and does not walk to are given up.
     */
    private void claim(List<Cell> cells, long tick) {
        letGo(cells::contains);
        walked = cells.stream().filter(c -> ops.board.take(ClaimKey.cell(c), tick)).toList();
    }

    /** A walk's end: of its blocks the body keeps those it will break from where it stands. */
    private void keepServed() {
        Pose pose = ops.body.pose();
        Set<Cell> served = pose.onGround() && !walked.isEmpty()
            ? new Spots(job.reach()).served(pose, Goal.reachToBreakAny(Set.copyOf(walked))) : Set.of();
        letGo(served::contains);
    }

    /** Gives up the walk's blocks that are not to be kept. */
    private void letGo(Predicate<Cell> keep) {
        walked.stream().filter(keep.negate()).forEach(c -> ops.board.release(ClaimKey.cell(c)));
        walked = walked.stream().filter(keep).toList();
    }

    private void work(long tick, Cell cell) {
        goingTo(cell, tick);
        var tree = FellTree.of(job, cell);
        if (tree.isEmpty()) {
            startBreak(tick, cell);
            return;
        }
        var holder = FellTree.claim(ops, tree.get(), tick);
        if (holder.isPresent()) {
            tree.get().allLogs().forEach(log -> targets.leaveTo(log, holder.get()));
            choose(tick);
            return;
        }
        // A feller's other blocks would be taken for logs that come down with its tree, so it holds none.
        letGo(tree.get().allLogs()::contains);
        job.takeTree(ops.body.id(), cell);
        targets.working(cell, targetCount - held());
        felling = new FellTree(ops, job, step, rules, tree.get(), watch);
        felling.tick(tick);
    }

    private void startBreak(long tick, Cell cell) {
        // Taken in the tick it was seen free: from here on nobody else breaks it.
        ops.board.take(ClaimKey.cell(cell), tick);
        target = cell;
        var choice = tools.breaking(targets.block(cell), step.minTier(), ops.body.inventory(), step.hold().barred());
        if (!choice.able()) {
            ops.board.release(ClaimKey.cell(cell));
            toolGone();
            return;
        }
        job.takeSeat(ops.body.id(), cell);
        targets.working(cell, targetCount - held());
        job.deposits.breaking(cell, ops.body.id());
        // A hand does not wear out: breaking by it, no tool of this task's is there to be gone.
        brokeWith = Body.BARE_HAND.equals(choice.tool()) ? null : choice.tool();
        phase = Phase.BREAK;
        ops.start(tick, "break_block", cell, () -> ops.body.breakBlock(cell, choice.tool()));
    }

    /**
     * No tool is left to break with. One that wore out under this very task ends it where it stands, with what
     * was mined brought in: the next plan makes the tool again, from what was mined, at a table. With none to
     * begin with it is the step that fails.
     */
    private void toolGone() {
        if (brokeWith != null && ops.body.inventory().count(brokeWith) == 0) outOfTool = true;
        else fail("missing_tool");
    }

    private void goingTo(Cell cell, long tick) {
        aim = cell;
        var key = MineTargets.patchOf(cell);
        if (patch != null && !patch.equals(key)) ops.board.release(patch);
        patch = ops.board.take(key, tick) ? key : null;
    }

    private int held() { return step.outputs().stream().distinct().mapToInt(ops.body.inventory()::count).sum(); }

    @Override public void cancel() {
        if (drops != null) drops.cancel();
        if (felling != null) felling.cancel();
        // What came out of its breaks and was not brought in is the job's: another body may finish the tree or the vein.
        watch.leaveStrays();
        super.cancel();
    }
}
