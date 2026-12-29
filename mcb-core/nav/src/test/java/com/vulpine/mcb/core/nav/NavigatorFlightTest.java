package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.GlideMotor;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** When a walk takes to the air, and what it does once the body is down again. The motor's part is scripted. */
class NavigatorFlightTest {
    private static final Cell FAR = new Cell(1000, 64, 0);
    private final NavRig rig = NavRig.scripted().floor(-8, 1010, -8, 8, 64);

    NavigatorFlightTest() {
        rig.sky = (x, z) -> 64;
        rig.body.wings(400, 20);
    }

    private GoToAction go(Cell to) { return rig.goTo(Goal.near(to, 2)); }

    private void flight(MotorStatus.State state, String reason, String detail) {
        rig.report(MotorStatus.Kind.FLIGHT, state, reason, 0, List.of(), List.of(), detail);
        rig.tick();
    }

    private void ticks(int n) { for (int i = 0; i < n; i++) rig.tick(); }

    @Test
    void aFarPlaceIsFlownToAndTheRestWalked() {
        rig.floor(980, 1010, -8, 8, 64);
        var walk = go(FAR);
        ticks(1);
        assertEquals(1, rig.motor.flights.size());
        var order = rig.motor.flights.getFirst();
        assertEquals(new Spot(1000, 64, 0), order.target());
        assertEquals(20, order.rockets());
        rig.body.onGround(false);
        for (int x = 0; x < 990; x += 3) {
            rig.body.at(x, 100, .5);
            flight(MotorStatus.State.FOLLOWING, "", GlideMotor.COMMITTED);
        }
        rig.body.at(990.5, 64, .5).onGround(true);
        flight(MotorStatus.State.DONE, "", "");
        assertTrue(walk.status() == GoToAction.Status.RUNNING, walk.outcome() + " " + rig.events);
        assertInstanceOf(RouteOrder.class, rig.scripted.orders.getLast(), () -> "" + rig.events);
        assertEquals(1, rig.count("flight_finished"));
    }

    @Test
    void withoutWingsRocketsOrSkyItWalks() {
        rig.body.wings(0, 20);
        go(FAR);
        ticks(2);
        rig.body.wings(400, 2);
        go(FAR);
        ticks(2);
        rig.body.wings(400, 20);
        rig.sky = (x, z) -> 90;
        go(FAR);
        ticks(2);
        assertEquals(0, rig.motor.flights.size());
        assertEquals(List.of("few_rockets", "no_sky"), rig.named("flight_not_taken").stream().map(e -> e.fields().get("reason")).toList());
        rig.sky = (x, z) -> 64;
        go(new Cell(50, 64, 0));
        ticks(2);
        assertEquals(0, rig.motor.flights.size(), "near enough to walk");
    }

    @Test
    void whatIsKeptForTheOwnerIsNotFlownWith() {
        for (String item : List.of(ItemIds.ELYTRA, ItemIds.ROCKET)) {
            rig.goTo(Goal.near(FAR, 2), WalkRules.OPEN.withReserved(Map.of(item, 18)));
            ticks(2);
        }
        assertEquals(0, rig.motor.flights.size());
    }

    @Test
    void aMobDoesNotBreakOffAFlightInTheAir() {
        go(FAR);
        ticks(1);
        rig.entities.add(new Entity("z", "minecraft:creeper", 1.5, 64, .5, .6, 1.7, null, false, false));
        int orders = rig.scripted.orders.size();
        flight(MotorStatus.State.FOLLOWING, "", GlideMotor.COMMITTED);
        assertEquals(List.of(), rig.motor.cancels);
        assertEquals(orders, rig.scripted.orders.size());
    }

    @Test
    void aFlightThatBroughtItNowhereTwiceIsNotTriedAgain() {
        var walk = go(FAR);
        ticks(1);
        flight(MotorStatus.State.NEEDS_REPLAN, "flight_did_not_launch", "");
        assertEquals(2, rig.motor.flights.size());
        flight(MotorStatus.State.NEEDS_REPLAN, "flight_did_not_launch", "");
        assertEquals(2, rig.motor.flights.size());
        assertInstanceOf(RouteOrder.class, rig.scripted.orders.getLast(), () -> "" + rig.events);
        assertTrue(walk.status() == GoToAction.Status.RUNNING, () -> walk.outcome() + " " + rig.events);
    }

    @Test
    void aStoppedFlightIsLandedBeforeThePlanGoesOn() {
        rig.floor(390, 420, -8, 8, 64);
        go(FAR);
        ticks(1);
        rig.body.at(400.5, 90, .5).onGround(false);
        flight(MotorStatus.State.NEEDS_REPLAN, "flight_out_of_rockets", GlideMotor.COMMITTED);
        ticks(5);
        assertEquals(1, rig.scripted.orders.size());
        rig.body.at(400.5, 64, .5).onGround(true).wings(300, 0);
        flight(MotorStatus.State.NEEDS_REPLAN, "flight_out_of_rockets", "");
        ticks(2);
        assertInstanceOf(RouteOrder.class, rig.scripted.orders.getLast(), () -> "" + rig.events);
    }

    @Test
    void sentElsewhereInTheAirItComesDownAndSetsOutAgain() {
        go(FAR);
        ticks(1);
        flight(MotorStatus.State.FOLLOWING, "", GlideMotor.COMMITTED);
        assertTrue(rig.nav.redirect(Goal.near(new Cell(990, 64, 0), 2)));
        flight(MotorStatus.State.FOLLOWING, "", GlideMotor.COMMITTED);
        assertEquals(List.of(), rig.motor.cancels, "as good as the same place");
        assertTrue(rig.nav.redirect(Goal.near(new Cell(0, 64, 900), 2)));
        flight(MotorStatus.State.FOLLOWING, "", GlideMotor.COMMITTED);
        assertEquals(List.of("redirected"), rig.motor.cancels);
        flight(MotorStatus.State.NEEDS_REPLAN, "redirected", "");
        ticks(2);
        assertEquals(new Spot(0, 64, 900), rig.motor.flights.getLast().target());
    }

    @Test
    void aMotorThatWillNotFlyLeavesTheBodyWalking() {
        rig.scripted.refusal = "no_flights";
        go(FAR);
        ticks(3);
        assertInstanceOf(RouteOrder.class, rig.scripted.orders.getLast(), () -> "" + rig.events);
        assertEquals(1, rig.motor.flights.size());
    }
}
