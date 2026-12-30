package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

/** The same rules are held against the game itself in the lab's {@code RailTests}. */
class RailBedTest {
    private static final Cell C = new Cell(0, 64, 0), N = C.offset(0, 0, -1), S = C.offset(0, 0, 1), W = C.offset(-1, 0, 0), E = C.offset(1, 0, 0);
    private static final String RAIL = "minecraft:rail", POWERED = "minecraft:powered_rail", DETECTOR = "minecraft:detector_rail";
    private final RailBed bed = new RailBed();

    private void lay(Cell c, String kind) {
        bed.lay(c, kind, RailBed.NS);
    }

    @Test
    void knowsARail() {
        assertTrue(RailBed.rail("minecraft:activator_rail[powered=false,shape=north_south,waterlogged=false]"));
        assertFalse(RailBed.rail("minecraft:stone"));
        assertFalse(RailBed.rail(null));
        assertNull(bed.shape(C));
    }

    @Test
    void aRailTurnsToTheOneBesideItAndTurnsThatToo() {
        lay(C, RAIL);
        assertEquals("north_south", bed.shape(C));
        lay(E, RAIL);
        assertEquals("east_west", bed.shape(E));
        assertEquals("east_west", bed.shape(C));
        lay(S, RAIL);
        assertEquals("south_east", bed.shape(C));
        assertEquals("north_south", bed.shape(S));
        lay(N, RAIL);
        assertEquals("south_east", bed.shape(C), "both its ends are taken");
    }

    @Test
    void aPoweredRailDoesNotBend() {
        lay(C, POWERED);
        lay(E, RAIL);
        lay(S, RAIL);
        assertTrue(bed.shape(C).equals("east_west") || bed.shape(C).equals("north_south"));
        assertEquals("north_south", bed.shape(S));
    }

    @Test
    void itClimbsTowardsAHigherOneAndStaysSoWhenThatIsGone() {
        lay(E.offset(0, 1, 0), POWERED);
        lay(C, POWERED);
        assertEquals("ascending_east", bed.shape(C));
        bed.lift(E.offset(0, 1, 0));
        assertEquals("ascending_east", bed.shape(C));
        lay(W, POWERED);
        assertEquals("east_west", bed.shape(C), "one that joins it lets it look again");
    }

    @Test
    void aDetectorThatGoesTurnsTheJunctionBesideIt() {
        lay(W, RAIL);
        lay(C, RAIL);
        lay(N, RAIL);
        assertEquals("north_west", bed.shape(C));
        bed.lay(S, DETECTOR, RailBed.EW);
        assertEquals("north_west", bed.shape(C), "it is not heard when it is laid");
        lay(E, RAIL);
        bed.lift(E);
        bed.lift(S);
        assertEquals("north_west", bed.shape(C), "two are left");
    }

    @Test
    void liftingWhereNothingLiesDoesNothing() {
        bed.lift(C);
        assertNull(bed.shape(C));
    }
}
