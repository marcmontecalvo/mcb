package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * What an eye sees: the ray the game clips ({@code ClipContext.Block.OUTLINE, Fluid.NONE}) and
 * the points the executor aims at on a block's faces (BodyBuild.hits). One implementation, so a
 * prediction and the executor's own search cannot disagree about a corner.
 */
final class Sight {
    /** Offsets (u, v) from a face centre, centre first, then quarter points, then the rim points (PlacementLogic.HIT_OFFSETS). */
    static final double[][] HIT_OFFSETS = {
        {0, 0}, {0, 0.25}, {0, -0.25}, {0.25, 0}, {-0.25, 0},
        {0.25, 0.25}, {-0.25, 0.25}, {0.25, -0.25}, {-0.25, -0.25},
        // near the top edge: scaffolding is only a slab on four posts, solid just there
        {0, 0.44}, {0.25, 0.44}, {-0.25, 0.44},
        // near the other edges: a face seen past a neighbour's rim shows only a strip at its far edge
        {0, -0.44}, {0.44, 0}, {-0.44, 0}, {0.44, 0.44}, {-0.44, 0.44}, {0.44, -0.44}, {-0.44, -0.44}};
    /**
     * As well on a block that does not fill its cell, between the corners of the side edges: the near end of a hopper's rim is all that shows of it past
     * the block over the cell (PlacementLogic.RIM_OFFSETS).
     */
    private static final double[][] RIM_OFFSETS = {{0.44, 0.25}, {-0.44, 0.25}, {0.44, -0.25}, {-0.44, -0.25}};
    private static final double[][] OFFSETS = Stream.of(HIT_OFFSETS, RIM_OFFSETS).flatMap(Stream::of).toArray(double[][]::new);

    /** The ray enters this outline face of {@code cell} at {@code point}; {@code inside}: it starts inside the shape. */
    record Hit(Cell cell, Face face, Vec point, boolean inside) {}

    /** A ray's result: its first hit, and whether an unloaded cell stopped it before any. */
    record Clip(Hit hit, boolean unknown) {
        static final Clip MISS = new Clip(null, false);
    }

    private static final double EPS = 1e-7;
    /** Two cell sides crossed within this part of the ray are crossed at once. */
    private static final double TIE = 1e-9;

    private Sight() {}

