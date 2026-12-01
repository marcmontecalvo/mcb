package com.vulpine.mcb.core.trees;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.StallWatch;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * One body fells one tree: beside the trunk it breaks every log in reach bottom-up, steps into the column the
 * trunk stood in and breaks upward, and walks (the navigator climbs when it must) to each log still out of reach.
 * What hides a log (leaves, vines, plants, other logs) is cut. Every choice is read from the live world, so logs
 * someone else breaks are simply gone. It ends DONE when no log of the tree stands, FAILED with the last refusal
 * when every log left was tried from here and from where the navigator could get to; a later attempt is a new task.
 *
 * <p>Cells in {@code rules.protectedCells()} are never broken and do not count as left. Drops are the caller's.
 */
public final class Fell implements Task {
    /** The eye above the feet, and how far it breaks (to the nearest point of the block): a survival player's. */
    private static final double EYE = 1.62, REACH = Goal.DEFAULT_REACH;
    /** "Beside" a tree with no spot that sees a log (leafy down to the ground): cut in from here. */
    private static final double BESIDE = 3;
    /** A column log this far up is why the body steps into the column: the body stands in the two cells below. */
    private static final int BODY_HEIGHT = 2;

    private final Body body;
    private final WorldView world;
    private final Tree tree;
    private final WalkRules rules;
    /** The tool for a cell; null for the best the body carries. */
    private final Function<Cell, String> tool;
    /** Breaks refused and where from; a break that works forgets them all (it opened a view). */
    private final Map<Cell, Cell> refused = new HashMap<>();
    /** Walks made since the last break that worked: none is repeated until the world changed. */
    private final Set<Goal> walked = new HashSet<>();
    private Action running;
    private String op = "";
    private Cell target;
    private Ended ended;
    private Status status = Status.RUNNING;
    private String reason = "", lastRefusal = "unreachable";

    /** An action of the task that is over: {@code reason} is why it failed, empty when it did not. */
    public record Ended(String op, Cell target, boolean ok, String reason) {}

    public Fell(Body body, WorldView world, Tree tree, WalkRules rules) {
        this(body, world, tree, rules, c -> null);
    }

    /** Breaking each cell with the tool {@code tool} names, or the best carried where it names none. */
    public Fell(Body body, WorldView world, Tree tree, WalkRules rules, Function<Cell, String> tool) {
        this.body = Objects.requireNonNull(body, "body");
        this.world = Objects.requireNonNull(world, "world");
        this.tree = Objects.requireNonNull(tree, "tree");
        this.rules = Objects.requireNonNull(rules, "rules");
        this.tool = Objects.requireNonNull(tool, "tool");
    }

    /** The logs still standing that may be broken, lowest first. */
    public List<Cell> left() {
        return tree.logsBottomUp(world).stream().filter(c -> !rules.protectedCells().contains(c)).toList();
    }

    /** The body action running or last run, as {@link StallWatch} names it. */
    public String op() { return op; }

    /** The cell that action is about; null before the first. */
    public Cell target() { return target; }

    /** That action itself; null before the first and when the last is over. */
    public Action action() { return running; }

    /** The op that ended in the last {@link #tick}, or null when none did. */
    public Ended ended() { return ended; }

    @Override public String reason() { return reason; }

    @Override
    public Status tick(long tick) {
        ended = null;
        if (status != Status.RUNNING) return status;
        if (running != null) {
            if (running.status() == Action.Status.RUNNING) return status;
            settle(running);
            running = null;
        }
        Cell next = nextBreak();
        if (next != null) {
            act("breakBlock", next, body.breakBlock(next, tool.apply(next)));
            return status;
        }
        List<Cell> left = left();
        if (left.isEmpty()) return end(Status.DONE, "");
        Goal walk = nextWalk(left);
        if (walk == null) return end(Status.FAILED, lastRefusal);
        walked.add(walk);
        act(StallWatch.WALK, left.getFirst(), body.goTo(walk, rules));
        return status;
    }

    @Override
    public void cancel() {
        if (status != Status.RUNNING) return;
        if (running != null && running.status() == Action.Status.RUNNING) body.cancel();
        end(Status.FAILED, "cancelled");
    }

    private void act(String what, Cell about, Action action) {
        op = what;
        target = about;
        running = action;
    }

    private Status end(Status to, String why) {
        status = to;
        reason = why;
        return to;
    }

    private void settle(Action a) {
        boolean broke = op.equals("breakBlock");
        boolean ok = a.status() == Action.Status.DONE;
        ended = new Ended(op, target, ok, ok ? "" : a.reason());
        if (ok) {
            if (!broke) return;
            refused.clear();
            walked.clear();
            return;
        }
        lastRefusal = a.reason();
        if (broke) refused.put(target, body.pose().cell());
    }

    /** The lowest log to break from here, else what hides one, else the block of our own pillar we stand on; null to walk. */
    private Cell nextBreak() {
        List<Cell> left = left();
        if (left.isEmpty()) return pillarUnderfoot();
        Cell hidden = null;
        for (Cell log : left) {
            if (!inReach(log)) continue;
            if (!triedHere(log)) return log;
            if (hidden == null) hidden = cover(log);
        }
        return hidden;
    }

    private boolean triedHere(Cell c) {
        return body.pose().cell().equals(refused.get(c));
    }

    private boolean inReach(Cell c) {
        Pose p = body.pose();
        double dx = outside(p.x(), c.x()), dy = outside(p.y() + EYE, c.y()), dz = outside(p.z(), c.z());
        return dx * dx + dy * dy + dz * dz <= REACH * REACH;
    }

    /** How far a coordinate is from the unit interval of a block. */
    private static double outside(double v, int block) {
        return v < block ? block - v : Math.max(0, v - (block + 1));
    }

    /** The first block on the line from the eye to the log, when it is one that may be cut; null otherwise. */
    private Cell cover(Cell log) {
        Pose p = body.pose();
        double dx = log.x() + 0.5 - p.x(), dy = log.y() + 0.5 - (p.y() + EYE), dz = log.z() + 0.5 - p.z();
        int steps = (int) Math.ceil(Math.sqrt(dx * dx + dy * dy + dz * dz) / 0.05);
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            Cell c = new Cell((int) Math.floor(p.x() + dx * t), (int) Math.floor(p.y() + EYE + dy * t), (int) Math.floor(p.z() + dz * t));
            if (c.equals(log)) return null;
            String state = world.state(c);
            if (state == null) return null;
            if (BlockState.isAir(state)) continue;
            return Trees.isSoft(state) && !rules.protectedCells().contains(c) && !triedHere(c) ? c : null;
        }
        return null;
    }

    /** A solid block in a cell that was trunk is the pillar a walk put up: down again one block at a time. */
    private Cell pillarUnderfoot() {
        Cell under = body.pose().cell().offset(0, -1, 0);
        if (!tree.trunk().contains(under) || rules.protectedCells().contains(under) || triedHere(under)) return null;
        String state = world.state(under);
        return state == null || BlockState.isAir(state) ? null : under;
    }

    private Goal nextWalk(List<Cell> left) {
        if (left.getFirst().y() >= tree.base().y() + BODY_HEIGHT && !body.pose().cell().equals(tree.base())) {
            Goal column = Goal.standOn(tree.base());
            if (!walked.contains(column)) return column;
        }
        for (Cell log : left) {
            Goal reach = Goal.reachToBreak(log);
            if (!walked.contains(reach)) return reach;
            Goal beside = Goal.near(tree.base(), BESIDE);
            if (!walked.contains(beside)) return beside;
        }
        return null;
    }
}
