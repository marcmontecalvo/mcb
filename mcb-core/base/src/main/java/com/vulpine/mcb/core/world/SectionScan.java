package com.vulpine.mcb.core.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * A {@link WorldScan} that goes through the world 16x16x16 section by section, nearest section first, and
 * stops as soon as no section left could hold anything nearer than what it has. A section whose palette
 * holds none of the blocks is never read cell by cell, which is what makes a wide search cheap.
 */
public final class SectionScan implements WorldScan {
    private static final int SIZE = 16;
    /** Nearest first; two at the same distance in cell order, so a scan returns the same list every time. */
    private static final Comparator<Near> NEAREST = Comparator.comparingLong(Near::distance).thenComparing(n -> n.found().cell());

    /** The loaded world by section. */
    public interface Sections {
        /**
         * What reads the section at these section coordinates (cell coordinate / 16, rounded down), or null when it
         * is not loaded or cannot hold any of the blocks.
         */
        Reader open(Cell section, Set<String> blocks);
    }

    /** One section's cells, looked at for the blocks it was opened for. A wide search reads hundreds of thousands. */
    @FunctionalInterface
    public interface Reader {
        /** The id of the wanted block at this cell of the world, or null when another block is there. */
        String wanted(int x, int y, int z);
    }

    private record Near(long distance, Found found) {}

    /** A part of the area inside one section, and how near to the centre any of its cells can be. */
    private record Part(Cell section, Box cells, long distance) {}

    private final Sections sections;

    public SectionScan(Sections sections) {
        this.sections = sections;
    }

    @Override
    public List<Found> find(Query query) {
        if (query.blocks().isEmpty()) return List.of();
        // the worst of what is kept on top, so a nearer find replaces it
        PriorityQueue<Near> kept = new PriorityQueue<>(NEAREST.reversed());
        for (Part part : parts(query)) {
            if (kept.size() == query.limit() && part.distance() > kept.peek().distance()) break;
            Reader reader = sections.open(part.section(), query.blocks());
            if (reader != null) read(reader, part.cells(), query, kept);
        }
        List<Near> out = new ArrayList<>(kept);
        out.sort(NEAREST);
        return out.stream().map(Near::found).toList();
    }

    private static void read(Reader reader, Box cells, Query query, PriorityQueue<Near> kept) {
        Cell c = query.centre();
        for (int y = cells.min().y(); y <= cells.max().y(); y++) {
            for (int z = cells.min().z(); z <= cells.max().z(); z++) {
                for (int x = cells.min().x(); x <= cells.max().x(); x++) {
                    String block = reader.wanted(x, y, z);
                    if (block == null) continue;
                    Cell cell = new Cell(x, y, z);
                    Near near = new Near(cell.distanceSquared(c), new Found(cell, block));
                    if (kept.size() < query.limit()) {
                        kept.add(near);
                    } else if (NEAREST.compare(near, kept.peek()) < 0) {
                        kept.poll();
                        kept.add(near);
                    }
                }
            }
        }
    }

    private static List<Part> parts(Query query) {
        Box area = query.area();
        List<Part> out = new ArrayList<>();
        Cell low = section(area.min()), high = section(area.max());
        for (int sy = low.y(); sy <= high.y(); sy++) {
            for (int sz = low.z(); sz <= high.z(); sz++) {
                for (int sx = low.x(); sx <= high.x(); sx++) {
                    Box cells = new Box(
                        new Cell(Math.max(area.min().x(), sx * SIZE), Math.max(area.min().y(), sy * SIZE), Math.max(area.min().z(), sz * SIZE)),
                        new Cell(Math.min(area.max().x(), sx * SIZE + SIZE - 1), Math.min(area.max().y(), sy * SIZE + SIZE - 1),
                            Math.min(area.max().z(), sz * SIZE + SIZE - 1)));
                    out.add(new Part(new Cell(sx, sy, sz), cells, nearest(cells, query.centre())));
                }
            }
        }
        out.sort(Comparator.comparingLong(Part::distance).thenComparing(Part::section));
        return out;
    }

    private static Cell section(Cell c) {
        return new Cell(Math.floorDiv(c.x(), SIZE), Math.floorDiv(c.y(), SIZE), Math.floorDiv(c.z(), SIZE));
    }

    private static long nearest(Box box, Cell c) {
        return c.distanceSquared(new Cell(Math.clamp(c.x(), box.min().x(), box.max().x()),
            Math.clamp(c.y(), box.min().y(), box.max().y()), Math.clamp(c.z(), box.min().z(), box.max().z())));
    }
}
