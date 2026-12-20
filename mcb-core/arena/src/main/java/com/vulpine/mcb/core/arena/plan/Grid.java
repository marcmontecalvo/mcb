package com.vulpine.mcb.core.arena.plan;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A plan resolved into one palette index per cell (x-major, then y, then z), with per-class tables. */
public final class Grid {
    private static final int[] DIRS_X = {1, -1, 0, 0};
    private static final int[] DIRS_Z = {0, 0, 1, -1};

    public final int sx, sy, sz;
    final String[] palette;
    final byte[] data;
    final byte[] solid, glass, trans, emit;

    private Grid(int sx, int sy, int sz, String[] palette, byte[] data) {
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
        this.palette = palette;
        this.data = data;
        int n = palette.length;
        byte[] solidTable = new byte[256], glassTable = new byte[256], transTable = new byte[256], emitTable = new byte[256];
        for (int i = 0; i < n; i++) {
            String base = Blocks.baseName(palette[i]);
            boolean passable = Blocks.isPassable(base), isGlass = Blocks.isGlass(base);
            solidTable[i] = (byte) (passable ? 0 : 1);
            glassTable[i] = (byte) (isGlass ? 1 : 0);
            transTable[i] = (byte) (passable || isGlass ? 1 : 0);
            emitTable[i] = (byte) Blocks.emission(base);
        }
        solid = translate(data, solidTable);
        glass = translate(data, glassTable);
        trans = translate(data, transTable);
        emit = translate(data, emitTable);
    }

    private static byte[] translate(byte[] data, byte[] table) {
        byte[] out = new byte[data.length];
        for (int i = 0; i < data.length; i++) out[i] = table[data[i] & 0xFF];
        return out;
    }

    /** Resolves the fills in order (later wins). Fills must lie in bounds and the palette must fit a byte. */
    public static Grid of(Plan plan) {
        int sx = plan.size().x(), sy = plan.size().y(), sz = plan.size().z();
        List<String> palette = new ArrayList<>();
        Map<String, Integer> lookup = new HashMap<>();
        byte[] data = new byte[sx * sy * sz];
        for (Plan.Fill fill : plan.fills()) {
            int index = lookup.computeIfAbsent(fill.block(), b -> {
                palette.add(b);
                return palette.size() - 1;
            });
            Cell lo = fill.min(), hi = fill.max();
            for (int x = lo.x(); x <= hi.x(); x++) {
                for (int y = lo.y(); y <= hi.y(); y++) {
                    int start = (x * sy + y) * sz;
                    java.util.Arrays.fill(data, start + lo.z(), start + hi.z() + 1, (byte) index);
                }
            }
        }
        return new Grid(sx, sy, sz, palette.toArray(String[]::new), data);
    }

    public int idx(int x, int y, int z) {
        return (x * sy + y) * sz + z;
    }

    public Cell cell(int idx) {
        return new Cell(idx / (sy * sz), idx / sz % sy, idx % sz);
    }

    public int size() {
        return data.length;
    }

    /** How many distinct block strings the plan uses (air included). */
    public int paletteSize() {
        return palette.length;
    }

    public boolean inBounds(int x, int y, int z) {
        return x >= 0 && x < sx && y >= 0 && y < sy && z >= 0 && z < sz;
    }

    public String block(int x, int y, int z) {
        return palette[data[idx(x, y, z)] & 0xFF];
    }

    public String base(int x, int y, int z) {
        return Blocks.baseName(block(x, y, z));
    }

    public boolean isSolid(int x, int y, int z) {
        return !inBounds(x, y, z) || solid[idx(x, y, z)] != 0;
    }

    public boolean isGlass(int idx) {
        return glass[idx] != 0;
    }

    public boolean isSolid(int idx) {
        return solid[idx] != 0;
    }

    public int emission(int idx) {
        return emit[idx];
    }

    /** Cells y0..y1 over the whole footprint are passable (and inside the grid). */
    private boolean free(Walker w, int x, int z, int y0, int y1) {
        if (y1 < y0) return true;
        if (y0 < 0 || y1 >= sy) return false;
        for (int dx = 0; dx < w.width(); dx++) {
            for (int dz = 0; dz < w.width(); dz++) {
                int xx = x + dx, zz = z + dz;
                if (xx < 0 || xx >= sx || zz < 0 || zz >= sz) return false;
                int i = idx(xx, y0, zz);
                for (int k = 0; k <= y1 - y0; k++) if (solid[i + k * sz] != 0) return false;
            }
        }
        return true;
    }

    /** The body can stand here: a solid floor under the footprint and {@code height} air above. */
    public boolean fits(Walker w, int x, int y, int z) {
        if (y < 1 || !free(w, x, z, y, y + w.height() - 1)) return false;
        // A wide body may overhang a step one block lower, but needs a floor under at least one column at its own
        // level (so it can straddle the edge of a stair).
        int level = 0;
        for (int dx = 0; dx < w.width(); dx++) {
            for (int dz = 0; dz < w.width(); dz++) {
                if (solid[idx(x + dx, y - 1, z + dz)] != 0) level++;
                else if (w.width() == 1 || y < 2 || solid[idx(x + dx, y - 2, z + dz)] == 0) return false;
            }
        }
        return level > 0;
    }

    /** The cells (as indexes) a walker standing at x,y,z can step to in one move. */
    public int[] moves(Walker w, int x, int y, int z) {
        int[] out = new int[4 * (w.up() + w.drop() + 1)];
        int n = 0;
        for (int d = 0; d < 4; d++) {
            int nx = x + DIRS_X[d], nz = z + DIRS_Z[d];
            for (int ny = y + w.up(); ny >= y - w.drop(); ny--) {
                if (!fits(w, nx, ny, nz)) continue;
                if (ny > y && !free(w, x, z, y + w.height(), ny + w.height() - 1)) continue;
                if (ny < y && !free(w, nx, nz, ny + w.height(), y + w.height() - 1)) continue;
                out[n++] = idx(nx, ny, nz);
            }
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /** Every cell a body of this size could stand in, ordered by x, then z, then y. */
    public List<Cell> standable(Walker w) {
        List<Cell> cells = new ArrayList<>();
        for (int x = 0; x < sx; x++) {
            for (int z = 0; z < sz; z++) {
                for (int y = 1; y <= sy - w.height(); y++) if (fits(w, x, y, z)) cells.add(new Cell(x, y, z));
            }
        }
        return cells;
    }
}
