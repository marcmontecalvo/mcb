package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Inventory;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Drops are decided by health: taken when they leave the floor, waited for when they do not, never when forbidden. */
class NavigatorHealthTest {
    /** A platform at y 70 (x 0..2) over a floor at y 64 (x 3..8): the only way off is a six-block drop. */
    private static NavRig cliff() {
        NavRig rig = NavRig.walking().floor(0, 2, -1, 1, 70).floor(3, 8, -1, 1, 64);
        rig.body.at(0.5, 70, 0.5);
        return rig;
    }

    private static GoToAction toTheFloor(NavRig rig) {
        return rig.goTo(NavRig.standOn(6, 64, 0));
    }

    @Test
    void aSheerDropAtFullHealthIsTakenAndTheOutcomeCountsTheDamage() {
        NavRig rig = cliff();
        GoToAction walk = toTheFloor(rig);
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(3.0, walk.outcome().damage(), 1e-9);
        assertEquals(17.0, rig.body.vitals().fall().health(), 1e-9);
        assertEquals(0, rig.count("walk_healing"));
    }

    @Test
    void aBodyTooHurtForTheDropEatsWaitsForHealthAndThenGoesWithoutFailing() {
        NavRig rig = cliff();
        rig.setHealth(8);
        rig.setFood(19);
        rig.meals.items = 2;
        rig.regenEvery = 20;
        GoToAction walk = toTheFloor(rig);
        rig.run(walk, 2000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail() + " " + rig.events);
        assertEquals(1, rig.meals.eaten, "hungry and carrying food: it eats, once, and no more than it needs");
        assertTrue(rig.count("walk_healing") >= 1);
        NavRig.Event first = rig.named("walk_healing").get(0);
        assertEquals(8.0, (double) first.fields().get("health"), 1e-9);
        assertEquals(9.0, (double) first.fields().get("needed"), 1e-9);
        // It regenerates on the way to the edge too, so it lands at the floor or above, never below.
        assertTrue(rig.body.vitals().fall().health() >= 6.0);
        assertEquals(3.0, walk.outcome().damage(), 1e-9);
    }

    @Test
    void aFullyFedBodyDoesNotEatAndSimplyWaits() {
        NavRig rig = cliff();
        rig.setHealth(8);
        rig.meals.items = 2;
        rig.regenEvery = 20;
        GoToAction walk = toTheFloor(rig);
        rig.run(walk, 2000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(0, rig.meals.eaten, "vanilla refuses food at 20, and regeneration is already at its best");
        assertTrue(rig.count("walk_healing") >= 1);
    }

    @Test
    void aLongWaitIsNeverJudgedAStall() {
        NavRig rig = cliff();
        rig.setHealth(7);
        rig.regenEvery = 700;
        GoToAction walk = toTheFloor(rig);
        rig.run(walk, 600);
        assertEquals(Action.Status.RUNNING, walk.status(), "past the stuck clock (200 ticks) and still waiting");
        rig.run(walk, 2500);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertTrue(walk.outcome().ticks() > NavClock.NO_GAIN_TICKS, "the wait outlasted the no-gain clock too");
        assertTrue(rig.count("walk_healing") >= 12, "a report every 100 ticks: " + rig.count("walk_healing"));
    }

    @Test
    void hungryWithNothingToEatTheBodyCannotHealSoTheWalkEndsUnreachable() {
        NavRig rig = cliff();
        rig.setHealth(8);
        rig.setFood(10);
        GoToAction walk = toTheFloor(rig);
        rig.run(walk, 600);
        assertEquals(Action.Status.FAILED, walk.status());
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
        assertEquals("too_hurt_to_drop", walk.outcome().motorReason());
        assertEquals(70.0, rig.pose().y(), 1e-9, "it never jumped");
    }

    @Test
    void aDropNeedingMoreThanFullHealthIsNotWaitedFor() {
        NavRig rig = NavRig.walking().floor(0, 2, -1, 1, 84).floor(3, 8, -1, 1, 64);
        rig.body.at(0.5, 84, 0.5);
        GoToAction walk = toTheFloor(rig);
        rig.run(walk, 600);
        assertEquals(Action.Status.FAILED, walk.status());
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
        assertEquals("drop_too_deep", walk.outcome().motorReason());
    }

    @Test
    void whenDamagingDropsAreForbiddenTheDropIsNeverTaken() {
        NavRig rig = cliff();
        rig.nav.policy(NavPolicy.OPEN.withNoFallDamage(true));
        GoToAction walk = toTheFloor(rig);
        rig.run(walk, 600);
        assertEquals(Action.Status.FAILED, walk.status());
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
        assertEquals(70.0, rig.pose().y(), 1e-9);
        assertEquals(0.0, walk.outcome().damage(), 1e-9);
        assertEquals(0, rig.count("walk_healing"), "forbidden is not too hurt: there is nothing to wait for");
    }

    @Test
    void healthLostOnTheWayIsSummedAndHealingIsNotNettedAgainstIt() {
        NavRig rig = NavRig.walking().floor(0, 45, -1, 1, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(40, 64, 0));
        rig.tick();
        rig.setHealth(15);
        rig.tick();
        rig.setHealth(18);
        rig.tick();
        rig.setHealth(12);
        rig.tick();
        rig.nav.cancel();
        assertEquals(5.0 + 6.0, walk.outcome().damage(), 1e-9);
    }

    @Test
    void aBodyWithFoodEatsOnlyWhileItWaitsToHeal() {
        NavRig rig = NavRig.walking().floor(0, 10, -1, 1, 64);
        rig.setFood(10);
        rig.meals.items = 3;
        rig.body.inventory(new Inventory(Map.of("minecraft:bread", 3), 20));
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(0, rig.meals.eaten);
        assertFalse(rig.events.stream().anyMatch(e -> e.name().equals("walk_healing")));
    }
}
