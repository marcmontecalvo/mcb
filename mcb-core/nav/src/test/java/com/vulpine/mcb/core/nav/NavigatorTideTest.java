package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** When a walk rides its water on a Riptide trident, and how it goes on afterwards. The motor's part is scripted. */
class NavigatorTideTest {
    private static final Cell FAR = new Cell(90, 64, 0);
    private final NavRig rig = NavRig.scripted();

    NavigatorTideTest() {
        rig.world.fill(new Box(new Cell(-8, 58, -6), new Cell(100, 63, 6)), "minecraft:stone")
            .fill(new Box(new Cell(-6, 60, -4), new Cell(98, 63, 4)), "minecraft:water")
            .fill(new Box(new Cell(-8, 64, -6), new Cell(100, 70, 6)), "minecraft:air");
        rig.body.at(.5, 63.4, .5).onGround(false).condition(FakeBody.WET);
        trident(2);
    }

    private void trident(int level) {
        rig.body.inventory(new Inventory(Map.of("minecraft:trident", 1), 35, Map.of(),
            List.of(new Inventory.Stack(0, "minecraft:trident", 1, null, List.of(), Map.of("minecraft:riptide", level), "", 200))));
    }

    private GoToAction go() {
        var walk = rig.goTo(Goal.near(FAR, 2));
        rig.tick();
        return walk;
    }

    private void ride(MotorStatus.State state, String reason, int point) {
        rig.report(MotorStatus.Kind.TIDE, state, reason, point, List.of(), List.of());
        rig.tick();
    }

    @Test
    void openWaterIsRiddenAndTheRestSwumOnTheSameRoute() {
        var walk = go();
        assertEquals(1, rig.motor.rides.size(), () -> "" + rig.events);
        var order = rig.motor.rides.getFirst();
        assertEquals(2, order.level());
        assertEquals(new Spot(0, 64, 0), order.points().getFirst());
        assertTrue(order.points().size() > 30);
        Spot to = order.points().get(30);
        rig.body.at(to.x() + .5, 63.4, to.z() + .5);
        ride(MotorStatus.State.FOLLOWING, "", 30);
        rig.report(MotorStatus.Kind.TIDE, MotorStatus.State.DONE, "", 30, List.of(), List.of(), "crowded");
        rig.tick();
        assertEquals(1, rig.motor.rides.size(), "not begun again where somebody was in the way");
        assertEquals(Action.Status.RUNNING, walk.status());
        var on = assertInstanceOf(RouteOrder.class, rig.scripted.orders.getLast());
        assertEquals(to.x(), on.points().getFirst().x());
    }

    @Test
    void anOrderThatOnlyRanOutOfRoomIsFollowedByTheNextAtOnceAndACrowdedOneIsNot() {
        go();
        Spot at = rig.motor.rides.getFirst().points().get(30);
        rig.body.at(at.x() + .5, 63.4, at.z() + .5);
        rig.report(MotorStatus.Kind.TIDE, MotorStatus.State.DONE, "", 30, List.of(), List.of());
        rig.tick();
        rig.tick();
        assertEquals(2, rig.motor.rides.size(), () -> "" + rig.events);
        at = rig.motor.rides.getLast().points().get(20);
        rig.body.at(at.x() + .5, 63.4, at.z() + .5);
        rig.report(MotorStatus.Kind.TIDE, MotorStatus.State.DONE, "", 20, List.of(), List.of(), "crowded");
        rig.tick();
        rig.tick();
        assertEquals(2, rig.motor.rides.size(), () -> "" + rig.events);
    }

    @Test
    void aBodyWashedOffTheRoutePlansAnew() {
        go();
        rig.body.at(20.5, 63.4, 3.5);
        ride(MotorStatus.State.DONE, "", 20);
        for (int i = 0; i < 5 && rig.motor.rides.size() == 1; i++) rig.tick();
        assertEquals(2, rig.count("plan_accepted"));
        assertEquals(20, rig.motor.rides.getLast().points().getFirst().x());
    }

    @Test
    void aRideTheMotorRefusesIsSwum() {
        rig.scripted.refusal = "tide_shape";
        go();
        assertEquals(1, rig.motor.rides.size());
        assertInstanceOf(RouteOrder.class, rig.scripted.orders.getLast());
        assertEquals(1, rig.count("order_refused"));
    }

    @Test
    void withoutRiptideItSwims() {
        trident(0);
        go();
        assertTrue(rig.motor.rides.isEmpty());
        assertInstanceOf(RouteOrder.class, rig.scripted.orders.getLast());
    }

    @Test
    void aSwimmerThatComesToOpenWaterRidesFromThere() {
        rig.world.fill(new Box(new Cell(8, 60, 1), new Cell(8, 66, 4)), "minecraft:stone")
            .fill(new Box(new Cell(8, 60, -4), new Cell(8, 66, -1)), "minecraft:stone"); // too narrow for a throw to go through
        go();
        assertTrue(rig.motor.rides.isEmpty(), () -> "" + rig.motor.rides);
        var swim = assertInstanceOf(RouteOrder.class, rig.scripted.orders.getLast());
        int i = 0;
        while (swim.points().get(i).x() < 10) i++;
        rig.body.at(swim.points().get(i).x() + .5, 63.4, swim.points().get(i).z() + .5);
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.FOLLOWING, "", i + 1, List.of(), List.of());
        rig.tick();
        assertEquals(1, rig.motor.rides.size(), () -> "" + rig.events);
        assertEquals(swim.points().get(i).x(), rig.motor.rides.getFirst().points().getFirst().x());
    }
}
