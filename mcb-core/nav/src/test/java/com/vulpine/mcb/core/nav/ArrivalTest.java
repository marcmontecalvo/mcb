package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.CutRule;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.reach.Stand;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class ArrivalTest {
    private final MemoryWorld world = new MemoryWorld().fill(new Box(new Cell(-3, 61, -3), new Cell(5, 63, 5)), "minecraft:stone");
    private final RouteGeometry g = new RouteGeometry(TestFacts.of(world));

    private static Pose pose(double x, double y, double z, boolean ground) {
        return new Pose(x, y, z, 0f, 0f, ground);
    }

    private static Goal.StandOn goal(Cell... cells) {
        return (Goal.StandOn) Goal.standOn(cells);
    }

    private boolean stands(Goal.StandOn goal, Pose pose, Condition body) {
        return Arrival.stands(goal.cells()::contains, pose, body, g);
    }

    @Test
    void anyGroundInsideANearGoalsRegionArrives() {
        Goal.Near near = Goal.near(new Cell(1, 66, 1), 3);
        assertTrue(Arrival.stands(near::contains, pose(2.5, 64, 1.5, true), Condition.STILL, g));
        assertFalse(Arrival.stands(near::contains, pose(2.5, 64, 1.5, false), Condition.STILL, g), "in the air over it");
        assertFalse(Arrival.stands(near::contains, pose(5.5, 64, 1.5, true), Condition.STILL, g), "outside the radius");
        Goal.Near level = Goal.near(new Cell(1, 66, 1), 3, 0);
        assertFalse(Arrival.stands(level::contains, pose(2.5, 64, 1.5, true), Condition.STILL, g), "outside the height");
    }

    @Test
    void standingInAGoalCellOnGroundArrives() {
        assertTrue(stands(goal(new Cell(1, 64, 1)), pose(1.5, 64, 1.5, true), Condition.STILL));
    }

    @Test
    void aNeighbouringCellIsNotArrival() {
        assertFalse(stands(goal(new Cell(1, 64, 1)), pose(2.5, 64, 1.5, true), Condition.STILL));
        assertFalse(stands(goal(new Cell(1, 64, 1)), pose(1.5, 65, 1.5, true), Condition.STILL));
    }

    @Test
    void anyCellOfTheGoalSetCounts() {
        assertTrue(stands(goal(new Cell(0, 64, 0), new Cell(1, 64, 1)), pose(1.5, 64, 1.5, true), Condition.STILL));
    }

    @Test
    void feetAHairBelowTheCellLineStillCountAsThatCell() {
        // A body resting on a slab or after a landing sits a few thousandths off the block line.
        assertTrue(stands(goal(new Cell(1, 64, 1)), pose(1.5, 63.9995, 1.5, true), Condition.STILL));
    }

    @Test
    void airborneIsNotArrival() {
        assertFalse(stands(goal(new Cell(1, 64, 1)), pose(1.5, 64, 1.5, false), Condition.STILL));
    }

    @Test
    void floatingOnTheSurfaceArrivesButHeadUnderWaterDoesNot() {
        world.set(new Cell(1, 62, 1), "minecraft:water").set(new Cell(1, 63, 1), "minecraft:water");
        Goal.StandOn pond = goal(new Cell(1, 63, 1));
        Pose floating = pose(1.5, 63.3, 1.5, false);
        assertTrue(stands(pond, floating, FakeBody.WET));
        assertFalse(stands(pond, floating, FakeBody.UNDER));
        assertFalse(stands(pond, floating, Condition.STILL));
    }

    @Test
    void floatingOverDeepWaterWithNoStillWaterBelowIsNotASurfaceStance() {
        world.set(new Cell(1, 63, 1), "minecraft:water[level=2]");
        assertFalse(stands(goal(new Cell(1, 63, 1)), pose(1.5, 63.3, 1.5, false),
            FakeBody.WET));
    }

    @Test
    void wadingOnTheBedOfShallowWaterArrives() {
        // Battery wading 20261130T124630118993Z: feet in the goal's water cell, bed under them, head in
        // air, and the server's onGround false for a body in water. The walk ended unreachable there.
        world.set(new Cell(1, 64, 1), "minecraft:water");
        Goal.StandOn shallow = goal(new Cell(1, 64, 1));
        assertTrue(stands(shallow, pose(1.5, 64.0, 1.5, false), FakeBody.WET));
        assertTrue(stands(shallow, pose(1.5, 64.15, 1.5, false), FakeBody.WET), "settling onto the bed");
    }

    @Test
    void wadingNeedsTheHeadOutAndTheBodyDownOnTheBed() {
        world.set(new Cell(1, 64, 1), "minecraft:water");
        Goal.StandOn shallow = goal(new Cell(1, 64, 1));
        assertFalse(stands(shallow, pose(1.5, 64.0, 1.5, false), FakeBody.UNDER));
        assertFalse(stands(shallow, pose(1.5, 64.6, 1.5, false), FakeBody.WET),
            "bobbing up off the bed");
        assertFalse(stands(shallow, pose(1.5, 64.0, 1.5, false), Condition.STILL), "out of the water and not grounded: in the air");
    }

    @Test
    void floatingWithTheFeetJustUnderTheSurfaceStanceArrives() {
        // Battery wading-trapped 20261130T124720047186Z: goal is the surface stance over a tall-seagrass
        // column; the floating body bobbed with its feet at 62.97, a hair under the stance's line, so its
        // feet cell was the water cell under the goal and the walk ended unreachable. The route motor
        // takes a surface stance as reached from a quarter block under it; arrival agrees.
        world.set(new Cell(1, 63, 1), "minecraft:water");
        Goal.StandOn surface = goal(new Cell(1, 64, 1));
        assertTrue(stands(surface, pose(1.5, 63.97, 1.5, false), FakeBody.WET));
        assertFalse(stands(surface, pose(1.5, 63.7, 1.5, false), FakeBody.WET), "sunk under the surface");
        assertFalse(stands(surface, pose(1.5, 63.97, 1.5, false), FakeBody.UNDER));
    }

    @Test
    void reachNeedsGroundAndTheReachUnitsAgreement() {
        Goal.Reach goal = (Goal.Reach) Goal.reachToBreak(new Cell(3, 64, 1));
        Stances yes = new FixedStances(true), no = new FixedStances(false);
        assertTrue(Arrival.reach(goal, pose(1.5, 64, 1.5, true), yes));
        assertFalse(Arrival.reach(goal, pose(1.5, 64, 1.5, false), yes));
        assertFalse(Arrival.reach(goal, pose(1.5, 64, 1.5, true), no));
    }

    @Test
    void underwaterReachAllowsBreakAndUseWithoutGroundButPlaceStillRequiresGround() {
        Goal.Reach breakGoal = (Goal.Reach) Goal.reachToBreak(new Cell(3, 55, 1));
        Goal.Reach useGoal = (Goal.Reach) Goal.reachToUse(new Cell(3, 55, 1));
        Goal.Reach placeGoal = (Goal.Reach) Goal.reachToPlace(new Cell(3, 55, 1), "minecraft:stone");
        Stances yes = new FixedStances(true);
        Pose swimming = pose(1.5, 55, 1.5, false);
        assertTrue(Arrival.reach(breakGoal, swimming, FakeBody.UNDER, yes));
        assertTrue(Arrival.reach(useGoal, swimming, FakeBody.WET, yes));
        assertFalse(Arrival.reach(placeGoal, swimming, FakeBody.UNDER, yes), "placing still needs ground footing");
        assertFalse(Arrival.reach(breakGoal, swimming, Condition.STILL, yes), "floating in mid-air cannot arrive");
    }

    @Test
    void submergedStandGoalArrivesWhileHeadUnderWaterWhenGoalCellIsSubmerged() {
        for (int y = 54; y <= 63; y++) world.set(new Cell(1, y, 1), "minecraft:water");
        world.set(new Cell(1, 64, 1), "minecraft:air").set(new Cell(1, 65, 1), "minecraft:air");
        Goal.StandOn deep = goal(new Cell(1, 56, 1));
        assertTrue(stands(deep, pose(1.5, 56.0, 1.5, false), FakeBody.UNDER));
        assertTrue(stands(deep, pose(1.5, 56.3, 1.5, false), FakeBody.UNDER));
        assertFalse(stands(deep, pose(1.5, 56.5, 1.5, false), FakeBody.UNDER));
    }

    private record FixedStances(boolean reaches) implements Stances {
        @Override public SortedMap<Cell, Stand> stands(Goal goal, Set<Cell> occupied, CutRule cuts) {
            return new TreeMap<>();
        }

        @Override public Map<String, Integer> refusals(Goal goal, Set<Cell> occupied) {
            return Map.of();
        }

        @Override public SortedSet<Cell> served(Goal goal, Pose pose) {
            return reaches ? new TreeSet<>(Set.of(((Goal.Reach) goal).target())) : new TreeSet<>();
        }
    }
}
