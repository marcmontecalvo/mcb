package com.vulpine.mcb.core.sim.motor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.nav.MotorStatus;
import com.vulpine.mcb.core.nav.Spot;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * A walk that ends inside a climbing column at the edge of a drop: the body must stay there once the walk is over. A bot of
 * the live tower ran into a scaffold column, was called arrived while it still drifted, and fell 28 blocks (December 30).
 */
class ClimbEndTest {
    private static final String SCAFFOLD = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";

    private final MotorRig rig = new MotorRig();

    @ParameterizedTest
    @CsvSource({"1,1", "1,2", "1,3", "1,6", "3,1", "3,2", "3,3", "3,6", "6,1", "6,2", "6,3", "6,6"})
    void theBodyStaysInTheColumnItsWalkEndsIn(int runUp, int height) {
        rig.floor(-runUp - 2, 0);
        for (int y = 64; y <= 64 + height; y++) rig.block(0, y, 0, SCAFFOLD);
        rig.player.place(-runUp + .5, 64, .5);
        rig.settle();
        List<Spot> way = new ArrayList<>();
        for (int x = -runUp; x < 0; x++) way.add(new Spot(x, 64, 0));
        for (int y = 1; y <= height; y++) way.add(new Spot(0, 64 + y, 0));
        assertEquals("", rig.motors.startRoute(MotorRig.route(way.toArray(Spot[]::new))));
        MotorStatus end = rig.run(200);
        assertEquals(MotorStatus.State.DONE, end.state(), String.valueOf(end));
        for (int i = 0; i < 40; i++) rig.tick();
        assertTrue(rig.player.y() >= 64 + height - .1,
            "fell to %.2f %.2f %.2f".formatted(rig.player.x(), rig.player.y(), rig.player.z()));
    }
}
