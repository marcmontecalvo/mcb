package com.vulpine.mcb.core.build.site;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The area site preparation levels: the template's footprint grown by {@code margin} cells on every horizontal side.
 * Ground is {@code template_min_y - 1}: the schematic's lowest layer sits directly on it, so every column needs a
 * solid block there and nothing above it but intended template blocks, up to {@code topY}. Nothing outside the
 * area is touched (hill-dirt borrowing aside).
 */
public record Site(int x0, int x1, int z0, int z1, int groundY, int topY, int margin) {
    /** The area of a template; a negative margin is refused with the Python's message. */
    public static Site of(Template template, int margin) {
        if (margin < 0) throw new IllegalArgumentException("site margin must be an integer >= 0, got " + margin);
        if (template.cells().isEmpty()) throw new IllegalArgumentException("a template with no cells has no site");
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (Cell c : template.cells().keySet()) {
            minX = Math.min(minX, c.x());
            maxX = Math.max(maxX, c.x());
            minY = Math.min(minY, c.y());
            maxY = Math.max(maxY, c.y());
            minZ = Math.min(minZ, c.z());
            maxZ = Math.max(maxZ, c.z());
        }
        return new Site(minX - margin, maxX + margin, minZ - margin, maxZ + margin, minY - 1, maxY, margin);
    }

    /** The default margin of one cell. */
    public static Site of(Template template) {
        return of(template, 1);
    }

    /** Every column of the area, z outer and x inner (the order plans list their cells in). */
    public List<Column> columns() {
        List<Column> out = new ArrayList<>((x1 - x0 + 1) * (z1 - z0 + 1));
        for (int z = z0; z <= z1; z++) {
            for (int x = x0; x <= x1; x++) out.add(new Column(x, z));
        }
        return out;
    }

    /** Every cell of the site above the ground up to the top: where a tree is in the way. */
    public Set<Cell> area() {
        Set<Cell> area = new LinkedHashSet<>();
        for (Column col : columns()) {
            for (int y = groundY + 1; y <= topY; y++) area.add(new Cell(col.x(), y, col.z()));
        }
        return area;
    }

    /** True when the cell's column is in the area, whatever its height. */
    public boolean contains(Cell c) {
        return x0 <= c.x() && c.x() <= x1 && z0 <= c.z() && c.z() <= z1;
    }
}
