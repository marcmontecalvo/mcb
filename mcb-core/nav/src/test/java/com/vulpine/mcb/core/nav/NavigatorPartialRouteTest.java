package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Walks too long for one search: the partial routes they are walked in, edits first and cuts through thin walls. */
class NavigatorPartialRouteTest {
    private static final String STONE = "minecraft:stone", DIRT = "minecraft:dirt", BEDROCK = "minecraft:bedrock";
    private static final Inventory PACK = new Inventory(Map.of("minecraft:iron_pickaxe", 1, "minecraft:cobblestone", 128), 30);

    private static void fill(NavRig rig, int x0, int y0, int z0, int x1, int y1, int z1, String state) {
        rig.world.fill(new Box(new Cell(x0, y0, z0), new Cell(x1, y1, z1)), state);
    }

    @Test
    void aFirstPartialRouteThatStartsWithAnEditIsWalkedAndThePlanGoesOn() {
        NavRig rig = NavRig.walking();
        rig.body.inventory(PACK);
        fill(rig, -10, 20, -24, 130, 84, 24, STONE);
        fill(rig, 0, 25, 0, 0, 27, 0, "minecraft:air"); // the body's own cell and nothing else: the first move is a cut
        fill(rig, 108, 70, -3, 112, 73, 3, "minecraft:air");
        rig.body.at(0.5, 25, 0.5);
        GoToAction walk = rig.goTo(NavRig.standOn(110, 70, 0));
        while (rig.count("partial_route") == 0 && walk.status() == Action.Status.RUNNING && rig.now < 6000) rig.tick();
        assertEquals(1, rig.count("partial_route"), () -> rig.named("plan_finished") + walk.detail());
        for (int i = 0; i < 40 && rig.motor.steps.isEmpty(); i++) rig.tick();
        assertFalse(rig.motor.steps.isEmpty(), "the first order the motor got was an edit");
        assertTrue(rig.motor.routes.isEmpty() || rig.motor.routes.get(0).points().size() >= 2);
        rig.run(walk, 8000);
        assertEquals(Action.Status.DONE, walk.status(), () -> walk.detail() + "\n" + rig.named("partial_route") + rig.named("plan_finished"));
        assertTrue(rig.count("partial_route") >= 2, () -> "partial routes " + rig.named("plan_finished"));
        assertFalse(walk.outcome().broken().isEmpty());
    }

