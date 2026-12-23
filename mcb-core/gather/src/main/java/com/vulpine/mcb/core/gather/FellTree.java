package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.reach.drops.Strays;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.StallWatch;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.trees.Fell;
import com.vulpine.mcb.core.trees.Tree;
import com.vulpine.mcb.core.trees.Trees;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.FixedCells;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Takes one tree down whole, however many logs are wanted: what stays up would hang in the air. The body holds
 * the tree's claim and every log of it from the first break until the drops are in.
 */
final class FellTree extends WorkTask {
    /** What a body cutting a tree reaches round it: nothing kept in there may be cut to see a log. */
    private static final int AROUND = 6;
    private final GatherJob job;
    private final GatherStep.Gather step;
    private final WalkRules rules;
    private final Tree tree;
    private final Fell fell;
    private final Map<Cell, String> logs = new HashMap<>();
    private final int before;
    private final DropWatch watch;
    private CollectDrops drops;
    private int broken;

    FellTree(GatherOps ops, GatherJob job, GatherStep.Gather step, WalkRules rules, Tree tree, DropWatch watch) {
        super(ops);
        this.watch = watch;
        this.job = job;
        this.step = step;
        this.rules = rules;
        this.tree = tree;
        this.before = held();
        var world = job.context.world();
        tree.allLogs().forEach(c -> logs.put(c, BlockState.name(world.state(c))));
        var tools = new ToolPolicy(job.pack);
        this.fell = new Fell(ops.body, world, tree, rules.withProtected(keptAround(job, rules, tree)), c -> {
            String state = world.state(c);
            return state == null ? null
                : tools.breaking(BlockState.name(state), step.minTier(), ops.body.inventory(), step.hold().barred()).tool();
        }, (pose, cell) -> new ReachCheck(job.reach()).breakFrom(ReachCheck.eye(pose), cell).ok());
    }

    /**
     * The tree to take down for this log. None for what only looks like one (no leaves that grew: it may be a build),
     * for a giant, which would fill the pack for a few logs, and for a log of nobody's that stands on a kept one.
     */
    static Optional<Tree> of(GatherJob job, Cell log) {
        return of(job.context.world(), job::kept, log);
    }

    /** The same, of a world and the cells in it that are to be left. */
    static Optional<Tree> of(WorldView world, Predicate<Cell> kept, Cell log) {
        if (!Trees.isLog(world.state(log))) return Optional.empty();
        return Optional.ofNullable(Trees.treeAt(world, log, kept))
            .filter(t -> !Trees.isHuge(t) && Trees.grown(world, t));
    }

    /** Takes the tree and each of its logs for this body; the claim of another that stands in the way, if one does. */
    static Optional<ClaimKey> claim(GatherOps ops, Tree tree, long tick) {
        var keys = claims(tree);
        var busy = keys.stream().filter(k -> ops.board.busy(k, tick)).findFirst();
        if (busy.isEmpty()) keys.forEach(k -> ops.board.take(k, tick));
        return busy;
    }

    private static List<ClaimKey> claims(Tree tree) {
        var keys = new ArrayList<>(List.of(tree.claim()));
        tree.allLogs().forEach(c -> keys.add(ClaimKey.cell(c)));
        return keys;
    }

    private static Set<Cell> keptAround(GatherJob job, WalkRules rules, Tree tree) {
        var kept = new TreeSet<Cell>();
        Box.around(tree.allLogs()).grow(AROUND).forEach(c -> {
            if (job.kept(c)) kept.add(c);
        });
        return FixedCells.with(rules.protectedCells(), kept);
    }

    /** Blocks the step asked for that this body broke. */
    int broken() { return broken; }

    /** The logs the body could not get at. */
    List<Cell> left() { return fell.left(); }

    @Override void advance(long tick) {
        if (drops != null) {
            if (drops.tick(tick) != Status.RUNNING) over();
            return;
        }
        watch.look(tick, ops.body.pose());
        if (ops.active() && ops.poll(tick) == null) return;
        Status felling = fell.tick(tick);
        count(fell.ended(), tick);
        if (felling == Status.RUNNING) {
            if (fell.op().equals("breakBlock") && logs.containsKey(fell.target())) {
                job.takeSeat(ops.body.id(), fell.target());
                job.deposits.breaking(fell.target(), ops.body.id());
            }
            ops.start(tick, fell.op(), fell.target(), fell::action);
            if (!fell.op().equals(StallWatch.WALK)) ops.wait = "felling_tree";
        } else {
            boolean mayAppear = broken > 0 && held() == before;
            drops = new CollectDrops(ops, watch, step.outputs(), rules, tick + (mayAppear ? DropWatch.APPEAR_TICKS : 0),
                d -> MineBlocks.closeBy(d, ops.body.pose()));
        }
    }

    private void count(Fell.Ended ended, long tick) {
        if (ended == null || !ended.ok() || ended.op().equals(StallWatch.WALK) || !logs.containsKey(ended.target())) return;
        ops.mined++;
        watch.at(ended.target(), tick);
        if (step.sources().contains(logs.get(ended.target()))) broken++;
    }

    private void over() {
        claims(tree).forEach(ops.board::release);
        if (left().isEmpty()) done();
        else fail(fell.reason());
    }

    private int held() { return step.outputs().stream().distinct().mapToInt(ops.body.inventory()::count).sum(); }

    @Override public void cancel() {
        fell.cancel();
        if (drops != null) drops.cancel();
        super.cancel();
    }
}
