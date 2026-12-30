package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * No walk leads over magma, but a jump may drift onto it. In the Nether (December 30) a bot that had done so planned its
 * way on, by a cut or a block placed from where it stood, 30 times over. No such step was begun from magma, and it burned to death.
 */
class MagmaFloorTest {
    private static final String MAGMA = "minecraft:magma_block", STONE = "minecraft:stone";

    /** A body on magma, sunk into the ground of the flat world, with a pickaxe and blocks. */
    private static SimBody onMagma(Simulation sim) {
        SimBody b = sim.addBody("a", c(0, 1, 0), Map.of("minecraft:diamond_pickaxe", 1, "minecraft:cobblestone", 64));
        sim.world().set(c(0, 0, 0), MAGMA); // nobody is put down on it
        return b;
    }

    /** Walks there; gives the tick in which the body was off the magma. */
    private static int leaves(Simulation sim, SimBody b, Cell to) {
        Action walk = b.goTo(Goal.standOn(to), WalkRules.OPEN);
        int off = -1;
        for (int i = 0; i < 1200 && walk.status() == Action.Status.RUNNING; i++) {
            sim.step();
            var p = b.pose();
            if (off < 0 && (Math.abs(p.x() - .5) > .8 || Math.abs(p.z() - .5) > .8 || p.y() > 1.9 && p.onGround())) off = i;
        }
        assertEquals(Action.Status.DONE, walk.status(), walk.reason() + " " + walk.detail() + " at " + b.pose());
        return off;
    }

    @Test
    void aBodyWalksOffIt() {
        Simulation sim = T.flat();
        SimBody b = onMagma(sim);
        assertTrue(leaves(sim, b, c(5, 1, 0)) < 40);
    }

    /** Walled in on all sides: it has to dig from where it stands. */
    @Test
    void aBodyInAPitOnItDigsItsWayOut() {
        Simulation sim = T.flat();
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) for (int y = 1; y <= 4; y++) if (x != 0 || z != 0) sim.world().set(c(x, y, z), STONE);
        SimBody b = onMagma(sim);
        leaves(sim, b, c(6, 1, 0));
    }

    /** The straight way needs a cut through a wall; the open side is a detour. It gets off first and digs then, as a player would. */
    @Test
    void aBodyGetsOffItBeforeItDigs() {
        Simulation sim = T.flat();
        for (int z = -12; z <= 12; z++) for (int y = 1; y <= 4; y++) sim.world().set(c(1, y, z), STONE);
        SimBody b = onMagma(sim);
        int off = leaves(sim, b, c(4, 1, 0));
        assertTrue(off >= 0 && off < 40, "off it after " + off);
    }

    /** Magma on all sides, as it lies in the Nether: over it by the shortest way, and never back onto it. */
    @Test
    void aBodyInTheMiddleOfAPatchTakesTheShortestWayOff() {
        Simulation sim = T.flat();
        SimBody b = onMagma(sim);
        for (int x = -2; x <= 9; x++) for (int z = -2; z <= 2; z++) sim.world().set(c(x, 0, z), MAGMA);
        Action walk = b.goTo(Goal.standOn(c(12, 1, 0)), WalkRules.OPEN);
        int on = 0;
        for (int i = 0; i < 1200 && walk.status() == Action.Status.RUNNING; i++) {
            sim.step();
            Cell under = b.feet().offset(0, -1, 0);
            if (MAGMA.equals(sim.world().state(under))) on++;
        }
        assertEquals(Action.Status.DONE, walk.status(), walk.reason() + " " + walk.detail() + " at " + b.pose());
        assertTrue(on < 40, "on it for " + on);
    }
}
