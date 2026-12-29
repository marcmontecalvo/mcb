package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.body.Leap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.nav.LeapOrder;
import com.vulpine.mcb.core.nav.MotorStatus;
import com.vulpine.mcb.core.nav.MovePolicy;
import com.vulpine.mcb.core.nav.Spot;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Routes, gap jumps, doors and staying afloat, on the real route motor. */
class SimMotorsTest {
    private static final String DOOR = "minecraft:oak_door[facing=east,half=%s,hinge=left,open=false,powered=false]";

    private final MotorRig rig = new MotorRig();

    private static Spot at(int x) {
        return new Spot(x, 64, 0);
    }

    private static Spot[] line(int to) {
        Spot[] spots = new Spot[to + 1];
        for (int x = 0; x <= to; x++) spots[x] = at(x);
        return spots;
    }

    @Test
    void followsARouteToItsEnd() {
        rig.floor(-2, 8).settle();
        assertEquals(MotorStatus.IDLE, rig.motors.status());
        assertEquals("", rig.motors.startRoute(MotorRig.route(line(5))));
        assertEquals(MotorStatus.State.FOLLOWING, rig.motors.status().state());
        assertEquals(MotorStatus.State.DONE, rig.run(100).state());
        assertEquals(5.5, rig.player.x(), .3);
    }

    @Test
    void aNewOrderReplacesTheOldAndACancelStopsTheBody() {
        rig.floor(-2, 8).settle();
        rig.motors.startRoute(MotorRig.route(line(5)));
        for (int i = 0; i < 5; i++) rig.tick();
        assertEquals("", rig.motors.startRoute(MotorRig.route(at(0), at(1))));
        rig.motors.cancel("changed_mind");
        assertEquals(MotorStatus.State.NEEDS_REPLAN, rig.motors.status().state());
        assertEquals("changed_mind", rig.motors.status().reason());
        for (int i = 0; i < 10; i++) rig.tick();
        assertEquals(0, rig.player.vx(), .01);
    }

    @Test
    void aSweptStopCarriesTheMotorsDetailUntilTheNextOrder() {
        rig.floor(-2, 8).settle();
        // A diagonal between two walls: no body fits through the corner, so the sweep refuses it.
        for (int y = 64; y <= 65; y++) rig.block(1, y, 0, "minecraft:stone").block(0, y, 1, "minecraft:stone");
        rig.motors.startRoute(MotorRig.route(at(0), new Spot(1, 64, 1)));
        assertEquals("", rig.motors.status().detail());
        MotorStatus stopped = rig.run(20);
        assertEquals("route_swept_geometry_unknown_or_unsafe", stopped.reason(), String.valueOf(stopped));
        assertTrue(stopped.detail().startsWith("site=") && stopped.detail().contains("from=0,64,0 to=1,64,1"),
            stopped.detail());
        rig.motors.cancel("changed_mind");
        assertEquals(stopped.detail(), rig.motors.status().detail(), "a cancel after the stop keeps the stop and its detail");
        assertEquals("", rig.motors.startRoute(MotorRig.route(at(0), at(-1))));
        assertEquals("", rig.motors.status().detail(), "a new order starts without one");
    }

    @Test
    void refusesAMalformedRoute() {
        assertFalse(rig.motors.startRoute(MotorRig.route(at(0), at(4))).isEmpty());
        assertEquals(MotorStatus.IDLE, rig.motors.status());
    }

    @Test
    void opensADoorOnTheWayAndShutsItBehind() {
        rig.floor(-2, 8).block(2, 64, 0, DOOR.formatted("lower")).block(2, 65, 0, DOOR.formatted("upper")).settle();
        rig.motors.startRoute(MotorRig.route(line(6)));
        boolean opened = false;
        for (int i = 0; i < 100 && rig.motors.active(); i++) {
            rig.tick();
            opened |= rig.state(2, 64, 0).contains("open=true");
        }
        for (int i = 0; i < 5; i++) rig.tick();
        assertTrue(opened);
        assertEquals(MotorStatus.State.DONE, rig.motors.status().state());
        assertTrue(rig.state(2, 64, 0).contains("open=false"));
    }

    private static final String IRON = "minecraft:iron_door[facing=east,half=lower,hinge=left,open=false,powered=false]";

    private void ironDoor(String lever, int x) {
        rig.floor(-2, 8).block(2, 64, 0, IRON).block(2, 65, 0, "minecraft:air");
        for (int y = 64; y <= 66; y++) rig.block(2, y, 1, "minecraft:stone").block(2, y, -1, "minecraft:stone");
        rig.block(x, 65, 1, lever).settle();
    }

    @Test
    void pressesTheButtonOfAnIronDoorOnTheWay() {
        ironDoor("minecraft:stone_button[face=wall,facing=west,powered=false]", 1);
        rig.motors.startRoute(MotorRig.route(line(6)));
        assertEquals(MotorStatus.State.DONE, rig.run(100).state());
        for (int i = 0; i < 20; i++) rig.tick();
        assertEquals(IRON, rig.state(2, 64, 0));
        assertTrue(rig.state(1, 65, 1).contains("powered=false"));
    }

