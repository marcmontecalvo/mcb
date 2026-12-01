package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.ActionHandle;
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
import com.vulpine.mcb.core.world.WorldScan;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

final class MineBlocks extends WorkTask {
    private enum Phase { CHOOSE, WALK, BREAK }

    private final JobContext context;
    private final GamePack pack;
    private final ToolPolicy tools;
    private final GatherStep.Gather step;
    private final Supplier<ReachWorld> reach;
    private final TreeFelling trees;
    private final WalkRules rules;
    private final Cell home;
    private final int startY;
    private final int radius;
    private final boolean local;
    private final Set<String> kinds;
    private final Set<Cell> rejected = new HashSet<>();
    private final Map<Cell, String> candidates = new java.util.LinkedHashMap<>();
    private final int targetCount;
    private List<Cell> fromStand = List.of();
    private int scanned = 128;
    private int broken;
    private int before;
    private Cell target;
    private ClaimKey patch;
    private ClaimKey tree;
    private String block;
    private Phase phase = Phase.CHOOSE;
    private Task child;
    private boolean felling;

    MineBlocks(GatherOps ops, JobContext context, GamePack pack, GatherStep.Gather step,
               Supplier<ReachWorld> reach, TreeFelling trees, WalkRules rules, Cell home,
               int startY, int radius, boolean local) {
        super(ops);
        this.context = context;
        this.pack = pack;
        this.tools = new ToolPolicy(pack);
        this.step = step;
        this.reach = reach;
        this.trees = trees;
        this.rules = rules;
        this.home = home;
        this.startY = startY;
        this.radius = radius;
        this.local = local;
        this.kinds = Set.copyOf(step.sources());
        this.targetCount = held() + step.itemCount();
    }

