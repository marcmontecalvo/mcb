package com.vulpine.mcb.core.sim.motor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.Surge;
import com.vulpine.mcb.core.nav.NavFacts;
import com.vulpine.mcb.core.sim.physics.Controls;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The Riptide throw at a foe: what {@link Surge} picks is flown by the simulated player, which plays the game's recordings exactly. */
class SurgeTest {
    private static final double HALF = .3, TALL = 1.99;
    private final MotorRig rig = new MotorRig();

    private void ground(int x0, int x1) {
        rig.world.fill(new Box(new Cell(x0, 60, -6), new Cell(x1, 63, 6)), "minecraft:stone");
        rig.world.fill(new Box(new Cell(x0, 64, -6), new Cell(x1, 90, 6)), "minecraft:air");
    }

    /** A pond from x 0 to x1 with the surface just under the ground. */
    private void pond(int x1) {
        ground(-8, 60);
        rig.world.fill(new Box(new Cell(0, 61, -5), new Cell(x1, 63, 5)), "minecraft:water[level=0]");
    }

    private Surge.Throw plan(double gap, double rise, int level) {
        var p = rig.player;
        return Surge.plan(new RouteGeometry(NavFacts.reader(rig, Set.of())), new Surge.From(p.x(), p.y(), p.z(), 0, 0, p.onGround()),
            new Surge.Foe(1, 0, gap, rise, HALF, TALL, 0), level);
    }

    /** Flies it; how many ticks until the body meets the foe, or -1. */
    private int fly(Surge.Throw it, double gap, double rise, int level) {
        var p = rig.player;
        double x = p.x() + gap, y = p.y() + rise;
        p.yaw(-90);
        p.pitch(it.pitch());
        assertTrue(p.gliding().riptide(level, true));
        for (int tick = 1; tick <= 20; tick++) {
            double x0 = p.x(), y0 = p.y();
            p.tick(Controls.STOP);
            if (Math.max(x0, p.x()) + .3 >= x - HALF && Math.min(x0, p.x()) - .3 <= x + HALF
                    && Math.max(y0, p.y()) + .6 >= y && Math.min(y0, p.y()) <= y + TALL) return tick;
        }
        return -1;
    }

    @ParameterizedTest
    @CsvSource({"7,0,1", "12,0,1", "12,0,2", "18,0,2", "20,0,3", "26,0,3", "12,2,2", "15,-2,3"})
    void inTheRainItLandsOnTheFoe(double gap, double rise, int level) {
        ground(-8, 60);
        if (rise > 0) rig.world.fill(new Box(new Cell((int) gap - 1, 64, -6), new Cell(60, 63 + (int) rise, 6)), "minecraft:stone");
        if (rise < 0) rig.world.fill(new Box(new Cell((int) gap - 3, 64 + (int) rise, -6), new Cell(60, 63, 6)), "minecraft:air");
        rig.settle();
        var it = plan(gap, rise, level);
        assertNotNull(it);
        int hit = fly(it, gap, rise, level);
        System.out.printf("flight surge %.0f %+.0f level %d: %s, met after %d%n", gap, rise, level, it, hit);
        assertTrue(hit > 0 && Math.abs(hit - it.ticks()) <= 1, it + " met after " + hit);
        assertEquals(0, rig.player.hurt());
    }

    @ParameterizedTest
    @CsvSource({"10,1", "14,2", "20,3"})
    void fromThePondItLandsOnTheFoeAshore(double gap, int level) {
        pond((int) gap - 3);
        rig.player.velocity(0, 0, 0);
        for (int i = 0; i < 30; i++) rig.player.tick(new Controls(0, 0, true, false, false));
        double rise = 64 - rig.player.y();
        var it = plan(gap, rise, level);
        assertNotNull(it, "afloat at " + rig.player.y());
        int hit = fly(it, gap, rise, level);
        System.out.printf("flight surge pond %.0f level %d: %s, met after %d%n", gap, level, it, hit);
        assertTrue(hit > 0, it.toString());
    }

    @Test
    void whatIsNearIsWalkedToAndWhatIsFarIsNotThrownAt() {
        ground(-8, 60);
        rig.settle();
        assertNull(plan(5, 0, 3));
        assertNull(plan(40, 0, 1));
        assertNull(plan(12, 0, 0));
    }

    @Test
    void aWallInTheWayStopsIt() {
        ground(-8, 60);
        rig.world.fill(new Box(new Cell(6, 64, -6), new Cell(6, 90, 6)), "minecraft:stone");
        rig.settle();
        assertNull(plan(12, 0, 2));
    }

    @Test
    void withLavaBehindTheFoeItIsLeft() {
        ground(-8, 60);
        rig.world.fill(new Box(new Cell(13, 63, -6), new Cell(60, 63, 6)), "minecraft:lava[level=0]");
        rig.settle();
        assertNull(plan(12, 0, 3));
    }

    @Test
    void withADropBehindTheFoeItIsLeftUnlessWaterLiesThere() {
        ground(-8, 12);
        rig.world.fill(new Box(new Cell(13, 30, -6), new Cell(60, 30, 6)), "minecraft:stone");
        rig.world.fill(new Box(new Cell(13, 31, -6), new Cell(60, 90, 6)), "minecraft:air");
        rig.settle();
        assertNull(plan(12, 0, 2));
        rig.world.fill(new Box(new Cell(13, 55, -6), new Cell(60, 58, 6)), "minecraft:water[level=0]");
        assertNotNull(plan(12, 0, 2));
    }
}
