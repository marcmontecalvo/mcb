package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;

/** A point in world coordinates (an eye, a hit point). */
public record Vec(double x, double y, double z) {
    public double get(int axis) {
        return switch (axis) { case 0 -> x; case 1 -> y; default -> z; };
    }

    public double distance(Vec o) {
        double dx = x - o.x, dy = y - o.y, dz = z - o.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public Vec add(double dx, double dy, double dz) {
        return new Vec(x + dx, y + dy, z + dz);
    }

    /** The cell this point lies in. */
    public Cell cell() {
        return new Cell((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }

    public static Vec centre(Cell c) {
        return new Vec(c.x() + 0.5, c.y() + 0.5, c.z() + 0.5);
    }
}
