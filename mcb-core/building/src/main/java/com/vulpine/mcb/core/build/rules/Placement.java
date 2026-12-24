package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.world.Cell;

/**
 * Where a build file's box of {@code sx} x {@code sy} x {@code sz} cells goes in the world: mirrored east-west first,
 * then turned {@code turns} quarters clockwise seen from above, its lowest corner at {@code origin}.
 */
public record Placement(Cell origin, int sx, int sy, int sz, int turns, boolean mirror) {
    /** Where the file's (x, y, z) goes. */
    public Cell world(int x, int y, int z) {
        int px = mirror ? sx - 1 - x : x;
        return switch (turns) {
            case 0 -> origin.offset(px, y, z);
            case 1 -> origin.offset(sz - 1 - z, y, px);
            case 2 -> origin.offset(sx - 1 - px, y, sz - 1 - z);
            default -> origin.offset(z, y, sx - 1 - px);
        };
    }

    /** The place in the file of what goes to (x, y, z) in the world; -1 outside the box. */
    int index(int x, int y, int z) {
        int dx = x - origin.x(), dy = y - origin.y(), dz = z - origin.z();
        int px = switch (turns) {
            case 0 -> dx;
            case 1 -> dz;
            case 2 -> sx - 1 - dx;
            default -> sx - 1 - dz;
        };
        int pz = switch (turns) {
            case 0 -> dz;
            case 1 -> sz - 1 - dx;
            case 2 -> sz - 1 - dz;
            default -> dx;
        };
        if (dy < 0 || dy >= sy || px < 0 || px >= sx || pz < 0 || pz >= sz) return -1;
        return (dy * sz + pz) * sx + (mirror ? sx - 1 - px : px);
    }

    /** The extents in the world. */
    public Cell size() {
        return turns % 2 == 1 ? new Cell(sz, sy, sx) : new Cell(sx, sy, sz);
    }
}
