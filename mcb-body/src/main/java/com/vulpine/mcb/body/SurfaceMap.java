package com.vulpine.mcb.body;

import java.util.Map;

/**
 * The ground from above, for GET /surface (the lab page's live map): one byte a cell, the game's own map colour and its
 * shade, packed as on a map item ({@code colour << 2 | shade}); 0 where nothing is loaded or nothing is there. Pure:
 * {@link LiveSurface} reads the world.
 */
final class SurfaceMap {
    /** Cells along a side: 65,536 columns are read in a few milliseconds of the server thread. */
    static final int MAX_CELLS = 256;
    static final int MAX_STEP = 16;
    private static final int WORLD_EDGE = 30_000_000;

    /** The shades as the game numbers them. */
    static final int LOW = 0, NORMAL = 1, HIGH = 2;

    private SurfaceMap() {}

    /**
     * What is asked for: a square of {@code cells} x {@code cells} columns {@code step} blocks apart, from its
     * north-west corner {@code x}, {@code z}. With {@code y}, what is seen looking down from that height, for a place
     * under a roof (a cave, the Nether); without, from the sky. No dimension is the overworld.
     */
    record Area(String dimension, int x, int z, int cells, int step, Integer y) {
        Area {
            if (cells < 1 || cells > MAX_CELLS) throw new IllegalArgumentException("cells_out_of_range: " + cells);
            if (step < 1 || step > MAX_STEP) throw new IllegalArgumentException("step_out_of_range: " + step);
            if (Math.abs((long) x) > WORLD_EDGE || Math.abs((long) z) > WORLD_EDGE) throw new IllegalArgumentException("outside_the_world");
        }

        static Area read(Map<String, String> query) {
            return new Area(query.get("dimension"), number(query, "x"), number(query, "z"), number(query, "cells"),
                    query.containsKey("step") ? number(query, "step") : 1, query.containsKey("y") ? number(query, "y") : null);
        }

        private static int number(Map<String, String> query, String name) {
            String text = query.get(name);
            if (text == null) throw new IllegalArgumentException("missing: " + name);
            return Integer.parseInt(text);
        }
    }

    /** One column as seen from above: the map colour of its top block, that block's height, and how deep the water on it is (0: dry). */
    record Column(int color, int height, int depth) {}

    interface Columns {
        /** The column at a block's x and z; null when it is not loaded or nothing is there. */
        Column at(int x, int z);
    }

    /** The picture, row by row from the north, each row from the west. */
    static byte[] paint(Area area, Columns columns) {
        int cells = area.cells();
        var out = new byte[cells * cells];
        for (int i = 0; i < cells; i++) {
            int x = area.x() + i * area.step();
            Column north = columns.at(x, area.z() - area.step());
            for (int j = 0; j < cells; j++) {
                Column here = columns.at(x, area.z() + j * area.step());
                if (here != null) out[j * cells + i] = (byte) (here.color() << 2 | shade(here, north));
                north = here;
            }
        }
        return out;
    }

    /** As the game draws a map: a rise to the south is lit, a drop is dark, and water darkens with its depth. */
    private static int shade(Column here, Column north) {
        if (here.depth() > 0) return here.depth() < 5 ? HIGH : here.depth() > 9 ? LOW : NORMAL;
        if (north == null || here.height() == north.height()) return NORMAL;
        return here.height() > north.height() ? HIGH : LOW;
    }
}
