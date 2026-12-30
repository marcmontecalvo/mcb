package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** When a fight's body draws, throws and is given back. */
class SurgerTest {
    private static final Surge.From STANDING = new Surge.From(.5, 4, .5, 0, 0, true);
    private final RouteGeometry field = new RouteGeometry(new TestWorld(-4, 60, 1, 30, -4, 4).fill("minecraft:stone", -4, 60, 1, 3, -4, 4));
    private final Surger surger = new Surger();
    private final Fake hands = new Fake();
    private double gap = 12;
    private boolean may = true;

    private static final class Fake implements Surger.Hands {
        int drawn = -1, lowered, thrown;
        double yaw, pitch;
        boolean refuses, crowded, slips;

        @Override public void look(double yaw, double pitch) { this.yaw = yaw; this.pitch = pitch; }
        @Override public boolean draw() { drawn = refuses ? -1 : 0; return !refuses; }
        @Override public int drawn() { return drawn < 0 ? 0 : ++drawn; }
        @Override public boolean loose() { drawn = -1; if (!slips) thrown++; return !slips; }
        @Override public void lower() { drawn = -1; lowered++; }
        @Override public boolean clear(double yaw, double reach) { return !crowded; }
    }

    private boolean tick(boolean spinning) {
        return surger.tick(field, STANDING, new Surge.Foe(1, 0, gap, 0, .3, 1.99, 0), 2, may, spinning, hands);
    }

    private void ticks(int n) { for (int i = 0; i < n; i++) tick(false); }

    @Test
    void itDrawsLooksAndThrowsAndHasTheBodyUntilTheSpinIsOver() {
        assertTrue(tick(false));
        ticks(Surge.DRAW - 1);
        assertEquals(0, hands.thrown, "not drawn yet");
        assertTrue(tick(false));
        assertEquals(1, hands.thrown);
        assertEquals(1, surger.surges());
        assertTrue(surger.flying());
        assertEquals(-90, hands.yaw, 1e-9);
        for (int i = 0; i < 8; i++) assertTrue(tick(true));
        assertFalse(tick(false), "it struck: the fight has the body again");
        assertFalse(surger.flying());
        ticks(Surger.REST - 2);
        assertFalse(tick(false), "and a rest before the next");
        ticks(3);
        assertTrue(tick(false));
    }

    @Test
    void aFoeThatComesNearIsMetOnFoot() {
        tick(false);
        ticks(4);
        gap = 4;
        assertFalse(tick(false));
        assertEquals(1, hands.lowered);
        assertEquals(0, hands.thrown);
    }

    @Test
    void itLetsGoWhenTheFightTurnsElsewhere() {
        tick(false);
        ticks(4);
        may = false;
        assertFalse(tick(false));
        assertEquals(1, hands.lowered);
    }

    @Test
    void nobodyIsRunThrough() {
        hands.crowded = true;
        assertFalse(tick(false));
        hands.crowded = false;
        ticks(5);
        hands.crowded = true;
        int held = 0;
        while (held < 60 && tick(false)) held++;
        assertTrue(held > Surge.DRAW - 5 && held < 40, "waited " + held);
        assertEquals(0, hands.thrown);
        assertEquals(1, hands.lowered);
    }

    @Test
    void aTridentThatWillNotDrawOrFlyIsLeft() {
        hands.refuses = true;
        assertFalse(tick(false));
        hands.refuses = false;
        hands.slips = true;
        int held = 0;
        for (int i = 0; i < 30 && hands.lowered == 0; i++) if (tick(false)) held++;
        assertTrue(held >= Surge.DRAW);
        assertEquals(0, surger.surges());
        assertFalse(surger.flying());
    }

    @Test
    void aDrawThatNeverStartsIsGivenUp() {
        assertTrue(tick(false));
        hands.drawn = -1;
        ticks(Surger.STARTS);
        assertFalse(tick(false));
        assertEquals(1, hands.lowered);
    }

    @Test
    void withoutATridentNothingHappens() {
        assertFalse(surger.tick(field, STANDING, new Surge.Foe(1, 0, 12, 0, .3, 1.99, 0), 0, true, false, hands));
        surger.stop(hands);
        assertEquals(0, hands.lowered);
    }
}
