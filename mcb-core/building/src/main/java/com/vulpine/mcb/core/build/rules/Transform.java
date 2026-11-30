package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.world.BlockState;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Rotating and mirroring blockstates so a template can be built turned (build_plan.transform_state). */
public final class Transform {
    private static final List<String> CLOCKWISE = List.of("north", "east", "south", "west");
    private static final Set<String> SIDES = Set.copyOf(CLOCKWISE);
    private static final Map<String, Integer> RAIL_RANK = Map.of("north", 0, "south", 1, "east", 2, "west", 3);

    private Transform() {}

    /** Mirrors across X (east to west), then rotates clockwise seen from above by {@code quarterTurns}. */
    public static String state(String state, int quarterTurns, boolean mirror) {
        BlockState in = States.parse(state);
        String ident = in.name();
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : in.properties().entrySet()) {
            String key = e.getKey(), val = e.getValue();
            if (key.equals("facing")) {
                out.put(key, face(val, quarterTurns, mirror));
            } else if (key.equals("axis")) {
                boolean odd = Math.floorMod(quarterTurns, 2) == 1;
                out.put(key, odd ? (val.equals("x") ? "z" : val.equals("z") ? "x" : val) : val);
            } else if (key.equals("rotation")) {
                int r = mirror ? Math.floorMod(-Integer.parseInt(val), 16) : Integer.parseInt(val);
                out.put(key, String.valueOf(Math.floorMod(r + 4 * quarterTurns, 16)));
            } else if (SIDES.contains(key)) {
                out.put(face(key, quarterTurns, mirror), val);
            } else if (key.equals("shape") && ident.endsWith("_stairs")) {
                out.put(key, mirror ? swapStairSide(val) : val);
            } else if (key.equals("shape") && ident.contains("rail")) {
                out.put(key, railShape(val, quarterTurns, mirror));
            } else if (key.equals("hinge") && mirror) {
                out.put(key, swapLeftRight(val));
            } else if (key.equals("type") && mirror && ident.contains("chest")) {
                out.put(key, swapLeftRight(val));
            } else {
                out.put(key, val);
            }
        }
        return new BlockState(ident, out).toString();
    }

    private static String face(String d, int quarterTurns, boolean mirror) {
        if (mirror && (d.equals("east") || d.equals("west"))) d = d.equals("east") ? "west" : "east";
        int i = CLOCKWISE.indexOf(d);
        return i < 0 ? d : CLOCKWISE.get(Math.floorMod(i + quarterTurns, 4));
    }

    private static String swapLeftRight(String v) {
        return v.equals("left") ? "right" : v.equals("right") ? "left" : v;
    }

    /** inner_left/outer_right/straight: a mirror swaps the trailing side. */
    private static String swapStairSide(String shape) {
        if (shape.endsWith("left")) return shape.substring(0, shape.length() - 4) + "right";
        if (shape.endsWith("right")) return shape.substring(0, shape.length() - 5) + "left";
        return shape;
    }

    /** north_south, south_east, ascending_east: faces turn; two faces are kept in north/south/east/west order. */
    private static String railShape(String shape, int quarterTurns, boolean mirror) {
        if (shape.contains("ascending")) {
            int cut = shape.indexOf('_');
            return shape.substring(0, cut) + "_" + face(shape.substring(cut + 1), quarterTurns, mirror);
        }
        String[] words = shape.split("_");
        for (int i = 0; i < words.length; i++) words[i] = face(words[i], quarterTurns, mirror);
        Arrays.sort(words, Comparator.comparing(RAIL_RANK::get));
        return String.join("_", words);
    }
}
