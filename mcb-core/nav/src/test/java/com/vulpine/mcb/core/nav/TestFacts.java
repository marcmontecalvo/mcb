package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns canonical blockstates into the sensor facts the route code reads (block, fluid,
 * collision_boxes, properties), so tests build worlds from plain blockstates. Only the shapes
 * the nav tests meet are modelled; anything else is a full cube.
 */
final class TestFacts {
    private static final double T = 3 / 16.0;

    private TestFacts() { }

    static RouteGeometry.Reader of(WorldView world) {
        return (x, y, z) -> facts(world.state(new Cell(x, y, z)));
    }

    static Map<String, Object> facts(String state) {
        if (state == null) return null;
        BlockState s = BlockState.parse(state);
        String block = s.name();
        String fluid = "minecraft:empty";
        List<List<Double>> boxes;
        if (block.equals("minecraft:water")) {
            fluid = "0".equals(s.properties().getOrDefault("level", "0")) ? "minecraft:water" : "minecraft:flowing_water";
            boxes = List.of();
        } else if (block.equals("minecraft:lava")) {
            fluid = "minecraft:lava";
            boxes = List.of();
        } else {
            boxes = boxes(s);
            if ("true".equals(s.property("waterlogged"))) fluid = "minecraft:water";
        }
        Map<String, Object> out = new HashMap<>();
        out.put("block", block);
        out.put("fluid", fluid);
        out.put("collision_boxes", boxes);
        out.put("properties", Map.copyOf(s.properties()));
        return out;
    }

    private static List<List<Double>> boxes(BlockState s) {
        String n = s.name();
        if (BlockState.isAir(s.toString()) || n.equals("minecraft:scaffolding") || n.equals("minecraft:torch")
            || n.equals("minecraft:short_grass") || n.endsWith("_flower") || n.equals("minecraft:poppy")
            || n.equals("minecraft:dandelion") || n.equals("minecraft:fern") || n.equals("minecraft:vine")) {
            return List.of();
        }
        if (n.endsWith("_slab")) return slab(s.properties().getOrDefault("type", "bottom"));
        if (n.endsWith("_stairs")) return stairs(s);
        if (n.endsWith("_carpet")) return List.of(box(0, 0, 0, 1, 1 / 16.0, 1));
        if (n.equals("minecraft:lily_pad")) return List.of(box(1 / 16.0, 0, 1 / 16.0, 15 / 16.0, 3 / 32.0, 15 / 16.0));
        if (n.equals("minecraft:ladder")) return List.of(wall(s.properties().getOrDefault("facing", "north")));
        if (n.equals("minecraft:hopper")) { // a bowl 11/16 up in a rim two wide
            return List.of(box(0, 10 / 16.0, 0, 1, 11 / 16.0, 1), box(0, 11 / 16.0, 0, 2 / 16.0, 1, 1), box(14 / 16.0, 11 / 16.0, 0, 1, 1, 1),
                box(2 / 16.0, 11 / 16.0, 0, 14 / 16.0, 1, 2 / 16.0), box(2 / 16.0, 11 / 16.0, 14 / 16.0, 14 / 16.0, 1, 1));
        }
        if (n.endsWith("_chain") && "z".equals(s.property("axis"))) return List.of(box(6.5 / 16, 6.5 / 16, 0, 9.5 / 16, 9.5 / 16, 1));
        if (n.endsWith("_wall") && "false".equals(s.property("up"))) return List.of(box(5 / 16.0, 0, 0, 11 / 16.0, 1.5, 1)); // it runs north and south
        if (n.endsWith("_wall")) return List.of(box(.25, 0, .25, .75, 1.5, .75)); // its post
        if (n.endsWith("_door")) {
            return "true".equals(s.property("open")) ? List.of() : List.of(wall(s.properties().getOrDefault("facing", "north")));
        }
        return List.of(box(0, 0, 0, 1, 1, 1));
    }

    private static List<List<Double>> slab(String type) {
        return switch (type) {
            case "top" -> List.of(box(0, .5, 0, 1, 1, 1));
            case "double" -> List.of(box(0, 0, 0, 1, 1, 1));
            default -> List.of(box(0, 0, 0, 1, .5, 1));
        };
    }

    /** The slab half plus the back half (the side the stairs face) on the other level. */
    private static List<List<Double>> stairs(BlockState s) {
        boolean top = "top".equals(s.property("half"));
        double lo = top ? 0 : .5, hi = top ? .5 : 1;
        List<Double> back = switch (s.properties().getOrDefault("facing", "north")) {
            case "east" -> box(.5, lo, 0, 1, hi, 1);
            case "west" -> box(0, lo, 0, .5, hi, 1);
            case "south" -> box(0, lo, .5, 1, hi, 1);
            default -> box(0, lo, 0, 1, hi, .5);
        };
        return List.of(top ? box(0, .5, 0, 1, 1, 1) : box(0, 0, 0, 1, .5, 1), back);
    }

    /** A 3/16 slab against the wall the ladder hangs on / the side a closed door sits on. */
    private static List<Double> wall(String facing) {
        return switch (facing) {
            case "east" -> box(0, 0, 0, T, 1, 1);
            case "south" -> box(0, 0, 0, 1, 1, T);
            case "west" -> box(1 - T, 0, 0, 1, 1, 1);
            default -> box(0, 0, 1 - T, 1, 1, 1);
        };
    }

    private static List<Double> box(double x0, double y0, double z0, double x1, double y1, double z1) {
        return List.of(x0, y0, z0, x1, y1, z1);
    }
}
