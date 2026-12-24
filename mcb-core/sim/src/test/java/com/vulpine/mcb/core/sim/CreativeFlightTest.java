package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A creative body does on a flight what a player can: place blocks, and climb slower than it flies along. */
class CreativeFlightTest {
    private static final String STONE = "minecraft:stone";
    private static final Cell START = new Cell(0, 1, 0);

    private final SimWorld world = new SimWorld();
    private final Simulation sim = new Simulation(world);

    @BeforeEach
    void ground() {
        world.fill(Box.of(new Cell(-4, 0, -4), new Cell(24, 0, 4)), STONE);
    }

    private SimBody body(boolean creative) {
        return sim.addBody("Ada", START, Map.of(STONE, 64)).creative(creative);
    }

    private static Action go(SimBody body, Cell to) {
        return body.goTo(Goal.standOn(to), WalkRules.OPEN);
    }

    private int ticks(Action flight) {
        int ticks = 0;
        for (; flight.status() == Action.Status.RUNNING && ticks < 200; ticks++) sim.step();
        assertEquals(Action.Status.DONE, flight.status(), flight.reason());
        return ticks;
    }

    @Test
    void itPlacesABlockAndFliesOn() {
        SimBody ada = body(true);
        Action flight = go(ada, new Cell(20, 1, 0));
        for (int i = 0; i < 5; i++) sim.step();
        assertTrue(ada.busy());
        assertTrue(ada.handsFree());
        assertEquals(Action.Status.DONE, ada.placeBlock(new Cell(3, 1, 2), STONE).status());
        assertEquals(STONE, world.state(new Cell(3, 1, 2)));
        assertEquals(Action.Status.RUNNING, flight.status());
        assertEquals(35, ticks(flight), "the flight takes no longer");
    }

    @Test
    void oneThatWalksHasNoHandsFree() {
        SimBody ada = body(false);
        go(ada, new Cell(20, 1, 0));
        for (int i = 0; i < 5; i++) sim.step();
        assertFalse(ada.handsFree());
        assertEquals(Action.Status.FAILED, ada.placeBlock(new Cell(2, 1, 2), STONE).status());
        assertEquals("minecraft:air", world.state(new Cell(2, 1, 2)));
    }

    @Test
    void climbingTakesLongerThanFlyingAlong() {
        SimBody ada = body(true);
        assertEquals(24, ticks(go(ada, new Cell(12, 1, 0))));
        assertEquals(32, ticks(go(ada, new Cell(12, 13, 0))));
    }

    /** From the eye at 2.62 to the near face of the block 5 along: 4.6 blocks. */
    @Test
    void itReachesHalfABlockFurtherThanInSurvival() {
        world.set(new Cell(5, 1, 0), STONE);
        assertEquals(Action.Status.FAILED, body(false).placeBlock(new Cell(5, 2, 0), STONE).status());
        sim.addBody("Bob", START.offset(0, 0, 1), Map.of()).creative(true);
        assertEquals(Action.Status.DONE, sim.body("Bob").placeBlock(new Cell(5, 2, 0), STONE).status());
    }
}
