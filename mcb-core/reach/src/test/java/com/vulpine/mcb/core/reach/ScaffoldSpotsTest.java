package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** bridge_stances, can_reach_from_tower, prop_stances and can_place_with_prop_here. */
class ScaffoldSpotsTest {
    private static final String STONE = "minecraft:stone";
    private static final Cell FROM = new Cell(0, 64, 0);

    private static MemoryWorld flat() {
        return new MemoryWorld().fill(new Box(new Cell(-12, 63, -12), new Cell(12, 63, 12)), STONE);
    }

    private static ScaffoldSpots spots(MemoryWorld w) {
        return new ScaffoldSpots(ReachFixtures.world(w));
    }

    private static Goal.Reach breakAt(Cell c) {
        return (Goal.Reach) Goal.reachToBreak(c);
    }

    @Test
    void bridgeCellsAreAirOverAFloorThatTakesABlockNearestFirst() {
        var target = new Cell(0, 64, 3);
        var w = flat().set(target, STONE);
        var cells = spots(w).bridge(breakAt(target), FROM, Set.of());
        assertFalse(cells.isEmpty());
        assertTrue(cells.contains(new Cell(0, 65, 1)));
        assertFalse(cells.contains(new Cell(0, 64, 1)), "its floor is stone: a stance already, not a bridge");
        assertFalse(cells.contains(target));
        assertFalse(cells.contains(new Cell(0, 65, 3)), "its floor is the target");
        long last = -1;
        for (Cell c : cells) {
            long d = c.distanceSquared(FROM);
            assertTrue(d >= last, "nearest the body first: " + c);
            last = d;
        }
    }

    @Test
    void bridgeNeedsHeadRoomAndNoAvoidedCell() {
        var target = new Cell(0, 64, 3);
        var w = flat().set(target, STONE).set(new Cell(0, 66, 1), STONE);
        var cells = spots(w).bridge(breakAt(target), FROM, Set.of());
        assertFalse(cells.contains(new Cell(0, 65, 1)), "the cell above is stone");
        var goal = (Goal.Reach) Goal.reachToBreak(target, Set.of(new Cell(0, 65, 2)));
        assertFalse(spots(w).bridge(goal, FROM, Set.of()).contains(new Cell(0, 65, 2)));
    }

    @Test
    void bridgeReadsAnUnknownFloorAsOneThatTakesABlock() {
        var target = new Cell(0, 64, 3);
        var w = flat().set(target, STONE).unload(new Cell(0, 64, 1));
        var cells = spots(w).bridge(breakAt(target), FROM, Set.of());
        assertTrue(cells.contains(new Cell(0, 65, 1)), "an unknown cell takes a block (the server decides)");
        assertFalse(cells.contains(new Cell(0, 64, 1)), "an unknown node is not air");
    }

    @Test
    void bridgeForAPlaceUsesThePlacementsOwnSight() {
        var target = new Cell(0, 65, 3);
        var w = flat().set(new Cell(0, 64, 3), STONE);
        var goal = (Goal.Reach) Goal.reachToPlace(target, STONE);
        var cells = spots(w).bridge(goal, FROM, Set.of());
        assertTrue(cells.contains(new Cell(0, 66, 1)), cells.toString());
    }

    @Test
    void fromTowerIsSoundWhenTheGoalWorksFromEyesOffTheCentre() {
        var tower = List.of(new Cell(0, 64, 0), new Cell(0, 65, 0), new Cell(0, 66, 0));
        var support = new Cell(0, 66, 2);
        var w = flat().set(support, STONE);
        var goal = (Goal.Reach) Goal.reachToPlace(new Cell(0, 67, 2), STONE);
        assertEquals(2, spots(w).fromTower(goal, new Cell(0, 67, 0), tower, true, Set.of()));
        assertEquals(2, spots(w).fromTower(goal, new Cell(0, 67, 0), tower, false, Set.of()));
    }

    @Test
    void fromTowerRefusesTheTargetTheCellUnderItAndAvoidedCells() {
        var tower = List.of(new Cell(0, 64, 0));
        var w = flat().set(new Cell(0, 66, 2), STONE);
        var target = new Cell(0, 67, 2);
        var goal = (Goal.Reach) Goal.reachToPlace(target, STONE);
        assertEquals(0, spots(w).fromTower(goal, target, tower, true, Set.of()));
        assertEquals(0, spots(w).fromTower(goal, target.offset(0, -1, 0), tower, true, Set.of()));
        var avoiding = (Goal.Reach) Goal.reachToPlace(target, STONE, Set.of(new Cell(0, 65, 0)));
        assertEquals(0, spots(w).fromTower(avoiding, new Cell(0, 65, 0), tower, true, Set.of()));
    }

    @Test
    void fromTowerNeedsTheGoalToWorkFromTheCentre() {
        var tower = List.of(new Cell(0, 64, 0));
        assertEquals(0, spots(flat()).fromTower((Goal.Reach) Goal.reachToPlace(new Cell(0, 30, 2), STONE), new Cell(0, 65, 0), tower, true, Set.of()));
    }

