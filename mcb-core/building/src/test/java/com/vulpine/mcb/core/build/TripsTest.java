package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
        assertTrue(Trips.zone(row(30, 20, 80), FEET, false, 0) > Trips.zone(row(1, 10, 80), FEET, false, 0));
        assertTrue(Trips.zone(row(1, 3, 80), FEET, false, 0) > Trips.zone(row(1, 10, 80), FEET, false, 0));
    }

    @Test
    void aBlockOnAnotherFloorIsFurtherOffThanItLooks() {
        double here = Trips.zone(row(3, 20, 80), FEET, false, 0);
        assertTrue(here > Trips.zone(row(3, 2, 72), FEET, false, 0), "down the stairs");
        assertTrue(here > Trips.zone(row(3, 2, 88), FEET, false, 0), "up the stairs");
        assertEquals(here, Trips.zone(row(3, 20, 84), FEET, false, 0), "in reach from where it stands is no other floor");
    }

    @Test
    void aZoneWithNothingOfItsLayerToDoIsWorthNothing() {
        assertEquals(0, Trips.zone(List.of(), FEET, false, 0));
        assertEquals(0, Trips.zone(List.of(block(new Cell(1, 82, 0), true)), FEET, false, 0));
        assertTrue(Trips.zone(row(5, 5, 80), FEET, true, 0) < Trips.zone(row(5, 5, 80), FEET, false, 0), "a zone somebody else works in");
    }

    /** One end rod held a stairwell of 500 blocks, and every walk to forty others was worth more (live tower, December 30). */
    @Test
    void theLastBlockOfALayerIsWorthWhatWaitsForIt() {
        double last = Trips.zone(row(1, 20, 80), FEET, false, 500);
        assertTrue(last > 3 * Trips.zone(row(1, 20, 80), FEET, false, 0));
        assertTrue(last > Trips.zone(row(10, 20, 80), FEET, false, 0), "before a zone that holds nothing up");
        assertTrue(Trips.walk(5, 50, 20, false, 500) < Trips.walk(5, 5, 20, false, 500), "a few of many do not open the next layer");
    }

    /** Zones are columns of the whole height: a block missing far down seemed to open everything over it (live tower, December 30). */
    @Test
    void whatIsFloorsFurtherDownHoldsNothingUp() {
        assertEquals(Trips.zone(row(1, 20, 50), FEET, false, 0), Trips.zone(row(1, 20, 50), FEET, false, 500));
        assertTrue(Trips.zone(row(1, 20, 72), FEET, false, 500) > Trips.zone(row(1, 20, 72), FEET, false, 0), "the floor below still does");
        assertTrue(Trips.far(FEET, new Cell(0, 71, 0)) && Trips.far(FEET, new Cell(0, 89, 0)));
        assertTrue(!Trips.far(FEET, new Cell(90, 72, 0)) && !Trips.far(FEET, new Cell(0, 88, 0)));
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
}
