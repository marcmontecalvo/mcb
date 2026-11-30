package com.vulpine.mcb.core.reach;

import static com.vulpine.mcb.core.reach.Box3.px;

import com.vulpine.mcb.core.world.BlockState;
import java.util.ArrayList;
import java.util.List;

/** Blocks whose shape is a post plus arms toward connected neighbours, and the stairs' octants. */
final class ConnectedShapes {
    private static final String[] SIDES = {"north", "east", "south", "west"};

    private ConnectedShapes() {}

    /** The shape of a fence, gate, wall, pane, bars or stairs block, or null when {@code id} is none. */
    static Shape of(String id, BlockState s) {
        if (id.endsWith("_fence_gate")) return gate(s);
        if (id.endsWith("_fence")) return arms(s, 2, 2, 24, 16);
        if (id.endsWith("_wall")) return wall(s);
        if (id.endsWith("_pane") || id.endsWith("bars")) return arms(s, 1, 1, 16, 16);
        if (id.endsWith("_stairs")) return stairs(s);
        return null;
    }

    /**
     * Vanilla CrossCollisionBlock: a post {@code node} sixteenths either side of the middle and,
     * per connected side, an arm {@code ext} either side running out to the cell edge. Fences
     * collide 24/16 high so nothing hops them; outlines stay 16/16.
     */
    private static Shape arms(BlockState s, double node, double ext, double collisionTop, double outlineTop) {
        return new Shape(crossBoxes(s, node, ext, collisionTop), crossBoxes(s, node, ext, outlineTop));
    }

    private static List<Box3> crossBoxes(BlockState s, double node, double ext, double top) {
        var out = new ArrayList<Box3>();
        out.add(px(8 - node, 0, 8 - node, 8 + node, top, 8 + node));
        double lo = 8 - ext, hi = 8 + ext;
        if (flag(s, "north")) out.add(px(lo, 0, 0, hi, top, hi));
        if (flag(s, "east")) out.add(px(lo, 0, lo, 16, top, hi));
        if (flag(s, "south")) out.add(px(lo, 0, lo, hi, top, 16));
        if (flag(s, "west")) out.add(px(0, 0, lo, hi, top, hi));
        return out;
    }

    private static Shape gate(BlockState s) {
        String facing = s.property("facing");
        boolean alongX = "north".equals(facing) || "south".equals(facing) || facing == null;
        // an in-wall gate sits 3/16 lower; the collision ignores that (vanilla keeps it full height)
        double outlineTop = flag(s, "in_wall") ? 13 : 16;
        Box3 outline = alongX ? px(0, 0, 6, 16, outlineTop, 10) : px(6, 0, 0, 10, outlineTop, 16);
        if (flag(s, "open")) return Shape.ghost(outline);
        return new Shape(List.of(alongX ? px(0, 0, 6, 16, 24, 10) : px(6, 0, 0, 10, 24, 16)), List.of(outline));
    }

    private static Shape wall(BlockState s) {
        return new Shape(wallBoxes(s, true), wallBoxes(s, false));
    }

    private static List<Box3> wallBoxes(BlockState s, boolean collision) {
        var out = new ArrayList<Box3>();
        double postTop = collision ? 24 : 16;
        if (!"false".equals(s.property("up"))) out.add(px(4, 0, 4, 12, postTop, 12));
        for (String side : SIDES) {
            String kind = s.property(side);
            if (kind == null || kind.equals("none")) continue;
            double top = collision ? 24 : kind.equals("low") ? 14 : 16;
            out.add(switch (side) {
                case "north" -> px(5, 0, 0, 11, top, 11);
                case "east" -> px(5, 0, 5, 16, top, 11);
                case "south" -> px(5, 0, 5, 11, top, 16);
                default -> px(0, 0, 5, 11, top, 11);
            });
        }
        return out;
    }

    /** StairBlock: a half slab plus the octants of the raised half, written for north and turned to the facing. */
    private static Shape stairs(BlockState s) {
        var high = List.of(px(0, 8, 0, 16, 16, 8));
        var base = px(0, 0, 0, 16, 8, 16);
        List<Box3> raised = switch (String.valueOf(s.property("shape"))) {
            case "outer_left" -> List.of(px(0, 8, 0, 8, 16, 8));
            case "outer_right" -> List.of(px(8, 8, 0, 16, 16, 8));
            case "inner_left" -> List.of(high.get(0), px(0, 8, 8, 8, 16, 16));
            case "inner_right" -> List.of(high.get(0), px(8, 8, 8, 16, 16, 16));
            default -> high;
        };
        var boxes = new ArrayList<Box3>();
        boxes.add(base);
        boxes.addAll(raised);
        // the top half is the same stair upside down
        List<Box3> placed = Boxes.rotate("top".equals(s.property("half")) ? Boxes.flipY(boxes) : boxes, Boxes.turns(s.property("facing")));
        return Shape.solid(placed);
    }

    private static boolean flag(BlockState s, String key) {
        return "true".equals(s.property(key));
    }
}
