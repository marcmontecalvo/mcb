package com.vulpine.mcb.body;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.tend.Tend;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Pure placement logic (no Minecraft types): state strings, yaw snapping, hit points, state matching. */
final class PlacementLogic {
    private PlacementLogic() {}

    /**
     * Properties one click cannot decide, on top of what the build itself ignores
     * ({@link States#ignoredFor}): connections to neighbours and a door or gate's open flag,
     * which the build sets with a later use. A candidate the build would judge wrong is never
     * accepted here (run 20261207T064200753928Z: a straight rail placed across its target was
     * broken as wrong twice and the job ran out of rails).
     */
    static final Set<String> CLICK_FREE = Set.of("north", "east", "south", "west", "up", "down", "open");

    /** A rail's curves and slopes come from the rails beside it, not from the click. */
    static final Set<String> STRAIGHT_RAIL = Set.of("north_south", "east_west");

    record ParsedState(String block, Map<String, String> properties) {}

    /** "minecraft:oak_stairs[facing=north,half=bottom]" or a bare id. */
    static ParsedState parse(String text) {
        int open = text.indexOf('[');
        String block = open < 0 ? text : text.substring(0, open);
        if (block.isBlank() || (open >= 0 && !text.endsWith("]"))) throw new IllegalArgumentException("invalid_state");
        if (!block.contains(":")) block = "minecraft:" + block;
        var props = new TreeMap<String, String>();
        if (open >= 0) {
            String body = text.substring(open + 1, text.length() - 1);
            if (!body.isBlank()) for (String pair : body.split(",")) {
                int eq = pair.indexOf('=');
                if (eq <= 0 || eq == pair.length() - 1) throw new IllegalArgumentException("invalid_state");
                props.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
            }
        }
        return new ParsedState(block, props);
    }

    static String render(ParsedState state) {
        if (state.properties().isEmpty()) return state.block();
        var parts = new ArrayList<String>();
        new TreeMap<>(state.properties()).forEach((k, v) -> parts.add(k + "=" + v));
        return state.block() + "[" + String.join(",", parts) + "]";
    }

    /**
     * Same block, and every non-ignored property named by the target agrees (unnamed ones are free). A plant or a
     * candle is asked for as what one click makes of it ({@link Tend}), and has to be that.
     */
    static boolean matches(ParsedState target, ParsedState placed) {
        Tend.Next tended = Tend.next(render(target), render(placed), false);
        if (tended != null) return tended.act() == Tend.Act.DONE;
        if (!target.block().equals(placed.block())) return false;
        Set<String> buildIgnores = States.ignoredFor(render(target));
        for (var entry : target.properties().entrySet()) {
            String key = entry.getKey();
            if (CLICK_FREE.contains(key) || buildIgnores.contains(key)) continue;
            if (key.equals("shape") && target.block().endsWith("rail")
                    && !STRAIGHT_RAIL.contains(entry.getValue())) continue;
            if (!entry.getValue().equals(placed.properties().get(entry.getKey()))) return false;
        }
        return true;
    }

    /** The block that came of the click is the right one: the rails beside a rail may have turned it, and its order in the build sees to that. */
    static boolean stands(ParsedState target, ParsedState placed) {
        if (!target.block().endsWith("rail")) return matches(target, placed);
        var props = new TreeMap<>(target.properties());
        props.remove("shape");
        return matches(new ParsedState(target.block(), props), placed);
    }

    /** Minecraft yaw that looks along a horizontal direction (south = +z = 0). */
    static float yawFor(String direction) {
        return switch (direction) {
            case "south" -> 0f;
            case "west" -> 90f;
            case "north" -> 180f;
            case "east" -> -90f;
            default -> throw new IllegalArgumentException("not_horizontal:" + direction);
        };
    }

    private static final List<String> HORIZONTAL = List.of("north", "east", "south", "west");

    static String opposite(String direction) {
        return switch (direction) {
            case "north" -> "south";
            case "south" -> "north";
            case "east" -> "west";
            case "west" -> "east";
            case "up" -> "down";
            case "down" -> "up";
            default -> throw new IllegalArgumentException("direction:" + direction);
        };
    }

    /** All four horizontal directions, the one a facing property names (and its opposite) first. */
    static List<String> yawOrder(ParsedState target) {
        var out = new ArrayList<String>();
        String facing = target.properties().get("facing");
        if (facing != null && HORIZONTAL.contains(facing)) {
            out.add(facing);
            out.add(opposite(facing));
        }
        for (String d : HORIZONTAL) if (!out.contains(d)) out.add(d);
        return out;
    }