    @Test
    void fromTowerForABreakIsTwoOrZero() {
        var tower = List.of(new Cell(0, 64, 0), new Cell(0, 65, 0));
        var w = flat().set(new Cell(0, 66, 2), STONE);
        assertEquals(2, spots(w).fromTower(breakAt(new Cell(0, 66, 2)), new Cell(0, 66, 0), tower, true, Set.of()));
        assertEquals(0, spots(w).fromTower(breakAt(new Cell(0, 66, 2 + 20)), new Cell(0, 66, 0), tower, true, Set.of()));
    }

    @Test
    void aTowerOfScaffoldingIsNoWallToTheSightFromItsTop() {
        // scaffolding has no collision from the side: the wall of the real world (a solid tower) hides what it does not
        var tower = List.of(new Cell(1, 64, 0), new Cell(1, 65, 0));
        var w = flat().set(new Cell(3, 65, 0), STONE);
        assertEquals(2, spots(w).fromTower(breakAt(new Cell(3, 65, 0)), new Cell(0, 65, 0), tower, true, Set.of()));
    }

    @Test
    void propSpotsPlaceThePropThenClickItForTheGoal() {
        var prop = new Cell(3, 64, 0);
        var target = new Cell(3, 65, 0);
        var goal = (Goal.Reach) Goal.reachToPlace(target, STONE);
        var found = spots(flat()).prop(prop, STONE, goal, FROM, 3);
        assertFalse(found.isEmpty());
        assertFalse(found.contains(prop));
        assertFalse(found.contains(target));
        assertFalse(found.contains(prop.offset(0, -1, 0)));
        var world = ReachFixtures.world(flat());
        for (Cell c : found) assertTrue(world.standable(c));
        assertEquals(FROM, found.get(0), "the body's own cell is walkable at cost 0");
        // without the prop nothing is there to click
        assertFalse(new ReachCheck(world).placeFrom(ReachCheck.eyeAt(FROM), target, STONE, Set.of()).ok());
    }

    @Test
    void propFromIsTheSameTwoPlacementsFromOneEye() {
        var prop = new Cell(3, 64, 0);
        var target = new Cell(3, 65, 0);
        var goal = (Goal.Reach) Goal.reachToPlace(target, STONE);
        var s = spots(flat());
        assertTrue(s.propFrom(ReachCheck.eyeAt(FROM), prop, STONE, goal));
        assertFalse(s.propFrom(ReachCheck.eyeAt(new Cell(0, 64, -30)), prop, STONE, goal), "out of reach");
        // the body standing in the prop's cell or the target's cannot place into it
        assertFalse(s.propFrom(ReachCheck.eyeAt(prop), prop, STONE, goal));
        assertFalse(s.propFrom(ReachCheck.eyeAt(target), prop, STONE, goal));
    }

    @Test
    void theGoalsOwnDistanceBoundsEverySearch() {
        var target = new Cell(0, 64, 3);
        var w = flat().set(target, STONE);
        for (Cell c : spots(w).bridge(breakAt(target).within(2), FROM, Set.of())) {
            assertTrue(c.distanceSquared(target) <= 12, c.toString());
        }
        assertTrue(spots(w).bridge(breakAt(target).within(2), FROM, Set.of()).size()
            < spots(w).bridge(breakAt(target), FROM, Set.of()).size());
        var tower = List.of(new Cell(0, 64, 0), new Cell(0, 65, 0));
        assertEquals(2, spots(w).fromTower(breakAt(target), new Cell(0, 66, 0), tower, true, Set.of()));
        assertEquals(0, spots(w).fromTower(breakAt(target).within(2), new Cell(0, 66, 0), tower, true, Set.of()));
        var place = Goal.reachToPlace(new Cell(3, 65, 0), STONE);
        assertTrue(spots(flat()).propFrom(ReachCheck.eyeAt(FROM), new Cell(3, 64, 0), STONE, place));
        assertFalse(spots(flat()).propFrom(ReachCheck.eyeAt(FROM), new Cell(3, 64, 0), STONE, place.within(1.5)));
        assertTrue(spots(flat()).prop(new Cell(3, 64, 0), STONE, place.within(1.5), FROM, 3).size()
            < spots(flat()).prop(new Cell(3, 64, 0), STONE, place, FROM, 3).size());
    }

    @Test
    void propNeedsAPlaceGoal() {
        assertThrows(IllegalArgumentException.class,
            () -> spots(flat()).prop(new Cell(3, 64, 0), STONE, breakAt(new Cell(3, 65, 0)), FROM, 3));
        assertThrows(IllegalArgumentException.class,
            () -> spots(flat()).propFrom(ReachCheck.eyeAt(FROM), new Cell(3, 64, 0), STONE, breakAt(new Cell(3, 65, 0))));
    }

    @Test
    void propSpotsExcludeAvoidedCells() {
        var goal = (Goal.Reach) Goal.reachToPlace(new Cell(3, 65, 0), STONE, Set.of(FROM));
        assertFalse(spots(flat()).prop(new Cell(3, 64, 0), STONE, goal, FROM, 3).contains(FROM));
    }

    @Test
    void scaffoldingTowerCellsAreScaffoldingInTheVirtualWorld() {
        // a tower of scaffolding next to the target does not hide it: its cells have no collision
        var tower = List.of(new Cell(0, 64, 1), new Cell(0, 65, 1));
        var w = flat().set(new Cell(0, 65, 3), STONE);
        assertEquals(2, spots(w).fromTower(breakAt(new Cell(0, 65, 3)), new Cell(0, 66, 1), tower, true, Set.of()));
    }
}
