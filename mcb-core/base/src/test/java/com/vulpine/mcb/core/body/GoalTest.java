package com.vulpine.mcb.core.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GoalTest {
    private static final Cell C = new Cell(10, 64, -5);

    @Test
    void nearHoldsTheCellsWithinItsRadius() {
        Goal.Near near = Goal.near(C, 2);
        assertTrue(near.contains(C));
        assertTrue(near.contains(new Cell(12, 64, -5)));
        assertTrue(near.contains(new Cell(11, 65, -4)), "sqrt 3 away");
        assertTrue(near.contains(new Cell(10, 62, -5)));
        assertFalse(near.contains(new Cell(12, 65, -5)), "sqrt 5 away");
        assertFalse(near.contains(new Cell(13, 64, -5)));
        assertFalse(near.contains(new Cell(10, 67, -5)));
    }

    @Test
    void aHeightLimitKeepsTheGroundUnderAPlatformOut() {
        Goal.Near near = Goal.near(C, 8, 1);
        assertTrue(near.contains(new Cell(16, 64, -5)));
        assertTrue(near.contains(new Cell(10, 65, -5)));
        assertFalse(near.contains(new Cell(10, 62, -5)));
    }

    @Test
    void aRadiusBelowOneIsTheCellAlone() {
        assertTrue(Goal.near(C, 0.5).contains(C));
        assertFalse(Goal.near(C, 0.5).contains(new Cell(11, 64, -5)));
        assertTrue(Goal.near(C, 0).contains(C));
    }

    @Test
    void nearRefusesNonsense() {
        assertThrows(NullPointerException.class, () -> Goal.near(null, 2));
        assertThrows(IllegalArgumentException.class, () -> Goal.near(C, -0.1));
        assertThrows(IllegalArgumentException.class, () -> Goal.near(C, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> Goal.near(C, Goal.Near.MAX_RADIUS + 0.1));
        assertThrows(IllegalArgumentException.class, () -> Goal.near(C, 2, -1));
    }

    @Test
    void reachGoalsCarryTheCallersDistance() {
        assertEquals(Goal.DEFAULT_REACH, Goal.reachToBreak(C).distance());
        assertEquals(Goal.DEFAULT_REACH, Goal.reachToPlace(C, "minecraft:stone", Set.of()).distance());
        Goal.Reach close = Goal.reachToUse(C, Set.of(new Cell(10, 64, -4))).within(2.5);
        assertEquals(new Goal.Reach(C, Goal.Purpose.USE, null, Set.of(new Cell(10, 64, -4)), 2.5), close);
        assertThrows(IllegalArgumentException.class, () -> close.within(0));
        assertThrows(IllegalArgumentException.class, () -> close.within(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> close.within(Double.POSITIVE_INFINITY));
    }

    @Test
    void oneGoalNamesEveryEqualTarget() {
        Cell d = new Cell(1, 64, 0), avoid = new Cell(2, 64, 0);
        Goal.ReachAny ores = Goal.reachToBreakAny(Set.of(C, d), Set.of(avoid));
        assertEquals(java.util.List.of(d, C), java.util.List.copyOf(ores.targets()), "in cell order");
        assertEquals(Goal.Purpose.BREAK, ores.purpose());
        assertEquals(Goal.DEFAULT_REACH, ores.distance());
        assertEquals(Goal.reachToBreak(C, Set.of(avoid)), ores.reach(C), "one target of it, as its own goal");
        assertEquals(Goal.reachToBreak(C, Set.of(avoid)).within(2.5), ores.within(2.5).reach(C));
        assertEquals(Goal.reachToUse(d), Goal.reachToUseAny(Set.of(d)).reach(d));
        assertEquals(Goal.reachToBreakAny(Set.of(d)), Goal.reachToBreakAny(Set.of(d), Set.of()));
    }

    @Test
    void aGoalOfManyTargetsIsReadOnlyAndRefusesNonsense() {
        java.util.TreeSet<Cell> cells = new java.util.TreeSet<>(Set.of(C));
        Goal.ReachAny goal = Goal.reachToUseAny(cells);
        cells.clear();
        assertEquals(Set.of(C), goal.targets());
        assertThrows(UnsupportedOperationException.class, () -> goal.targets().clear());
        assertThrows(IllegalArgumentException.class, () -> Goal.reachToBreakAny(Set.of()));
        // A place has its own state per cell: one goal per cell.
        assertThrows(IllegalArgumentException.class,
            () -> new Goal.ReachAny(new java.util.TreeSet<>(Set.of(C)), Goal.Purpose.PLACE, Set.of(), 4));
        assertThrows(IllegalArgumentException.class, () -> goal.within(0));
        assertThrows(IllegalArgumentException.class, () -> goal.reach(new Cell(0, 0, 0)));
    }
}
