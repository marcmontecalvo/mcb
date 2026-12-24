package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BasinsTest {
    private static final String LAVA = "minecraft:lava[level=0]";
    private static final Step POUR = new Step(Step.Kind.USE, "minecraft:lava_bucket");

    /** The tank's lower cell was given up: the count of what is still to pour named it for good, and the crew's next look at it broke the build. */
    @Test
    void whatIsGivenUpIsNoLongerWaitedFor() {
        Cell low = new Cell(1, 1, 1);
        Cell high = new Cell(1, 2, 1);
        SimWorld world = SimWorld.sparse().rest(cell -> "minecraft:air");
        Map<Cell, String> targets = new LinkedHashMap<>();
        for (Cell cell : Box.of(new Cell(0, 0, 0), new Cell(2, 2, 2))) {
            boolean inside = cell.equals(low) || cell.equals(high);
            targets.put(cell, inside ? LAVA : "minecraft:glass");
            if (!inside) world.set(cell, "minecraft:glass");
        }
        Basins basins = new Basins(targets, world, BlockTable.vanilla());
        Layers pending = new Layers(cell -> false);
        pending.put(low, POUR);
        pending.put(high, POUR);
        assertEquals("lower_water", basins.waitsFor(high, POUR, pending));
        pending.remove(low);
        basins.changed(low, 1);
        assertEquals(List.of(high), basins.pouring(pending).toList());
        assertNull(basins.waitsFor(high, POUR, pending));
    }

    /** Seen live: a redstone clock ticked elsewhere, so the water never counted as come to rest and was never poured. */
    @Test
    void whatChangesElsewhereIsNotTheWaterMoving() {
        Cell wet = new Cell(1, 1, 1);
        SimWorld world = SimWorld.sparse().rest(cell -> "minecraft:air");
        Basins basins = new Basins(Map.of(wet, "minecraft:water[level=0]"), world, BlockTable.vanilla());
        Layers pending = new Layers(cell -> false);
        Step water = new Step(Step.Kind.USE, "minecraft:water_bucket");
        pending.put(wet, water);
        for (int x = 0; x < 4; x += 2) world.set(new Cell(x, 1, 1), "minecraft:water[level=0]");
        world.set(new Cell(1, 0, 1), "minecraft:stone");
        basins.changed(wet, 0);
        assertEquals(Basins.FILLS, basins.waitsFor(wet, water, pending));
        for (int tick = 1; tick <= 60; tick++) {
            basins.changed(new Cell(9, 9, 9), tick);
            basins.rising(List.of(wet), tick);
        }
        assertNull(basins.waitsFor(wet, water, pending));
    }
}
