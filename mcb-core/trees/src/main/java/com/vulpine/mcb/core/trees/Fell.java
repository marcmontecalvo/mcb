package com.vulpine.mcb.core.trees;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.StallWatch;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.FixedCells;
import com.vulpine.mcb.core.world.WorldView;
import com.vulpine.mcb.core.world.Box;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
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
 * <p>Blocks its walks put down by the tree (footholds, a pillar beside it) come down again once the logs are gone,
 * top first, as a player takes back the dirt they climbed on; one it cannot get at is left and named. A log a walk put
 * into a cell the trunk stood in is such a block, not a log of the tree. What a walk put
 * down farther out (a bridge on the way there) is a way, not a foothold, and stays.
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
    /** Blocks that are a fluid to a body: the fluids themselves and the plants that only grow in water. */
    private static final Set<String> WET = Set.of("minecraft:water", "minecraft:lava", "minecraft:bubble_column",
        "minecraft:kelp", "minecraft:kelp_plant", "minecraft:seagrass", "minecraft:tall_seagrass");
    /** The step along a line of sight, and the points of a log it aims at: the centre, each face, each corner. */
    private static final double STEP = 0.05;
    private static final double[][] AIMS = aims();
    /** How far from the tree's logs a block a walk put down is one put down to fell it. */
    private static final int AROUND = 6;

    private final Body body;
    private final WorldView world;
    private final Tree tree;
    private final WalkRules rules;
    /** The tool for a cell; null for the best the body carries. */
    private final Function<Cell, String> tool;
    /** The body's verdict on a break from where it stands. */
    private final BreakSight sight;
    /** Breaks the body refused for a reason the sight cannot know, and where from; a break that works forgets them. */
    private final Map<Cell, Cell> refused = new HashMap<>();
    /** Reasons for a refusal that may clear by itself, as the body names them. */
    private static final String ENTITY_IN_WAY = "entity_in_way", TIMEOUT = "timeout";
    /** (cell, stand) pairs refused once for a transient reason and so tried once more. */
    private final Set<List<Cell>> retried = new HashSet<>();
    /** Walks made since the last break that worked: none is repeated until the world changed. */
    private final Set<Goal> walked = new HashSet<>();
    /** Blocks this task's walks put down by the tree, in the order they went down. */
    private final Set<Cell> placed = new LinkedHashSet<>();
    /** Footholds walked up to in order to take them down: one walk each. */
    private final Set<Cell> walkedTo = new HashSet<>();
    /** The goal of the walk running or last run. */
    private Goal walking;
    /** The navigator could not get into the trunk's column: felling the logs does not open a way, so never again. */
    private boolean baseTried;
    private Action running;
    private String op = "";
    private Cell target;
    private Ended ended;
    private Status status = Status.RUNNING;
    private String reason = "", lastRefusal = "unreachable";

    /** An action of the task that is over: {@code reason} is why it failed, empty when it did not. */
    public record Ended(String op, Cell target, boolean ok, String reason) {}

    public Fell(Body body, WorldView world, Tree tree, WalkRules rules, BreakSight sight) {
        this(body, world, tree, rules, c -> null, sight);
    }

    /** Breaking each cell with the tool {@code tool} names, or the best carried where it names none. */
    public Fell(Body body, WorldView world, Tree tree, WalkRules rules, Function<Cell, String> tool, BreakSight sight) {
        this.body = Objects.requireNonNull(body, "body");
        this.world = Objects.requireNonNull(world, "world");
        this.tree = Objects.requireNonNull(tree, "tree");
        this.rules = Objects.requireNonNull(rules, "rules").withPurpose(WalkPurpose.FELL);
        this.tool = Objects.requireNonNull(tool, "tool");
        this.sight = Objects.requireNonNull(sight, "sight");
    }

    private static double[][] aims() {
        double[] corner = {0.1, 0.9};
        var out = new ArrayList<double[]>();
        out.add(new double[] {0.5, 0.5, 0.5});
        for (int axis = 0; axis < 3; axis++) {
            for (double side : corner) {
                double[] face = {0.5, 0.5, 0.5};
                face[axis] = side;
                out.add(face);
            }
        }
        for (double x : corner) for (double y : corner) for (double z : corner) out.add(new double[] {x, y, z});
        return out.toArray(new double[0][]);
    }

    /** Blocks its walks put down by the tree that are still standing and that it could not take down. */
    public List<Cell> leftStanding() {
        return placed.stream().filter(c -> {
            String state = world.state(c);
            return state != null && !BlockState.isAir(state) && !rules.protectedCells().contains(c);
        }).sorted(Comparator.comparingInt(Cell::y).reversed()).toList();
    }

    /**
     * The logs still standing that may be broken, lowest first. A block this task's walks put down is never one of
     * them, though it is a log in a cell the trunk stood in: a body pillars with the logs it just cut as a player does,
     * and that pillar comes down after the tree (run 20261220T053638146319Z took it for the trunk, broke it and
     * planned the same climb for 270 s).
     */
    public List<Cell> left() {
        return tree.logsBottomUp(world).stream()
            .filter(c -> !rules.protectedCells().contains(c) && !placed.contains(c)).toList();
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
        if (left.isEmpty()) return takeDown();
        Goal walk = nextWalk(left);
        if (walk == null) return end(Status.FAILED, lastRefusal);
        walked.add(walk);
        walking = walk;
        act(StallWatch.WALK, left.getFirst(), body.goTo(walk, walkRules(left)));
        return status;
    }

    /**
     * The caller's rules for a walk, with every log still standing protected as well: the logs are this task's to
     * break (it sees each one fall and its drop), so a walk neither cuts one for headroom or a foothold nor takes down
     * the very log it was sent to reach.
     */
    private WalkRules walkRules(List<Cell> left) {
        return rules.withProtected(FixedCells.with(rules.protectedCells(), Set.copyOf(left)));
    }

    /** No log is left and nothing in reach is to come down: walk up to the next foothold, else the tree is done. */
    private Status takeDown() {
        Cell next = leftStanding().stream().filter(c -> !walkedTo.contains(c)).findFirst().orElse(null);
        if (next == null) return end(Status.DONE, "");
        walkedTo.add(next);
        walking = Goal.reachToBreak(next);
        act(StallWatch.WALK, next, body.goTo(walking, rules));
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
        if (!broke) {
            Box near = Box.around(tree.allLogs()).grow(AROUND);
            a.placed().stream().filter(near::contains).forEach(placed::add);
        }
        if (ok) {
            if (!broke) return;
            refused.clear();
            retried.clear();
            walked.clear();
            return;
        }
        // A walk another body, another job's cells or the clock cut short says nothing of its goal: it may be made again.
        if (!broke && Action.hindered(a.reason())) {
            walked.remove(walking);
            return;
        }
        lastRefusal = a.reason();
        if (!broke) {
            if (walking.equals(Goal.standOn(tree.base()))) baseTried = true;
            return;
        }
        Cell stand = body.pose().cell();
        // A refusal that may clear (a mob steps away, a timeout) is tried once more from the same stand; twice is refused.
        if (transientRefusal(a.reason()) && retried.add(List.of(target, stand))) return;
        refused.put(target, stand);
    }

    private static boolean transientRefusal(String why) {
        return why.equals(ENTITY_IN_WAY) || why.equals(TIMEOUT);
    }

    /**
     * The lowest log the body can break from here, else a block that hides one, else the block of our own pillar we
     * stand on; null to walk. The body is asked nothing the sight already answers no to.
     */
    private Cell nextBreak() {
        List<Cell> left = left();
        if (left.isEmpty()) return downAgain();
        Pose pose = body.pose();
        Cell hidden = null;
        for (Cell log : left) {
            if (sight.breaks(pose, log)) {
                if (!triedHere(log)) return log;
            } else if (hidden == null && inReach(pose, log)) {
                hidden = cover(pose, log);
            }
        }
        return hidden;
    }

    /** A break the body refused for a reason the sight does not know (an entity in the way): not asked again from here. */
    private boolean triedHere(Cell c) {
        return body.pose().cell().equals(refused.get(c));
    }

    /** A log farther than the arm can be cut to is no reason to cut what lies on the way: the walk closes in first. */
    private static boolean inReach(Pose p, Cell c) {
        double dx = outside(p.x(), c.x()), dy = outside(p.y() + EYE, c.y()), dz = outside(p.z(), c.z());
        return dx * dx + dy * dy + dz * dz <= REACH * REACH;
    }

    /** How far a coordinate is from the unit interval of a block. */
    private static double outside(double v, int block) {
        return v < block ? block - v : Math.max(0, v - (block + 1));
    }

    /**
     * The block nearest the eye that is the first thing the eye meets on a line to some point of the log, when it
     * is one that may be cut and the body can break it from here; null when no line has one.
     */
    private Cell cover(Pose pose, Cell log) {
        Set<Cell> seen = new HashSet<>();
        Cell best = null;
        double nearest = Double.MAX_VALUE;
        for (double[] aim : AIMS) {
            Cell first = firstBlock(pose, log, aim);
            if (first == null || !seen.add(first)) continue;
            if (!Trees.isSoft(world.state(first)) || rules.protectedCells().contains(first) || triedHere(first)) continue;
            double d = distance(pose, first);
            if (d < nearest && sight.breaks(pose, first)) {
                best = first;
                nearest = d;
            }
        }
        return best;
    }

    /** The first block on the line from the eye to a point of the log, unless the log itself is met first. */
    private Cell firstBlock(Pose p, Cell log, double[] aim) {
        double ex = p.x(), ey = p.y() + EYE, ez = p.z();
        double dx = log.x() + aim[0] - ex, dy = log.y() + aim[1] - ey, dz = log.z() + aim[2] - ez;
        int steps = (int) Math.ceil(Math.sqrt(dx * dx + dy * dy + dz * dz) / STEP);
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            Cell c = new Cell((int) Math.floor(ex + dx * t), (int) Math.floor(ey + dy * t), (int) Math.floor(ez + dz * t));
            if (c.equals(log)) return null;
            String state = world.state(c);
            if (state == null) return null;
            if (!BlockState.isAir(state)) return c;
        }
        return null;
    }

    private static double distance(Pose p, Cell c) {
        double dx = c.x() + 0.5 - p.x(), dy = c.y() + 0.5 - (p.y() + EYE), dz = c.z() + 0.5 - p.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** A solid block in a cell that was trunk is the pillar a walk put up: down again one block at a time. */
    private Cell pillarUnderfoot() {
        Cell under = body.pose().cell().offset(0, -1, 0);
        if (!tree.trunk().contains(under) || rules.protectedCells().contains(under) || triedHere(under)) return null;
        String state = world.state(under);
        return state == null || BlockState.isAir(state) ? null : under;
    }

    /** The pillar under the feet, else the highest foothold the body can break from here; null for none. */
    private Cell downAgain() {
        Cell pillar = pillarUnderfoot();
        if (pillar != null) return pillar;
        Pose pose = body.pose();
        return leftStanding().stream().filter(c -> !triedHere(c) && sight.breaks(pose, c)).findFirst().orElse(null);
    }

    private Goal nextWalk(List<Cell> left) {
        if (left.getFirst().y() >= tree.base().y() + BODY_HEIGHT && !body.pose().cell().equals(tree.base())
            && !baseTried && baseDry()) {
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

    /** Whether the body can stand in the trunk's column: known, and no water where its feet and head go. */
    private boolean baseDry() {
        return dry(tree.base()) && dry(tree.base().offset(0, 1, 0));
    }

    private boolean dry(Cell c) {
        String state = world.state(c);
        if (state == null) return false;
        BlockState parsed = BlockState.parse(state);
        return !WET.contains(parsed.name()) && !"true".equals(parsed.property("waterlogged"));
    }
}
