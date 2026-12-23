package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

/** Who may fly where while others hover and fly. */
class TrafficTest {
    private final Traffic traffic = new Traffic();

    private static Vec at(double x, double y, double z) {
        return new Vec(x + .5, y, z + .5);
    }

    @Test
    void oneBodyAloneIsNeverInTheWay() {
        traffic.hold("Ada", at(0, 0, 0));
        assertTrue(traffic.free("Ada", at(0, 0, 0), at(20, 0, 0)));
        assertTrue(traffic.advance("Ada", at(0, 0, 0), at(20, 0, 0)));
    }

    @Test
    void aHoveringBodyIsFlownRoundNotThrough() {
        traffic.hold("Bob", at(5, 0, 0));
        assertFalse(traffic.free("Ada", at(0, 0, 0), at(10, 0, 0)));
        assertFalse(traffic.free("Ada", at(5, 1, 0), at(5, 1, 0)), "its head is there");
        assertTrue(traffic.free("Ada", at(5, 2, 0), at(5, 2, 0)), "above its head");
        assertTrue(traffic.free("Ada", at(0, 0, 1), at(10, 0, 1)), "one cell beside it");
    }

    @Test
    void onlyTheNextStretchOfALongFlightIsTaken() {
        assertTrue(traffic.advance("Ada", at(0, 0, 0), at(40, 0, 0)));
        assertFalse(traffic.free("Bob", at(2, 0, -3), at(2, 0, 3)));
        assertTrue(traffic.free("Bob", at(20, 0, -3), at(20, 0, 3)));
    }

    @Test
    void twoBodiesHeadOnStopBeforeTheyTouch() {
        Vec ada = at(0, 0, 0);
        Vec bob = at(12, 0, 0);
        traffic.hold("Ada", ada);
        traffic.hold("Bob", bob);
        boolean adaFlies = true;
        boolean bobFlies = true;
        for (int i = 0; i < 40 && (adaFlies || bobFlies); i++) {
            adaFlies = traffic.advance("Ada", ada, at(12, 0, 0));
            bobFlies = traffic.advance("Bob", bob, at(0, 0, 0));
            if (adaFlies) ada = new Vec(ada.x() + .5, 0, ada.z());
            if (bobFlies) bob = new Vec(bob.x() - .5, 0, bob.z());
            assertTrue(bob.x() - ada.x() >= .6, ada + " and " + bob);
        }
        assertFalse(adaFlies || bobFlies, "both have stopped");
    }

    @Test
    void bodiesThatStartInOneSpotCanPart() {
        traffic.hold("Ada", at(0, 0, 0));
        traffic.hold("Bob", at(0, 0, 0));
        assertTrue(traffic.advance("Ada", at(0, 0, 0), at(5, 0, 0)));
    }

    @Test
    void whoIsGoneIsNotInTheWay() {
        traffic.hold("Bob", at(5, 0, 0));
        traffic.leave("Bob");
        assertTrue(traffic.free("Ada", at(0, 0, 0), at(10, 0, 0)));
    }

    @Test
    void aBlockMayNotGoWhereSomeoneIsOrIsAboutToBe() {
        assertTrue(traffic.advance("Bob", at(5, 0, 0), at(5, 0, 9)));
        assertTrue(traffic.fills("Ada", new Cell(5, 0, 0)));
        assertTrue(traffic.fills("Ada", new Cell(5, 1, 2)));
        assertFalse(traffic.fills("Ada", new Cell(5, 2, 0)));
        assertFalse(traffic.fills("Ada", new Cell(5, 0, 8)));
        assertFalse(traffic.fills("Bob", new Cell(5, 0, 0)), "its own body is another check");
    }

    @Test
    void someoneBetweenTheEyeAndTheBlockHidesIt() {
        traffic.hold("Bob", at(2, 0, 0));
        Vec eye = new Vec(.5, 1.62, .5);
        assertTrue(traffic.hides("Ada", eye, new Cell(4, 1, 0)));
        assertFalse(traffic.hides("Ada", eye, new Cell(0, 1, 4)));
        assertEquals(1, traffic.others("Ada"));
    }
}
