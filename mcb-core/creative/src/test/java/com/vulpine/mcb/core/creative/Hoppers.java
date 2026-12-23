package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;

/** Hoppers in every way they meet what is beside them, on ground whose top is y = 0. */
final class Hoppers {
    private static final int Y = 1;
    private static final Map<String, int[]> SIDES = Map.of("north", new int[] {0, -1}, "south", new int[] {0, 1},
            "east", new int[] {1, 0}, "west", new int[] {-1, 0});

    private Hoppers() {}

    static String facing(String side) {
        return "minecraft:hopper[enabled=true,facing=" + side + "]";
    }

    static Map<Cell, String> all() {
        Map<Cell, String> out = new LinkedHashMap<>();
        String chest = "minecraft:chest[facing=north,type=single,waterlogged=false]";
        // four round a chest, each into it, and one on top
        Cell box = new Cell(2, Y, 2);
        out.put(box, chest);
        SIDES.forEach((side, d) -> out.put(box.offset(-d[0], 0, -d[1]), facing(side)));
        out.put(box.offset(0, 1, 0), facing("down"));
        // four round a hopper that points down
        Cell middle = new Cell(7, Y, 2);
        out.put(middle, facing("down"));
        SIDES.forEach((side, d) -> out.put(middle.offset(-d[0], 0, -d[1]), facing(side)));
        // two and two face to face, along both axes
        out.put(new Cell(1, Y, 7), facing("east"));
        out.put(new Cell(2, Y, 7), facing("west"));
        out.put(new Cell(5, Y, 6), facing("south"));
        out.put(new Cell(5, Y, 7), facing("north"));
        // a line that ends in a chest, and a stack
        for (int x = 7; x <= 9; x++) out.put(new Cell(x, Y, 7), facing("east"));
        out.put(new Cell(10, Y, 7), chest);
        for (int y = 0; y < 3; y++) out.put(new Cell(12, Y + y, 4), facing("down"));
        // a ring: each points at the next one
        out.put(new Cell(1, Y, 10), facing("east"));
        out.put(new Cell(2, Y, 10), facing("south"));
        out.put(new Cell(2, Y, 11), facing("west"));
        out.put(new Cell(1, Y, 11), facing("north"));
        return out;
    }
}
