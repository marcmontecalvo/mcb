package com.vulpine.mcb.core.sim.motor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.nav.MotorStatus;
import com.vulpine.mcb.core.nav.Spot;
import com.vulpine.mcb.core.nav.TideOrder;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The Riptide motor over the simulated player in real water. */
class TideRideTest {
    private final MotorRig rig = new MotorRig();

    /** Water with its surface under y 64, from x0 to x1, this far to each side. */
    private void water(int x0, int x1, int z0, int z1) {
        rig.world.fill(new Box(new Cell(x0 - 1, 58, z0 - 1), new Cell(x1 + 1, 63, z1 + 1)), "minecraft:stone");
        rig.world.fill(new Box(new Cell(x0, 60, z0), new Cell(x1, 63, z1)), "minecraft:water[level=0]");
    }

    private static List<Spot> east(int from, int to) {
        List<Spot> way = new ArrayList<>();
        for (int x = from; x <= to; x++) way.add(new Spot(x, 64, 0));
        return way;
    }

    private String ride(List<Spot> way, int level) {
        rig.riptide = level;
        for (int i = 0; i < 20; i++) rig.tick();
        return rig.motors.startTide(new TideOrder("t", way, level));
    }

    /** A swimmer makes about 2 blocks a second here. */
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void aRiverIsRiddenManyTimesFasterThanItIsSwum(int level) {
        water(-3, 210, -4, 4);
        assertEquals("", ride(east(0, 200), level));
        var end = rig.run(1200);
        assertEquals(MotorStatus.State.DONE, end.state(), end::toString);
        double speed = rig.player.x() / rig.ticks * 20;
        System.out.printf("flight tide level %d: %.1f blocks in %d ticks, %.1f b/s, point %d%n", level, rig.player.x(), rig.ticks, speed, end.nextIndex());
        assertTrue(rig.player.x() > 160 && rig.player.x() < 202, "x " + rig.player.x());
        assertTrue(speed > 8, "speed " + speed);
        assertEquals(0, rig.player.hurt());
    }

    @Test
    void roundABendItRidesTheLegsAndHandsOverAtTheCorner() {
        water(-3, 64, -4, 4);
        rig.world.fill(new Box(new Cell(55, 58, 4), new Cell(65, 63, 91)), "minecraft:stone");
        rig.world.fill(new Box(new Cell(56, 60, 4), new Cell(64, 63, 90)), "minecraft:water[level=0]");
        var way = east(0, 60);
        for (int z = 1; z <= 85; z++) way.add(new Spot(60, 64, z));
        assertEquals("", ride(way, 2));
        var end = rig.run(1200);
        assertEquals(MotorStatus.State.DONE, end.state(), end::toString);
        assertTrue(end.nextIndex() >= 38 && end.nextIndex() < 70, end::toString); // short of the corner, where no throw fits
        assertTrue(rig.player.inWater(), "at " + rig.player.x() + " " + rig.player.z());
        System.out.printf("flight tide bend: at %.1f %.1f, point %d, %d ticks%n", rig.player.x(), rig.player.z(), end.nextIndex(), rig.ticks);
    }

    @Test
    void whereSomebodySwimsInTheWayNothingIsThrown() {
        water(-3, 110, -4, 4);
        rig.crowded = true;
        ride(east(0, 100), 3);
        var end = rig.run(300);
        assertEquals(MotorStatus.State.DONE, end.state());
        assertTrue(rig.player.x() < 10, "x " + rig.player.x());
    }

    @Test
    void aRideThatIsStoppedLowersTheTrident() {
        water(-3, 110, -4, 4);
        ride(east(0, 100), 1);
        for (int i = 0; i < 6; i++) rig.tick();
        assertTrue(rig.drawn() > 0);
        rig.motors.cancel("enough");
        assertEquals(0, rig.drawn());
        assertEquals("enough", rig.motors.status().reason());
        assertTrue(!rig.motors.active());
    }

    @Test
    void anOrderItCannotCarryOutIsRefused() {
        assertEquals("tide_level", ride(east(0, 40), 0));
        assertEquals("tide_shape", ride(List.of(new Spot(0, 64, 0), new Spot(1, 65, 0)), 1));
    }

    @Test
    void aTridentThatWillNotThrowIsGivenUp() {
        water(-3, 110, -4, 4);
        ride(east(0, 100), 1);
        rig.riptide = 0;
        var end = rig.run(300);
        assertEquals("tide_draw_refused", end.reason());
    }
}
