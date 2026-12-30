package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/** Where a portal can stand, and the drawing it is built from. */
class PortalSpotTest {
    private static final Cell SILL = new Cell(5, 64, 7);
    private final Map<Cell, String> world = new HashMap<>();

    private String state(Cell c) {
        return world.getOrDefault(c, c.y() < 64 ? "minecraft:stone" : "minecraft:air");
    }

    @SuppressWarnings("unchecked")
    private static Map<Cell, String> drawn(PortalSpot spot) {
        var drawing = spot.drawing();
        var size = (List<Integer>) drawing.get("size");
        var palette = (List<String>) drawing.get("palette");
        byte[] raw = Base64.getDecoder().decode((String) drawing.get("blocks"));
        assertEquals(2 * size.get(0) * size.get(1) * size.get(2), raw.length);
        var out = new HashMap<Cell, String>();
        int i = 0;
        for (int y = 0; y < size.get(1); y++) for (int z = 0; z < size.get(2); z++) for (int x = 0; x < size.get(0); x++, i += 2)
            out.put(spot.origin().offset(x, y, z), palette.get(raw[i] & 255 | (raw[i + 1] & 255) << 8));
        return out;
    }

    @ParameterizedTest
    @ValueSource(strings = {"x", "z"})
    void whatIsDrawnIsAPortalThatLights(String axis) {
        var spot = new PortalSpot(SILL, axis);
        var cells = drawn(spot);
        var frame = PortalFrame.of(SILL, cells::get).orElseThrow();
        assertEquals(spot.inside(), frame.inside());
        assertEquals(spot.border(), frame.border());
        assertEquals(6, spot.inside().size());
        assertEquals(PortalSpot.OBSIDIAN_NEEDED, spot.border().size());
        assertEquals(10, cells.values().stream().filter(PortalFrame::obsidian).count(), "no corners");
        for (Cell c : spot.beside()) assertEquals("minecraft:air", cells.get(c), "room to step in");
        assertEquals("minecraft:air", ((List<?>) spot.drawing().get("palette")).getFirst(), "as a build file has to begin");
    }

    @Test
    void onOpenGroundItFitsAndDigsOnlyItsSill() {
        assertEquals(2, new PortalSpot(SILL, "x").digs(this::state));
    }

    @Test
    void whatAPlayerWouldNotDigAwayIsInItsWay() {
        world.put(SILL.offset(0, 1, 0), "minecraft:oak_planks");
        assertEquals(-1, new PortalSpot(SILL, "x").digs(this::state));
        world.put(SILL.offset(0, 1, 0), "minecraft:netherrack");
        assertEquals(3, new PortalSpot(SILL, "x").digs(this::state));
        world.put(SILL.offset(0, 1, 0), "minecraft:short_grass");
        assertEquals(2, new PortalSpot(SILL, "x").digs(this::state));
    }

    @Test
    void nothingToStandOnOrLavaBesideIt() {
        world.put(SILL.offset(0, -1, 1), "minecraft:air");
        assertEquals(-1, new PortalSpot(SILL, "x").digs(this::state), "a hole in front of it");
        world.put(SILL.offset(0, -1, 1), "minecraft:lava");
        assertEquals(-1, new PortalSpot(SILL, "x").digs(this::state));
        world.clear();
        world.put(SILL.offset(-2, 1, 0), "minecraft:lava");
        assertEquals(-1, new PortalSpot(SILL, "x").digs(this::state), "it runs in when the frame's place is dug");
    }

    @Test
    void whatIsNotLoadedIsNoPlace() {
        assertEquals(-1, new PortalSpot(SILL, "x").digs(c -> null));
        assertFalse(Set.of().equals(new PortalSpot(SILL, "x").beside()));
        assertTrue(new PortalSpot(SILL, "z").inside().contains(SILL.offset(0, 2, 1)));
    }
}
