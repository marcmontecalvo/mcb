package com.vulpine.mcb.core.build.site;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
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
        Cell low = template.bounds().min(), high = template.bounds().max();
        return new Site(low.x() - margin, high.x() + margin, low.z() - margin, high.z() + margin, low.y() - 1, high.y(), margin);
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

    /** The cells of the site above the ground up to the top, in the columns within {@code reach} of one of {@code cells}. */
    public Set<Cell> around(Collection<Cell> cells, int reach) {
        Set<Column> near = new HashSet<>();
        for (Cell c : cells) {
            for (int x = Math.max(x0, c.x() - reach); x <= Math.min(x1, c.x() + reach); x++) {
                for (int z = Math.max(z0, c.z() - reach); z <= Math.min(z1, c.z() + reach); z++) near.add(new Column(x, z));
            }
        }
        Set<Cell> area = new LinkedHashSet<>();
        near.stream().sorted(Comparator.comparingInt(Column::z).thenComparingInt(Column::x)).forEach(col -> {
            for (int y = groundY + 1; y <= topY; y++) area.add(new Cell(col.x(), y, col.z()));
        });
        return area;
    }

    /** True when the cell's column is in the area, whatever its height. */
    public boolean contains(Cell c) {
        return x0 <= c.x() && c.x() <= x1 && z0 <= c.z() && c.z() <= z1;
    }
}
