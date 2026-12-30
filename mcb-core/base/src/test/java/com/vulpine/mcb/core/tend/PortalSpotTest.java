package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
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
        var drawing = spot.drawing("minecraft:dirt");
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
        assertEquals(10, cells.values().stream().filter(PortalFrame::obsidian).count(), "no obsidian in the corners");
        assertEquals("minecraft:dirt", cells.get(spot.corner()));
        for (Cell c : spot.beside()) assertEquals("minecraft:air", cells.get(c), "room to step in");
        assertEquals("minecraft:air", ((List<?>) spot.drawing("minecraft:dirt").get("palette")).getFirst(), "as a build file has to begin");
    }

    /** Nothing is placed in the air: from the ground up every block of the frame touches one that is there. */
    @ParameterizedTest
    @ValueSource(strings = {"x", "z"})
    void everyBlockHasOneToBePlacedAgainst(String axis) {
        var spot = new PortalSpot(SILL, axis);
        var left = new HashSet<>(spot.border());
        left.add(spot.corner());
        var there = new HashSet<Cell>();
        while (true) {
            var next = left.stream().filter(c -> List.of(c.offset(1, 0, 0), c.offset(-1, 0, 0), c.offset(0, 1, 0), c.offset(0, -1, 0), c.offset(0, 0, 1), c.offset(0, 0, -1))
                .stream().anyMatch(n -> there.contains(n) || !left.contains(n) && !state(n).equals("minecraft:air"))).toList();
            if (next.isEmpty()) break;
            there.addAll(next);
            next.forEach(left::remove);
        }
        assertEquals(Set.of(), left);
    }

    @Test
    void theCornerMayBeObsidianToo() {
        var palette = (List<?>) new PortalSpot(SILL, "x").drawing("minecraft:obsidian").get("palette");
        assertEquals(4, palette.size());
    }

    /** Rock in the corner does as well as a block of the body's own, and is seldom to be reached again once the frame is round it. */
    @Test
    void rockInTheCornerStays() {
        var spot = new PortalSpot(SILL, "x");
        assertTrue(spot.cornered(c -> "minecraft:netherrack"));
        assertFalse(spot.cornered(this::state));
        assertFalse(spot.cornered(c -> null));
        assertFalse(spot.cornered(c -> "minecraft:gravel"), "it comes down when the side is dug out");
        world.put(spot.corner(), "minecraft:netherrack");
        assertEquals(2, spot.digs(this::state), "it is not dug away");
        var size = (List<?>) spot.drawing(null).get("size");
        byte[] raw = Base64.getDecoder().decode((String) spot.drawing(null).get("blocks"));
        Cell at = spot.corner().offset(-spot.origin().x(), -spot.origin().y(), -spot.origin().z());
        assertEquals(1, raw[2 * ((at.y() * (int) size.get(2) + at.z()) * (int) size.get(0) + at.x())], "it stays as it is");
        assertEquals("minecraft:structure_void", ((List<?>) spot.drawing(null).get("palette")).get(1));
    }

    /** On soul sand a body stands a little lower: its feet are in the sand's own cell, and that is where a walk is sent. */
    @Test
    void whereABodyStandsBeforeIt() {
        var spot = new PortalSpot(SILL, "x");
        Cell front = SILL.offset(0, 0, 1);
        assertEquals(4, spot.fronts(this::state).size());
        assertTrue(spot.fronts(this::state).contains(front));
        assertEquals(Set.of(front, front.offset(0, -1, 0)), PortalSpot.feet(front, c -> "minecraft:soul_sand"));
        assertEquals(Set.of(front), PortalSpot.feet(front, this::state));
        assertEquals(8, spot.fronts(c -> "minecraft:soul_sand").size());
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

    /** The sides of the frame begin on the ground: over a hole they have nothing to be placed on. */
    @Test
    void theSidesStandOnSomethingToo() {
        world.put(SILL.offset(2, -1, 0), "minecraft:air");
        assertEquals(-1, new PortalSpot(SILL, "x").digs(this::state));
    }

    /** Over nothing a floor is laid first: under the frame's sides and to step out on both ways. */
    @Test
    void overNothingItTakesAFloor() {
        var spot = new PortalSpot(SILL.offset(0, 20, 0), "x");
        assertEquals(-1, spot.digs(this::state));
        assertEquals(8, spot.lays(this::state));
        assertEquals(8, spot.floor().size());
        spot.floor().forEach(c -> world.put(c, "minecraft:cobblestone"));
        assertEquals(0, spot.lays(this::state));
        world.put(spot.sill().offset(0, 1, 0), "minecraft:netherrack");
        assertEquals(-1, spot.lays(this::state), "only where it is clear");
        world.clear();
        world.put(spot.sill().offset(1, -2, 0), "minecraft:lava");
        assertEquals(-1, spot.lays(this::state), "not on the lava itself");
        assertEquals(-1, spot.lays(c -> null));
    }

    @Test
    void whatIsNotLoadedIsNoPlace() {
        assertEquals(-1, new PortalSpot(SILL, "x").digs(c -> null));
        assertFalse(Set.of().equals(new PortalSpot(SILL, "x").beside()));
        assertTrue(new PortalSpot(SILL, "z").inside().contains(SILL.offset(0, 2, 1)));
    }
}
