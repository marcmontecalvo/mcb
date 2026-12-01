package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.Batch;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Work;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.function.Supplier;

/** Mines blocks until the step's items are held: all it can from each stand, then walks to the next. */
final class MineBlocks extends WorkTask {
    private enum Phase { CHOOSE, WALK, BREAK }

    private static final int STAND_REACH = 8;
    private final JobContext context;
    private final ToolPolicy tools;
    private final GatherStep.Gather step;
    private final Supplier<ReachWorld> reach;
    private final TreeFelling trees;
    private final WalkRules rules;
    private final MineTargets targets;
    private final int targetCount;
    private List<Cell> fromStand = List.of();
    private Cell stand;
    private boolean walked;
    private int broken;
    private int before;
    private Cell target;
    private ClaimKey patch;
    private ClaimKey tree;
    private Phase phase = Phase.CHOOSE;
    private Task child;
    private boolean felling;
    private boolean ownWalk;

    MineBlocks(GatherOps ops, JobContext context, GamePack pack, GatherStep.Gather step, Supplier<ReachWorld> reach,
               TreeFelling trees, WalkRules rules, Cell home, int radius, boolean local) {
        super(ops);
        this.context = context;
        this.tools = new ToolPolicy(pack);
        this.step = step;
        this.reach = reach;
        this.trees = trees;
        this.rules = rules;
        this.targets = new MineTargets(ops, context, pack, step.sources(), home, radius, local);
        this.targetCount = held() + step.itemCount();
    }

    @Override void advance(long tick) {
        if (child != null && !childDone(tick)) return;
        if (phase != Phase.CHOOSE) {
            var result = ops.poll(tick);
            if (result == null) return;
            if (settled(tick, result)) return;
        }
        if (held() >= targetCount || broken >= step.count()) done();
        else if (!StepRules.room(step.outputs(), ops.body.inventory(), tools.items())) fail("inventory_full");
        else choose(tick);
    }

    /** True while the target is still being worked. */
    private boolean settled(long tick, GatherOps.Result result) {
        Phase ended = phase;
        phase = Phase.CHOOSE;
        if (result.ok() && ended == Phase.WALK) {
            walked = true;
            startBreak(tick, true);
            return true;
        }
        if (result.ok()) {
            broken++;
            ops.mined++;
            child = new CollectDrops(ops, context.drops(), step.outputs(), target, tick, held() == before, rules);
            return true;
        }
        if (result.reason().equals("missing_tool")) {
            fail("missing_tool");
            return true;
        }
        if (ended == Phase.BREAK && result.reason().equals("out_of_reach") && !ownWalk) {
            // The batch was asked from a stand the body has since left a little; the block itself is fine.
            walkTo(tick, target);
            return true;
        }
        targets.reject(target);
        if (result.reason().equals("no_stance") || result.reason().equals("no_spot")) targets.rejectAround(target);
        release();
        return false;
    }

    private boolean childDone(long tick) {
        if (felling) ops.wait = "felling_tree";
        Status status = child.tick(tick);
        if (status == Status.RUNNING) return false;
        if (felling && status == Status.DONE) {
            ops.mined++;
            broken++;
            ops.watch.progress(tick, ops.body.pose());
        }
        if (status == Status.FAILED) {
            ops.failure(child.reason());
            targets.reject(target);
        }
        child = null;
        felling = false;
        release();
        return true;
    }

    private void choose(long tick) {
        Cell here = ops.body.pose().cell();
        if (walked && !here.equals(stand)) batch(here);
        for (Cell cell : fromStand) {
            if (!targets.valid(cell) || !claim(cell, tick)) continue;
            startBreak(tick, false);
            return;
        }
        switch (targets.next(tick, targetCount - held(), cell -> claim(cell, tick))) {
            case FOUND -> {
                if (!felling) walkTo(tick, targets.chosen());
            }
            case WIDEN -> ops.waiting(tick, "widening_block_scan");
            case CLAIMED -> defer("candidate_claimed");
            case NONE -> fail(targets.anyRejected() ? "no_reachable_source" : "no_source_in_view");
        }
    }

    private void walkTo(long tick, Cell cell) {
        phase = Phase.WALK;
        ops.walk(tick, Goal.reachToBreak(cell), cell, rules);
    }

    private boolean claim(Cell cell, long tick) {
        if (!ops.board.take(ClaimKey.cell(cell), tick)) return false;
        target = cell;
        String kind = targets.block(cell);
        if (kind.endsWith("_log") || kind.endsWith("_stem")) {
            Cell root = cell;
            for (String below; (below = context.world().state(root.offset(0, -1, 0))) != null
                && BlockState.name(below).equals(kind); ) root = root.offset(0, -1, 0);
            Task fell = trees.task(ops.body, root);
            // Only a whole-tree task needs the tree to itself; log by log, two bodies share it.
            ClaimKey zone = ClaimKey.zone("tree:" + root.text());
            if (fell != null && !ops.board.take(zone, tick)) {
                release();
                return false;
            }
            if (fell != null) {
                tree = zone;
                child = fell;
                felling = true;
                ops.wait = "felling_tree";
            }
        }
        ClaimKey patchKey = MineTargets.patchOf(cell);
        patch = ops.board.take(patchKey, tick) ? patchKey : null;
        return true;
    }

    private void batch(Cell here) {
        stand = here;
        fromStand = new Batch(reach.get()).from(here, targets.around(here, STAND_REACH).stream().map(Work::breakAt).toList())
            .stream().map(Work::cell).toList();
    }

    private void startBreak(long tick, boolean afterWalk) {
        if (felling) return;
        if (!targets.valid(target) || !ops.board.take(ClaimKey.cell(target), tick)) {
            release();
            return;
        }
        String block = targets.block(target);
        var choice = tools.breaking(block, step.minTier(), ops.body.inventory());
        if (!choice.able()) {
            fail("missing_tool");
            return;
        }
        ownWalk = afterWalk;
        phase = Phase.BREAK;
        before = held();
        ops.start(tick, "break_block", target, () -> ops.body.breakBlock(target, choice.tool()));
    }

    private int held() { return step.outputs().stream().distinct().mapToInt(ops.body.inventory()::count).sum(); }

    private void release() {
        ops.board.release(ClaimKey.cell(target));
        if (patch != null) ops.board.release(patch);
        if (tree != null) ops.board.release(tree);
        patch = null;
        tree = null;
    }

    @Override public void cancel() {
        if (child != null) child.cancel();
        super.cancel();
    }
}
