package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * From this eye, can the body break / place this exact state / use this cell, as the executor
 * decides (BodyBuild.hits / place / nearestHit, BreakTask.start)? Reach is the survival
 * {@code blockInteractionRange} 4.5 from the eye; rays clip block outlines and ignore fluids.
 */
public final class ReachCheck {
    public static final double REACH = Goal.DEFAULT_REACH;
    public static final double EYE_HEIGHT = 1.62;

    private static final Face[] FACES = Face.values();

    private final ReachWorld world;
    private final double reach;
    private final boolean anyPoint;

    public ReachCheck(ReachWorld world) {
        this(world, REACH);
    }

    /** A different reach (creative 5.0, a test's short arm); the body's own is {@link #REACH}. */
    public ReachCheck(ReachWorld world, double reach) {
        this(world, reach, false);
    }

    /** @param anyPoint the first visible point of a block will do, not the nearest: for searches that ask only whether there is one */
    ReachCheck(ReachWorld world, double reach, boolean anyPoint) {
        this.world = world;
        this.reach = reach;
        this.anyPoint = anyPoint;
    }

    ReachWorld world() { return world; }

    /** The real eye of a body at {@code pose}. */
    public static Vec eye(Pose pose) { return new Vec(pose.x(), pose.y() + EYE_HEIGHT, pose.z()); }

    /** The eye of a body standing at the centre of {@code stand}. */
    public static Vec eyeAt(Cell stand) { return new Vec(stand.x() + 0.5, stand.y() + EYE_HEIGHT, stand.z() + 0.5); }

    /** The body's 0.6 x 1.8 box at {@code pose} overlaps {@code target}: nothing can be placed there. */
    public static boolean crowded(Pose pose, Cell target) {
        double half = 0.3;
        return target.x() - half < pose.x() && pose.x() < target.x() + 1 + half
            && target.z() - half < pose.z() && pose.z() < target.z() + 1 + half
            && target.y() - 1.8 < pose.y() && pose.y() < target.y() + 1;
    }

    /** BreakTask.start: nothing_to_break, unbreakable, then the nearest visible point of the block. */
    public Verdict breakFrom(Vec eye, Cell target) {
        String state = world.state(target);
        if (state == null) return Verdict.no("unknown");
        if (BlockState.isAir(state) || world.blocks().liquid(state)) return Verdict.no("nothing_to_break");
        if (world.blocks().hardness(state) < 0) return Verdict.no("unbreakable");
        return nearestHit(eye, target, null);
    }

    /** How far a survival player reaches what is no block. */
    private static final double HANG_REACH = 3;

    /** BodyBuild.use: a block to click, then the nearest visible point of it; of a shelf's front, where its slots are, and of the top of snow, where more goes on. */
    public Verdict useFrom(Vec eye, Cell target) {
        String state = world.state(target);
        if (state == null) return Verdict.no("unknown");
        if (BlockState.isAir(state) || world.blocks().liquid(state)) return Verdict.no("nothing_to_use");
        return nearestHit(eye, target, front(state));
    }

    /**
     * BodyFill: like {@link #useFrom}, and for a chiseled bookshelf each of the slots has to be seen, since a click
     * fills the one it lands on.
     */
    public Verdict fillFrom(Vec eye, Cell target, Collection<Integer> slots) {
        String state = world.state(target);
        Face face = state == null || !BlockState.name(state).equals("minecraft:chiseled_bookshelf") ? null : front(state);
        Verdict any = useFrom(eye, target);
        if (face == null || !any.ok()) return any;
        for (int slot : slots) if (!seesSlot(eye, target, face, slot)) return Verdict.no("no_line_of_sight");
        return any;
    }

    /** Slots count from the top left as one looks at the front, three to a row. The points are among those BodyFill tries. */
    private boolean seesSlot(Vec eye, Cell shelf, Face face, int slot) {
        boolean turned = face == Face.NORTH || face == Face.EAST;
        for (int u = 1; u <= 2; u++) for (int v = 1; v <= 4; v += 3) {
            double right = (slot % 3 * 4 + u + 0.5) / 12, up = (slot < 3 ? 6 + v + 0.5 : v + 0.5) / 12;
            double along = turned ? 1 - right : right, out = face.sign() > 0 ? 1 : 0;
            Vec point = face.axis() == 0 ? new Vec(shelf.x() + out, shelf.y() + up, shelf.z() + along)
                : new Vec(shelf.x() + along, shelf.y() + up, shelf.z() + out);
            if (eye.distance(point) > reach) continue;
            Sight.Hit hit = Sight.clip(world, false, eye, Sight.beyond(eye, point)).hit();
            if (hit != null && hit.cell().equals(shelf)) return true;
        }
        return false;
    }

