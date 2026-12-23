package com.vulpine.mcb.core.build.rules;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.tend.HangingVines;
import com.vulpine.mcb.core.tend.Halves;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.UnaryOperator;

/**
 * A build file (schema 1: palette plus base64 little-endian uint16 cells) placed in the world at an
 * origin, turned and mirrored. Cells keep the file's order: layer by layer from the bottom, then z,
 * then x of the source (the order a build goes up in); the rules and the goldens depend on it.
 */
public final class Template {
    private final Map<Cell, String> cells;
    private final Cell size;
    private final Cell origin;
    private final String name;
    private final Map<String, Integer> materials;
    private final Map<Cell, CellData> data;
    private final List<Tree> trees;

    /** A tree a survival build grows: its lowest log, its wood ("oak") and the cells of its other logs and its leaves. */
    public record Tree(Cell base, String kind, List<Cell> cells) {}

    private Template(Map<Cell, String> cells, Cell size, Cell origin, String name, Map<String, Integer> materials,
                     Map<Cell, CellData> data, List<Tree> trees) {
        this.cells = Collections.unmodifiableMap(cells);
        this.size = size;
        this.origin = origin;
        this.name = name;
        this.materials = Collections.unmodifiableMap(materials);
        this.data = Collections.unmodifiableMap(data);
        this.trees = List.copyOf(trees);
    }

    /** A template made by hand (tests): {@code cells} are world positions, {@code size} the footprint after rotation. */
    public static Template of(String name, Cell origin, Cell size, LinkedHashMap<Cell, String> cells) {
        return of(name, origin, size, cells, Map.of());
    }

    /** The same with what some of its cells hold, say or show. */
    public static Template of(String name, Cell origin, Cell size, LinkedHashMap<Cell, String> cells, Map<Cell, CellData> data) {
        return new Template(new LinkedHashMap<>(cells), size, origin, name, new LinkedHashMap<>(), new LinkedHashMap<>(data), List.of());
    }

    /**
     * The same template with every exact item of its {@link #data()} named by {@code name}: the game writes an item's
     * data its own way, and keys only match when both sides are written alike.
     */
    public Template named(UnaryOperator<String> name) {
        Map<Cell, CellData> out = new LinkedHashMap<>();
        data.forEach((c, d) -> out.put(c, d.named(name)));
        return new Template(cells, size, origin, this.name, materials, out, trees);
    }

    /**
     * The same as a crew of players builds it: the trees grown from saplings, half plants mended, and no vines that
     * hang free. Itself when there is nothing of that in it.
     */
    public Template buildable() {
        Map<Cell, String> out = HangingVines.leaveOut(Halves.mend(Grove.of(cells, trees)));
        return out == cells ? this : new Template(out, size, origin, name, materials, data, List.of());
    }

    /** Reads and places a build file; see {@link #parse(byte[], Cell, int, boolean)}. */
    public static Template load(Path file, Cell origin, int rotation, boolean mirror) {
        try {
            return parse(Files.readAllBytes(file), origin, rotation, mirror);
        } catch (IOException e) {
            throw new UncheckedIOException("build file " + file, e);
        }
    }

    public static Template load(Path file, Cell origin) {
        return load(file, origin, 0, false);
    }

    public static Template parse(byte[] json, Cell origin) {
        return parse(json, origin, 0, false);
    }

