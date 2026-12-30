package com.vulpine.mcb.core.sim.motor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.nav.MotorStatus;
import com.vulpine.mcb.core.nav.Spot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * On top of a window pane high over the ground. The planner sends bodies there, for one stands on it; but no walk got
 * onto it, for all four corners of the body hang over nothing there. One bot of the live tower tried it twelve times and
 * fell twice (December 30).
 */
class ThinTopTest {
    private static final String PANE = "minecraft:glass_pane[east=false,north=false,south=false,waterlogged=false,west=false]";

    private final MotorRig rig = new MotorRig();

    private void walk(double end, double height, Spot... way) {
        rig.player.place(way[0].x() + .5, way[0].y(), way[0].z() + .5);
        rig.settle();
        assertEquals("", rig.motors.startRoute(MotorRig.route(way)));
        MotorStatus done = rig.run(200);
        for (int i = 0; i < 20; i++) rig.tick();
        String at = "%.2f %.2f %.2f %s".formatted(rig.player.x(), rig.player.y(), rig.player.z(), done);
        assertEquals(MotorStatus.State.DONE, done.state(), at);
        assertEquals(height, rig.player.y(), .01, at);
        assertEquals(end, rig.player.x(), .35, at);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 4})
    void aBodyWalksOntoAPane(int runUp) {
        rig.floor(-6, 0).block(1, 63, 0, PANE);
        Spot[] way = new Spot[runUp + 2];
        for (int i = 0; i < way.length; i++) way[i] = new Spot(i - runUp, 64, 0);
        walk(1.5, 64, way);
    }

    @Test
    void aBodyStepsUpOntoAPane() {
        rig.floor(-6, 0).block(1, 64, 0, PANE);
        walk(1.5, 65, new Spot(-1, 64, 0), new Spot(0, 64, 0), new Spot(1, 65, 0));
    }

    @Test
    void aBodyWalksOverAPaneToTheOtherSide() {
        rig.floor(-6, 0).block(1, 63, 0, PANE).block(2, 63, 0, "minecraft:stone");
        walk(2.5, 64, new Spot(-1, 64, 0), new Spot(0, 64, 0), new Spot(1, 64, 0), new Spot(2, 64, 0));
    }

    @Test
    void aBodyTurnsOnAPane() {
        rig.floor(-6, 0).block(1, 63, 0, PANE).block(1, 63, 1, "minecraft:stone");
        walk(1.5, 64, new Spot(-1, 64, 0), new Spot(0, 64, 0), new Spot(1, 64, 0), new Spot(1, 64, 1));
    }
}