    @Test
    void aLeverThatIsStillInReachBehindTheDoorIsPutBack() {
        ironDoor("minecraft:lever[face=wall,facing=west,powered=false]", 1);
        rig.block(2, 65, 1, "minecraft:glass").block(2, 64, 1, "minecraft:stone");
        rig.block(1, 65, 1, "minecraft:air").block(1, 64, 1, "minecraft:lever[face=wall,facing=west,powered=false]");
        rig.motors.startRoute(MotorRig.route(line(6)));
        assertEquals(MotorStatus.State.DONE, rig.run(100).state());
        assertTrue(rig.state(2, 64, 0).contains("open=true"), "nobody reaches round the wall: it stays open");
        rig.motors.startRoute(MotorRig.route(at(6), at(5), at(4), at(3), at(2), at(1), at(0), at(-1)));
        assertEquals(MotorStatus.State.DONE, rig.run(100).state());
        assertEquals(IRON, rig.state(2, 64, 0));
        assertTrue(rig.state(1, 64, 1).contains("powered=false"));
    }

    @Test
    void aDoorThatIsToStayShutIsAWall() {
        rig.floor(-2, 8).block(2, 64, 0, DOOR.formatted("lower")).block(2, 65, 0, DOOR.formatted("upper")).settle();
        rig.keepShut = Set.of(new Cell(2, 65, 0));
        rig.motors.startRoute(MotorRig.route(line(6)));
        MotorStatus status = rig.run(200);
        assertEquals(MotorStatus.State.NEEDS_REPLAN, status.state());
        assertTrue(rig.state(2, 64, 0).contains("open=false"));
    }

    @Test
    void jumpsOneAndTwoBlockGaps() {
        for (int width = 1; width <= 2; width++) {
            MotorRig jumper = new MotorRig().floor(-4, 0).floor(width + 1, width + 6).settle();
            for (int x = 1; x <= width; x++) jumper.world.fill(new Box(new Cell(x, 60, -4), new Cell(x, 63, 4)), "minecraft:air");
            assertEquals("", jumper.motors.startLeap(new LeapOrder("g", Leap.GAP, at(0), at(width + 1), MotorRig.MOVES)));
            MotorStatus status = jumper.run(130);
            assertEquals("", status.reason());
            assertEquals(MotorStatus.State.DONE, status.state());
            assertTrue(jumper.player.x() > width + 1);
        }
    }

    @Test
    void gapsTheBodyMayNotOrCannotJumpAreRefused() {
        MovePolicy walkOnly = new MovePolicy(true, false, true, 3, 2, true, true);
        assertEquals("leap_permission", rig.motors.startLeap(new LeapOrder("g", Leap.GAP, at(0), at(3), walkOnly)));
        rig.floor(-4, 8).settle();
        rig.motors.startLeap(new LeapOrder("g", Leap.GAP, at(0), at(2), MotorRig.MOVES));
        assertEquals("leap_geometry_changed_or_unknown", rig.run(5).reason());
        for (int x = 1; x <= 2; x++) rig.world.fill(new Box(new Cell(x, 60, -4), new Cell(x, 63, 4)), "minecraft:air");
        rig.food = 6;
        rig.motors.startLeap(new LeapOrder("g", Leap.GAP, at(0), at(3), MotorRig.MOVES));
        assertEquals("leap_food", rig.run(5).reason());
        rig.food = 20;
        rig.player.place(.5, 65, .5);
        rig.motors.startLeap(new LeapOrder("g", Leap.GAP, at(0), at(3), MotorRig.MOVES));
        assertEquals("leap_ground", rig.run(2).reason());
        rig.player.place(.5, 64, 2.5);
        rig.motors.startLeap(new LeapOrder("g", Leap.GAP, at(0), at(3), MotorRig.MOVES));
        assertEquals("leap_displaced", rig.run(2).reason());
        rig.player.place(.5, 64, .5);
        rig.motors.startLeap(new LeapOrder("g", Leap.GAP, at(0), at(3), MotorRig.MOVES));
        rig.motors.cancel("stop");
        assertEquals("stop", rig.motors.status().reason());
    }

    @Test
    void aBodyUnderWaterComesUpOnItsOwn() {
        rig.world.fill(new Box(new Cell(-3, 64, -3), new Cell(3, 70, 3)), "minecraft:water[level=0]");
        rig.world.fill(new Box(new Cell(-4, 63, -4), new Cell(4, 63, 4)), "minecraft:stone");
        rig.settle();
        for (int i = 0; i < 200; i++) rig.tick();
        assertTrue(rig.player.y() > 68.5, "at " + rig.player.y());
        assertFalse(rig.player.eyeInWater());
    }
}
