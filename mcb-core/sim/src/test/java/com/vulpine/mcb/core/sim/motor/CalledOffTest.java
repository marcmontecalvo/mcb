package com.vulpine.mcb.core.sim.motor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.nav.Spot;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * A walk that is called off beside a drop: the body stays on the block it comes down on. A bot was after an item that went away while
 * it dropped to a ledge; its keys were let go in the air, it slid off the ledge and fell 20 blocks (live tower, December 30).
 */
class CalledOffTest {
    private static final String STONE = "minecraft:stone", SCAFFOLD = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";

    private final MotorRig rig = new MotorRig();

    /** The speeds a drop of three has two blocks over the ledge, the recorded one (.09 at .05 past the middle) among them. */
    @ParameterizedTest
    @CsvSource({".09,-.05", ".08,-.1", ".1,0", ".12,.1", ".15,.2", ".2,.3", ".05,-.2"})
    void theBodyStaysOnTheLedgeItComesDownOn(double speed, double before) {
        rig.floor(2, 6);
        for (int z = -3; z <= 3; z++) rig.block(1, 60, z, STONE);
        rig.player.place(1 + before + .1, 63.23, .5);
        rig.player.velocity(-speed, -.38, 0);
        assertEquals("", rig.motors.startRoute(MotorRig.route(new Spot(1, 61, 0), new Spot(1, 61, 1))));
        rig.motors.cancel("cancelled");
        for (int i = 0; i < 80; i++) rig.tick();
        assertTrue(rig.player.y() >= 60.9, "fell to %.2f %.2f %.2f".formatted(rig.player.x(), rig.player.y(), rig.player.z()));
    }

    /** On the edge of a floor, at a run. */
    @ParameterizedTest
    @CsvSource({"10", "11", "12", "13", "14", "15", "16", "17", "18"})
    void theBodyDoesNotRunOnOverTheEdge(int after) {
        rig.floor(-6, 0);
        rig.block(1, 63, 0, STONE);
        rig.player.place(-4.5, 64, .5);
        rig.settle();
        assertEquals("", rig.motors.startRoute(MotorRig.route(new Spot(-5, 64, 0), new Spot(-4, 64, 0), new Spot(-3, 64, 0), new Spot(-2, 64, 0),
            new Spot(-1, 64, 0), new Spot(0, 64, 0), new Spot(1, 64, 0))));
        for (int i = 0; i < after; i++) rig.tick();
        rig.motors.cancel("cancelled");
        for (int i = 0; i < 40; i++) rig.tick();
        assertTrue(rig.player.y() >= 63.9, "fell to %.2f %.2f %.2f".formatted(rig.player.x(), rig.player.y(), rig.player.z()));
    }

    /** Whoever crouches on a scaffold goes down through it. */
    @ParameterizedTest
    @CsvSource({"6", "8", "10", "12", "14"})
    void onAScaffoldItDoesNotCrouch(int after) {
        rig.floor(-6, -1);
        for (int x = 0; x <= 3; x++) for (int y = 60; y <= 63; y++) rig.block(x, y, 0, SCAFFOLD);
        rig.player.place(-2.5, 64, .5);
        rig.settle();
        assertEquals("", rig.motors.startRoute(MotorRig.route(new Spot(-3, 64, 0), new Spot(-2, 64, 0), new Spot(-1, 64, 0), new Spot(0, 64, 0),
            new Spot(1, 64, 0), new Spot(2, 64, 0))));
        for (int i = 0; i < after; i++) rig.tick();
        rig.motors.cancel("cancelled");
        for (int i = 0; i < 40; i++) rig.tick();
        assertTrue(rig.player.y() >= 63.9, "sank to %.2f %.2f %.2f".formatted(rig.player.x(), rig.player.y(), rig.player.z()));
    }
}
