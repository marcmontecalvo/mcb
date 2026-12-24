package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.world.Entity;
import org.junit.jupiter.api.Test;

/** A walking body that a hostile closes in on fights it the way a player would, or backs off when it should not. */
class NavigatorDefenseTest {
    private static NavRig rig() {
        return NavRig.walking().floor(-5, 45, -3, 3, 64);
    }

    private static Entity mob(String type, double x) {
        return new Entity(type + "-1", "minecraft:" + type, x, 64, 0.5, .7, .5, null, false, false);
    }

    @Test
    void aHealthyBodyFightsAHostileThatClosesInThenWalksOn() {
        NavRig rig = rig();
        rig.entities.add(mob("cave_spider", 2.5));
        GoToAction walk = rig.goTo(NavRig.standOn(12, 64, 0));
        rig.tick();
        assertEquals(1, rig.defense.orders.size(), "a spider at arm's length is hit back, not stepped away from");
        FightOrder order = rig.defense.orders.get(0);
        assertNull(order.entity(), "whatever hostile is in reach, the nearest first");
        assertEquals(FightOrder.Tactic.MELEE, order.tactic());
        assertEquals(FightOrder.DEFAULT_FLOOR, order.floor());
        assertTrue(rig.motor.routes.isEmpty(), "no retreat while it fights");
        assertEquals(1, rig.count("reflex_fight"));
        assertEquals(0, rig.count("reflex_retreat"));
        for (int i = 0; i < 20; i++) rig.tick();
        assertEquals(1, rig.defense.orders.size(), "one fight at a time");
        rig.defense.fighting.done("won", new FightReport(1, false, null));
        rig.entities.clear();
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(1, rig.named("reflex_fight_finished").get(0).fields().get("kills"));
    }

    @Test
    void aLongFightIsNotAStuckWalk() {
        NavRig rig = rig();
        rig.entities.add(mob("zombie", 2.5));
        GoToAction walk = rig.goTo(NavRig.standOn(12, 64, 0));
        for (int i = 0; i < NavClock.NO_GAIN_TICKS + 100; i++) rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status(), walk.detail());
        rig.defense.fighting.done("won", new FightReport(1, false, null));
        rig.entities.clear();
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
    }

    @Test
    void aCreeperIsBackedAwayFromNotFought() {
        NavRig rig = rig();
        rig.entities.add(mob("creeper", 3.0));
        rig.goTo(NavRig.standOn(12, 64, 0));
        rig.tick();
        assertTrue(rig.defense.orders.isEmpty());
        assertEquals(1, rig.motor.routes.size());
        assertEquals(1, rig.count("reflex_retreat"));
    }

    @Test
    void aBodyAtTheFightFloorBacksAwayInstead() {
        NavRig rig = rig();
        rig.setHealth(FightOrder.DEFAULT_FLOOR);
        rig.entities.add(mob("zombie", 2.5));
        rig.goTo(NavRig.standOn(12, 64, 0));
        rig.tick();
        assertTrue(rig.defense.orders.isEmpty(), "too hurt to trade blows");
        assertEquals(1, rig.count("reflex_retreat"));
    }

    /**
     * Live (20261224T031542189477Z): a cave spider behind iron bars, 2.2 blocks off. The fight saw nothing to hit and was over
     * in a tick, and the walk began the next, 205 times, and never took a step.
     */
    @Test
    void aMobTheFightDoesNotGetToDoesNotHoldTheWalkUp() {
        for (String how : new String[] {"nothing to hit", "unreachable"}) {
            NavRig rig = rig();
            rig.entities.add(mob("cave_spider", 2.5));
            GoToAction walk = rig.goTo(NavRig.standOn(-4, 64, 0));
            rig.tick();
            if (how.equals("unreachable")) rig.defense.fighting.fail("unreachable", "");
            else rig.defense.fighting.done("clear", new FightReport(0, false, null));
            for (int i = 0; i < 10; i++) rig.tick();
            assertEquals(1, rig.defense.orders.size(), how);
            assertTrue(walk.status() == Action.Status.DONE || !rig.motor.routes.isEmpty(), "it walks on: " + how);
        }
    }

    @Test
    void aMobLeftBeIsFoughtOnceItBites() {
        NavRig rig = rig();
        rig.entities.add(mob("cave_spider", 2.5));
        rig.goTo(NavRig.standOn(12, 64, 0));
        rig.tick();
        rig.defense.fighting.done("clear", new FightReport(0, false, null));
        rig.tick();
        rig.setHealth(17);
        rig.tick();
        rig.tick();
        assertEquals(2, rig.defense.orders.size());
    }

    @Test
    void aFightBrokenOffHurtLeavesTheWalkToBackAway() {
        NavRig rig = rig();
        rig.entities.add(mob("zombie", 2.5));
        GoToAction walk = rig.goTo(NavRig.standOn(12, 64, 0));
        rig.tick();
        rig.setHealth(5);
        rig.defense.fighting.fail("low_health", "health 5");
        rig.tick();
        rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status(), walk.detail());
        assertEquals(1, rig.defense.orders.size());
        assertEquals(1, rig.count("reflex_retreat"));
        assertEquals("low_health", rig.named("reflex_fight_finished").get(0).fields().get("reason"));
    }

    @Test
    void aRefusedFightIsAFaultThatEndsTheWalk() {
        NavRig rig = rig();
        rig.defense.refusal = "busy";
        rig.entities.add(mob("zombie", 2.5));
        GoToAction walk = rig.goTo(NavRig.standOn(12, 64, 0));
        rig.tick();
        rig.tick();
        assertEquals(GoToAction.REFUSED, walk.reason());
        assertTrue(walk.detail().contains("fight_busy"), walk.detail());
    }

    @Test
    void twoFightsInARowThatTimeOutEndTheWalkUnderAttack() {
        NavRig rig = rig();
        rig.entities.add(mob("zombie", 2.5));
        GoToAction walk = rig.goTo(NavRig.standOn(12, 64, 0));
        rig.tick();
        rig.defense.fighting.fail("timeout", "600 ticks");
        rig.tick();
        rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status(), "one timeout is fought again");
        assertEquals(2, rig.defense.orders.size());
        rig.defense.fighting.fail("timeout", "600 ticks");
        rig.tick();
        rig.tick();
        assertEquals(GoToAction.UNDER_ATTACK, walk.reason());
        assertTrue(walk.detail().contains("timeout"), walk.detail());
    }

    @Test
    void aFightThatEndsWellClearsTheTimeoutCount() {
        NavRig rig = rig();
        rig.entities.add(mob("zombie", 2.5));
        GoToAction walk = rig.goTo(NavRig.standOn(12, 64, 0));
        rig.tick();
        rig.defense.fighting.fail("timeout", "600 ticks");
        rig.tick();
        rig.tick();
        rig.defense.fighting.done("won", new FightReport(1, false, null));
        rig.tick();
        rig.tick();
        rig.defense.fighting.fail("timeout", "600 ticks");
        rig.tick();
        rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status(), walk.detail());
        assertEquals(4, rig.defense.orders.size());
    }

    @Test
    void cancellingTheWalkStopsItsFight() {
        NavRig rig = rig();
        rig.entities.add(mob("zombie", 2.5));
        GoToAction walk = rig.goTo(NavRig.standOn(12, 64, 0));
        rig.tick();
        rig.nav.cancel();
        assertEquals(GoToAction.CANCELLED, walk.reason());
        assertEquals(1, rig.defense.stops.size());
        assertEquals(Action.Status.FAILED, rig.defense.fighting.status());
    }
}
