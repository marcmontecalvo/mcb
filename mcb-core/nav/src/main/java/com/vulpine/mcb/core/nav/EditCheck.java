package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Did a finished step really change the world the way the plan said? Reads live facts, never waits. */
final class EditCheck {
    static final String BEYOND_PLAN = "edit_beyond_plan";
    static final String NOT_CONFIRMED = "edit_not_confirmed";
    private static final String SCAFFOLDING = "minecraft:scaffolding";

    private EditCheck() { }

    /** "" when the world matches the plan, else the reason code. */
    static String confirm(RoutePlanner.Edit planned, MotorStatus status, RouteGeometry.Reader facts) {
        Set<Cell> breaks = cells(planned.breaks()), places = cells(planned.places());
        // The motor may only touch what the plan named: anything else is a motor bug to surface,
        // not an edit to forgive.
        if (!breaks.containsAll(status.broken()) || !places.containsAll(status.placed())) return BEYOND_PLAN;
        for (Cell c : breaks) if (!openNow(facts, c)) return NOT_CONFIRMED;
        for (Cell c : places) if (!solid(facts, c) && !scaffolding(facts, c)) return NOT_CONFIRMED;
        return "";
    }

    private static Set<Cell> cells(List<int[]> raw) {
        Set<Cell> cells = new HashSet<>();
        for (int[] c : raw) cells.add(new Cell(c[0], c[1], c[2]));
        return cells;
    }

    /** Known and free of collision boxes; an unloaded cell proves nothing. */
    private static boolean openNow(RouteGeometry.Reader facts, Cell c) {
        Map<String, Object> f = facts.cell(c.x(), c.y(), c.z());
        return f != null && f.get("collision_boxes") instanceof List<?> boxes && boxes.isEmpty();
    }

    /** Known, with a collision box. */
    private static boolean solid(RouteGeometry.Reader facts, Cell c) {
        Map<String, Object> f = facts.cell(c.x(), c.y(), c.z());
        return f != null && f.get("collision_boxes") instanceof List<?> boxes && !boxes.isEmpty();
    }

    private static boolean scaffolding(RouteGeometry.Reader facts, Cell c) {
        Map<String, Object> f = facts.cell(c.x(), c.y(), c.z());
        return f != null && SCAFFOLDING.equals(f.get("block"));
    }
}
