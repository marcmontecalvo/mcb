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

    /** Up the column and off it to one side, with nothing behind it: the speed of the way in is not to carry the body out there. */
    @ParameterizedTest
    @CsvSource({"1,1,1", "1,2,1", "1,3,1", "1,6,1", "3,1,1", "3,2,1", "3,3,1", "3,6,1", "6,1,1", "6,2,1", "6,3,1", "6,6,1",
        "1,1,0", "1,2,0", "3,1,0", "3,2,0", "3,3,0", "6,1,0", "6,2,0", "6,3,0", "6,6,0"})
    void theBodyLeavesTheColumnOnTheSideItsWayLeadsTo(int runUp, int height, int stepUp) {
        for (int x = -runUp - 2; x <= 0; x++) for (int z = -1; z <= 1; z++) rig.block(x, 63, z, "minecraft:stone");
        for (int y = 64; y < 64 + height; y++) rig.block(0, y, 0, SCAFFOLD);
        int out = 64 + height - 1 + stepUp;
        for (int z = 1; z <= 4; z++) rig.block(0, out - 1, z, "minecraft:stone");
        rig.player.place(-runUp + .5, 64, .5);
        rig.settle();
        List<Spot> way = new ArrayList<>();
        for (int x = -runUp; x < 0; x++) way.add(new Spot(x, 64, 0));
        for (int y = 1; y < height; y++) way.add(new Spot(0, 64 + y, 0));
        if (height == 1) way.add(new Spot(0, 64, 0));
        if (stepUp == 1) way.add(new Spot(0, 64 + height, 0));
        for (int z = 1; z <= 3; z++) way.add(new Spot(0, out, z));
        String said = rig.motors.startRoute(MotorRig.route(way.toArray(Spot[]::new)));
        assertEquals("", said, way.toString());
        MotorStatus end = rig.run(300);
        for (int i = 0; i < 40; i++) rig.tick();
        String at = "%.2f %.2f %.2f %s".formatted(rig.player.x(), rig.player.y(), rig.player.z(), end);
        assertTrue(rig.player.y() >= 63.9, "fell to " + at);
        assertEquals(MotorStatus.State.DONE, end.state(), at);
        assertEquals(out, rig.player.y(), .1, at);
    }

    /** In the column with the speed of the step into it, the way straight up, and the body looks along its motion, across it or against it. */
    @ParameterizedTest
    @CsvSource({"0", "45", "90", "135", "180", "-45", "-90", "-135"})
    void withSpeedOutwardTheBodyHoldsItselfInTheColumn(double yaw) {
        for (int y = 30; y <= 70; y++) rig.block(0, y, 0, SCAFFOLD);
        rig.player.place(.39, 64.4, .5);
        rig.player.yaw(yaw);
        rig.player.velocity(-.12, .1, 0);
        List<Spot> way = new ArrayList<>();
        for (int y = 64; y <= 71; y++) way.add(new Spot(0, y, 0));
        assertEquals("", rig.motors.startRoute(MotorRig.route(way.toArray(Spot[]::new))));
        MotorStatus end = rig.run(200);
        assertTrue(rig.player.y() >= 64, "fell to %.2f %.2f %.2f %s".formatted(rig.player.x(), rig.player.y(), rig.player.z(), end));
        assertEquals(MotorStatus.State.DONE, end.state(), String.valueOf(end));
    }

    /**
     * Up one column, over into the next and on up, over a deep drop: the speed of the step across carried eight bots of the two live builds out on
     * the far side, and all fell to their death (December 31). They looked across their own motion, and then no key was held against it.
     */
    @ParameterizedTest
    @CsvSource({"1,1", "1,2", "1,3", "2,1", "2,2", "2,3", "3,1", "3,2", "3,3", "4,1", "4,2", "5,3"})
    void fromOneColumnIntoTheNextTheBodyStaysInIt(int before, int after) {
        int over = 64 + before, top = over + after;
        for (int y = 64; y <= over + 1; y++) rig.block(1, y, 0, SCAFFOLD);
        for (int y = 30; y < top; y++) rig.block(0, y, 0, SCAFFOLD);
        rig.block(1, 63, 0, "minecraft:stone");
        for (int z = 1; z <= 3; z++) rig.block(0, top - 1, z, "minecraft:stone");
        for (double yaw : new double[] {0, 90, 180, -90, 45, -135}) for (double side : new double[] {0, .15, -.15}) {
            rig.player.place(1.5 + side, 64, .5 - side);
            rig.player.yaw((float) yaw);
            rig.settle();
            List<Spot> way = new ArrayList<>();
            for (int y = 64; y <= over; y++) way.add(new Spot(1, y, 0));
            for (int y = over; y <= top; y++) way.add(new Spot(0, y, 0));
            for (int z = 1; z <= 3; z++) way.add(new Spot(0, top, z));
            assertEquals("", rig.motors.startRoute(MotorRig.route(way.toArray(Spot[]::new))), way.toString());
            MotorStatus end = rig.run(300);
            String at = "yaw %.0f side %.2f: %.2f %.2f %.2f %s".formatted(yaw, side, rig.player.x(), rig.player.y(), rig.player.z(), end);
            assertTrue(rig.player.y() >= 63.9, "fell, " + at);
            assertEquals(MotorStatus.State.DONE, end.state(), at);
        }
    }

    /**
     * By a hair on the rim of a column's step, facing away, with the last of its speed outward, and the way leads up: it turns
     * and steps in before it jumps. Two bots jumped at once, came down past the rim and died (live tower, December 30).
     */
    @ParameterizedTest
    @CsvSource({"0,180", "0,90", "0,0", ".02,180", ".03,180", ".02,-90"})
    void onTheRimTheBodyTurnsBeforeItJumps(double outward, double yaw) {
        for (int y = 30; y <= 66; y++) rig.block(0, y, 0, SCAFFOLD);
        rig.player.place(.5, 64, -.29 + outward);
        rig.player.yaw(yaw);
        rig.settle();
        rig.player.velocity(0, -.08, -outward);
        assertEquals("", rig.motors.startRoute(MotorRig.route(new Spot(0, 64, 0), new Spot(0, 65, 0), new Spot(0, 66, 0))));
        MotorStatus end = rig.run(200);
        for (int i = 0; i < 40; i++) rig.tick();
        String at = "%.2f %.2f %.2f %s".formatted(rig.player.x(), rig.player.y(), rig.player.z(), end);
        assertTrue(rig.player.y() >= 65.9, "fell to " + at);
        assertEquals(MotorStatus.State.DONE, end.state(), at);
    }
}
