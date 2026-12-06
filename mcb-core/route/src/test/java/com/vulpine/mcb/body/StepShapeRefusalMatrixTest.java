package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Every precondition of dig-down (downward), descend and pillar, one at a time: each move is refused when exactly that
 * one thing is missing or wrong, and accepted when nothing is. Complements {@link StepShapeTest}.
 */
class StepShapeRefusalMatrixTest {
    private static final List<int[]> NONE = List.of();
    private static final int[] SOURCE = {0, 70, 0};

    private static int[] p(int x, int y, int z) {
        return new int[]{x, y, z};
    }

    private static List<int[]> list(int[]... cells) {
        return List.of(cells);
    }

    // --- dig-down ("downward") ---

    private static String down(int[] target, List<int[]> breaks, List<int[]> places) {
        return StepShape.refusal("downward", SOURCE, target, breaks, places, NONE);
    }

    @Test
    void digDownIsAcceptedWithExactlyTheFloorBrokenAndNothingPlaced() {
        assertEquals("", down(p(0, 69, 0), list(p(0, 69, 0)), NONE));
    }

    @Test
    void digDownIsRefusedWhenTheTargetIsNotBelow() {
        assertEquals("native_downward_plan", down(p(0, 70, 0), list(p(0, 69, 0)), NONE), "level");
        assertEquals("native_downward_plan", down(p(0, 71, 0), list(p(0, 69, 0)), NONE), "above");
    }

    @Test
    void digDownIsRefusedWhenTheTargetIsNotInTheSameColumn() {
        assertEquals("native_downward_plan", down(p(0, 69, 1), list(p(0, 69, 0)), NONE), "z");
        assertEquals("native_downward_plan", down(p(1, 69, 1), list(p(0, 69, 0)), NONE), "diagonal");
    }

    @Test
    void digDownIsRefusedWhenTheFallThroughTheHoleIsPastTheLandingLimit() {
        int tooFar = 70 - 2 - RoutePlanner.LANDING_MAX;
        assertEquals("native_downward_plan", down(p(0, tooFar, 0), list(p(0, 69, 0)), NONE));
    }

    @Test
    void digDownIsRefusedWithNoBreakTwoBreaksOrABreakThatIsNotTheFloorUnderTheFeet() {
        assertEquals("native_downward_plan", down(p(0, 69, 0), NONE, NONE), "no break");
        assertEquals("native_downward_plan", down(p(0, 68, 0), list(p(0, 69, 0), p(0, 68, 0)), NONE), "two breaks");
        assertEquals("native_downward_plan", down(p(0, 69, 0), list(p(0, 68, 0)), NONE), "two below the feet");
        assertEquals("native_downward_plan", down(p(0, 69, 0), list(p(1, 69, 0)), NONE), "beside the floor");
        assertEquals("native_downward_plan", down(p(0, 69, 0), list(p(0, 70, 0)), NONE), "the feet cell");
    }

    @Test
    void digDownIsRefusedWhenItAlsoPlacesABlock() {
        assertEquals("native_downward_plan", down(p(0, 69, 0), list(p(0, 69, 0)), list(p(0, 70, 0))));
    }

    // --- descend ---

    private static String descend(int[] target, List<int[]> breaks, List<int[]> places) {
        return StepShape.refusal("descend", SOURCE, target, breaks, places, NONE);
    }

    @Test
    void descendIsAcceptedFromOneToFourCellsOfTheTargetColumn() {
        var target = p(0, 69, 1);
        assertEquals("", descend(target, list(p(0, 69, 1)), NONE));
        assertEquals("", descend(target, list(p(0, 69, 1), p(0, 70, 1), p(0, 71, 1), p(0, 72, 1)), NONE));
    }

    @Test
    void descendIsRefusedUnlessTheTargetIsOneBesideAndOneLower() {
        var cut = list(p(0, 69, 1));
        assertEquals("native_descend_plan", descend(p(0, 70, 1), list(p(0, 70, 1)), NONE), "level");
        assertEquals("native_descend_plan", descend(p(0, 68, 1), list(p(0, 68, 1)), NONE), "two lower");
        assertEquals("native_descend_plan", descend(p(0, 69, 0), list(p(0, 69, 0)), NONE), "same column");
        assertEquals("native_descend_plan", descend(p(0, 69, 2), list(p(0, 69, 2)), NONE), "two beside");
        assertEquals("native_descend_plan", descend(p(1, 69, 1), cut, NONE), "diagonal");
    }

    @Test
    void descendIsRefusedWithNoBreaksOrMoreThanFour() {
        var target = p(0, 69, 1);
        assertEquals("native_descend_plan", descend(target, NONE, NONE));
        assertEquals("native_descend_plan", descend(target,
                list(p(0, 69, 1), p(0, 70, 1), p(0, 71, 1), p(0, 72, 1), p(0, 73, 1)), NONE));
    }

    @Test
    void descendIsRefusedWhenABreakIsOutsideTheTargetColumnOrTheHeightsAboveTheFloor() {
        var target = p(0, 69, 1);
        assertEquals("native_descend_plan", descend(target, list(p(0, 69, 1), p(0, 70, 0)), NONE), "source column");
        assertEquals("native_descend_plan", descend(target, list(p(1, 69, 1)), NONE), "next column");
        assertEquals("native_descend_plan", descend(target, list(p(0, 68, 1)), NONE), "below the target");
        assertEquals("native_descend_plan", descend(target, list(p(0, 73, 1)), NONE), "above the head room");
    }

    @Test
    void descendIsRefusedWhenItPlacesABlock() {
        assertEquals("native_descend_plan", descend(p(0, 69, 1), list(p(0, 69, 1)), list(p(0, 69, 0))));
    }

    // --- pillar ---

    private static String pillar(int[] target, List<int[]> breaks, List<int[]> places) {
        return StepShape.refusal("pillar", SOURCE, target, breaks, places, NONE);
    }

    @Test
    void pillarIsAcceptedWithOneBlockPlacedUnderTheFeetAndOneRise() {
        assertEquals("", pillar(p(0, 71, 0), NONE, list(SOURCE)));
    }

    @Test
    void pillarIsRefusedUnlessItRisesExactlyOneInTheSameColumn() {
        var place = list(SOURCE);
        assertEquals("native_pillar_plan", pillar(p(0, 70, 0), NONE, place), "level");
        assertEquals("native_pillar_plan", pillar(p(0, 69, 0), NONE, place), "down");
        assertEquals("native_pillar_plan", pillar(p(0, 72, 0), NONE, place), "two up");
        assertEquals("native_pillar_plan", pillar(p(1, 71, 0), NONE, place), "beside");
        assertEquals("native_pillar_plan", pillar(p(0, 71, 1), NONE, place), "beside on z");
    }

    @Test
    void pillarIsRefusedWithNoPlaceTwoPlacesOrAPlaceThatIsNotTheSourceCell() {
        var target = p(0, 71, 0);
        assertEquals("native_pillar_plan", pillar(target, NONE, NONE), "no place");
        assertEquals("native_pillar_plan", pillar(target, NONE, list(SOURCE, p(0, 71, 0))), "two places");
        assertEquals("native_pillar_plan", pillar(target, NONE, list(p(0, 69, 0))), "under the source");
        assertEquals("native_pillar_plan", pillar(target, NONE, list(p(1, 70, 0))), "beside the source");
    }

    @Test
    void pillarIsRefusedWhenItBreaksAnything() {
        assertEquals("native_pillar_plan", pillar(p(0, 71, 0), list(p(0, 72, 0)), list(SOURCE)));
    }
}
