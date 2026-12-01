package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.reach.Spots;
import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.Optional;
import java.util.Set;

/**
 * Mines blocks until the step's items are held: everything that can be worked from where the body stands,
 * then one walk to whichever of the next blocks the navigator finds cheapest.
 */
final class MineBlocks extends WorkTask {
    private enum Phase { CHOOSE, WALK, BREAK }

    /** Cells around the body that may be in reach; what really is, reach says. */
    private static final int STAND_REACH = 8;
    /** A walk that ends like this has looked at every place to work its targets from. */
    private static final Set<String> NO_WAY = Set.of("unreachable", "no_spot");
    private final GatherJob job;
    private final ToolPolicy tools;
    private final GatherStep.Gather step;
    private final WalkRules rules;
    private final MineTargets targets;
    private final int targetCount;
    private int broken;
    private int before;
    private Cell target;
    /** Where this body works, or most likely will: others go elsewhere if they can. */
    private ClaimKey patch;
    private Phase phase = Phase.CHOOSE;
    private CollectDrops drops;
    private FellTree felling;

    MineBlocks(GatherOps ops, GatherJob job, GatherStep.Gather step, WalkRules rules) {
        super(ops);
        this.job = job;
        this.tools = new ToolPolicy(job.pack);
        this.step = step;
        this.rules = rules;
        this.targets = new MineTargets(ops, job, step.sources());
        this.targetCount = held() + step.itemCount();
    }

    @Override void advance(long tick) {
        if (felling != null && !felled(tick)) return;
        if (drops != null && !collected(tick)) return;
        if (phase != Phase.CHOOSE) {
            var result = ops.poll(tick);
            if (result == null || settled(tick, result)) return;
        }
        if (held() >= targetCount || broken >= step.count()) done();
        else if (!StepRules.room(step.outputs(), ops.body.inventory(), tools.items())) fail("inventory_full");
        else choose(tick);
    }

    /** True when the tick is used up. */
    private boolean settled(long tick, GatherOps.Result result) {
        Phase ended = phase;
        phase = Phase.CHOOSE;
        if (ended == Phase.WALK) {
            if (result.ok()) return false;
            // Any other end is the walk's own trouble and says nothing about the blocks: ask again later.
            if (!NO_WAY.contains(result.reason())) fail(result.reason());
            else targets.rejectChosen();
            return !NO_WAY.contains(result.reason());
        }
        if (result.ok()) {
            broken++;
            ops.mined++;
            drops = new CollectDrops(ops, job.context.drops(), step.outputs(), target, tick, held() == before, rules);
            return true;
        }
        if (result.reason().equals("missing_tool")) {
            fail("missing_tool");
            return true;
        }
        targets.reject(target);
        ops.board.release(ClaimKey.cell(target));
        return false;
    }

    private boolean collected(long tick) {
        if (drops.tick(tick) == Status.RUNNING) return false;
        drops = null;
        ops.board.release(ClaimKey.cell(target));
        return true;
    }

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
        switch (targets.next(tick, targetCount - held())) {
            case FOUND -> walk(tick);
            case WIDEN -> ops.waiting(tick, "widening_block_scan");
            case CLAIMED -> defer("candidate_claimed");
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
        phase = Phase.WALK;
        ops.walk(tick, Goal.reachToBreakAny(Set.copyOf(chosen)), chosen.getFirst(), rules);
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
        felling = new FellTree(ops, job, step, rules, tree.get());
        felling.tick(tick);
    }

    private void startBreak(long tick, Cell cell) {
        // Taken in the tick it was seen free: from here until the drop is in, nobody else breaks it.
        ops.board.take(ClaimKey.cell(cell), tick);
        target = cell;
        var choice = tools.breaking(targets.block(cell), step.minTier(), ops.body.inventory());
        if (!choice.able()) {
            fail("missing_tool");
            return;
        }
        phase = Phase.BREAK;
        before = held();
        ops.start(tick, "break_block", cell, () -> ops.body.breakBlock(cell, choice.tool()));
    }

    private void goingTo(Cell cell, long tick) {
        var key = MineTargets.patchOf(cell);
        if (patch != null && !patch.equals(key)) ops.board.release(patch);
        patch = ops.board.take(key, tick) ? key : null;
    }

    private int held() { return step.outputs().stream().distinct().mapToInt(ops.body.inventory()::count).sum(); }

    @Override public void cancel() {
        if (drops != null) drops.cancel();
        if (felling != null) felling.cancel();
        super.cancel();
    }
}
