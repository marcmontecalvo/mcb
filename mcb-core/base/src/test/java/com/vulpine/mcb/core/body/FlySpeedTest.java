package com.vulpine.mcb.core.body;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class FlySpeedTest {
    @Test
    void levelFlightIsHalfABlockATick() {
        assertEquals(.05, FlySpeed.part(6, 0, 8), 1e-9);
    }

    @Test
    void climbingIsSlower() {
        assertEquals(.0375, FlySpeed.part(0, -10, 0), 1e-9);
    }

    @Test
    void theSlowerOfTheTwoSetsThePaceOfAStraightLine() {
        assertEquals(.0375, FlySpeed.part(1, 10, 0), 1e-9);
        assertEquals(.05, FlySpeed.part(10, 1, 0), 1e-9);
    }

    @Test
    void aShortWayIsDoneInOneTick() {
        assertEquals(1, FlySpeed.part(.3, .375, .4));
        assertEquals(1, FlySpeed.part(0, 0, 0));
    }
}
