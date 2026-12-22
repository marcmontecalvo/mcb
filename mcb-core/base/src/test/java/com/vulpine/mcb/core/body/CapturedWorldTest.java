package com.vulpine.mcb.core.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CapturedWorldTest {
    private final Map<Cell, String> blocks = new HashMap<>();

    private CapturedWorld captured() {
        return new CapturedWorld(c -> blocks.getOrDefault(c, "minecraft:air"), 2, 1, 1);
    }

    @Test
    void theBoxAroundTheBodyIsKeptAsRunsWithoutAir() {
        for (int x = -5; x <= 5; x++) blocks.put(new Cell(x, 63, 0), "minecraft:stone");
        blocks.put(new Cell(1, 64, 1), "minecraft:dirt");
        var world = captured();
        world.cover(new Cell(0, 64, 0));
        assertEquals(List.of(new MoveScript.Fill(-2, 63, 0, 2, 63, 0, "minecraft:stone"),
                new MoveScript.Fill(1, 64, 1, 1, 64, 1, "minecraft:dirt")), world.fills());
    }

    @Test
    void theFloorFarAlongThePathIsKeptToo() {
        for (int z = -2; z <= 40; z++) blocks.put(new Cell(0, 79, z), "minecraft:stone");
        var world = captured();
        for (int z = 0; z <= 30; z++) world.cover(new Cell(0, 80, z));
        var zs = world.fills().stream().map(MoveScript.Fill::z1).toList();
        assertEquals(35, zs.size());
        assertTrue(zs.contains(32) && !zs.contains(33));
    }

    @Test
    void aBlockKeepsTheStateItFirstHad() {
        blocks.put(new Cell(0, 63, 0), "minecraft:stone");
        var world = captured();
        world.cover(new Cell(0, 64, 0));
        blocks.put(new Cell(0, 63, 0), "minecraft:dirt");
        world.cover(new Cell(0, 64, 0));
        assertEquals("minecraft:stone", world.fills().get(0).state());
    }

    @Test
    void anUnloadedCellIsReadAgainLater() {
        var world = new CapturedWorld(blocks::get, 1, 0, 0);
        world.cover(new Cell(0, 64, 0));
        blocks.put(new Cell(0, 64, 0), "minecraft:stone");
        world.cover(new Cell(0, 64, 0));
        assertEquals(1, world.fills().size());
    }
}
