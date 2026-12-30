package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * An animal standing in a one-wide gap: the route motor walking into it is the push; when that makes no progress the
 * body shoves it aside with a hit, as a player would, and walks on. People, pets, named animals, our own bodies and
 * anything that is not a farm animal are never hit: the walk goes round them or ends {@code body_in_way}.
 */
class NavigatorBlockerTest {
    private static NavRig corridor() {
        return NavRig.scripted().floor(0, 20, 0, 0, 64);
    }

    private static Entity cow(String id, double x, double z) {
        return new Entity(id, "minecraft:cow", x, 64, z, .9, 1.4, null, false, false);
    }

    /** The walk is under way; the route then makes no progress at the edge into point 3 (x 2 to 3). */
    private static GoToAction noProgress(NavRig rig) {
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 3, List.of(), List.of());
        rig.tick();
        return walk;
    }

    private static void stall(NavRig rig, GoToAction walk, int max) {
        for (int i = 0; i < max && walk.status() == Action.Status.RUNNING; i++) {
            rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.FOLLOWING, "", 1, List.of(), List.of());
            rig.tick();
        }
    }

    @Test
    void anUnnamedAnimalBlockingTheStepIsShovedAndTheWalkGoesOn() {
        NavRig rig = corridor();
        rig.entities.add(cow("u1", 3.5, 0.5));
        GoToAction walk = noProgress(rig);
        assertEquals(List.of("u1"), rig.scripted.strikes);
        assertEquals(Action.Status.RUNNING, walk.status());
        assertEquals(2, rig.count("plan_accepted"), "it walks the same way again");
        assertEquals(0, (int) rig.named("plan_accepted").get(1).fields().get("excluded"), "the edge is not held against");
        NavRig.Event shove = rig.named("nav_shove").get(0);
        assertEquals("u1", shove.fields().get("entity"));
        assertEquals("minecraft:cow", shove.fields().get("type"));
        assertEquals("", shove.fields().get("result"));
    }

    @Test
    void anAnimalThatComesBackIsHitAgainEachTimeItStopsTheWalk() {
        NavRig rig = corridor();
        rig.entities.add(cow("u1", 3.5, 0.5));
        GoToAction walk = noProgress(rig);
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 3, List.of(), List.of());
        rig.tick();
        assertEquals(List.of("u1", "u1"), rig.scripted.strikes, "it dies before it can block forever");
        assertEquals(Action.Status.RUNNING, walk.status());
    }

    @Test
    void aLandedHitIsTheWalkActingSoItIsNotNamedBodyInWay() {
        NavRig rig = corridor();
        rig.entities.add(cow("u1", 3.5, 0.5));
        GoToAction walk = noProgress(rig);
        stall(rig, walk, 400);
        assertEquals(GoToAction.STUCK, walk.reason(), "what stalled it afterwards is the walk's own");
    }

    @Test
    void onlyTheAnimalInTheWayIsHitNotTheOneBesideTheStep() {
        NavRig rig = corridor();
        rig.entities.add(cow("beside", 3.5, 2.5));
        rig.entities.add(cow("u1", 3.5, 0.5));
        noProgress(rig);
        assertEquals(List.of("u1"), rig.scripted.strikes);
    }

    @Test
    void ofTwoAnimalsInTheWayTheNearerIsHit() {
        NavRig rig = corridor();
        rig.entities.add(cow("far", 4.1, 0.5));
        rig.entities.add(cow("near", 3.2, 0.5));
        noProgress(rig);
        assertEquals(List.of("near"), rig.scripted.strikes);
    }

    @Test
    void whoeverCannotBeHitIsNeverHitAndTheWalkEndsBodyInWay() {
        List<Entity> blockers = List.of(
            new Entity("named", "minecraft:cow", 3.5, 64, 0.5, .9, 1.4, null, false, true),
            new Entity("pet", "minecraft:horse", 3.5, 64, 0.5, 1.4, 1.6, null, false, false, Set.of(Entity.TAMED)),
            new Entity("person", "minecraft:player", 3.5, 64, 0.5, .6, 1.8, null, true, false),
            new Entity("ours", "minecraft:player", 3.5, 64, 0.5, .6, 1.8, "bot2", true, false),
            new Entity("villager", "minecraft:villager", 3.5, 64, 0.5, .6, 1.95, null, false, false));
        for (Entity blocker : blockers) {
            NavRig rig = corridor();
            rig.entities.add(blocker);
            GoToAction walk = noProgress(rig);
            stall(rig, walk, 400);
            assertEquals(List.of(), rig.scripted.strikes, blocker.uuid());
            assertEquals(GoToAction.BODY_IN_WAY, walk.reason(), blocker.uuid());
            assertEquals(0, rig.count("nav_shove"), blocker.uuid());
        }
    }

    /** The one who sent the walk can ask its own to leave the way; a walk nobody hinders has nothing to ask for. */
    @Test
    void aWalkATeammateHoldsUpNamesTheRestOfItsWay() {
        NavRig rig = corridor();
        rig.entities.add(new Entity("ours", "minecraft:player", 3.5, 64, 0.5, .6, 1.8, "bot2", true, false));
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        assertEquals(List.of(), walk.heldUp());
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_body_ahead", 3, List.of(), List.of());
        rig.tick();
        assertEquals(new Cell(2, 64, 0), walk.heldUp().getFirst());
        assertEquals(new Cell(8, 64, 0), walk.heldUp().getLast());
    }

    @Test
    void anAnimalWedgedBesideAPersonIsLeftAlone() {
        NavRig rig = corridor();
        rig.entities.add(cow("u1", 3.5, 0.5));
        rig.entities.add(new Entity("person", "minecraft:player", 3.0, 64, 0.5, .6, 1.8, null, true, false));
        GoToAction walk = noProgress(rig);
        stall(rig, walk, 400);
        assertEquals(List.of(), rig.scripted.strikes, "the swing could hit the person");
        assertEquals(GoToAction.BODY_IN_WAY, walk.reason());
    }

    @Test
    void aHitTheBodyCouldNotLandLeavesTheWalkHinderedByTheAnimal() {
        NavRig rig = corridor();
        rig.entities.add(cow("u1", 3.5, 0.5));
        rig.scripted.strikeResult = "no_line_of_sight";
        GoToAction walk = noProgress(rig);
        assertEquals("no_line_of_sight", rig.named("nav_shove").get(0).fields().get("result"));
        stall(rig, walk, 400);
        assertEquals(GoToAction.BODY_IN_WAY, walk.reason());
        assertEquals("route_no_progress", walk.outcome().motorReason());
    }

    @Test
    void aWalkBlockedByATeammateExcludesTheEdgeForThisWalkAndRoutesAround() {
        NavRig rig = NavRig.scripted().floor(0, 10, 0, 1, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        rig.entities.add(new Entity("ours", "minecraft:player", 3.5, 64, 0.5, .6, 1.8, "bot2", true, false));
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 3, List.of(), List.of());
        rig.tick();
        assertEquals(List.of(), rig.scripted.strikes);
        assertEquals(2, rig.count("plan_accepted"));
        assertEquals(1, (int) rig.named("plan_accepted").get(1).fields().get("excluded"));
        RouteOrder replanned = rig.motor.routes.getLast();
        assertTrue(replanned.points().stream().anyMatch(p -> p.z() == 1), "routes around teammate via z=1: " + replanned.points());
        assertFalse(replanned.points().contains(new Spot(3, 64, 0)), "avoids blocked cell: " + replanned.points());
        rig.nav.cancel();
        rig.tick();
        rig.entities.clear();
        rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        assertEquals(0, (int) rig.named("plan_accepted").get(2).fields().get("excluded"), "did not pollute EdgeHistory");
    }

    private static NavRig sealedScaffoldShaft() {
        NavRig rig = NavRig.scripted().floor(1, 5, -1, 1, 65);
        rig.block(0, 63, 0, "minecraft:stone");
        rig.block(0, 64, 0, "minecraft:scaffolding");
        rig.block(0, 65, 0, "minecraft:scaffolding");
        rig.block(0, 68, 0, "minecraft:bedrock");
        for (int y = 66; y <= 67; y++) {
            rig.block(-1, y, 0, "minecraft:bedrock");
            rig.block(0, y, -1, "minecraft:bedrock");
            rig.block(0, y, 1, "minecraft:bedrock");
        }
        rig.block(1, 67, 0, "minecraft:bedrock");
        rig.body.at(0.7, 66.0, 0.7).onGround(true);
        rig.entities.add(new Entity("ours", "minecraft:player", 0.3, 66.0, 0.3, .6, 1.8, "bot2", true, false));
        return rig;
    }

    @Test
    void aSealedScaffoldingShaftWedgedByATeammateBreaksTheScaffoldAfterClearingExclusions() {
        NavRig rig = sealedScaffoldShaft();
        GoToAction walk = rig.goTo(NavRig.standOn(4, 65, 0));
        rig.tick();
        assertEquals(1, rig.motor.routes.size());
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 1, List.of(), List.of());
        for (int i = 0; i < 5 && rig.motor.routes.size() < 2; i++) rig.tick();
        assertEquals(2, rig.motor.routes.size(), "cleared exclusions and replanned same shaft");
        assertEquals(0, rig.motor.steps.size());
        assertEquals(Action.Status.RUNNING, walk.status());

        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 1, List.of(), List.of());
        rig.tick();
        assertEquals(1, rig.motor.steps.size(), "breaks scaffold downward after clearing exclusions");
        StepOrder step = rig.motor.steps.getFirst();
        assertEquals("downward", step.kind());
        assertEquals(List.of(new Cell(0, 65, 0)), step.breaks());
        assertEquals(1, rig.count("spot_cleared"));
    }

    @Test
    void aProtectedScaffoldingBlockInASealedShaftIsNeverBrokenAndWalkEndsBodyInWay() {
        NavRig rig = sealedScaffoldShaft();
        WalkRules rules = WalkRules.OPEN.withProtected(Set.of(new Cell(0, 65, 0)));
        GoToAction walk = rig.goTo(NavRig.standOn(4, 65, 0), rules);
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 1, List.of(), List.of());
        for (int i = 0; i < 5 && rig.motor.routes.size() < 2; i++) rig.tick();
        assertEquals(2, rig.motor.routes.size());

        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 1, List.of(), List.of());
        for (int i = 0; i < 5 && walk.status() == Action.Status.RUNNING; i++) rig.tick();
        assertEquals(List.of(), rig.motor.steps);
        assertEquals(Action.Status.FAILED, walk.status());
        assertEquals(GoToAction.BODY_IN_WAY, walk.reason());
    }
}
