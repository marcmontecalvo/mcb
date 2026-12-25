package com.vulpine.mcb.body;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What a hand opens on the way: wooden (and copper) doors, fence gates and trapdoors. Iron ones need redstone. The
 * planner, the motors and the body read one rule, so the route the planner draws through such a cell is one the body
 * opens and walks, never one it breaks.
 */
public final class HandOpened {
    private static final double T = 3 / 16.0;

    /** In a cell's facts: a trapdoor that carries the ladder under it on while it is open. */
    private static final String RUNG = "rung";

    private HandOpened() { }

    /**
     * The cell of a trapdoor over a ladder that faces the same way: one more rung for a body that opens it on its way up
     * or down, and a floor for one that only crosses it, so it keeps its shape.
     */
    public static Map<String, Object> rung(Map<String, Object> facts) {
        Map<String, Object> out = new HashMap<>(facts);
        out.put(RUNG, true);
        return out;
    }

    static boolean isRung(Map<String, Object> facts) {
        return Boolean.TRUE.equals(facts.get(RUNG));
    }

    public static boolean opensByHand(String block) {
        if (block == null || block.equals("minecraft:iron_door") || block.equals("minecraft:iron_trapdoor")) return false;
        return block.endsWith("_door") || block.endsWith("_fence_gate") || block.endsWith("_trapdoor");
    }

    public static boolean trapdoor(String block) {
        return block != null && block.endsWith("_trapdoor");
    }

    /**
     * The cell as it reads once the body has opened what is in the way. A door or gate reads empty; a trapdoor reads as
     * its open slab on the wall it hangs on, when it is one the body must open: a closed one at the top of its cell.
     * A hatch at the bottom of its cell is a floor a body walks over shut, and keeps its shape.
     */
    public static Map<String, Object> opened(Map<String, Object> facts) {
        if (facts == null || !(facts.get("block") instanceof String block) || !opensByHand(block)) return facts;
        if (!trapdoor(block)) {
            if (List.of().equals(facts.get("collision_boxes"))) return facts;
            Map<String, Object> open = new HashMap<>(facts);
            open.put("collision_boxes", List.of());
            return open;
        }
        if (!(facts.get("properties") instanceof Map<?, ?> p) || "true".equals(p.get("open")) || !"top".equals(p.get("half"))) return facts;
        Map<String, Object> open = new HashMap<>(facts);
        open.put("collision_boxes", List.of(slab(String.valueOf(p.get("facing")))));
        return open;
    }

    /** The slab an open trapdoor leaves: on the side opposite its facing, as a door of that facing sits. */
    private static List<Double> slab(String facing) {
        return switch (facing) {
            case "east" -> List.of(0.0, 0.0, 0.0, T, 1.0, 1.0);
            case "south" -> List.of(0.0, 0.0, 0.0, 1.0, 1.0, T);
            case "west" -> List.of(1 - T, 0.0, 0.0, 1.0, 1.0, 1.0);
            default -> List.of(0.0, 0.0, 1 - T, 1.0, 1.0, 1.0);
        };
    }

    /** A body standing by a cell opens it when it is closed and by hand and the walk's owner does not keep it shut. */
    public static boolean wantsOpening(String block, boolean open, boolean keptShut) {
        return !open && !keptShut && opensByHand(block);
    }

    /** How far off a door the body opened but never walked through is shut: it went another way. */
    public static final double PASSED_BY = 2.5;

    /** What becomes of a door the body opened, as a player shuts it behind them. */
    public enum Behind {
        /** It is shut or gone already: nothing to do, and no longer the body's. */
        FORGET,
        /** The body is in the doorway: it stays open, and the body has been through it. */
        IN_DOORWAY,
        /** Not yet walked through and the body is still by it: it stays open. */
        WAIT,
        /** The body is through and out, or went by without using it: shut it. */
        CLOSE
    }

    /**
     * @param open the door is open now
     * @param inDoorway the body overlaps the doorway (both halves of a door)
     * @param walkedThrough the body has been in the doorway since it opened the door
     * @param distance from the body to the door's bottom centre
     */
    public static Behind behind(boolean open, boolean inDoorway, boolean walkedThrough, double distance) {
        if (!open) return Behind.FORGET;
        if (inDoorway) return Behind.IN_DOORWAY;
        return !walkedThrough && distance <= PASSED_BY ? Behind.WAIT : Behind.CLOSE;
    }
}
