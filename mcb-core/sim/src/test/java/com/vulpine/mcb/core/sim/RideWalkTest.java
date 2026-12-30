package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Whole walks along a river between high banks, with and without a Riptide trident. */
class RideWalkTest {
    private final SimWorld world = new SimWorld().rest(c -> c.y() < 64 ? "minecraft:stone" : "minecraft:air");
    private final List<Simulation.NavigationEvent> events = new ArrayList<>();

    private int walk(int level, Cell to) {
        var sim = new Simulation(world).onNavigation((id, e) -> events.add(e));
        SimBody body = sim.addBody("bot", new Cell(-4, 64, 0));
        if (level > 0) {
            body.items().add(ItemIds.TRIDENT, 1);
            body.riptide(level);
        }
        var walk = body.goTo(Goal.near(to, 2), WalkRules.OPEN);
        int t = 0;
        for (; t < 6000 && walk.status() == Action.Status.RUNNING; t++) sim.step();
        assertEquals(Action.Status.DONE, walk.status(), () -> walk.reason() + " " + events);
        assertEquals(0, body.travel().physics().hurt());
        return t;
    }

    /** Banks 12 high, so that the river is the way. */
    private void river(int length) {
        world.fill(new Box(new Cell(-8, 64, -12), new Cell(length + 8, 78, 12)), "minecraft:obsidian");
        world.fill(new Box(new Cell(-7, 64, -4), new Cell(length + 7, 78, 4)), "minecraft:air");
        world.fill(new Box(new Cell(0, 60, -4), new Cell(length, 63, 4)), "minecraft:water[level=0]");
    }

    private long count(String name) { return events.stream().filter(e -> e.name().equals(name)).count(); }

    @Test
    void aRiverLegIsAtLeastThreeTimesAsFastOnATrident() {
        river(150);
        int swum = walk(0, new Cell(154, 64, 0));
        assertEquals(0, count("ride_started"));
        int ridden = walk(1, new Cell(154, 64, 0));
        System.out.println("flight river 150: swum " + swum + " ticks, ridden " + ridden + ", rides " + count("ride_started"));
        assertTrue(count("ride_started") >= 1);
        assertTrue(swum >= 3 * ridden, "swum " + swum + ", ridden " + ridden);
    }

    /** The road beside the water is the shorter way for a swimmer only. */
    @Test
    void aTridentMakesTheWaterTheWayRatherThanTheRoadRoundIt() {
        river(100);
        world.fill(new Box(new Cell(-4, 64, 5), new Cell(104, 66, 11)), "minecraft:air");
        world.fill(new Box(new Cell(0, 64, 5), new Cell(100, 66, 9)), "minecraft:obsidian");
        walk(0, new Cell(104, 64, 0));
        assertEquals(0, count("ride_started"));
        walk(2, new Cell(104, 64, 0));
        assertTrue(count("ride_started") >= 1);
    }

    @Test
    void aPondTooSmallForAThrowIsSwum() {
        river(8);
        walk(3, new Cell(12, 64, 0));
        assertEquals(0, count("ride_started"));
    }
}
