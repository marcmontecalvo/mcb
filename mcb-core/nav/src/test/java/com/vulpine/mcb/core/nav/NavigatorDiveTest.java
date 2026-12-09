package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.Breath;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Air-aware navigation: pre-dive refill, impossible depth refusal, mid-dive surfacing, and submerged recovery. */
class NavigatorDiveTest {
    private static NavRig ocean(int bedY) {
        NavRig rig = NavRig.walking();
        rig.world.fill(new Box(new Cell(-6, bedY - 1, -5), new Cell(6, 63, 5)), "minecraft:stone")
            .fill(new Box(new Cell(-3, bedY + 1, -4), new Cell(5, 63, 4)), "minecraft:water")
            .fill(new Box(new Cell(-6, 64, -5), new Cell(6, 68, 5)), "minecraft:air");
        rig.body.at(-4.5, 64, 0.5);
        rig.simulateBreath = true;
        return rig;
    }

    @Test
    void lowAirAtSurfaceEntersBreatheRefillsThenDivesAndArrives() {
        NavRig rig = ocean(52);
        rig.setAir(80);
        Goal goal = NavRig.standOn(3, 55, 0);
        GoToAction walk = rig.goTo(goal);
        int minAir = Integer.MAX_VALUE;
        for (int t = 0; t < 1000 && walk.status() == Action.Status.RUNNING; t++) {
            rig.tick();
            minAir = Math.min(minAir, rig.body.condition().air());
        }
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertTrue(rig.count("walk_breathing") >= 1, "expected BREATHE refill phase before diving");
        assertTrue(minAir >= Breath.EMERGENCY_RESERVE, "must maintain reserve during dive, min=" + minAir);
    }

    @Test
    void impossibleDepthWithoutGearFailsFastWithTooDeepToDive() {
        NavRig rig = ocean(38);
        GoToAction walk = rig.goTo(NavRig.standOn(0, 40, 0));
        rig.run(walk, 600);
        assertEquals(Action.Status.FAILED, walk.status(), walk.detail());
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
        assertEquals("too_deep_to_dive", walk.outcome().motorReason());
        assertEquals(0, rig.count("walk_breathing"), "must fail fast without waiting for breath");
        assertFalse(walk.outcome().boxedIn(), "too deep is not boxed_in");
    }

    @Test
    void impossibleDepthSucceedsWithWaterBreathingOrRespirationThree() {
        NavRig wbRig = ocean(38);
        wbRig.setEffects(List.of(new Vitals.Effect("minecraft:water_breathing", 0, -1)));
        GoToAction wbWalk = wbRig.goTo(NavRig.standOn(0, 40, 0));
        wbRig.run(wbWalk, 1500);
        assertEquals(Action.Status.DONE, wbWalk.status(), wbWalk.detail());

        NavRig respRig = ocean(38);
        respRig.setOxygenBonus(3.0);
        GoToAction respWalk = respRig.goTo(NavRig.standOn(0, 40, 0));
        respRig.run(respWalk, 1500);
        assertEquals(Action.Status.DONE, respWalk.status(), respWalk.detail());
    }

    @Test
    void midDiveLowAirAbortsSurfacesViaBreathingRefillsAndReDivesToGoal() {
        NavRig rig = ocean(52);
        GoToAction walk = rig.goTo(NavRig.standOn(3, 54, 0));
        boolean droppedAir = false;
        boolean sawBreathe = false;
        for (int t = 0; t < 1500 && walk.status() == Action.Status.RUNNING; t++) {
            rig.tick();
            if (!droppedAir && rig.body.condition().eyeInWater() && rig.pose().y() <= 58.0) {
                rig.setAir(90); // below RESERVE + remaining ascent (~48 + 40 = 88 -> wait: 64-57=7*8=56+35=91 -> triggers mustSurface!)
                droppedAir = true;
            }
            if (droppedAir && rig.named("walk_breathing").size() > 0) sawBreathe = true;
        }
        assertTrue(droppedAir, "should have dived below y=58");
        assertTrue(sawBreathe, "mid-dive low air should trigger BREATHE surfacing");
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertTrue(rig.motor.cancels.contains("low_air"), "cancels active dive with low_air: " + rig.motor.cancels);
    }

    @Test
    void submergedStartWithLowAirSurfacesRefillsThenCompletesDive() {
        NavRig rig = ocean(52);
        rig.body.at(-1.5, 57, 0.5).onGround(false);
        rig.setAir(70);
        GoToAction walk = rig.goTo(NavRig.standOn(3, 55, 0));
        rig.run(walk, 1500);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertTrue(rig.count("walk_breathing") >= 1, "submerged low air should surface and breathe first");
    }
}
