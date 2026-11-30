package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The geometric step shapes StepMotor accepts, with the one change: a downward may fall through open cells. */
class StepShapeTest {
    private static final List<int[]> NONE = List.of();
    private static final int[] SOURCE = {0, 70, 0};

    private static int[] p(int x, int y, int z) {
        return new int[]{x, y, z};
    }

    private static List<int[]> list(int[]... cells) {
        return List.of(cells);
    }

    @Test
    void downwardBreaksTheFloorAndMayFallThroughOpenCellsBelow() {
        assertEquals("", StepShape.refusal("downward", SOURCE, p(0, 69, 0), list(p(0, 69, 0)), NONE, NONE));
        assertEquals("", StepShape.refusal("downward", SOURCE, p(0, 67, 0), list(p(0, 69, 0)), NONE, NONE));
        assertEquals("", StepShape.refusal("downward", SOURCE, p(0, 70 - 1 - RoutePlanner.LANDING_MAX, 0),
                list(p(0, 69, 0)), NONE, NONE));
        assertEquals("native_downward_plan", StepShape.refusal("downward", SOURCE,
                p(0, 70 - 2 - RoutePlanner.LANDING_MAX, 0), list(p(0, 69, 0)), NONE, NONE));
        assertEquals("native_downward_plan", StepShape.refusal("downward", SOURCE, p(0, 70, 0), list(p(0, 69, 0)), NONE, NONE));
        assertEquals("native_downward_plan", StepShape.refusal("downward", SOURCE, p(1, 69, 0), list(p(0, 69, 0)), NONE, NONE));
        assertEquals("native_downward_plan", StepShape.refusal("downward", SOURCE, p(0, 68, 0), list(p(0, 68, 0)), NONE, NONE));
        assertEquals("native_downward_plan", StepShape.refusal("downward", SOURCE, p(0, 68, 0), NONE, NONE, NONE));
        assertEquals("native_downward_plan", StepShape.refusal("downward", SOURCE, p(0, 68, 0), list(p(0, 69, 0)),
                list(p(0, 69, 0)), NONE));
    }

    @Test
    void descendClearsOnlyTheTargetColumnOneLower() {
        var target = p(1, 69, 0);
        assertEquals("", StepShape.refusal("descend", SOURCE, target, list(p(1, 69, 0), p(1, 71, 0), p(1, 72, 0)), NONE, NONE));
        assertEquals("native_descend_plan", StepShape.refusal("descend", SOURCE, target, list(p(1, 73, 0)), NONE, NONE));
        assertEquals("native_descend_plan", StepShape.refusal("descend", SOURCE, target, list(p(0, 69, 0)), NONE, NONE));
        assertEquals("native_descend_plan", StepShape.refusal("descend", SOURCE, p(1, 68, 0), list(p(1, 68, 0)), NONE, NONE));
        assertEquals("native_descend_plan", StepShape.refusal("descend", SOURCE, target, NONE, NONE, NONE));
        assertEquals("native_descend_plan", StepShape.refusal("descend", SOURCE, target, list(p(1, 69, 0)),
                list(p(1, 68, 0)), NONE));
    }

    @Test
    void pillarPlacesOneBlockAtTheSourceAndRisesOne() {
        assertEquals("", StepShape.refusal("pillar", SOURCE, p(0, 71, 0), NONE, list(SOURCE), NONE));
        assertEquals("native_pillar_plan", StepShape.refusal("pillar", SOURCE, p(0, 72, 0), NONE, list(SOURCE), NONE));
        assertEquals("native_pillar_plan", StepShape.refusal("pillar", SOURCE, p(0, 71, 0), NONE, list(p(0, 69, 0)), NONE));
        assertEquals("native_pillar_plan", StepShape.refusal("pillar", SOURCE, p(0, 71, 0), list(p(0, 72, 0)), list(SOURCE), NONE));
        assertEquals("native_pillar_plan", StepShape.refusal("pillar", SOURCE, p(1, 71, 0), NONE, list(SOURCE), NONE));
    }

    @Test
    void scaffoldDropNeedsTheCraneThenTheShaftAllInScaffolding() {
        int crane = RoutePlanner.SCAFFOLD_DROP_CRANE;
        var target = p(1, 69, 0);
        var places = new ArrayList<int[]>();
        places.addAll(List.of(p(-1, 70, 0), p(-1, 71, 0), p(-1, 72, 0), p(0, 72, 0), p(1, 72, 0)));
        places.add(p(1, 68, 0));
        places.add(p(1, 69, 0));
        var scaffold = new ArrayList<int[]>();
        for (var cell : places) scaffold.add(new int[]{cell[0], cell[1], cell[2], 0});
        assertEquals(crane + 2, places.size());
        assertEquals("", StepShape.refusal("scaffold_drop", SOURCE, target, NONE, places, scaffold));
        assertEquals("native_scaffold_drop_plan", StepShape.refusal("scaffold_drop", SOURCE, target, NONE,
                places.subList(0, crane + 1), scaffold));
        assertEquals("native_scaffold_drop_plan", StepShape.refusal("scaffold_drop", SOURCE, target, NONE, places,
                scaffold.subList(1, scaffold.size())));
        var moved = new ArrayList<>(places);
        moved.set(0, p(-1, 70, 1));
        assertEquals("native_scaffold_drop_plan", StepShape.refusal("scaffold_drop", SOURCE, target, NONE, moved, scaffold));
        assertEquals("native_scaffold_drop_plan", StepShape.refusal("scaffold_drop", SOURCE, target, list(p(0, 69, 0)),
                places, scaffold));
    }

    @Test
    void stepIsOneBlockSidewaysLevelOrUpWithEditsInsideTheBounds() {
        assertEquals("", StepShape.refusal("step", SOURCE, p(1, 70, 0), list(p(1, 70, 0), p(1, 71, 0)), NONE, NONE));
        assertEquals("", StepShape.refusal("step", SOURCE, p(1, 71, 0), list(p(1, 71, 0)), list(p(1, 70, 0)), NONE));
        assertEquals("native_step_shape", StepShape.refusal("step", SOURCE, p(1, 69, 0), list(p(1, 69, 0)), NONE, NONE));
        assertEquals("native_step_shape", StepShape.refusal("step", SOURCE, p(2, 70, 0), list(p(1, 70, 0)), NONE, NONE));
        assertEquals("native_step_shape", StepShape.refusal("mystery", SOURCE, p(1, 70, 0), list(p(1, 70, 0)), NONE, NONE));
        assertEquals("native_step_protected_or_bounds", StepShape.refusal("step", SOURCE, p(1, 70, 0),
                list(p(1, 74, 0)), NONE, NONE));
        assertEquals("native_step_protected_or_bounds", StepShape.refusal("step", SOURCE, p(1, 70, 0),
                list(p(3, 70, 0)), NONE, NONE));
        assertEquals("native_step_protected_or_bounds", StepShape.refusal("step", SOURCE, p(1, 70, 0),
                list(p(0, 69, 0)), NONE, NONE));
        assertEquals("native_step_protected_or_bounds", StepShape.refusal("step", SOURCE, p(1, 70, 0),
                list(p(1, 70, 0)), list(p(1, 70, 0)), NONE));
        assertEquals("native_step_protected_or_bounds", StepShape.refusal("step", SOURCE, p(1, 70, 0),
                NONE, list(p(1, 66, 0)), NONE));
        assertEquals("native_step_requires_edits", StepShape.refusal("step", SOURCE, p(1, 70, 0), NONE, NONE, NONE));
    }
}
