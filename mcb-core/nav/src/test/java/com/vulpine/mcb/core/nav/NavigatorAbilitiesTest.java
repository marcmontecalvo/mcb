package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Inventory;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The default walk has every ability on; the caller restricts, never grants. And a walk starts on the ground. */
class NavigatorAbilitiesTest {
    private static final String COBBLE = "minecraft:cobblestone";

    private static Inventory cobble(int n) {
        return new Inventory(Map.of(COBBLE, n), 20);
    }

    @Test
    void aTowerTwoHighIsClimbedByPillaringWithWhatTheBodyCarries() {
        NavRig rig = NavRig.walking().floor(0, 8, -1, 1, 64);
        rig.block(4, 64, 0, "minecraft:stone").block(4, 65, 0, "minecraft:stone");
        rig.body.inventory(cobble(8));
        GoToAction walk = rig.goTo(NavRig.standOn(4, 66, 0));
        rig.run(walk, 800);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail() + " " + rig.events);
        // The planner may stair-step up with placed blocks rather than pillar: either way it spent what it carried.
        assertTrue(rig.motor.steps.stream().anyMatch(s -> !s.places().isEmpty()), "steps: " + rig.motor.steps);
        assertTrue(rig.motor.steps.stream().allMatch(s -> s.rules().materials().contains(COBBLE)));
        assertFalse(walk.outcome().placed().isEmpty());
        assertEquals(NavPolicy.OPEN, rig.nav.policy());
    }

    @Test
    void aGapTooWideToJumpIsBridgedWithWhatTheBodyCarries() {
        NavRig rig = NavRig.walking().floor(0, 3, 0, 0, 64).floor(8, 12, 0, 0, 64);
        rig.body.inventory(cobble(16));
        GoToAction walk = rig.goTo(NavRig.standOn(11, 64, 0));
        rig.run(walk, 900);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertFalse(walk.outcome().placed().isEmpty());
        assertTrue(rig.motor.steps.get(0).rules().materials().contains(COBBLE));
    }

    @Test
    void reservedBlocksAreNotSpentOnTheBridge() {
        NavRig rig = NavRig.walking().floor(0, 3, 0, 0, 64).floor(8, 12, 0, 0, 64);
        rig.body.inventory(cobble(16));
        rig.nav.policy(NavPolicy.OPEN.withReserved(Map.of(COBBLE, 16)));
        GoToAction walk = rig.goTo(NavRig.standOn(11, 64, 0));
        rig.run(walk, 200);
        assertEquals(Action.Status.FAILED, walk.status());
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
        assertTrue(walk.outcome().placed().isEmpty());
    }

    @Test
    void theStepOrdersCarryTheReserveAndTheToolsTheBodyHolds() {
        NavRig rig = NavRig.walking().floor(0, 10, 0, 0, 64);
        rig.block(5, 64, 0, "minecraft:stone").block(5, 65, 0, "minecraft:stone");
        rig.body.inventory(new Inventory(Map.of(COBBLE, 6, "minecraft:iron_pickaxe", 1), 20));
        rig.nav.policy(NavPolicy.OPEN.withReserved(Map.of(COBBLE, 2)));
        rig.run(rig.goTo(NavRig.standOn(8, 64, 0)), 600);
        StepRules rules = rig.motor.steps.get(0).rules();
        assertEquals(2, rules.reserveBlocks());
        assertEquals("minecraft:iron_pickaxe", rig.motor.steps.get(0).tools().get("minecraft:stone"));
        assertTrue(rules.protectedBlocks().isEmpty());
    }

    @Test
    void aWalkStartedInTheAirWaitsForTheLandingAndThenPlans() {
        NavRig rig = NavRig.walking().floor(0, 8, -1, 1, 64);
        rig.body.at(0.5, 72.536, 0.5).onGround(false);
        GoToAction walk = rig.goTo(NavRig.standOn(6, 64, 0));
        for (int i = 0; i < 10; i++) rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status());
        assertEquals(0, rig.count("plan_accepted"), "no plan is made from a body in the air");
        rig.body.at(0.5, 64, 0.5).onGround(true);
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(1, walk.outcome().plans());
        assertFalse(walk.outcome().boxedIn());
    }

    @Test
    void aBodyHangingOnALadderIsNotAirborne() {
        NavRig rig = NavRig.walking().floor(0, 8, -1, 1, 64);
        for (int y = 64; y <= 70; y++) rig.block(5, y, 0, "minecraft:ladder[facing=west]");
        for (int y = 64; y <= 70; y++) rig.block(6, y, 0, "minecraft:stone");
        rig.body.at(5.5, 68, 0.5).onGround(false);
        GoToAction walk = rig.goTo(NavRig.standOn(1, 64, 0));
        rig.tick();
        assertEquals(1, rig.count("plan_accepted"), "a climbing body is held by the ladder and plans at once");
    }

    @Test
    void aBodyThatNeverLandsIsAStallNotAnEndlessWait() {
        NavRig rig = NavRig.walking().floor(0, 8, -1, 1, 64);
        rig.body.at(0.5, 72.536, 0.5).onGround(false);
        GoToAction walk = rig.goTo(NavRig.standOn(6, 64, 0));
        rig.run(walk, 400);
        assertEquals(Action.Status.FAILED, walk.status());
        assertEquals(GoToAction.STUCK, walk.reason());
    }
}
