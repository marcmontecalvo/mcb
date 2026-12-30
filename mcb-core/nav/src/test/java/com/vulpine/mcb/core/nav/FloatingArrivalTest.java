package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A walk that ends on open water, where the body bobs up and down (run 20261229T235406612692Z ended "unreachable" at its goal). */
class FloatingArrivalTest {
    private final NavRig rig = NavRig.scripted();
    private final GoToAction walk;

    FloatingArrivalTest() {
        rig.world.fill(new Box(new Cell(-6, 50, -6), new Cell(6, 63, 6)), "minecraft:water")
            .fill(new Box(new Cell(-6, 64, -6), new Cell(6, 70, 6)), "minecraft:air");
        rig.body.at(.5, 62.6, .5).onGround(false).condition(FakeBody.WET); // sunk under the surface stance
        walk = rig.goTo(Goal.near(new Cell(0, 64, 0), 0));
        rig.tick();
    }

    /** The route and then the centring: the motor is done, the body at the bottom of its bob. */
    private void motorDone() {
        if (!rig.scripted.orders.isEmpty()) rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 1, List.of(), List.of());
        for (int i = 0; i < 5; i++) rig.tick();
    }

    @Test
    void aBodyAtTheBottomOfItsBobArrivesWhenItComesUp() {
        motorDone();
        assertEquals(Action.Status.RUNNING, walk.status(), walk::reason);
        rig.body.at(.5, 63.9, .5);
        rig.tick();
        assertEquals(Action.Status.DONE, walk.status(), walk::reason);
    }

    @Test
    void oneThatStaysUnderIsNotThere() {
        motorDone();
        int orders = rig.scripted.orders.size();
        for (int i = 0; i < 100 && walk.status() == Action.Status.RUNNING; i++) {
            if (rig.scripted.orders.size() > orders) { // the centring, of a body that will not come up
                orders = rig.scripted.orders.size();
                rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_center_not_grounded", 0, List.of(), List.of());
            }
            rig.tick();
        }
        assertEquals(Action.Status.FAILED, walk.status());
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
    }
}