    @Test
    void aThinWallInTheWayOfASealedCorridorIsCutAndTheWalkGoesOn() {
        NavRig rig = NavRig.walking().floor(0, 20, 0, 0, 64);
        fill(rig, 0, 64, 1, 20, 72, 1, BEDROCK);
        fill(rig, 0, 64, -1, 20, 72, -1, BEDROCK);
        fill(rig, 0, 66, 0, 20, 72, 0, BEDROCK); // a ceiling: no way over
        fill(rig, 8, 64, 0, 8, 65, 0, DIRT); // one block thick, two high
        GoToAction walk = rig.goTo(NavRig.standOn(15, 64, 0));
        rig.run(walk, 3000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(new Cell(15, 64, 0), rig.pose().cell());
        assertTrue(walk.outcome().broken().containsKey(new Cell(8, 64, 0)), "cut: " + walk.outcome().broken());
        assertTrue(walk.outcome().broken().containsKey(new Cell(8, 65, 0)), "cut: " + walk.outcome().broken());
        assertEquals("minecraft:air", rig.world.state(new Cell(8, 64, 0)));
    }

    /** From where diamonds lie to the grass: 120 blocks of rock straight up, far more than one search gets through. */
    @Test
    void aClimbOutOfTheDeepestMineIsMadeInStages() {
        NavRig rig = NavRig.walking();
        rig.body.inventory(new Inventory(Map.of("minecraft:diamond_pickaxe", 1, "minecraft:cobblestone", 256), 30));
        fill(rig, -40, -62, -40, 40, 63, 40, STONE);
        fill(rig, 0, -58, 0, 3, -57, 0, "minecraft:air");
        rig.body.at(0.5, -58, 0.5);
        GoToAction walk = rig.goTo(com.vulpine.mcb.core.body.Goal.near(new Cell(3, 64, 3), 1, 1));
        rig.run(walk, 20_000);
        assertEquals(Action.Status.DONE, walk.status(), () -> walk.detail() + rig.named("plan_finished"));
        assertTrue(rig.pose().cell().y() >= 63, rig.pose().toString());
    }

    /** The only way leads far off before it comes back, for longer than the no-gain clock runs: down one lane and up the next. */
    @Test
    void aWayThatFirstLeadsFarFromTheGoalIsWalkedToItsEnd() {
        NavRig rig = NavRig.walking().floor(0, 180, 0, 2, 64);
        fill(rig, -1, 64, -1, 181, 68, -1, BEDROCK);
        fill(rig, -1, 64, 3, 181, 68, 3, BEDROCK);
        fill(rig, -1, 64, -1, -1, 68, 3, BEDROCK);
        fill(rig, 181, 64, -1, 181, 68, 3, BEDROCK);
        fill(rig, 0, 64, 1, 179, 68, 1, BEDROCK);
        fill(rig, -1, 67, -1, 181, 68, 3, BEDROCK);
        rig.body.at(0.5, 64, 0.5);
        GoToAction walk = rig.goTo(NavRig.standOn(0, 64, 2));
        rig.run(walk, 6000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertTrue(rig.now > NavClock.NO_GAIN_TICKS, "longer than the clock: " + rig.now);
    }

    /** Rock with a goal far below, a lake between, and a cave that leads off. */
    private static NavRig aboveALake() {
        NavRig rig = NavRig.walking();
        rig.body.inventory(PACK);
        fill(rig, -60, -10, -60, 60, 63, 60, STONE);
        for (int i = 0; i < 40; i++) fill(rig, 10 + i, 60 - i, -5, 12 + i, 66 - i, 5, "minecraft:air");
        fill(rig, -5, 16, -5, -4, 17, -5, "minecraft:air");
        fill(rig, -22, 38, -22, 22, 40, 22, "minecraft:water");
        rig.body.at(0.5, 64, 0.5);
        return rig;
    }

    /** Down in stages it gets past the lake; one search for all of the way did not. */
    @Test
    void aGoalFarBelowAnUndergroundLakeIsDugToRoundTheLake() {
        NavRig rig = aboveALake();
        GoToAction walk = rig.goTo(NavRig.standOn(-5, 16, -5));
        rig.run(walk, 6000);
        assertEquals(Action.Status.DONE, walk.status(), () -> walk.detail() + rig.named("plan_finished"));
    }

    /** One order of a stage that failed (live run 20261224T003034392799Z: headroom that changed) is no word against the stage. */
    @Test
    void aStageThatBrokeOffIsPlannedAgain() {
        NavRig rig = NavRig.walking();
        rig.body.inventory(new Inventory(Map.of("minecraft:diamond_pickaxe", 1, "minecraft:cobblestone", 256), 30));
        fill(rig, -40, -62, -40, 40, 63, 40, STONE);
        fill(rig, 0, -58, 0, 3, -57, 0, "minecraft:air");
        rig.body.at(0.5, -58, 0.5);
        ((WalkingMotor) rig.motor.inner).failNextStep("native_pillar_headroom_changed");
        GoToAction walk = rig.goTo(com.vulpine.mcb.core.body.Goal.near(new Cell(3, 64, 3), 1, 1));
        rig.run(walk, 20_000);
        assertEquals(1, rig.count("native_step_failed"));
        assertEquals(Action.Status.DONE, walk.status(), () -> walk.detail() + rig.named("plan_finished"));
        assertEquals(0, rig.count("partial_route"), () -> "no detour: " + rig.named("partial_route"));
    }

    /** A cave winds up beside the bottom of the mine and ends in the rock: the way out is a staircase of its own, not the cave. */
    @Test
    void theWayOutIsDugStraightUpAndNotSoughtThroughACave() {
        NavRig rig = NavRig.walking();
        rig.body.inventory(new Inventory(Map.of("minecraft:diamond_pickaxe", 1, "minecraft:cobblestone", 256), 30));
        fill(rig, -40, -62, -40, 60, 63, 40, STONE);
        fill(rig, 0, -58, 0, 10, -56, 0, "minecraft:air");
        for (int i = 0; i < 13; i++) {
            fill(rig, 10 + i, -58 + i, 0, 11 + i, -55 + i, 0, "minecraft:air");
            fill(rig, 23 - i, -46 + i, 1, 24 - i, -43 + i, 1, "minecraft:air");
        }
        fill(rig, 22, -46, 0, 24, -43, 1, "minecraft:air");
        rig.body.at(0.5, -58, 0.5);
        GoToAction walk = rig.goTo(com.vulpine.mcb.core.body.Goal.near(new Cell(0, 64, 0), 1, 1));
        double far = 0;
        while (walk.status() == Action.Status.RUNNING && rig.pose().y() < -36 && rig.now < 20_000) {
            rig.tick();
            far = Math.max(far, Math.hypot(rig.pose().x(), rig.pose().z()));
        }
        assertTrue(rig.pose().y() >= -36, () -> walk.detail() + rig.named("plan_finished"));
        assertTrue(far < 12, "it kept to its shaft: " + far);
    }
}
