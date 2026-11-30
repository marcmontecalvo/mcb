package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.BlockState;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Table-backed {@link BlockShapes} for tests and the simulator: vanilla shapes by block family
 * (full cubes, slabs, stairs, doors, trapdoors, fences, walls, panes, beds, chests, torches,
 * lanterns, signs, carpets, snow, plants, fluids...), with exact per-state entries on top.
 */
public final class ShapeTable implements BlockShapes {
    private static final ShapeTable VANILLA = new ShapeTable(Map.of(), Map.of());

    private final Map<String, List<Box3>> collisions;
    private final Map<String, List<Box3>> outlines;
    // Shapes depend only on the state string, and one decision asks for the same few thousand again and again.
    private final Map<String, Shape> derived = new ConcurrentHashMap<>();

    private ShapeTable(Map<String, List<Box3>> collisions, Map<String, List<Box3>> outlines) {
        this.collisions = collisions;
        this.outlines = outlines;
    }

    public static ShapeTable vanilla() { return VANILLA; }

    /** Exact shapes per canonical state; states missing from a map fall back to {@link #vanilla()}. */
    public static ShapeTable of(Map<String, List<Box3>> collision, Map<String, List<Box3>> outline) {
        return new ShapeTable(frozen(collision), frozen(outline));
    }

    @Override public List<Box3> collision(String state) {
        List<Box3> exact = collisions.get(state);
        return exact != null ? exact : shape(state).collision();
    }

    @Override public List<Box3> outline(String state) {
        List<Box3> exact = outlines.get(state);
        return exact != null ? exact : shape(state).outline();
    }

    /**
     * Vanilla answers {@code isFaceSturdy} from the block support shape, which for a fence, wall or
     * gate is the 24/16 tall collision: it still reaches the top face. The default reads boxes that
     * must end at the face exactly, so boxes taller than the cell are cut to it first.
     */
    @Override public boolean sturdy(String state, Face face, Support support) {
        var cut = new ArrayList<Box3>();
        for (Box3 b : collision(state)) cut.add(face == Face.UP && b.maxY() > 1 ? new Box3(b.minX(), b.minY(), b.minZ(), b.maxX(), 1, b.maxZ()) : b);
        double lo = switch (support) { case FULL -> 0; case CENTER -> 7 / 16.0; case RIGID -> 2 / 16.0; };
        return Faces.covers(cut, face, lo, 1 - lo);
    }

    private Shape shape(String state) {
        return derived.computeIfAbsent(state, s -> VanillaShapes.of(BlockState.parse(s)));
    }

    private static Map<String, List<Box3>> frozen(Map<String, List<Box3>> in) {
        var out = new HashMap<String, List<Box3>>();
        in.forEach((k, v) -> out.put(k, List.copyOf(v)));
        return Map.copyOf(out);
    }
}
