package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.FlightPlanner.Wings;
import org.junit.jupiter.api.Test;

class FlightPlannerTest {
    private static final Skyline OPEN = (x, z) -> 64;
    private static final Wings GOOD = new Wings(400, 30);

    private static FlightPlanner.Choice to(int x, Wings wings, Skyline sky) {
        return FlightPlanner.choose(.5, 64, .5, new RouteMotor.Point(x, 64, 0), wings, sky);
    }

    @Test
    void aFarPlaceIsFlownToAndANearOneWalkedTo() {
        assertEquals("near", to(40, GOOD, OPEN).why());
        assertEquals("near", to(120, GOOD, OPEN).why());
        for (int far : new int[] {140, 600, 1000, 3000}) assertTrue(to(far, GOOD, OPEN).fly(), "" + far);
        assertEquals(4, to(600, GOOD, OPEN).rockets());
        assertTrue(to(600, GOOD, OPEN).ticks() < 600 * 1.5);
    }

    @Test
    void itTakesWingsThatLastAndRocketsForTheWholeWay() {
        assertEquals("no_elytra", to(600, Wings.NONE, OPEN).why());
        assertEquals("no_elytra", to(600, new Wings(0, 30), OPEN).why());
        assertEquals("elytra_worn_out", to(600, new Wings(30, 30), OPEN).why());
        assertEquals("few_rockets", to(600, new Wings(400, 3), OPEN).why());
        assertTrue(to(600, new Wings(60, 4), OPEN).fly());
    }

    @Test
    void underARoofOrWhereTheGroundIsNotKnownItWalks() {
        assertEquals("no_sky", to(600, GOOD, (x, z) -> 80).why());
        assertEquals("no_sky", to(600, GOOD, (x, z) -> Skyline.UNKNOWN).why());
        assertTrue(to(600, GOOD, (x, z) -> x > 100 ? Skyline.UNKNOWN : 64).fly(), "the way ahead loads as it is flown");
    }

    @Test
    void besideAWallItSetsOutTheOtherWay() {
        Skyline wall = (x, z) -> x > 4 && x < 9 ? 200 : 64;
        assertEquals("", to(600, GOOD, wall).why());
        double[] up = GlideMotor.launch(.5, 64, .5, new RouteMotor.Point(600, 64, 0), wall);
        assertTrue(Math.abs(up[0] + 90) >= 60, "yaw " + up[0]);
    }
}
