package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

/** Whether a body standing somewhere in the building can still get out of it. */
class SpacesTest {
    private static final Box ROOM = Box.of(new Cell(0, 0, 0), new Cell(6, 5, 6));
    private final SimWorld world = new SimWorld();

    private Spaces exits() {
        world.fill(ROOM, "minecraft:stone");
        world.fill(Box.of(new Cell(1, 1, 1), new Cell(5, 4, 5)), "minecraft:air");
        return new Spaces(new Air(new Simulation(world).reachWorld()), ROOM);
    }

    @Test
    void outsideIsAlwaysOut() {
        assertTrue(exits().open(new Cell(9, 1, 1)));
    }

    @Test
    void aSealedRoomHasNoWayOutFromAnyOfItsCells() {
        Spaces exits = exits();
        assertFalse(exits.open(new Cell(1, 1, 1)));
        assertFalse(exits.open(new Cell(5, 3, 5)));
    }

    @Test
    void aHoleTwoHighIsAWayOutAndOneHighIsNot() {
        exits();
        world.set(new Cell(0, 1, 3), "minecraft:air");
        assertFalse(new Spaces(new Air(new Simulation(world).reachWorld()), ROOM).open(new Cell(3, 1, 3)));
        world.set(new Cell(0, 2, 3), "minecraft:air");
        assertTrue(new Spaces(new Air(new Simulation(world).reachWorld()), ROOM).open(new Cell(3, 1, 3)));
    }

    @Test
    void aBlockInTheOpenOrAgainstAWallDividesNothingAndOneInADoorwayMay() {
        exits();
        world.set(new Cell(3, 2, 3), "minecraft:stone");
        assertFalse(Spaces.divides(new Air(new Simulation(world).reachWorld()), new Cell(3, 2, 3)));
        world.set(new Cell(1, 1, 1), "minecraft:stone");
        assertFalse(Spaces.divides(new Air(new Simulation(world).reachWorld()), new Cell(1, 1, 1)));
        world.fill(Box.of(new Cell(-3, 1, 0), new Cell(-1, 4, 6)), "minecraft:air");
        world.set(new Cell(0, 2, 3), "minecraft:air");
        assertTrue(Spaces.divides(new Air(new Simulation(world).reachWorld()), new Cell(0, 1, 3)));
    }
}
