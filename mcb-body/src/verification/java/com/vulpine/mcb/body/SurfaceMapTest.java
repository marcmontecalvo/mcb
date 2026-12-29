package com.vulpine.mcb.body;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The pure part of GET /surface: what is asked for, and how the ground's colours are shaded. */
public final class SurfaceMapTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    private static void refused(Map<String, String> query, String label) {
        try { SurfaceMap.Area.read(query); } catch (IllegalArgumentException expected) { checks++; return; }
        throw new AssertionError(label);
    }

    private static final int GRASS = 1, WATER = 12;

    private static SurfaceMap.Area area(int x, int z, int cells, int step) { return new SurfaceMap.Area(null, x, z, cells, step, null); }

    private static int color(byte cell) { return (cell & 0xff) >> 2; }
    private static int shade(byte cell) { return cell & 3; }

    public static void main(String[] args) {
        var asked = SurfaceMap.Area.read(Map.of("dimension", "minecraft:the_nether", "x", "-128", "z", "64", "cells", "32", "step", "4", "y", "70"));
        check(asked.equals(new SurfaceMap.Area("minecraft:the_nether", -128, 64, 32, 4, 70)), "every field is read");
        var plain = SurfaceMap.Area.read(Map.of("x", "0", "z", "0", "cells", "16"));
        check(plain.equals(area(0, 0, 16, 1)), "one block a cell, seen from the sky, in the overworld");
        refused(Map.of("x", "0", "z", "0"), "cells is required");
        refused(Map.of("x", "a", "z", "0", "cells", "16"), "a number is a number");
        refused(Map.of("x", "0", "z", "0", "cells", "257"), "too many cells");
        refused(Map.of("x", "0", "z", "0", "cells", "0"), "no cells");
        refused(Map.of("x", "0", "z", "0", "cells", "16", "step", "0"), "no step");
        refused(Map.of("x", "0", "z", "0", "cells", "16", "step", "17"), "too wide a step");
        refused(Map.of("x", "40000000", "z", "0", "cells", "16"), "outside the world");

        // Flat ground: one colour, one shade, also in the row whose north neighbour is outside the picture.
        var flat = SurfaceMap.paint(area(0, 0, 4, 1), (x, z) -> new SurfaceMap.Column(GRASS, 64, 0));
        check(flat.length == 16, "a byte a cell");
        for (byte cell : flat) check(color(cell) == GRASS && shade(cell) == SurfaceMap.NORMAL, "flat ground is evenly lit");

        // The rows go from north to south, the cells of a row from west to east.
        var visited = new ArrayList<List<Integer>>();
        SurfaceMap.paint(area(10, -20, 2, 4), (x, z) -> { visited.add(List.of(x, z)); return null; });
        check(visited.containsAll(List.of(List.of(10, -20), List.of(14, -20), List.of(10, -16), List.of(14, -16))), "a step apart");
        check(visited.contains(List.of(10, -24)), "the row to the north is looked at for the shade");
        var west = SurfaceMap.paint(area(0, 0, 2, 1), (x, z) -> new SurfaceMap.Column(x == 1 && z == 0 ? GRASS : 2, 64, 0));
        check(color(west[1]) == GRASS && color(west[2]) == 2, "x first, then z");

        // Higher than its north neighbour is bright, lower is dark, as on the game's own maps.
        var steps = SurfaceMap.paint(area(0, 0, 3, 1), (x, z) -> new SurfaceMap.Column(GRASS, z == 1 ? 65 : 64, 0));
        check(shade(steps[0]) == SurfaceMap.NORMAL && shade(steps[3]) == SurfaceMap.HIGH && shade(steps[6]) == SurfaceMap.LOW, "hills have a lit side");

        // Water is darker the deeper it is, whatever lies north of it.
        var sea = SurfaceMap.paint(area(0, 0, 3, 1), (x, z) -> new SurfaceMap.Column(WATER, 62, new int[]{2, 7, 20}[x]));
        check(shade(sea[0]) == SurfaceMap.HIGH && shade(sea[1]) == SurfaceMap.NORMAL && shade(sea[2]) == SurfaceMap.LOW, "deep water is dark");

        // Not loaded, or nothing there: empty; and a neighbour nobody knows casts no shade.
        var edge = SurfaceMap.paint(area(0, 0, 2, 1), (x, z) -> z < 1 ? null : new SurfaceMap.Column(GRASS, 200, 0));
        check(edge[0] == 0 && edge[1] == 0, "what is not loaded is empty");
        check(shade(edge[2]) == SurfaceMap.NORMAL, "no shade from the unknown");
        System.out.println("SurfaceMapTest ok (" + checks + " checks)");
    }
}
