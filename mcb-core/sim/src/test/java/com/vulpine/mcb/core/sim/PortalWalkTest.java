package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.tend.PortalFrame;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** Into a nether portal and out of one: every other walk goes round it, since a body that touches it may be taken away. */
class PortalWalkTest {
    private static final Cell STEP = new Cell(10, 64, 0);

    /** Stone at 63 and a portal across the way at x 10, its two columns at z 0 and 1. */
    private static SimWorld portal() {
        var world = new SimWorld().fill(Box.of(new Cell(-10, 60, -10), new Cell(30, 63, 10)), "minecraft:stone")
            .fill(Box.of(new Cell(10, 63, -1), new Cell(10, 67, 2)), "minecraft:obsidian");
        return world.fill(Box.of(new Cell(10, 64, 0), new Cell(10, 66, 1)), "minecraft:nether_portal[axis=z]");
    }

    private static Set<Cell> inside() {
        return new TreeSet<>(PortalFrame.joined(STEP, portal()::state));
    }

    private static SimBody body(SimWorld world, Cell at) {
        return new Simulation(world).addBody("bot", at, Map.of("minecraft:diamond_pickaxe", 1, "minecraft:cobblestone", 64));
    }

    /** It came through: the portal is lit round it. */
    private static SimBody inPortal(SimWorld world) {
        var lit = inside();
        for (Cell c : lit) world.set(c, "minecraft:air");
        SimBody body = body(world, STEP);
        for (Cell c : lit) world.set(c, "minecraft:nether_portal[axis=z]");
        return body;
    }

    private static Action walk(SimBody body, Goal goal, WalkRules rules) {
        Action walk = body.goTo(goal, rules);
        for (int t = 0; t < 1200 && walk.status() == Action.Status.RUNNING; t++) body.sim().step();
        return walk;
    }

    private static boolean touches(SimBody body) {
        return inside().contains(body.pose().cell());
    }

    @Test
    void aWalkGoesRoundAPortalOnItsWay() {
        SimBody body = body(portal(), new Cell(5, 64, 0));
        Action walk = body.goTo(Goal.near(new Cell(15, 64, 0), 1), WalkRules.OPEN);
        for (int t = 0; t < 1200 && walk.status() == Action.Status.RUNNING; t++) {
            body.sim().step();
            assertFalse(touches(body), () -> "in the portal at " + body.pose());
        }
        assertEquals(Action.Status.DONE, walk.status(), walk.reason());
    }

    @Test
    void aWalkToldToGoesIn() {
        var world = portal();
        SimBody body = body(world, new Cell(5, 64, 0));
        Action walk = walk(body, new Goal.StandOn(new TreeSet<>(Set.of(STEP))), WalkRules.OPEN.withPortals(inside()));
        assertEquals(Action.Status.DONE, walk.status(), walk.reason() + " " + walk.detail());
        assertEquals(STEP, body.pose().cell());
        assertTrue(world.state(STEP).startsWith(PortalFrame.PORTAL), "it still stands");
    }

    @Test
    void aBodyThatStandsInOneWalksOutWithoutBeingTold() {
        var world = portal();
        SimBody body = inPortal(world);
        Action walk = walk(body, Goal.near(new Cell(20, 64, 0), 1), WalkRules.OPEN);
        assertEquals(Action.Status.DONE, walk.status(), walk.reason() + " " + walk.detail());
        for (Cell c : inside()) assertTrue(world.state(c).startsWith(PortalFrame.PORTAL), "it still stands");
    }

    @Test
    void theFrameIsNeverCutNorThePortalBuiltIn() {
        // Shut in behind and with rock a step before it: out through the rock, not through the obsidian.
        var world = portal().fill(Box.of(new Cell(12, 64, -3), new Cell(14, 70, 4)), "minecraft:netherrack")
            .fill(Box.of(new Cell(6, 64, -3), new Cell(9, 70, 4)), "minecraft:bedrock");
        SimBody body = inPortal(world);
        Action walk = walk(body, Goal.near(new Cell(20, 64, 0), 1), WalkRules.OPEN);
        assertEquals(Action.Status.DONE, walk.status(), walk.reason() + " " + walk.detail());
        for (Cell c : inside()) assertTrue(world.state(c).startsWith(PortalFrame.PORTAL), "it still stands");
        assertEquals("minecraft:obsidian", world.state(new Cell(10, 65, 2)));
    }
}