    /** The same for one side of a sign: only from that side of it. */
    private Verdict useSide(Vec eye, Cell target, boolean front) {
        String state = world.state(target);
        boolean there = state != null && !BlockState.isAir(state) && !world.blocks().liquid(state);
        return there && !SignSides.sees(front, state, eye, target) ? Verdict.no("no_line_of_sight") : useFrom(eye, target);
    }

    /**
     * BodyFixture: the block behind the cell, clicked on its {@code side}. A button or a skull in the cell itself is
     * clicked past, not through. From no further than {@link #HANG_REACH}, whence what goes in it or on it goes in too.
     */
    private Verdict hangFrom(Vec eye, Cell target, String side) {
        Face face = Face.of(side);
        if (face == null) throw new IllegalArgumentException("no side: " + side);
        Cell behind = face.opposite().step(target);
        String state = world.state(behind);
        if (state == null) return Verdict.no("unknown");
        if (BlockState.isAir(state) || world.blocks().liquid(state)) return Verdict.no("no_support_face");
        return new ReachCheck(world, Math.min(reach, HANG_REACH), anyPoint).nearestHit(eye, behind, face);
    }

    /** What a body must not stand in the way of: a block, or a stand that needs its cell free. A frame hangs over anybody. */
    static boolean fillsCell(Goal.Reach goal) {
        return goal.purpose() == Goal.Purpose.PLACE || goal.purpose() == Goal.Purpose.HANG && goal.state().equals(Face.UP.id());
    }

    /** The only face a click on this block does anything on; null when any will do. */
    private static Face front(String state) {
        String name = BlockState.name(state);
        if (name.equals("minecraft:snow")) return Face.UP;
        if (!name.equals("minecraft:chiseled_bookshelf") && !name.endsWith("_shelf")) return null;
        String facing = BlockState.property(state, "facing");
        if (facing != null) for (Face f : FACES) if (f.name().equalsIgnoreCase(facing)) return f;
        return null;
    }

    /** {@code sources}: the only neighbours to click (empty: any). */
    public Verdict placeFrom(Vec eye, Cell target, String state, Set<Cell> sources) {
        return new PlaceSearch(world, reach).run(eye, target, state, sources);
    }

    /**
     * The blocks that can be clicked to put {@code state} into the target from some eye; sight and support are not
     * looked at. A hopper that faces east is only made against the block east of it, a bottom slab never against the
     * side of a top one. Empty: something has to be put beside the target first.
     */
    public List<Cell> holders(Cell target, String state) {
        return new PlaceSearch(world, reach).holders(target, state);
    }

    /** The blocks between an eye and the middle of what is in the cell, the nearest first; empty when a cell on the way is not loaded. */
    public List<Cell> between(Vec eye, Cell target) {
        List<Box3> outline = world.outline(target, false);
        if (outline == null || outline.isEmpty()) return List.of();
        Box3 b = outline.get(0);
        Vec middle = new Vec(target.x() + (b.minX() + b.maxX()) / 2, target.y() + (b.minY() + b.maxY()) / 2, target.z() + (b.minZ() + b.maxZ()) / 2);
        Map<Cell, String> open = new LinkedHashMap<>();
        while (true) {
            Sight.Clip clip = Sight.clip(world.with(open), false, eye, middle);
            if (clip.unknown()) return List.of();
            if (clip.hit() == null || clip.hit().cell().equals(target)) return List.copyOf(open.keySet());
            if (open.put(clip.hit().cell(), BlockState.AIR) != null) return List.of();
        }
    }

