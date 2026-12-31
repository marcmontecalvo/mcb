package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.world.BlockState;
import java.util.Map;

/**
 * Does a click on one face, at one height, give the requested block state? The twin of the click-dependent
 * part of vanilla getStateForPlacement, which the server's place_block runs for every visible hit point and
 * four yaws. The yaw is the server's to turn, so a property that comes from the player's facing (stairs,
 * furnaces, doors) takes any click. What the yaw cannot change is checked here: slab type and stair or
 * trapdoor half (bottom on a floor, top under a ceiling, by the half clicked on a side face), a trapdoor
 * clicked on a side face faces that direction, a pillar's axis is the clicked face's axis, a hopper faces
 * away from the clicked face. Stance choice uses it so the body does not walk to where only the wrong half
 * of a face shows (run 20261120T083111010944Z: 28 wrong_state failures, 20 of them stairs and slabs placed
 * from stances whose visible points all made the other half).
 */
public final class ClickFace {
    private static final Map<String, String> AXIS = Map.of(
        "up", "y", "down", "y", "north", "z", "south", "z", "east", "x", "west", "x");
    private static final Map<String, String> OPPOSITE = Map.of(
        "up", "down", "down", "up", "north", "south", "south", "north", "east", "west", "west", "east");
    /** A side click this close to a face's middle is a float away from either half: neither is promised. */
    private static final double MIDDLE = 1e-6;

    private ClickFace() {}

    private static String half(String face, double fracY) {
        if (face.equals("up")) return "bottom";
        if (face.equals("down")) return "top";
        if (Math.abs(fracY - 0.5) < MIDDLE) return null;
        return fracY > 0.5 ? "top" : "bottom";
    }

    /**
     * Can a click on {@code face} (the clicked block's face toward the target: "up" for the floor under it) at
     * height {@code fracY} (hit y minus target y) give {@code state}, the server turning the yaw as it needs?
     * A null or empty state, or one no click decides, gives true.
     */
    public static boolean gives(String state, String face, double fracY) {
        if (state == null || state.isEmpty()) return true;
        String faceAxis = AXIS.get(face);
        if (faceAxis == null) throw new IllegalArgumentException("unknown face: " + face);
        BlockState s = States.parse(state);
        String name = s.name().substring(s.name().indexOf(':') + 1);
        if (name.endsWith("_slab")) {
            String kind = s.property("type");
            if (("top".equals(kind) || "bottom".equals(kind)) && !kind.equals(half(face, fracY))) return false;
        } else if (name.endsWith("_stairs") || name.endsWith("_trapdoor")) {
            String half = s.property("half");
            if (("top".equals(half) || "bottom".equals(half)) && !half.equals(half(face, fracY))) return false;
            if (name.endsWith("_trapdoor") && !faceAxis.equals("y") && !face.equals(s.property("facing"))) return false;
        } else if (name.equals("hopper")) {
            String facing = s.property("facing");
            String made = faceAxis.equals("y") ? "down" : OPPOSITE.get(face);
            if (facing != null && !facing.equals(made)) return false;
        } else if (name.endsWith("shulker_box") || name.equals("end_rod") || name.endsWith("lightning_rod")) {
            String facing = s.property("facing"); // it points away from the block it is clicked on
            if (facing != null && !facing.equals(face)) return false;
        }
        String axis = s.property("axis");
        return !("x".equals(axis) || "y".equals(axis) || "z".equals(axis)) || faceAxis.equals(axis);
    }
}
