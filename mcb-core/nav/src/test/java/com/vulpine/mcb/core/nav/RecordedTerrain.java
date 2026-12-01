package com.vulpine.mcb.core.nav;

import com.google.gson.Gson;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/**
 * A box of real terrain as the sensor recorded it (a run's map.sqlite3): {@code box} is inclusive
 * [x0,x1,y0,y1,z0,z1]; {@code runs} is [palette index, count, ...] in x, then z, then y order, -1
 * unknown. Outside the box everything is bedrock: the box is cut out of a larger loaded map, and an
 * unknown rim would give every search a way out that the run did not have.
 */
final class RecordedTerrain implements RouteGeometry.Reader {
    private static final Map<String, Object> BEDROCK = Map.of("block", "minecraft:bedrock", "fluid", "minecraft:empty",
        "replaceable", false, "collision_boxes", List.of(List.of(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)), "properties", Map.of());

    private record Data(int[] box, List<Map<String, Object>> palette, int[] runs, int[][] kept) { }

    private final int[] box;
    private final List<Map<String, Object>> palette;
    private final short[] cells;
    private final Set<Cell> kept = new HashSet<>();

    private RecordedTerrain(Data d) {
        box = d.box();
        palette = d.palette();
        if (d.kept() != null) for (int[] c : d.kept()) kept.add(new Cell(c[0], c[1], c[2]));
        cells = new short[width() * depth() * (box[3] - box[2] + 1)];
        int at = 0;
        for (int i = 0; i < d.runs().length; i += 2)
            for (int n = d.runs()[i + 1]; n > 0; n--) cells[at++] = (short) d.runs()[i];
        if (at != cells.length) throw new IllegalStateException("runs cover " + at + " of " + cells.length + " cells");
    }

    /** {@code name}.json.gz from the test resources' terrain folder. */
    static RecordedTerrain load(String name) {
        try (InputStream raw = RecordedTerrain.class.getResourceAsStream("/terrain/" + name + ".json.gz");
             var in = new InputStreamReader(new GZIPInputStream(raw), StandardCharsets.UTF_8)) {
            return new RecordedTerrain(new Gson().fromJson(in, Data.class));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The cells the recorded request protected; none when the recording has no {@code kept}. */
    Set<Cell> kept() { return kept; }

    private int width() { return box[1] - box[0] + 1; }

    private int depth() { return box[5] - box[4] + 1; }

    @Override
    public Map<String, Object> cell(int x, int y, int z) {
        if (x < box[0] || x > box[1] || y < box[2] || y > box[3] || z < box[4] || z > box[5]) return BEDROCK;
        int index = cells[((y - box[2]) * depth() + z - box[4]) * width() + x - box[0]];
        return index < 0 ? null : palette.get(index);
    }
}
