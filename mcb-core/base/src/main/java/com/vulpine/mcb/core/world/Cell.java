package com.vulpine.mcb.core.world;

/** One block position. Ordered by x, then y, then z so sets of cells iterate the same way every run. */
public record Cell(int x, int y, int z) implements Comparable<Cell> {
    /** Mixed: the record's own (31 * (31 * x + y) + z) gives neighbours one hash, and maps of cells are what a plan reads. */
    @Override
    public int hashCode() {
        return hash(x, y, z);
    }

    /** The hash of the cell there, for a lookup that has no cell. */
    public static int hash(int x, int y, int z) {
        int h = x * 0x9E3779B1 + y * 0x85EBCA77 + z * 0xC2B2AE3D;
        return h ^ h >>> 15;
    }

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

    /** The cell whose {@link #text} this is. */
    public static Cell parse(String text) {
        String[] p = text.split(",");
        if (p.length != 3) throw new IllegalArgumentException("not a cell: " + text);
        return new Cell(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
    }

    @Override
    public int compareTo(Cell o) {
        int c = Integer.compare(x, o.x);
        if (c != 0) return c;
        c = Integer.compare(y, o.y);
        return c != 0 ? c : Integer.compare(z, o.z);
    }
}
