package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** What is taken out to get to a cell that cannot be reached, and how much of the world is looked at for it. */
class DetourTest {
    private static final String STONE = "minecraft:stone";
    private static final Cell HOLE = new Cell(3, 4, 3);
    private final SimWorld world = new SimWorld();

    private ReachWorld look() {
        return new ReachWorld(world, ShapeTable.vanilla(), BlockTable.vanilla());
    }

    private void cube(String block) {
        for (Cell c : new Box(new Cell(0, 1, 0), new Cell(6, 7, 6))) world.set(c, block);
        world.set(HOLE, BlockState.AIR);
    }

    private Optional<Detour> dig(Cell body) {
        return Detour.dig(look(), body, HOLE, new Step(Step.Kind.PLACE, STONE),
            new Fittings(Map.of(), Map.of(), world, BlockTable.vanilla(), world.entities()));
    }

    @Test
    void aHoleInsideAThickBlockIsDugToFromTheOpen() {
        cube(STONE);
        Detour dig = dig(new Cell(-4, 1, 0)).orElseThrow();
        assertFalse(dig.cells().isEmpty());
        assertTrue(dig.cells().size() <= 6, "took out " + dig.cells().keySet());
        assertFalse(dig.cells().containsKey(HOLE));
        assertTrue(dig.lost().isEmpty());
    }

    @Test
    void aBodyFarAwayDigsNoMoreThanOneCloseBy() {
        cube(STONE);
        int close = dig(new Cell(-4, 1, 0)).orElseThrow().cells().size();
        assertEquals(close, dig(new Cell(-60, 20, 40)).orElseThrow().cells().size());
    }

    @Test
    void aBodyShutInDigsItsOwnWay() {
        for (Cell c : new Box(new Cell(-9, 1, -9), new Cell(9, 9, 9))) world.set(c, STONE);
        world.set(HOLE, BlockState.AIR);
        Cell body = new Cell(-6, 2, -6);
        world.set(body, BlockState.AIR);
        world.set(body.offset(0, 1, 0), BlockState.AIR);
        assertTrue(dig(body).isPresent());
    }

    @Test
    void whatCannotBeBrokenIsNotDug() {
        cube("minecraft:bedrock");
        assertTrue(dig(new Cell(-4, 1, 0)).isEmpty());
    }
}
