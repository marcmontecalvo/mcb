package com.vulpine.mcb.core.world;

/** One block position. Ordered by x, then y, then z so sets of cells iterate the same way every run. */
public record Cell(int x, int y, int z) implements Comparable<Cell> {
    public Cell offset(int dx, int dy, int dz) {
        return new Cell(x + dx, y + dy, z + dz);
    }

    public long distanceSquared(Cell other) {
        long dx = x - other.x, dy = y - other.y, dz = z - other.z;
        return dx * dx + dy * dy + dz * dz;
    }

    /** "x,y,z": the form used in claim keys, events and logs. */
    public String text() {
        return x + "," + y + "," + z;
    }

    @Override
    public int compareTo(Cell o) {
        int c = Integer.compare(x, o.x);
        if (c != 0) return c;
        c = Integer.compare(y, o.y);
        return c != 0 ? c : Integer.compare(z, o.z);
    }
}
