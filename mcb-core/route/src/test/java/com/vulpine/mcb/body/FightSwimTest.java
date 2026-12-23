package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The lagoon's pool: two deep (y 2 and 3) in a stone deck walked at y 4, one deep along z 3, a wall along x -4. */
class FightSwimTest {
    private final RouteGeometry pool = new RouteGeometry(new TestWorld(-8, 8, 1, 9, -8, 8)
        .fill("minecraft:sandstone", -8, 8, 1, 3, -8, 8)
        .water(-3, 3, 2, 3, -3, 2)
        .water(-3, 3, 3, 3, 3, 3)
        .fill("minecraft:sandstone", -4, -4, 4, 6, -8, 8));

    private static RouteMotor.Pose at(double x, double y, double z) {
        return new RouteMotor.Pose(x, y, z, 0, 0, 0, false, 20);
    }

    @Test
    void aBodyInWaterOverItsHeadFloats() {
        assertTrue(FightSwim.floats(pool, at(.5, 2, .5)), "on the bed its head is under");
        assertTrue(FightSwim.floats(pool, at(.5, 3.4, .5)), "at the top it keeps treading, or it sinks again");
    }

    @Test
    void aBodyThatCanBreatheWhereItStandsDoesNot() {
        assertFalse(FightSwim.floats(pool, at(.5, 4.1, .5)), "above the water");
        assertFalse(FightSwim.floats(pool, at(.5, 3, 3.5)), "one deep is waded");
        assertFalse(FightSwim.floats(pool, at(5.5, 4, .5)), "the deck is walked");
    }

    @Test
    void itSwimsOverTheWaterAndOutOntoTheDeck() {
        assertEquals(new RouteMotor.Point(1, 4, 0), FightSwim.next(pool, at(.5, 3.4, .5), 1, 0));
        assertEquals(new RouteMotor.Point(1, 4, 0), FightSwim.next(pool, at(.5, 2, .5), 1, 0), "from the bed too, while it rises");
        assertEquals(new RouteMotor.Point(4, 4, 0), FightSwim.next(pool, at(3.5, 3.4, .5), 1, 0));
    }

    @Test
    void itDoesNotSwimIntoAWallOrFromLand() {
        assertNull(FightSwim.next(pool, at(-2.5, 3.4, .5), -1, 0));
        assertNull(FightSwim.next(pool, at(5.5, 4, .5), 1, 0));
    }
}
