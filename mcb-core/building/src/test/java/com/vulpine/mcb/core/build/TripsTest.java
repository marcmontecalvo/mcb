package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** What a body of a crew on a wide site walks for. */
class TripsTest {
    private static final int FRONT = 84;
    private static final Cell FEET = new Cell(0, 80, 0);

    private static BuildTask block(Cell c, boolean above) {
        return new BuildTask(BuildTask.Kind.PLACE, c, ScaffoldingTest.STONE, ScaffoldingTest.STONE, Map.of(ScaffoldingTest.STONE, 1), new Zone(0, 0),
            above, 0, false, true, false, false);
    }

    private static List<BuildTask> row(int blocks, int x, int y) {
        List<BuildTask> out = new ArrayList<>();
        for (int i = 0; i < blocks; i++) out.add(block(new Cell(x, y, i), false));
        return out;
    }

    @Test
    void aFullRoomIsWorthMoreThanOneBlockHalfAsFar() {
        assertTrue(Trips.zone(row(30, 20, 80), FEET, false, 0, FRONT) > Trips.zone(row(1, 10, 80), FEET, false, 0, FRONT));
        assertTrue(Trips.zone(row(1, 3, 80), FEET, false, 0, FRONT) > Trips.zone(row(1, 10, 80), FEET, false, 0, FRONT));
    }

    @Test
    void aBlockOnAnotherFloorIsFurtherOffThanItLooks() {
        double here = Trips.zone(row(3, 20, 80), FEET, false, 0, FRONT);
        assertTrue(here > Trips.zone(row(3, 2, 72), FEET, false, 0, FRONT), "down the stairs");
        assertTrue(here > Trips.zone(row(3, 2, 88), FEET, false, 0, FRONT), "up the stairs");
        assertEquals(here, Trips.zone(row(3, 20, 84), FEET, false, 0, FRONT), "in reach from where it stands is no other floor");
    }

    @Test
    void aZoneWithNothingOfItsLayerToDoIsWorthNothing() {
        assertEquals(0, Trips.zone(List.of(), FEET, false, 0, FRONT));
        assertEquals(0, Trips.zone(List.of(block(new Cell(1, 82, 0), true)), FEET, false, 0, FRONT));
        assertTrue(Trips.zone(row(5, 5, 80), FEET, true, 0, FRONT) < Trips.zone(row(5, 5, 80), FEET, false, 0, FRONT), "a zone somebody else works in");
    }

    /** One end rod held a stairwell of 500 blocks, and every walk to forty others was worth more (live tower, December 30). */
    @Test
    void theLastBlockOfALayerIsWorthWhatWaitsForIt() {
        double last = Trips.zone(row(1, 20, 80), FEET, false, 500, FRONT);
        assertTrue(last > 3 * Trips.zone(row(1, 20, 80), FEET, false, 0, FRONT));
        assertTrue(last > Trips.zone(row(10, 20, 80), FEET, false, 0, FRONT), "before a zone that holds nothing up");
        assertTrue(Trips.walk(5, 50, 20, false, 500, false) < Trips.walk(5, 5, 20, false, 500, false), "a few of many do not open the next layer");
    }

    /** Zones are columns of the whole height: a block missing far down seemed to open everything over it (live tower, December 30). */
    @Test
    void whatIsFloorsFurtherDownHoldsNothingUp() {
        assertEquals(Trips.zone(row(1, 20, 50), FEET, false, 0, FRONT), Trips.zone(row(1, 20, 50), FEET, false, 500, FRONT));
        assertTrue(Trips.zone(row(1, 20, 72), FEET, false, 500, FRONT) > Trips.zone(row(1, 20, 72), FEET, false, 0, FRONT), "the floor below still does");
        assertTrue(Trips.leftOver(67, FRONT) && !Trips.leftOver(68, FRONT));
        assertTrue(Trips.far(FEET, new Cell(0, 71, 0)) && Trips.far(FEET, new Cell(0, 89, 0)));
        assertTrue(!Trips.far(FEET, new Cell(90, 72, 0)) && !Trips.far(FEET, new Cell(0, 88, 0)));
    }

    /** Ten bodies went about the lower floors for one block each, and 2,600 of the next floor lay open (live tower, December 30). */
    @Test
    void aBodyFarBelowGoesUpToTheFloorThatIsBegunBeforeItLooksForSinglesDownThere() {
        Cell down = new Cell(0, 44, 0);
        double up = Trips.zone(row(6, 30, 84), down, false, 100, FRONT);
        assertTrue(up > Trips.zone(row(1, 8, 44), down, false, 100, FRONT), "a block eight steps off");
    }

    @Test
    void aStandIsLookedForForTheNearestBlocksOfTheLayer() {
        List<BuildTask> all = new ArrayList<>(row(60, 0, 80));
        List<List<BuildTask>> parts = Trips.parts(all, new Cell(0, 80, 60));
        assertEquals(List.of(24, 24, 12), parts.stream().map(List::size).toList());
        assertEquals(new Cell(0, 80, 59), parts.getFirst().getFirst().cell());
        assertTrue(parts.getFirst().stream().allMatch(t -> t.cell().z() >= 36));
        assertEquals(Set.copyOf(all), parts.stream().flatMap(List::stream).collect(Collectors.toSet()), "none is left out");
        assertEquals(List.of(row(5, 0, 80)), Trips.parts(row(5, 0, 80), FEET));
        for (int i = 0; i < 60; i++) all.add(block(new Cell(0, 84, 100 + i), true));
        assertTrue(Trips.parts(all, FEET).stream().allMatch(p -> p.stream().anyMatch(t -> !t.reachOnly())), "nobody goes for what is above alone");
        assertEquals(List.of(), Trips.parts(List.of(), FEET));
    }

    private static List<Assignment.Want> wants(int n, int apart) {
        List<Assignment.Want> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(new Assignment.Want(new Cell(16 + i % 16 * apart, 80 + i / 16, 16), Map.of("minecraft:cyan_stained_glass", 1)));
        return out;
    }

    /** Ten bots of the live tower did their 150 scattered blocks each first, while a wall of glass waited for a visit to the boxes (December 30). */
    @Test
    void aWallToFetchForComesBeforeOneBlockFarOff() {
        List<Assignment.Want> wall = wants(200, 1);
        assertTrue(Trips.fetchFirst(1, 120, FEET, wall));
        assertTrue(Trips.fetchFirst(3, 160, FEET, wall));
        assertFalse(Trips.fetchFirst(1, 3, FEET, wall), "what is beside it is done in passing");
        assertFalse(Trips.fetchFirst(24, 60, FEET, wall), "a walk that brings much too");
        assertFalse(Trips.fetchFirst(1, 120, FEET, wants(200, 16)), "one here and one there is no better");
        assertFalse(Trips.fetchFirst(1, 120, FEET, wants(20, 1)), "nor is a handful");
    }
}
