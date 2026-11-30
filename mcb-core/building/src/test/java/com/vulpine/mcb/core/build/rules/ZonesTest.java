package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import org.junit.jupiter.api.Test;

class ZonesTest {
    private static Template template(Cell origin, Cell size, String... cells) {
        LinkedHashMap<Cell, String> map = new LinkedHashMap<>();
        for (int i = 0; i < cells.length; i += 4) {
            map.put(origin.offset(Integer.parseInt(cells[i]), Integer.parseInt(cells[i + 1]), Integer.parseInt(cells[i + 2])),
                cells[i + 3]);
        }
        return Template.of("t", origin, size, map);
    }

    @Test
    void zonesTileTheFootprintAndClampOutsideCells() {
        Template t = template(new Cell(-21, 64, 58), new Cell(20, 10, 12));
        assertEquals(new Zone(0, 0), Zones.zoneOf(t, new Cell(-21, 64, 58)));
        assertEquals(new Zone(1, 0), Zones.zoneOf(t, new Cell(-12, 70, 60)));
        assertEquals(new Zone(2, 1), Zones.zoneOf(t, new Cell(-2, 64, 69)));
        assertEquals(new Zone(2, 1), Zones.zoneOf(t, new Cell(50, 64, 90)), "past the far edge: nearest zone");
        assertEquals(new Zone(0, 0), Zones.zoneOf(t, new Cell(-40, 64, 10)), "before the near edge: nearest zone");
        assertEquals("2:1", new Zone(2, 1).text());
        assertEquals("2:1", new Zone(2, 1).toString());
    }

    @Test
    void anInsideCornerHasTwoRightAngleNeighbours() {
        String s = "minecraft:stone", air = "minecraft:air";
        Template t = template(new Cell(0, 0, 0), new Cell(3, 1, 3),
            "1", "0", "0", s, "0", "0", "1", s, "2", "0", "1", s, "1", "0", "2", air);
        assertTrue(Zones.insideCorner(t, new Cell(1, 0, 1)), "north and west blocks");
        assertFalse(Zones.insideCorner(t, new Cell(1, 0, 2)), "only one block beside it (air does not count)");
        Template line = template(new Cell(0, 0, 0), new Cell(3, 1, 1), "0", "0", "0", s, "2", "0", "0", s);
        assertFalse(Zones.insideCorner(line, new Cell(1, 0, 0)), "two opposite neighbours are a gap, not a corner");
        assertFalse(Zones.insideCorner(line, new Cell(5, 0, 5)), "no neighbours");
    }
}
