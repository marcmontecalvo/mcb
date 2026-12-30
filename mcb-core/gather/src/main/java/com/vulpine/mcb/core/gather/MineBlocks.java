package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.reach.drops.Strays;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.Spots;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    /** A walk that ends like this has looked at every place to work its targets from. */
    private static final Set<String> NO_WAY = Set.of("unreachable", "no_spot", Action.OTHERS_CELLS);
    /** A break refused for one of these is the stance's trouble, not the block's: from another side it may go. */
    private static final Set<String> STANCE_REFUSALS = Set.of("out_of_reach", "entity_in_way", "no_line_of_sight");

    /**
     * How long a body waits, all told, for teammates on the ray to one block to step aside; then it tries the block
     * from another side, as it would round a mob.
     */
    static final int TEAMMATE_WAIT = 200;

    /** A block refused from {@code from}: tried once more from elsewhere, while it is still {@code block}. */
    private record Refusal(String block, Set<Cell> from) {}

    /** A block a teammate stood in the way of: who, the cell they stood in, and the block as it was. */
    private record Wait(String mate, Cell at, String block) {}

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
    /** The crop {@link #target} is, or null. */
    private String crop;
    /** The blocks a walk claimed that are still this body's: all of them under way, then those in reach of the stand. */
    private List<Cell> walked = List.of();
    /** Where this body works, or most likely will: others go elsewhere if they can. */
    private ClaimKey patch;
    private Cell aim;
    private Phase phase = Phase.CHOOSE;
    private CollectDrops drops;
    private Predicate<Drop> worth;
    private FellTree felling;
    /** Where ripe crops were cut, and which: sown again before the body leaves the field. */
    private final Map<Cell, String> cut = new LinkedHashMap<>();
    private Sow sowing;
    /** What the body does amid the work: ore it came by, taken along; null when nothing. */
    private Task aside;
    /** The one vein it mines, or null; then nothing else is taken along. */
    private final Deposit only;
    /** Refused blocks to try again from another stance, oldest first. */
    private final Map<Cell, Refusal> refused = new LinkedHashMap<>();
    /** What a walk under way goes to break again, or null for a walk to new blocks. */
    private Cell retrying;
    /** The block in the way of {@link #target} being broken now, or null. */
    private Cell clearing;
    /** Blocks a teammate stands in the way of, waited for until they step aside. */
    private final Map<Cell, Wait> waits = new LinkedHashMap<>();
    /** The tick each block waited for is waited for until, however often the way closes again. */
    private final Map<Cell, Long> waitEnds = new HashMap<>();

    MineBlocks(GatherOps ops, GatherJob job, GatherStep.Gather step, WalkRules rules) { this(ops, job, step, rules, null); }

    /** Mines out one vein that is no want of the job. */
    MineBlocks(GatherOps ops, GatherJob job, GatherStep.Gather step, WalkRules rules, Deposit only) {
        super(ops);
        this.only = only;
        this.job = job;
        this.tools = new ToolPolicy(job.pack);
        this.step = step;
        this.rules = rules;
        this.targets = new MineTargets(ops, job, step.sources(), only == null ? job.rawWant(step.outputs()).orElse(null) : null, only);
        this.targetCount = held() + step.itemCount();
        // What sinks is neither got nor walked to; the worker keeps it for when it floats up.
        this.watch = new DropWatch(job.context.drops(), step.outputs(), job::reach, ops.sunk, job.strays);
        this.gain = held();
    }

    @Override void advance(long tick) {
        if (felling != null && !felled(tick)) return;
        if (drops != null && !collected(tick)) return;
        if (sowing != null && !sown(tick)) return;
        if (aside != null) {
            if (aside.tick(tick) == Status.RUNNING) return;
            asideEnded(tick);
        }
        look(tick);
        if (phase != Phase.CHOOSE) {
            var result = ops.poll(tick);
            if (result == null || settled(tick, result)) return;
        }
        boolean finishing = job.pool.finishing(ops.body.id());
        boolean room = StepRules.room(step.outputs(), ops.body.inventory(), tools.items());
        if (!room) {
            // Room is made first (what came in unwanted is put away or thrown); what lies from its breaks is the job's
            // meanwhile, picked up once there is room for it.
            letGo(c -> false);
            watch.leaveStrays();
            fail("inventory_full");
        } else if (last || outOfTool || !finishing && (gain + unseen >= targetCount || broken >= step.count())) {
            letGo(c -> false);
            if (!collecting(tick, held() < targetCount) && !sow(tick)) done();
        } else choose(tick);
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
        retrying = null;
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
            Cell again = retrying;
            retrying = null;
            if (result.ok()) {
                keepServed();
                // Another side was asked for and none that breaks it was found: no more of it.
                if (again != null && !walked.contains(again)) giveUp(again);
                return false;
            }
            letGo(c -> false);
            // Any other end is the walk's own trouble and says nothing about the blocks: ask again later.
            if (!NO_WAY.contains(result.reason())) failUnlessHindered(result.reason());
            else if (again != null) giveUp(again);
            else targets.rejectChosen();
            return !NO_WAY.contains(result.reason());
        }
        if (clearing != null) return cleared(result);
        if (result.ok()) {
            refused.remove(target);
            if (crop != null) cut.put(target, crop);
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
        ops.board.release(ClaimKey.cell(target));
        return refusedHere(tick, result);
    }

    /**
     * A refused break. Something in the way that may be broken is broken first, as a player would; a teammate in the
     * way is waited for; a block out of reach or behind a mob is tried once more from another side. Any other refusal,
     * or a second, gives it up.
     */
    private boolean refusedHere(long tick, GatherOps.Result result) {
        Cell here = ops.body.pose().cell();
        if (result.reason().equals("entity_in_way") && waitFor(tick, target)) return false;
        if (!STANCE_REFUSALS.contains(result.reason()) || refused.containsKey(target)) {
            giveUp(target);
            return false;
        }
        refused.put(target, new Refusal(targets.block(target), new HashSet<>(Set.of(here))));
        var blocker = result.action().blocker().filter(b -> clearable(b, tick));
        if (blocker.isEmpty()) return false;
        clear(tick, blocker.get());
        return true;
    }

    /**
     * The entity on the ray is a teammate at work: they move on with their work in a moment, so the block is waited for
     * rather than given up, which would leave it standing in a vein the team began. False once the block was waited for
     * {@link #TEAMMATE_WAIT} ticks, or when no teammate stands there (a mob, or one who waits on this body).
     */
    private boolean waitFor(long tick, Cell cell) {
        if (tick >= waitEnds.computeIfAbsent(cell, c -> tick + TEAMMATE_WAIT)) return false;
        var mate = job.inTheWay(ops.body.id(), ReachCheck.eye(ops.body.pose()), cell);
        mate.ifPresent(m -> waits.put(cell, new Wait(m.body().id(), m.body().pose().cell(), targets.block(cell))));
        return mate.isPresent();
    }

    /** Nobody digs a block away under a teammate over a deep hole: it is waited for as for one in the way, then left to them. */
    private boolean holdsTeammate(long tick, Cell cell) {
        var mate = job.heldUpBy(ops.body.id(), cell);
        if (mate.isEmpty()) return false;
        if (tick >= waitEnds.computeIfAbsent(cell, c -> tick + TEAMMATE_WAIT)) giveUp(cell);
        else mate.ifPresent(m -> waits.put(cell, new Wait(m.body().id(), m.body().pose().cell(), targets.block(cell))));
        return true;
    }

    /** This body waits for {@code body} to step out of its way. */
    boolean waitsOn(String body) {
        return waits.values().stream().anyMatch(w -> w.mate().equals(body));
    }

    /**
     * Ends the waits that are over: the teammate moved, is done or gone, the block is gone or another's, or it was waited
     * for long enough. True while some teammate is still waited for.
     */
    private boolean waitingForTeammates(long tick) {
        waits.entrySet().removeIf(e -> {
            var mate = job.worker(e.getValue().mate());
            String now = job.context.world().state(e.getKey());
            return mate == null || mate.settled() || !mate.body().pose().cell().equals(e.getValue().at())
                || now == null || !BlockState.name(now).equals(e.getValue().block())
                || ops.board.busy(ClaimKey.cell(e.getKey()), tick) || tick >= waitEnds.get(e.getKey());
        });
        return !waits.isEmpty();
    }

    /** What a player would take away to get at the block: neither air, nor kept, nor unbreakable, nor anyone's. */
    private boolean clearable(Cell cell, long tick) {
        String state = job.context.world().state(cell);
        if (state == null || job.kept(cell) || ops.board.busy(ClaimKey.cell(cell), tick)) return false;
        String block = BlockState.name(state);
        if (block.equals("minecraft:air") || job.pack.blocks().of(block).hardness() < 0) return false;
        return tools.breaking(block, "hand", ops.body.inventory(), sparedInTheWay()).able();
    }

    /**
     * The tools that what is in the way of the block is not dug with: those this step may not wear, and any other being
     * replaced that the block itself is not mined with.
     */
    private Set<String> sparedInTheWay() {
        var spared = new HashSet<>(ops.replaced);
        if (target != null && targets.block(target) != null) spared.remove(tools.breaking(targets.block(target), step.minTier(), ops.body.inventory(), step.hold().barred()).tool());
        spared.addAll(step.hold().barred());
        return spared;
    }

    private void clear(long tick, Cell blocker) {
        ops.board.take(ClaimKey.cell(target), tick);
        ops.board.take(ClaimKey.cell(blocker), tick);
        clearing = blocker;
        String block = BlockState.name(job.context.world().state(blocker));
        var choice = tools.breaking(block, "hand", ops.body.inventory(), sparedInTheWay());
        phase = Phase.BREAK;
        ops.start(tick, "break_block", blocker, () -> ops.body.breakBlock(blocker, choice.tool()));
    }

    /** The way to the block is open, and it is broken from where the body stands; else it is given up. */
    private boolean cleared(GatherOps.Result result) {
        ops.board.release(ClaimKey.cell(clearing));
        clearing = null;
        if (result.reason().equals("missing_tool")) {
            toolGone();
            return true;
        }
        if (result.ok()) refused.get(target).from().clear();
        else giveUp(target);
        return false;
    }

    /** Not again in this task. */
    private void giveUp(Cell cell) {
        refused.remove(cell);
        targets.reject(cell);
        ops.board.release(ClaimKey.cell(cell));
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

    static boolean closeBy(Cell cell, Pose body) { return DropWatch.closeBy(cell, body); }

    private boolean sown(long tick) {
        if (sowing.tick(tick) == Status.RUNNING) return false;
        sowing = null;
        return true;
    }

    /** Sows again what was cut since the last time; true when the tick is used up. */
    private boolean sow(long tick) {
        if (cut.isEmpty()) return false;
        sowing = new Sow(ops, job.context.world(), cut, rules);
        cut.clear();
        return !sown(tick);
    }

    private boolean felled(long tick) {
        if (felling.tick(tick) == Status.RUNNING) return false;
        broken += felling.broken();
        felling.left().forEach(targets::reject);
        felling = null;
        return true;
    }

    private void choose(long tick) {
        boolean waiting = waitingForTeammates(tick);
        var here = inReach(tick);
        if (here.isPresent() && !holdsTeammate(tick, here.get())) {
            work(tick, here.get());
            return;
        }
        waiting |= !waits.isEmpty();
        if (collecting(tick, true)) return;
        // Whatever else there is to do here is done; the block waited for is still this body's, so it does not walk off.
        if (waiting) {
            ops.waiting(tick, "teammate_in_way");
            return;
        }
        if (retry(tick)) return;
        if (only == null && aside(tick)) return;
        switch (targets.next(tick, targetCount - held())) {
            case FOUND -> walk(tick);
            // Whoever else chooses in this tick sees the seat, so each walk claims blocks of its own side only.
            case SEATED -> ops.waiting(tick, "taking_side");
            // Nothing is left of its side: the piece of work is done, and what else is wanted is for the next plan.
            case SPENT -> {
                if ((only != null || job.pool.finishing(ops.body.id())) && collectingAll(tick)) return;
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
            case NONE -> {
                if (!sow(tick)) fail(targets.anyRejected() ? "no_reachable_source" : "no_source_in_view");
            }
        }
    }

    /**
     * The nearest block that can be broken from here, by the same rule the navigator ends a walk with: after a
     * walk these are the targets it served, and whatever else its place reaches.
     */
    private Optional<Cell> inReach(long tick) {
        Pose pose = ops.body.pose();
        var near = targets.around(pose.cell(), STAND_REACH, tick).stream()
            .filter(c -> !waits.containsKey(c))
            .filter(c -> !refused.containsKey(c) || !refused.get(c).from().contains(pose.cell())).toList();
        if (!ops.body.footedToBreak() || near.isEmpty()) return Optional.empty();
        return new Spots(job.reach()).served(pose, Goal.reachToBreakAny(Set.copyOf(near))).stream()
            .min(Comparator.comparingLong(pose.cell()::distanceSquared).thenComparing(c -> c));
    }

    /**
     * Walks to another side of the oldest block refused where the body stood; true when that is under way or the
     * tick is used up. One that is gone, or that another has taken, is left.
     */
    private boolean retry(long tick) {
        while (!refused.isEmpty()) {
            var first = refused.entrySet().iterator().next();
            Cell cell = first.getKey();
            String now = job.context.world().state(cell);
            if (now == null || !BlockState.name(now).equals(first.getValue().block()) || ops.board.busy(ClaimKey.cell(cell), tick)) {
                refused.remove(cell);
                continue;
            }
            if (!job.walks.take(tick)) {
                ops.waiting(tick, "planning_turn");
                return true;
            }
            goingTo(cell, tick);
            claim(List.of(cell), tick);
            retrying = cell;
            phase = Phase.WALK;
            ops.walk(tick, Goal.reachToBreak(cell, Set.copyOf(first.getValue().from())), cell, rules.withPurpose(WalkPurpose.GATHER));
            return true;
        }
        return false;
    }

    /** Before the body walks off it takes along the ore it came by; true when that is under way. */
    private boolean aside(long tick) {
        var worker = job.worker(ops.body.id());
        aside = worker == null ? null : worker.oreAside(tick);
        if (aside == null) return false;
        letGo(c -> false);
        if (aside.tick(tick) != Status.RUNNING) asideEnded(tick);
        return true;
    }

    private void asideEnded(long tick) {
        var worker = job.worker(ops.body.id());
        if (worker != null) worker.asideEnded(aside, tick);
        aside = null;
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
        ops.walk(tick, Goal.reachToBreakAny(Set.copyOf(chosen)), chosen.getFirst(), rules.withPurpose(WalkPurpose.GATHER));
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
        Set<Cell> served = ops.body.footedToBreak() && !walked.isEmpty()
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
        var source = job.pack.sources().get(targets.block(cell));
        crop = source == null || source.seed() == null ? null : targets.block(cell);
        targets.takeSeat(cell);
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
        if (sowing != null) sowing.cancel();
        if (aside != null) aside.cancel();
        // What came out of its breaks and was not brought in is the job's: another body may finish the tree or the vein.
        watch.leaveStrays();
        super.cancel();
    }
}