    @Override void advance(long tick) {
        if (child != null) {
            if (!childDone(tick)) return;
        }
        if (phase != Phase.CHOOSE) {
            var result = ops.poll(tick);
            if (result == null) return;
            if (!result.ok()) {
                if (result.reason().equals("missing_tool")) {
                    release();
                    fail("missing_tool");
                    return;
                }
                rejected.add(target);
                if (result.reason().equals("no_stance") || result.reason().equals("no_spot")) {
                    candidates.keySet().stream().filter(p -> p.distanceSquared(target) <= 36).forEach(rejected::add);
                }
                release();
                phase = Phase.CHOOSE;
            } else if (phase == Phase.WALK) {
                batch();
                startBreak(tick);
                return;
            } else {
                broken++;
                ops.mined++;
                child = new CollectDrops(ops, context.drops(), step.outputs(), target, tick, held() == before, rules);
                phase = Phase.CHOOSE;
                return;
            }
        }
        if (held() >= targetCount || broken >= step.count()) {
            done();
        } else {
            choose(tick);
        }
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
            rejected.add(target);
        }
        child = null;
        felling = false;
        release();
        return true;
    }

    private void choose(long tick) {
        Cell here = ops.body.pose().cell();
        for (Cell cell : fromStand) {
            String state = context.world().state(cell);
            if (state == null) continue;
            String kind = BlockState.name(state);
            if (valid(cell, kind, here) && claim(cell, kind, tick)) {
                fromStand = fromStand.stream().filter(p -> !p.equals(cell)).toList();
                startBreak(tick);
                return;
            }
        }
        fromStand = List.of();
        Cell centre = local ? home : new Cell(here.x(), startY, here.z());
        var found = context.scan().find(new WorldScan.Query(kinds, centre, local ? 24 : radius,
            local ? 6 : 48, local ? 12 : 48, scanned));
        candidates.clear();
        for (var cell : found) if (valid(cell.cell(), cell.block(), here)) candidates.put(cell.cell(), cell.block());
        var choices = Candidates.byYield(List.copyOf(candidates.keySet()), here, targetCount - held());
        for (boolean spread : List.of(true, false)) {
            for (Cell cell : choices) {
                if (spread && ops.board.busy(patchOf(cell), tick)) continue;
                if (!claim(cell, candidates.get(cell), tick)) continue;
                if (felling) return;
                phase = Phase.WALK;
                ops.walk(tick, Goal.reachToBreak(cell), cell, rules);
                return;
            }
        }
        if (found.size() == scanned) {
            scanned = (int) Math.min(Integer.MAX_VALUE, (long) scanned * 2);
            ops.idle(tick, "widening_block_scan", true);
        } else if (!choices.isEmpty()) {
            ops.idle(tick, "candidate_claimed", false);
        } else {
            fail(rejected.isEmpty() ? "no_source_in_view" : "no_reachable_source");
        }
    }

    private boolean valid(Cell cell, String kind, Cell here) {
        if (!kinds.contains(kind) || rejected.contains(cell)) return false;
        var source = pack.sources().get(kind);
        boolean underground = source != null && "underground".equals(source.where());
        if (local && !Candidates.near(cell, home)) return false;
        if (underground ? !local && !Candidates.seenNear(cell, here, startY, radius) : cell.y() < here.y() - 12) return false;
        String current = context.world().state(cell);
        return current != null && BlockState.name(current).equals(kind)
            && Candidates.sealed(context.world(), cell, !underground)
            && Candidates.floored(context.world(), cell, here);
    }

    private boolean claim(Cell cell, String kind, long tick) {
        if (!ops.board.take(ClaimKey.cell(cell), tick)) return false;
        ClaimKey patchKey = patchOf(cell);
        patch = ops.board.take(patchKey, tick) ? patchKey : null;
        target = cell;
        block = kind;
        if (kind.endsWith("_log") || kind.endsWith("_stem")) {
            Cell root = cell;
            for (String below; (below = context.world().state(root.offset(0, -1, 0))) != null
                && BlockState.name(below).equals(kind); ) root = root.offset(0, -1, 0);
            ClaimKey zone = ClaimKey.zone("tree:" + root.text());
            if (!ops.board.take(zone, tick)) {
                release();
                return false;
            }
            tree = zone;
            child = trees.task(ops.body, root);
            felling = child != null;
            if (felling) ops.wait = "felling_tree";
        }
        return true;
    }

    private void batch() {
        var work = new ArrayList<Work>();
        for (Cell cell : candidates.keySet()) {
            if (!cell.equals(target) && cell.distanceSquared(target) <= 4L * Candidates.PATCH * Candidates.PATCH) {
                work.add(Work.breakAt(cell));
            }
        }
        fromStand = new Batch(reach.get()).from(ops.body.pose().cell(), work).stream().map(Work::cell).toList();
    }

    private void startBreak(long tick) {
        if (felling) {
            phase = Phase.CHOOSE;
            return;
        }
        phase = Phase.BREAK;
        before = held();
        var source = pack.sources().get(block);
        String required = source == null ? null : source.requiresTool();
        var facts = pack.blocks().of(block);
        String kind = required != null ? required : facts.mineable().stream().findFirst().orElse(null);
        int tier = required == null ? Math.max(tools.harvestRank(block), ToolPolicy.rank(step.minTier())) : 0;
        String tool = tools.lowest(kind, tier, ops.body.inventory());
        ops.start(tick, "break_block", target, () -> {
            if (!ops.board.owns(ClaimKey.cell(target), tick) || !valid(target, block, ops.body.pose().cell())) {
                return ActionHandle.failed("target_changed", "");
            }
            if (tool == null && (required != null || tier > 0)) return ActionHandle.failed("missing_tool", "");
            return ops.body.breakBlock(target, tool);
        });
    }

    private int held() { return step.outputs().stream().distinct().mapToInt(ops.body.inventory()::count).sum(); }

    private static ClaimKey patchOf(Cell cell) { return ClaimKey.zone("patch:" + Candidates.patch(cell).text()); }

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
