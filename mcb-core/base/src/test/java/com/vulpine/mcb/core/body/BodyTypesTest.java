package com.vulpine.mcb.core.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BodyTypesTest {
    @Test
    void poseCellIsTheFeetBlock() {
        assertEquals(new Cell(-1, 64, 2), new Pose(-0.5, 64.0, 2.99, 90f, 0f, true).cell());
        assertEquals(new Cell(3, 63, -4), new Pose(3.2, 63.999, -3.01, 0f, 0f, false).cell());
    }

    @Test
    void poseDistanceToACellCentre() {
        assertEquals(0.0, new Pose(0.5, 64, 0.5, 0, 0, true).distanceTo(new Cell(0, 64, 0)), 1e-9);
        assertEquals(3.0, new Pose(0.5, 64, 0.5, 0, 0, true).distanceTo(new Cell(3, 64, 0)), 1e-9);
    }

    @Test
    void inventoryCountsAreImmutableSortedAndDropZeros() {
        var source = new HashMap<String, Integer>(Map.of("minecraft:stone", 3, "minecraft:dirt", 0, "minecraft:apple", 1));
        Inventory inv = new Inventory(source, 5);
        source.put("minecraft:stone", 99);
        assertEquals(3, inv.count("minecraft:stone"));
        assertEquals(0, inv.count("minecraft:dirt"));
        assertEquals(0, inv.count("minecraft:diamond"));
        assertEquals(List.of("minecraft:apple", "minecraft:stone"), List.copyOf(inv.counts().keySet()));
        assertEquals(5, inv.freeSlots());
        assertThrows(UnsupportedOperationException.class, () -> inv.counts().put("x", 1));
    }

    @Test
    void inventoryHas() {
        Inventory inv = new Inventory(Map.of("minecraft:stone", 3), 0);
        assertTrue(inv.has("minecraft:stone", 3));
        assertFalse(inv.has("minecraft:stone", 4));
        assertTrue(inv.has("minecraft:dirt", 0));
    }

    @Test
    void inventoryRejectsNegatives() {
        assertThrows(IllegalArgumentException.class, () -> new Inventory(Map.of("a", -1), 0));
        assertThrows(IllegalArgumentException.class, () -> new Inventory(Map.of(), -1));
    }

    @Test
    void emptyInventory() {
        assertEquals(new Inventory(Map.of(), 36), Inventory.empty(36));
    }

    @Test
    void inventoryKnowsWhatIsLeftOfEachPieceThatWears() {
        Inventory inv = new Inventory(Map.of("minecraft:iron_pickaxe", 3), 10, Map.of("minecraft:iron_pickaxe", List.of(12, 250, 80)));
        assertEquals(List.of(250, 80, 12), inv.uses("minecraft:iron_pickaxe"), "the best piece first");
        assertEquals(342, inv.usesLeft("minecraft:iron_pickaxe"));
        assertEquals(List.of(), inv.uses("minecraft:stone"));
        assertEquals(0, inv.usesLeft("minecraft:stone"));
        assertThrows(UnsupportedOperationException.class, () -> inv.uses().put("x", List.of(1)));
        assertThrows(UnsupportedOperationException.class, () -> inv.uses("minecraft:iron_pickaxe").add(1));
    }

    @Test
    void anInventoryWithNoWearKnownSaysNothingOfIt() {
        Inventory inv = new Inventory(Map.of("minecraft:iron_pickaxe", 1), 10);
        assertEquals(Map.of(), inv.uses());
        assertEquals(new Inventory(Map.of("minecraft:iron_pickaxe", 1), 10, Map.of()), inv);
    }

    @Test
    void inventoryRejectsWearThatCannotBe() {
        assertThrows(IllegalArgumentException.class, () -> new Inventory(Map.of("a", 1), 0, Map.of("a", List.of(0))));
        assertThrows(IllegalArgumentException.class, () -> new Inventory(Map.of("a", 1), 0, Map.of("a", List.of(4, 5))),
            "more pieces than carried");
    }

    @Test
    void standOnGoalKeepsASortedImmutableCopy() {
        Goal g = Goal.standOn(new Cell(1, 0, 0), new Cell(0, 0, 0));
        Goal.StandOn s = assertInstanceOf(Goal.StandOn.class, g);
        assertEquals(List.of(new Cell(0, 0, 0), new Cell(1, 0, 0)), List.copyOf(s.cells()));
        assertThrows(UnsupportedOperationException.class, () -> s.cells().add(new Cell(2, 0, 0)));
        assertEquals(g, Goal.standOn(Set.of(new Cell(0, 0, 0), new Cell(1, 0, 0))));
    }

    @Test
    void standOnNeedsACell() {
        assertThrows(IllegalArgumentException.class, () -> Goal.standOn(Set.of()));
    }

    @Test
    void reachToBreakNamesTheCell() {
        Goal.Reach r = assertInstanceOf(Goal.Reach.class, Goal.reachToBreak(new Cell(4, 5, 6)));
        assertEquals(new Cell(4, 5, 6), r.target());
        assertEquals(Goal.Purpose.BREAK, r.purpose());
        assertNull(r.state());
        assertEquals(Set.of(), r.avoid());
        assertThrows(NullPointerException.class, () -> Goal.reachToBreak(null));
    }

    @Test
    void reachToPlaceCarriesTheState() {
        Goal.Reach r = assertInstanceOf(Goal.Reach.class, Goal.reachToPlace(new Cell(1, 2, 3), "minecraft:stone"));
        assertEquals(Goal.Purpose.PLACE, r.purpose());
        assertEquals("minecraft:stone", r.state());
        assertThrows(NullPointerException.class, () -> Goal.reachToPlace(new Cell(1, 2, 3), null));
        assertThrows(NullPointerException.class, () -> new Goal.Reach(new Cell(1, 2, 3), Goal.Purpose.PLACE, null, Set.of()));
    }

    @Test
    void reachToUseHasNoState() {
        Goal.Reach r = assertInstanceOf(Goal.Reach.class, Goal.reachToUse(new Cell(1, 2, 3)));
        assertEquals(Goal.Purpose.USE, r.purpose());
        assertNull(r.state());
    }

    @Test
    void onlyPlaceMayCarryAState() {
        assertThrows(IllegalArgumentException.class,
            () -> new Goal.Reach(new Cell(0, 0, 0), Goal.Purpose.BREAK, "minecraft:stone", Set.of()));
        assertThrows(IllegalArgumentException.class,
            () -> new Goal.Reach(new Cell(0, 0, 0), Goal.Purpose.USE, "minecraft:stone", Set.of()));
    }

    @Test
    void reachRejectsMissingParts() {
        assertThrows(NullPointerException.class, () -> new Goal.Reach(null, Goal.Purpose.BREAK, null, Set.of()));
        assertThrows(NullPointerException.class, () -> new Goal.Reach(new Cell(0, 0, 0), null, null, Set.of()));
        assertThrows(NullPointerException.class, () -> new Goal.Reach(new Cell(0, 0, 0), Goal.Purpose.BREAK, null, null));
    }

    @Test
    void reachAvoidIsAnImmutableSortedCopy() {
        var source = new HashSet<>(Set.of(new Cell(2, 0, 0), new Cell(1, 0, 0)));
        Goal.Reach r = (Goal.Reach) Goal.reachToBreak(new Cell(0, 0, 0), source);
        source.add(new Cell(9, 9, 9));
        assertEquals(List.of(new Cell(1, 0, 0), new Cell(2, 0, 0)), List.copyOf(r.avoid()));
        assertThrows(UnsupportedOperationException.class, () -> r.avoid().add(new Cell(3, 0, 0)));
        assertEquals(Goal.reachToBreak(new Cell(0, 0, 0), Set.of(new Cell(1, 0, 0), new Cell(2, 0, 0))), r);
    }

    @Test
    void avoidVariantsKeepPurposeAndState() {
        Set<Cell> avoid = Set.of(new Cell(5, 5, 5));
        Goal.Reach place = (Goal.Reach) Goal.reachToPlace(new Cell(0, 0, 0), "minecraft:dirt", avoid);
        assertEquals(Goal.Purpose.PLACE, place.purpose());
        assertEquals("minecraft:dirt", place.state());
        assertEquals(avoid, place.avoid());
        Goal.Reach use = (Goal.Reach) Goal.reachToUse(new Cell(0, 0, 0), avoid);
        assertEquals(Goal.Purpose.USE, use.purpose());
        assertEquals(avoid, use.avoid());
    }

    @Test
    void actionHandleStartsRunningAndSettlesOnce() {
        ActionHandle a = new ActionHandle();
        assertEquals(Action.Status.RUNNING, a.status());
        assertEquals("", a.reason());
        assertEquals("", a.detail());
        assertEquals(Map.of(), a.items());
        a.done("placed");
        assertEquals(Action.Status.DONE, a.status());
        assertEquals("placed", a.detail());
        assertThrows(IllegalStateException.class, () -> a.fail("late", ""));
        assertThrows(IllegalStateException.class, () -> a.done(""));
    }

    @Test
    void actionHandleFailureCarriesReasonAndDetail() {
        ActionHandle a = new ActionHandle();
        a.fail("unreachable", "no stance within 4.5");
        assertEquals(Action.Status.FAILED, a.status());
        assertEquals("unreachable", a.reason());
        assertEquals("no stance within 4.5", a.detail());
        assertTrue(a.status().terminal());
        assertFalse(Action.Status.RUNNING.terminal());
    }

    @Test
    void aWalkReportsTheCellsItBrokeWithWhatTheyWere() {
        ActionHandle walk = new ActionHandle();
        assertEquals(Map.of(), walk.broken());
        walk.broke(new Cell(1, 63, 0), "minecraft:stone");
        walk.broke(new Cell(0, 64, 0), "minecraft:dirt");
        walk.broke(new Cell(1, 63, 0), "minecraft:air"); // the first state seen is the one it had
        walk.done("arrived");
        assertEquals(Map.of(new Cell(1, 63, 0), "minecraft:stone", new Cell(0, 64, 0), "minecraft:dirt"), walk.broken());
        assertThrows(UnsupportedOperationException.class, () -> walk.broken().clear());
        assertEquals(Map.of(), ActionHandle.failed("busy", "").broken());
    }

    @Test
    void aWalkReportsTheBlocksItPlacedInOrder() {
        ActionHandle walk = new ActionHandle();
        assertEquals(List.of(), walk.placed());
        walk.placed(new Cell(1, 65, 0));
        walk.placed(new Cell(1, 66, 0));
        walk.placed(new Cell(1, 65, 0)); // a cell is put down once
        walk.fail("stuck", "");
        assertEquals(List.of(new Cell(1, 65, 0), new Cell(1, 66, 0)), walk.placed());
        assertThrows(UnsupportedOperationException.class, () -> walk.placed().clear());
        assertEquals(List.of(), ActionHandle.failed("busy", "").placed());
    }

    @Test
    void aFailureFromABodyWithNowhereToGoSaysSoAndOtherActionsDoNot() {
        ActionHandle shut = new ActionHandle();
        shut.failBoxedIn("unreachable", "nothing to stand on");
        assertEquals(Action.Status.FAILED, shut.status());
        assertEquals("unreachable", shut.reason());
        assertTrue(shut.boxedIn());
        ActionHandle plain = ActionHandle.failed("unreachable", "");
        assertFalse(plain.boxedIn());
        assertFalse(new ActionHandle().boxedIn());
    }

    @Test
    void actionHandleFailureNeedsAReason() {
        assertThrows(IllegalArgumentException.class, () -> new ActionHandle().fail("", "x"));
    }

    @Test
    void actionHandleCarriesContainerItems() {
        ActionHandle a = new ActionHandle();
        a.done("peeked", Map.of("minecraft:stone", 64));
        assertEquals(Map.of("minecraft:stone", 64), a.items());
    }

    @Test
    void immediateFailure() {
        Action a = ActionHandle.failed("busy", "another action is running");
        assertEquals(Action.Status.FAILED, a.status());
        assertEquals("busy", a.reason());
    }
}