    /**
     * Places build.json bytes at {@code origin}. Rotation is 0, 90, 180 or 270 degrees clockwise seen from
     * above, mirror flips east-west first. Bad rotations and malformed files throw IllegalArgumentException
     * with the Python's messages.
     */
    public static Template parse(byte[] json, Cell origin, int rotation, boolean mirror) {
        if (rotation != 0 && rotation != 90 && rotation != 180 && rotation != 270) {
            throw new IllegalArgumentException("rotation must be 0, 90, 180 or 270");
        }
        int turns = rotation / 90;
        JsonObject build = JsonParser.parseString(new String(json, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonElement schema = build.get("schema");
        if (schema == null || !schema.isJsonPrimitive() || !schema.getAsJsonPrimitive().isNumber() || schema.getAsInt() != 1) {
            throw new IllegalArgumentException("unsupported build file schema");
        }
        JsonArray dims = build.getAsJsonArray("size");
        int sx = dims.get(0).getAsInt(), sy = dims.get(1).getAsInt(), sz = dims.get(2).getAsInt();
        byte[] raw = Base64.getDecoder().decode(build.get("blocks").getAsString());
        if (raw.length != 2L * sx * sy * sz) {
            throw new IllegalArgumentException("build file block data does not match its size");
        }
        JsonArray pal = build.getAsJsonArray("palette");
        if (pal.isEmpty() || !pal.get(0).getAsString().equals("minecraft:air")) {
            throw new IllegalArgumentException("build file palette entry 0 must be minecraft:air");
        }
        String[] palette = new String[pal.size()];
        for (int i = 0; i < palette.length; i++) palette[i] = pal.get(i).getAsString();

        Map<String, String> turned = new HashMap<>(); // palette state -> its transformed state, once each
        Map<Cell, String> cells = new LinkedHashMap<>(Math.max(16, (int) (raw.length / 2 / 0.75f) + 1));
        int i = 0;
        for (int y = 0; y < sy; y++) {
            for (int z = 0; z < sz; z++) {
                for (int x = 0; x < sx; x++, i += 2) {
                    int index = (raw[i] & 0xFF) | ((raw[i + 1] & 0xFF) << 8);
                    if (index >= palette.length) throw new IllegalArgumentException("build file block index outside the palette");
                    String state = turned.computeIfAbsent(palette[index], s -> Transform.state(s, turns, mirror));
                    cells.put(placed(origin, x, y, z, sx, sz, turns, mirror), state);
                }
            }
        }
        Map<Cell, CellData> data = new LinkedHashMap<>();
        List<String> items = new ArrayList<>();
        if (build.has("items")) build.getAsJsonArray("items").forEach(e -> items.add(e.getAsString()));
        if (build.has("data")) {
            for (JsonElement e : build.getAsJsonArray("data")) {
                JsonObject row = e.getAsJsonObject();
                int cell = row.get("cell").getAsInt();
                if (cell < 0 || cell >= sx * sy * sz) {
                    throw new IllegalArgumentException("build file data for a cell outside its size");
                }
                data.put(placed(origin, cell % sx, cell / (sx * sz), cell / sx % sz, sx, sz, turns, mirror), CellData.parse(row, items));
            }
        }
        if (build.has("entities")) {
            for (JsonElement e : build.getAsJsonArray("entities")) {
                JsonObject row = e.getAsJsonObject();
                int cell = row.get("cell").getAsInt();
                if (cell < 0 || cell >= sx * sy * sz) {
                    throw new IllegalArgumentException("build file entity in a cell outside its size");
                }
                Cell at = placed(origin, cell % sx, cell / (sx * sz), cell / sx % sz, sx, sz, turns, mirror);
                Fixture f = Transform.fixture(CellData.fixture(row, at, items), turns, mirror);
                data.put(f.cell(), CellData.with(data.get(f.cell()), f));
            }
        }
        List<Tree> trees = new ArrayList<>();
        if (build.has("trees")) {
            for (JsonElement e : build.getAsJsonArray("trees")) {
                JsonObject row = e.getAsJsonObject();
                List<Cell> rest = new ArrayList<>();
                row.getAsJsonArray("cells").forEach(c -> rest.add(placed(origin, c.getAsInt(), sx, sy, sz, turns, mirror)));
                trees.add(new Tree(placed(origin, row.get("cell").getAsInt(), sx, sy, sz, turns, mirror), row.get("kind").getAsString(), rest));
            }
        }
        Cell size = turns % 2 == 1 ? new Cell(sz, sy, sx) : new Cell(sx, sy, sz);
        String name = build.has("name") ? build.get("name").getAsString() : "";
        return new Template(cells, size, origin, name, bill(build), data, trees);
    }

    /** Where the file's cell number goes in the world. */
    private static Cell placed(Cell origin, int cell, int sx, int sy, int sz, int turns, boolean mirror) {
        if (cell < 0 || cell >= sx * sy * sz) throw new IllegalArgumentException("build file tree in a cell outside its size");
        return placed(origin, cell % sx, cell / (sx * sz), cell / sx % sz, sx, sz, turns, mirror);
    }

    /** Where the file's (x, y, z) goes in the world. */
    private static Cell placed(Cell origin, int x, int y, int z, int sx, int sz, int turns, boolean mirror) {
        int px = mirror ? sx - 1 - x : x, pz = z, w = sx, d = sz;
        for (int t = 0; t < turns; t++) { // clockwise: (x, z) -> (d-1-z, x)
            int nx = d - 1 - pz, nz = px, nw = d, nd = w;
            px = nx;
            pz = nz;
            w = nw;
            d = nd;
        }
        return new Cell(origin.x() + px, origin.y() + y, origin.z() + pz);
    }

    /** The file's own materials bill, in file order (most used first). */
    private static Map<String, Integer> bill(JsonObject build) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (build.has("materials")) {
            build.getAsJsonObject("materials").entrySet().forEach(e -> out.put(e.getKey(), e.getValue().getAsInt()));
        }
        return out;
    }

    /** World position to target state (air included), in the file's order. */
    public Map<Cell, String> cells() {
        return cells;
    }

    /** What cells hold, say or show beyond their state; only the cells that have any. */
    public Map<Cell, CellData> data() {
        return data;
    }

    /** The keys of the items its {@link #data()} asks for exactly: those that carry data of their own. */
    public Set<String> exactItems() {
        Set<String> out = new TreeSet<>();
        for (CellData d : data.values()) {
            if (d.item() != null && ItemKey.exact(d.item())) out.add(d.item());
            for (SlotItem s : d.slots()) if (ItemKey.exact(s.key())) out.add(s.key());
            for (Fixture f : d.fixtures()) for (String key : f.cost(null).keySet()) if (ItemKey.exact(key)) out.add(key);
        }
        return out;
    }

    /** Footprint after rotation: (x, y, z) extents in cells. */
    public Cell size() {
        return size;
    }

    public Cell origin() {
        return origin;
    }

    public String name() {
        return name;
    }

    /** The build file's bill of materials (item to count), in file order; empty for hand-made templates. */
    public Map<String, Integer> materials() {
        return materials;
    }
}