    /**
     * The yaws to try: the four directions of {@link #yawOrder}, or for a block with a {@code rotation} in sixteenths
     * the two that make it: a sign or banner looks back at the body, a head the way the body looks.
     */
    static List<Float> yaws(ParsedState target) {
        String rotation = target.properties().get("rotation");
        if (rotation == null) return yawOrder(target).stream().map(PlacementLogic::yawFor).toList();
        float yaw = Integer.parseInt(rotation) * 22.5f;
        return List.of(yaw > 0 ? yaw - 180 : 180f, yaw > 180 ? yaw - 360 : yaw);
    }

    private static boolean halfChest(ParsedState target) {
        String type = target.properties().get("type");
        return target.block().endsWith("chest") && ("left".equals(type) || "right".equals(type));
    }

    /** What a click can make of the target now: half a double chest is a single one until its other half stands. */
    static ParsedState now(ParsedState target, String otherHalf) {
        if (!halfChest(target)) return target;
        ParsedState other = otherHalf == null ? null : parse(otherHalf);
        if (other != null && other.block().equals(target.block()) && "single".equals(other.properties().get("type"))
                && java.util.Objects.equals(other.properties().get("facing"), target.properties().get("facing"))) return target;
        var props = new TreeMap<>(target.properties());
        props.put("type", "single");
        return new ParsedState(target.block(), props);
    }

    /**
     * The items that read the sneak key: only without it scaffolding climbs its column, a hanging sign gets two chains,
     * and a chest joins the one beside it wherever it is clicked.
     */
    static boolean[] sneaks(ParsedState target) {
        boolean reads = target.block().equals("minecraft:scaffolding")
                || target.block().endsWith("_hanging_sign") && "false".equals(target.properties().get("attached"))
                || halfChest(target);
        return reads ? new boolean[] {true, false} : new boolean[] {true};
    }

    /** ScaffoldingBlockItem.updatePlacementContext walks at most this many cells sideways. */
    static final int SCAFFOLD_SIDEWAYS = 7;

    /**
     * How many cells of a horizontal scaffolding run lie beside a cell along one direction
     * ({@code scaffolding.test(k)}: the cell k steps away is scaffolding). Clicking the top of any of them,
     * not sneaking, with the heading toward the cell puts the new block into the cell: a bridge, the way a
     * player extends scaffolding sideways from on top of it.
     */
    static int scaffoldRun(java.util.function.IntPredicate scaffolding) {
        int n = 0;
        while (n < SCAFFOLD_SIDEWAYS && scaffolding.test(n + 1)) n++;
        return n;
    }

    /** Offsets (u, v) in blocks from a face centre, centre first, then the quarter points. */
    static final double[][] HIT_OFFSETS = {
            {0, 0}, {0, 0.25}, {0, -0.25}, {0.25, 0}, {-0.25, 0},
            {0.25, 0.25}, {-0.25, 0.25}, {0.25, -0.25}, {-0.25, -0.25},
            // near the top edge: scaffolding is only a slab on four posts, solid just there (last, so
            // every other block keeps the hit it had)
            {0, 0.44}, {0.25, 0.44}, {-0.25, 0.44},
            // near the other edges: a face seen past a neighbour's rim shows only a strip at
            // its far edge (a floor hole seen from beside it: run 20261102T220055011884Z)
            {0, -0.44}, {0.44, 0}, {-0.44, 0}, {0.44, 0.44}, {-0.44, 0.44}, {0.44, -0.44}, {-0.44, -0.44}};
    /**
     * As well on a block that does not fill its cell, between the corners of the side edges: the near end of a hopper's rim is all that shows of it past
     * the block over the cell.
     */
    static final double[][] RIM_OFFSETS = {{0.44, 0.25}, {-0.44, 0.25}, {0.44, -0.25}, {-0.44, -0.25}};

    /** Where on a face it is aimed at, of a block that fills its cell or not. */
    static double[][] offsets(boolean full) {
        return full ? HIT_OFFSETS : java.util.stream.Stream.of(HIT_OFFSETS, RIM_OFFSETS).flatMap(java.util.stream.Stream::of).toArray(double[][]::new);
    }

    /** Vector from a block's centre to a point on the given face: centre of the face plus (u, v). */
    static double[] facePoint(String face, double u, double v) {
        return switch (face) {
            case "up" -> new double[] {u, 0.5, v};
            case "down" -> new double[] {u, -0.5, v};
            case "north" -> new double[] {u, v, -0.5};
            case "south" -> new double[] {u, v, 0.5};
            case "east" -> new double[] {0.5, v, u};
            case "west" -> new double[] {-0.5, v, u};
            default -> throw new IllegalArgumentException("direction:" + face);
        };
    }

    /** Offset from the block centre of a face plane: the outline's extent (0..1) on the face's axis. */
    static double facePlane(boolean positive, double min, double max) {
        return (positive ? max : min) - 0.5;
    }

    /** Pitch (degrees, positive looks down) toward an offset from the eye. */
    static float pitchTo(double dx, double dy, double dz) {
        return (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
    }
}