    /**
     * BodyBuild.nearestHit: of the sample points on all six faces of the block's outline that are
     * in reach and whose ray meets this block first, the one nearest the eye. A ray that has to
     * cross a cell nobody has loaded cannot be judged: that is {@code unknown}, not a refusal.
     *
     * @param only the one face to look for points on; null: all six
     */
    private Verdict nearestHit(Vec eye, Cell target, Face only) {
        var outline = world.outline(target, false);
        int inReach = 0;
        boolean unknown = false;
        Vec best = null;
        double bestDistance = Double.MAX_VALUE;
        if (anyPoint && beyondReach(eye, target, outline)) return Verdict.no("out_of_reach");
        if (anyPoint && walledOff(eye, target)) return Verdict.no("no_line_of_sight");
        if (only != null && !toward(only, eye, target)) return Verdict.no("no_line_of_sight");
        // The faces toward the eye first: whoever asks for any point mostly finds it on one of them.
        for (int turned = 0; turned < 12; turned++) {
            Face face = FACES[turned % 6];
            if (anyPoint ? toward(face, eye, target) == turned >= 6 : turned >= 6) continue;
            if (only != null && face != only) continue;
            double plane = Sight.plane(face, outline);
            for (double[] offset : Sight.offsets(outline)) {
                Vec point = Sight.facePoint(target, face, plane, offset);
                if (eye.distance(point) > reach) continue;
                inReach++;
                Sight.Clip clip = Sight.clip(world, false, eye, Sight.beyond(eye, point));
                unknown |= clip.unknown();
                Sight.Hit hit = clip.hit();
                if (hit == null || !hit.cell().equals(target)) continue;
                double d = eye.distance(hit.point());
                if (d > reach || d >= bestDistance) continue;
                best = hit.point();
                if (anyPoint) return Verdict.hitAt(best);
                bestDistance = d;
            }
        }
        if (best != null) return Verdict.hitAt(best);
        if (inReach == 0) return Verdict.no("out_of_reach");
        return Verdict.no(unknown ? "unknown" : "no_line_of_sight");
    }

    /** On this axis the eye is past the cell's face: a ray may come in through it. */
    private static boolean toward(Face face, Vec eye, Cell target) {
        double to = switch (face.axis()) {
            case 0 -> eye.x() - target.x();
            case 1 -> eye.y() - target.y();
            default -> eye.z() - target.z();
        };
        return face.sign() > 0 ? to > 1 : to < 0;
    }

    /** Further off than the cell itself, in which every sample point of an ordinary outline lies. */
    private boolean beyondReach(Vec eye, Cell target, List<Box3> outline) {
        for (Box3 b : outline) if (b.minX() < 0 || b.minY() < 0 || b.minZ() < 0 || b.maxX() > 1 || b.maxY() > 1 || b.maxZ() > 1) return false;
        double dx = off(eye.x() - target.x()), dy = off(eye.y() - target.y()), dz = off(eye.z() - target.z());
        return dx * dx + dy * dy + dz * dz > reach * reach;
    }

    private static double off(double along) { return along < 0 ? -along : Math.max(0, along - 1); }

    /** Full cubes before every face toward the eye: each ray to the block passes through one of those cells. */
    private boolean walledOff(Vec eye, Cell target) {
        boolean outside = false;
        for (Face face : FACES) {
            if (!toward(face, eye, target)) continue;
            outside = true;
            var before = world.seen(face.step(target));
            if (before == null || !before.contains(Box3.FULL)) return false;
        }
        return outside;
    }

    /** Full cubes on every side: no ray from anywhere gets to the block. */
    boolean buried(Cell target) {
        for (Face face : FACES) {
            var beside = world.seen(face.step(target));
            if (beside == null || !beside.contains(Box3.FULL)) return false;
        }
        return true;
    }

    /** How far this goal may be worked from: the caller's distance, never past the body's own reach. */
    public double reach(Goal.Reach goal) {
        return Math.min(reach, goal.distance());
    }

    /** The goal's purpose from this eye (no crowding or avoid check: see {@link Spots#arrived}). */
    public Verdict check(Vec eye, Goal.Reach goal, Set<Cell> sources) {
        if (goal.distance() < reach) return new ReachCheck(world, goal.distance(), anyPoint).check(eye, goal, sources);
        return switch (goal.purpose()) {
            case BREAK -> breakFrom(eye, goal.target());
            case USE -> useFrom(eye, goal.target());
            case USE_ABOVE -> eye.y() <= goal.target().y() ? Verdict.no("no_line_of_sight") : useFrom(eye, goal.target());
            case USE_FRONT -> useSide(eye, goal.target(), true);
            case USE_BACK -> useSide(eye, goal.target(), false);
            case HANG -> hangFrom(eye, goal.target(), goal.state());
            case FILL -> fillFrom(eye, goal.target(), Arrays.stream(goal.state().split(",")).map(Integer::valueOf).toList());
            case PLACE -> placeFrom(eye, goal.target(), goal.state(), sources);
        };
    }
}
