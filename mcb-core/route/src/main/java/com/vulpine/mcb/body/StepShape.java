package com.vulpine.mcb.body;

import java.util.HashSet;
import java.util.List;

/**
 * The geometric shape rules for one edit step, kept apart from the permissions (allow_break, budgets, stack limits,
 * materials) so the planner and the step motor read one source of truth: a step the planner offers is a step the
 * motor does not refuse. {@link #refusal} returns the motor's refusal code, or "" when the shape is acceptable.
 *
 * <p>A downward may fall through open cells under the broken floor, down to {@code 1 + LANDING_MAX} blocks: the planner
 * plans such a fall (and prices its damage) and the motor only breaks the floor and lets the body drop.
 */
public final class StepShape {
    private StepShape() { }

    public static String refusal(String kind, int[] source, int[] target, List<int[]> breaks, List<int[]> places,
                                 List<int[]> scaffold) {
        int horizontal = Math.abs(source[0] - target[0]) + Math.abs(source[2] - target[2]);
        int rise = target[1] - source[1];
        boolean downward = kind.equals("downward"), scaffoldDrop = kind.equals("scaffold_drop");
        if (downward) {
            if (horizontal != 0 || rise > -1 || rise < -(1 + RoutePlanner.LANDING_MAX) || breaks.size() != 1
                    || !places.isEmpty() || !below(breaks.get(0), source)) return "native_downward_plan";
        } else if (kind.equals("descend")) {
            if (horizontal != 1 || rise != -1 || !places.isEmpty() || breaks.isEmpty() || breaks.size() > 4)
                return "native_descend_plan";
            for (var b : breaks)
                if (b[0] != target[0] || b[2] != target[2] || b[1] < target[1] || b[1] > target[1] + 3)
                    return "native_descend_plan";
        } else if (kind.equals("pillar")) {
            if (horizontal != 0 || rise != 1 || !breaks.isEmpty() || places.size() != 1 || !same(places.get(0), source))
                return "native_pillar_plan";
        } else if (scaffoldDrop) {
            if (!scaffoldDropShape(source, target, horizontal, rise, breaks, places, scaffold)) return "native_scaffold_drop_plan";
        } else if (!kind.equals("step") || horizontal != 1 || rise < 0 || rise > 1) {
            return "native_step_shape";
        }
        // Each cell once, inside the box a step may touch: one cell around the source column, from three below the
        // feet to three above (a scaffold drop reaches down its whole shaft). Only a downward breaks the floor.
        int minY = scaffoldDrop ? source[1] - RoutePlanner.SCAFFOLD_DROP_MAX : source[1] - 3;
        var unique = new HashSet<Long>();
        for (int i = 0; i < breaks.size() + places.size(); i++) {
            boolean place = i >= breaks.size();
            var p = place ? places.get(i - breaks.size()) : breaks.get(i);
            if (!unique.add(RoutePlanner.key(p[0], p[1], p[2])) || Math.abs(p[0] - source[0]) > 1
                    || Math.abs(p[2] - source[2]) > 1 || p[1] < minY || p[1] > source[1] + 3
                    || (!place && !downward && below(p, source))) return "native_step_protected_or_bounds";
        }
        return breaks.isEmpty() && places.isEmpty() ? "native_step_requires_edits" : "";
    }

    /**
     * Crane of {@link RoutePlanner#SCAFFOLD_DROP_CRANE} cells behind and over the source, then a contiguous shaft
     * column in the target's column ending under the source's floor: every cell scaffolding.
     */
    private static boolean scaffoldDropShape(int[] source, int[] target, int horizontal, int rise, List<int[]> breaks,
                                             List<int[]> places, List<int[]> scaffold) {
        int crane = RoutePlanner.SCAFFOLD_DROP_CRANE;
        if (horizontal != 1 || rise != -1 || !breaks.isEmpty() || places.size() < crane + 2
                || places.size() > crane + RoutePlanner.SCAFFOLD_DROP_MAX) return false;
        int dx = target[0] - source[0], dz = target[2] - source[2], bx = source[0] - dx, bz = source[2] - dz, y = source[1];
        int[][] expected = {{bx, y, bz}, {bx, y + 1, bz}, {bx, y + 2, bz}, {source[0], y + 2, source[2]},
                {target[0], y + 2, target[2]}};
        var members = new HashSet<Long>();
        for (var s : scaffold) members.add(RoutePlanner.key(s[0], s[1], s[2]));
        for (int i = 0; i < crane; i++)
            if (!same(places.get(i), expected[i]) || !members.contains(RoutePlanner.key(expected[i][0], expected[i][1], expected[i][2])))
                return false;
        int depth = places.size() - crane, floorY = y - depth;
        for (int i = 0; i < depth; i++) {
            var p = places.get(crane + i);
            if (p[0] != target[0] || p[2] != target[2] || p[1] != floorY + i || !members.contains(RoutePlanner.key(p[0], p[1], p[2])))
                return false;
        }
        return true;
    }

    private static boolean below(int[] cell, int[] source) {
        return cell[0] == source[0] && cell[1] == source[1] - 1 && cell[2] == source[2];
    }

    private static boolean same(int[] a, int[] b) {
        return a[0] == b[0] && a[1] == b[1] && a[2] == b[2];
    }
}
