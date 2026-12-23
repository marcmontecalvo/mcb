package com.vulpine.mcb.core.build.site;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

/**
 * {@link SitePlan} kept column by column: a changed block is only looked at again in its own column. A base sunk into a
 * hill digs sixty thousand cells, and each used to read all three million of its box again.
 */
public final class SiteKeeper {
    /** Hands over the cells changed after a version; false when it no longer knows them all. */
    @FunctionalInterface
    public interface Changes {
        boolean since(long version, Consumer<Cell> out);
    }

    private final Site site;
    private final Template template;
    private final int width;
    /** Per column, in the order of {@link Site#columns}; null where nothing is wrong. */
    private final SitePlan.Parts[] columns;
    /** The columns with a cell that is not loaded: the board hears of no chunk that loads. */
    private final Set<Column> unsure = new HashSet<>();
    private long seen = -1;
    private Set<Cell> kept = Set.of();

    public SiteKeeper(Site site, Template template) {
        this.site = site;
        this.template = template;
        width = site.x1() - site.x0() + 1;
        columns = new SitePlan.Parts[width * (site.z1() - site.z0() + 1)];
    }

    /** Something other than a block changed what the plan says (a protected cell): the next one is made from nothing. */
    public void forget() {
        seen = -1;
    }

    /** The plan at {@code version}, as {@link SitePlan#plan} makes it. */
    public SitePlan plan(WorldView world, Set<Cell> protectedCells, Set<Cell> keep, long version, Changes changes) {
        Set<Column> dirty = new HashSet<>();
        if (seen >= 0 && changes.since(seen, c -> dirty.add(Column.of(c)))) {
            for (Cell c : kept) if (!keep.contains(c)) dirty.add(Column.of(c));
            for (Cell c : keep) if (!kept.contains(c)) dirty.add(Column.of(c));
            dirty.addAll(unsure);
            for (Column col : dirty) read(world, protectedCells, keep, col);
        } else {
            for (Column col : site.columns()) read(world, protectedCells, keep, col);
        }
        seen = version;
        kept = Set.copyOf(keep);
        SitePlan.Parts all = new SitePlan.Parts();
        for (SitePlan.Parts p : columns) if (p != null) all.add(p);
        return all.plan();
    }

    private void read(WorldView world, Set<Cell> protectedCells, Set<Cell> keep, Column col) {
        if (!site.contains(new Cell(col.x(), 0, col.z()))) return;
        SitePlan.Parts parts = new SitePlan.Parts();
        SitePlan.column(site, template, world, protectedCells, null, keep, col, parts);
        columns[(col.z() - site.z0()) * width + col.x() - site.x0()] = parts.isEmpty() ? null : parts;
        if (parts.unknown.isEmpty()) unsure.remove(col);
        else unsure.add(col);
    }
}
