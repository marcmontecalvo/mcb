package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** One plan over all the stands of a goal: which one it ends on, claims, and stands that turn out bad. */
class NavigatorStandsTest {
    private static final Cell SPOT = new Cell(8, 64, 0);

    private static NavRig flat() {
        return NavRig.walking().floor(0, 45, -3, 3, 64);
    }

    private static Cell hanging(NavRig rig, int x) {
        rig.block(x, 66, 0, "minecraft:stone");
        return new Cell(x, 66, 0);
    }

    private static String owner(NavRig rig, Cell stand) {
        return rig.claims.owner(ClaimKey.stand(stand), rig.now).orElse("");
    }

    @Test
    void theReachUnitIsToldWhereBodiesStandAndWhatTheWalkMayCut() {
        NavRig rig = flat();
        rig.entities.add(new Entity("u1", "minecraft:cow", 2.5, 64, 2.5, .9, 1.4, null, false, false));
        rig.stances.spots = List.of(SPOT);
        rig.goTo(Goal.reachToBreak(hanging(rig, 9)), WalkRules.OPEN.withProtected(Set.of(new Cell(3, 63, 0))));
        rig.tick();
        assertTrue(rig.stances.lastOccupied.contains(new Cell(2, 64, 2)));
        assertTrue(rig.stances.lastCuts.allows(4, 63, 0));
        assertFalse(rig.stances.lastCuts.allows(3, 63, 0), "protected");
        assertFalse(rig.stances.lastCuts.allows(9, 66, 0), "the target is the caller's to break");
    }

    @Test
    void aStandAnotherBodyClaimedIsLeftToItWhileThereIsAnother() {
        NavRig rig = flat();
        Cell near = new Cell(4, 64, 0);
        rig.claims.claim(ClaimKey.stand(near), "other", 0);
        rig.stances.spots = List.of(near, SPOT);
        rig.stances.reaches = (g, p) -> rig.stances.spots.contains(p.cell());
        rig.goTo(Goal.reachToBreak(hanging(rig, 9)));
        rig.tick();
        assertEquals("bot", owner(rig, SPOT));
        assertEquals("other", owner(rig, near));
    }

    @Test
    void aClaimedStandIsStillTakenWhenItIsTheOnlyOne() {
        NavRig rig = flat();
        rig.claims.claim(ClaimKey.stand(SPOT), "other", 0);
        rig.stances.spots = List.of(SPOT);
        rig.stances.reaches = (g, p) -> p.cell().equals(SPOT);
        GoToAction walk = rig.goTo(Goal.reachToBreak(hanging(rig, 9)));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
    }

    @Test
    void aStandClaimedWhileThePlanSearchedIsPlannedAgainWithItsPrice() {
        NavRig rig = flat().floor(46, 90, -3, 3, 64);
        Cell near = new Cell(80, 64, 0), far = new Cell(84, 64, 0);
        rig.stances.spots = List.of(near, far);
        rig.stances.reaches = (g, p) -> rig.stances.spots.contains(p.cell());
        rig.deadline = 0;
        GoToAction walk = rig.goTo(Goal.reachToBreak(hanging(rig, 82)));
        rig.tick();
        assertEquals(0, rig.count("plan_finished"), "still searching");
        rig.claims.claim(ClaimKey.stand(near), "other", rig.now);
        rig.deadline = Long.MAX_VALUE;
        for (int i = 0; i < 3; i++) rig.tick();
        assertEquals("bot", owner(rig, far));
        assertEquals(2, rig.count("plan_accepted"), "one plan more, then it knows");
        assertEquals(Action.Status.RUNNING, walk.status());
    }

    @Test
    void aReachAnyGoalIsOnePlanAndSaysWhichTargetsTheStandServes() {
        NavRig rig = flat();
        Cell one = hanging(rig, 9), two = hanging(rig, 30);
        rig.stances.spots = List.of(new Cell(29, 64, 0), SPOT);
        rig.stances.reaches = (g, p) -> g.target().equals(one) && p.cell().equals(SPOT);
        GoToAction walk = rig.goTo(Goal.reachToBreakAny(Set.of(one, two)));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(SPOT, walk.outcome().spot());
        assertEquals(Set.of(one), walk.outcome().targets());
        assertTrue(walk.detail().contains("targets=1"), walk.detail());
        assertEquals(1, walk.outcome().plans());
        assertEquals(2, rig.named("plan_accepted").get(0).fields().get("stands"));
    }

    @Test
    void aReachAnyGoalIsDoneWithoutAWalkOnlyWhenEveryTargetIsGone() {
        NavRig rig = flat();
        Set<Cell> both = Set.of(new Cell(9, 66, 0), new Cell(30, 66, 0));
        GoToAction walk = rig.goTo(Goal.reachToBreakAny(both));
        rig.tick();
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(Set.of(), walk.outcome().targets());
        hanging(rig, 30);
        walk = rig.goTo(Goal.reachToBreakAny(both));
        rig.tick();
        assertEquals(GoToAction.NO_SPOT, walk.reason());
    }

    @Test
    void aFailedReachNamesNoTargets() {
        NavRig rig = flat();
        rig.stances.spots = List.of(SPOT);
        GoToAction walk = rig.goTo(Goal.reachToBreak(hanging(rig, 9)));
        rig.run(walk, 400);
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
        assertEquals(Set.of(), walk.outcome().targets());
    }

    @Test
    void aStandThatDoesNotWorkIsDroppedUntilAChangeBesideIt() {
        NavRig rig = flat();
        Cell other = new Cell(40, 64, 0);
        rig.stances.spots = List.of(SPOT, other);
        GoToAction walk = rig.goTo(Goal.reachToBreak(hanging(rig, 9)));
        while (rig.count("plan_accepted") < 2 && walk.status() == Action.Status.RUNNING) rig.tick();
        assertEquals("40,64,0", rig.named("plan_accepted").get(1).fields().get("goal"), "planned over the rest");
        rig.block(8, 66, 0, "minecraft:stone");
        rig.block(20, 64, 0, "minecraft:stone");
        rig.tick();
        assertEquals(2, rig.named("plan_accepted").getLast().fields().get("stands"), "a stand again, as new");
        assertEquals("bot", owner(rig, SPOT));
        assertEquals("", owner(rig, other), "the claim moved along");
    }
}