    /** The point 0.05 past {@code point} on the ray from {@code eye}: the segment then ends inside the block behind it. */
    static Vec beyond(Vec eye, Vec point) {
        double dx = point.x() - eye.x(), dy = point.y() - eye.y(), dz = point.z() - eye.z();
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len == 0) return point;
        return point.add(dx / len * 0.05, dy / len * 0.05, dz / len * 0.05);
    }

    /**
     * The first outline the segment meets, walking the cells it passes in order (the game's
     * {@code BlockGetter.clip}). Fluids are not outlines. An unloaded cell on the way ends the
     * walk as {@link Clip#unknown}: nothing can be said past it.
     */
    static Clip clip(ReachWorld world, boolean holdingScaffold, Vec from, Vec to) {
        if (!holdingScaffold) return clip(world::seen, from, to);
        return clip(c -> world.seen(c) == null ? null : world.outline(c, true), from, to);
    }

    /**
     * The first of {@code boxesOf}'s boxes the segment meets, walking the cells it passes in order; a cell whose
     * boxes are null is unloaded and ends the walk as {@link Clip#unknown}.
     */
    static Clip clip(Function<Cell, List<Box3>> boxesOf, Vec from, Vec to) {
        double[] start = {from.x(), from.y(), from.z()};
        double[] delta = {to.x() - from.x(), to.y() - from.y(), to.z() - from.z()};
        int[] cell = {(int) Math.floor(start[0]), (int) Math.floor(start[1]), (int) Math.floor(start[2])};
        int[] step = new int[3];
        double[] tMax = new double[3], tDelta = new double[3];
        for (int i = 0; i < 3; i++) {
            if (delta[i] == 0) {
                tMax[i] = Double.POSITIVE_INFINITY;
                tDelta[i] = Double.POSITIVE_INFINITY;
                continue;
            }
            step[i] = delta[i] > 0 ? 1 : -1;
            tDelta[i] = Math.abs(1 / delta[i]);
            double edge = cell[i] + (delta[i] > 0 ? 1 : 0);
            tMax[i] = (edge - start[i]) / delta[i];
        }
        // A segment crosses at most |dx|+|dy|+|dz|+1 cells; the cap only guards against a degenerate input.
        for (int n = 0; n < 256; n++) {
            Cell here = new Cell(cell[0], cell[1], cell[2]);
            List<Box3> boxes = boxesOf.apply(here);
            if (boxes == null) return new Clip(null, true);
            Hit hit = hitIn(boxes, here, from, delta);
            if (hit != null) return new Clip(hit, false);
            int axis = tMax[0] <= tMax[1] && tMax[0] <= tMax[2] ? 0 : tMax[1] <= tMax[2] ? 1 : 2;
            if (tMax[axis] > 1) return Clip.MISS;
            // Through an edge: rounding alone decides which of the two cells beside it the game looks into, so neither may stop it.
            for (int other = 0; other < 3; other++) {
                if (other == axis || tMax[other] - tMax[axis] > TIE) continue;
                Cell beside = new Cell(cell[0] + (other == 0 ? step[0] : 0), cell[1] + (other == 1 ? step[1] : 0), cell[2] + (other == 2 ? step[2] : 0));
                List<Box3> edge = boxesOf.apply(beside);
                if (edge == null) return new Clip(null, true);
                Hit grazed = hitIn(edge, beside, from, delta);
                if (grazed != null) return new Clip(grazed, false);
            }
            cell[axis] += step[axis];
            tMax[axis] += tDelta[axis];
        }
        return Clip.MISS;
    }

    /** VoxelShape.clip: a ray that starts inside the shape hits it there; otherwise the nearest entry face. */
    private static Hit hitIn(List<Box3> boxes, Cell cell, Vec from, double[] delta) {
        if (boxes.isEmpty()) return null;
        if (delta[0] * delta[0] + delta[1] * delta[1] + delta[2] * delta[2] < 1e-7) return null;
        double[] origin = {from.x() - cell.x(), from.y() - cell.y(), from.z() - cell.z()};
        double[] probe = new double[3];
        for (int i = 0; i < 3; i++) probe[i] = origin[i] + delta[i] * 0.001;
        for (Box3 b : boxes) {
            if (contains(b, probe)) {
                Vec at = new Vec(from.x() + delta[0] * 0.001, from.y() + delta[1] * 0.001, from.z() + delta[2] * 0.001);
                return new Hit(cell, nearestFace(delta).opposite(), at, true);
            }
        }
        double best = 1.0;
        Face face = null;
        for (Box3 b : boxes) {
            for (int axis = 0; axis < 3; axis++) {
                if (Math.abs(delta[axis]) <= EPS) continue;
                boolean forward = delta[axis] > 0;
                double plane = forward ? b.min(axis) : b.max(axis);
                double t = (plane - origin[axis]) / delta[axis];
                if (t <= 0 || t >= best) continue;
                int u = (axis + 1) % 3, v = (axis + 2) % 3;
                double pu = origin[u] + delta[u] * t, pv = origin[v] + delta[v] * t;
                if (b.min(u) - EPS < pu && pu < b.max(u) + EPS && b.min(v) - EPS < pv && pv < b.max(v) + EPS) {
                    best = t;
                    face = faceOf(axis, forward ? -1 : 1);
                }
            }
        }
        if (face == null) return null;
        return new Hit(cell, face, new Vec(from.x() + delta[0] * best, from.y() + delta[1] * best, from.z() + delta[2] * best), false);
    }

    private static boolean contains(Box3 b, double[] p) {
        return b.minX() <= p[0] && p[0] < b.maxX() && b.minY() <= p[1] && p[1] < b.maxY() && b.minZ() <= p[2] && p[2] < b.maxZ();
    }

    private static Face nearestFace(double[] d) {
        int axis = Math.abs(d[0]) >= Math.abs(d[1]) && Math.abs(d[0]) >= Math.abs(d[2]) ? 0 : Math.abs(d[1]) >= Math.abs(d[2]) ? 1 : 2;
        return faceOf(axis, d[axis] >= 0 ? 1 : -1);
    }

    static Face faceOf(int axis, int sign) {
        for (Face f : Face.values()) if (f.axis() == axis && f.sign() == sign) return f;
        throw new IllegalArgumentException("axis " + axis);
    }

    /** Where on a face of a block with this outline it is aimed at. */
    static double[][] offsets(List<Box3> outline) {
        return outline.size() == 1 && outline.getFirst().equals(Box3.FULL) ? HIT_OFFSETS : OFFSETS;
    }

    /**
     * The sample points on {@code face} of the block in {@code block}: the plane is the outline's own
     * extent on that axis (a chest top is at 0.875, not on the cube's plane; an empty outline uses the
     * middle), spread by {@link #offsets}.
     */
    static List<Vec> facePoints(Cell block, Face face, List<Box3> outline) {
        double plane = plane(face, outline);
        double[][] offsets = offsets(outline);
        var out = new ArrayList<Vec>(offsets.length);
        for (double[] o : offsets) out.add(facePoint(block, face, plane, o));
        return out;
    }

    /** How far along its axis the outline's extent on {@code face} lies in the cell. */
    static double plane(Face face, List<Box3> outline) {
        if (outline.isEmpty()) return 0.5;
        double plane = face.sign() > 0 ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        for (Box3 b : outline) plane = face.sign() > 0 ? Math.max(plane, b.max(face.axis())) : Math.min(plane, b.min(face.axis()));
        return plane;
    }

    /** BodyBuild.facePoint: an offset's (u, v) are (x, z) on a floor or ceiling and (x or z, y) on a side. */
    static Vec facePoint(Cell block, Face face, double plane, double[] offset) {
        double u = 0.5 + offset[0], v = 0.5 + offset[1];
        return switch (face) {
            case UP, DOWN -> new Vec(block.x() + u, block.y() + plane, block.z() + v);
            case NORTH, SOUTH -> new Vec(block.x() + u, block.y() + v, block.z() + plane);
            case EAST, WEST -> new Vec(block.x() + plane, block.y() + v, block.z() + u);
        };
    }
}
