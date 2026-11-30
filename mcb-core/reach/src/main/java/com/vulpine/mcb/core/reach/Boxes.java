package com.vulpine.mcb.core.reach;

import java.util.ArrayList;
import java.util.List;

/** Box transforms for shapes that vanilla tabulates once per facing. */
final class Boxes {
    private Boxes() {}

    /** Clockwise quarter turns from north (the way shapes below are written): north 0, east 1, south 2, west 3. */
    static int turns(String facing) {
        if (facing == null) return 0;
        return switch (facing) {
            case "east" -> 1;
            case "south" -> 2;
            case "west" -> 3;
            default -> 0;
        };
    }

    /** Rotates about the cell's vertical axis, seen from above (x east, z south): north -> east -> south -> west. */
    static Box3 rotate(Box3 b, int quarterTurns) {
        Box3 r = b;
        for (int i = 0; i < ((quarterTurns % 4) + 4) % 4; i++) {
            r = new Box3(1 - r.maxZ(), r.minY(), r.minX(), 1 - r.minZ(), r.maxY(), r.maxX());
        }
        return r;
    }

    static List<Box3> rotate(List<Box3> boxes, int quarterTurns) {
        var out = new ArrayList<Box3>();
        for (Box3 b : boxes) out.add(rotate(b, quarterTurns));
        return out;
    }

    static Box3 flipY(Box3 b) {
        return new Box3(b.minX(), 1 - b.maxY(), b.minZ(), b.maxX(), 1 - b.minY(), b.maxZ());
    }

    static List<Box3> flipY(List<Box3> boxes) {
        var out = new ArrayList<Box3>();
        for (Box3 b : boxes) out.add(flipY(b));
        return out;
    }
}
