package com.vulpine.mcb.core.build.rules;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.tend.AmendedCells;
import com.vulpine.mcb.core.tend.HangingVines;
import com.vulpine.mcb.core.tend.Halves;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.FixedCells;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.zip.GZIPInputStream;

/**
 * A build file (palette plus base64 little-endian uint16 cells, with gzip in schema 2) placed in the world at an
 * origin, turned and mirrored. Cells keep the file's order: layer by layer from the bottom, then z,
 * then x of the source (the order a build goes up in); the rules and the goldens depend on it.
 */
public final class Template {
    /** In a build file: what is there stays as it is. The game's own block for that. */
    public static final String AS_IS = "minecraft:structure_void";

    private final TemplateCells cells;
    private FixedCells blocks;
    private Box bounds;
    private final Cell size;
    private final Cell origin;
    private final String name;
    private final Map<String, Integer> materials;
    private final Map<Cell, CellData> data;
    /** Read many times a tick, and never another. */
    private Set<String> exactItems;
    private final List<Tree> trees;

    /** A tree a survival build grows: its lowest log, its wood ("oak") and the cells of its other logs and its leaves. */
    public record Tree(Cell base, String kind, List<Cell> cells) {}

    private Template(TemplateCells cells, Cell size, Cell origin, String name, Map<String, Integer> materials,
                     Map<Cell, CellData> data, List<Tree> trees) {
        this.cells = cells;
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
        return new Template(TemplateCells.of(cells), size, origin, name, new LinkedHashMap<>(), new LinkedHashMap<>(data), List.of());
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
        Set<Cell> plants = having(Halves::mayBe), vines = having(HangingVines::mayBe);
        Map<Cell, String> changed = AmendedCells.changes(HangingVines.leaveOut(Halves.mend(Grove.of(cells, trees), plants), vines));
        return changed.isEmpty() ? this : new Template(cells.with(changed), size, origin, name, materials, data, List.of());
    }

    /** The cells whose state passes: asked once per state there is. */
    private FixedCells having(Predicate<String> wanted) {
        boolean[] has = new boolean[cells.kinds().size()];
        for (int k = 0; k < has.length; k++) has[k] = wanted.test(cells.kinds().get(k));
        return cells.where(i -> has[cells.kind(i)]);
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
        if (schema == null || !schema.isJsonPrimitive() || !schema.getAsJsonPrimitive().isNumber() || schema.getAsInt() != 1 && schema.getAsInt() != 2) {
            throw new IllegalArgumentException("unsupported build file schema");
        }
        JsonArray dims = build.getAsJsonArray("size");
        int sx = dims.get(0).getAsInt(), sy = dims.get(1).getAsInt(), sz = dims.get(2).getAsInt();
        byte[] raw = blocks(Base64.getDecoder().decode(build.get("blocks").getAsString()), schema.getAsInt() == 2,
            2L * sx * sy * sz);
        JsonArray pal = build.getAsJsonArray("palette");
        if (pal.isEmpty() || !pal.get(0).getAsString().equals("minecraft:air")) {
            throw new IllegalArgumentException("build file palette entry 0 must be minecraft:air");
        }
        String[] palette = new String[pal.size()];
        for (int i = 0; i < palette.length; i++) palette[i] = pal.get(i).getAsString();

        String[] states = new String[palette.length];
        for (int i = 0; i < states.length; i++) states[i] = Transform.state(palette[i], turns, mirror);
        char[] kind = new char[raw.length / 2];
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asCharBuffer().get(kind);
        for (char k : kind) if (k >= palette.length) throw new IllegalArgumentException("build file block index outside the palette");
        Placement place = new Placement(origin, sx, sy, sz, turns, mirror);
        Map<Cell, CellData> data = new LinkedHashMap<>();
        List<String> items = new ArrayList<>();
        if (build.has("items")) build.getAsJsonArray("items").forEach(e -> items.add(e.getAsString()));
        if (build.has("data")) {
            for (JsonElement e : build.getAsJsonArray("data")) {
                JsonObject row = e.getAsJsonObject();
                int cell = row.get("cell").getAsInt();
                if (cell < 0 || cell >= kind.length) {
                    throw new IllegalArgumentException("build file data for a cell outside its size");
                }
                if (states[kind[cell]].equals(AS_IS)) {
                    throw new IllegalArgumentException("build file data for a cell it leaves as it is");
                }
                data.put(place.world(cell % sx, cell / (sx * sz), cell / sx % sz), CellData.parse(row, items));
            }
        }
        if (build.has("entities")) {
            for (JsonElement e : build.getAsJsonArray("entities")) {
                JsonObject row = e.getAsJsonObject();
                int cell = row.get("cell").getAsInt();
                if (cell < 0 || cell >= kind.length) {
                    throw new IllegalArgumentException("build file entity in a cell outside its size");
                }
                if (states[kind[cell]].equals(AS_IS)) {
                    throw new IllegalArgumentException("build file entity in a cell it leaves as it is");
                }
                Cell at = place.world(cell % sx, cell / (sx * sz), cell / sx % sz);
                if (CellData.alive(row)) {
                    data.put(at, CellData.with(data.get(at), CellData.animal(row, at, items)));
                    continue;
                }
                Fixture f = Transform.fixture(CellData.fixture(row, at, items), turns, mirror);
                data.put(f.cell(), CellData.with(data.get(f.cell()), f));
            }
        }
        List<Tree> trees = new ArrayList<>();
        if (build.has("trees")) {
            for (JsonElement e : build.getAsJsonArray("trees")) {
                JsonObject row = e.getAsJsonObject();
                List<Cell> rest = new ArrayList<>();
                row.getAsJsonArray("cells").forEach(c -> rest.add(ofTree(place, c.getAsInt())));
                trees.add(new Tree(ofTree(place, row.get("cell").getAsInt()), row.get("kind").getAsString(), rest));
            }
        }
        String name = build.has("name") ? build.get("name").getAsString() : "";
        return new Template(new BoxCells(place, kind, states), place.size(), origin, name, bill(build), data, trees);
    }

    /** Where the file's cell number goes in the world. */
    private static Cell ofTree(Placement place, int cell) {
        int layer = place.sx() * place.sz();
        if (cell < 0 || cell >= layer * place.sy()) throw new IllegalArgumentException("build file tree in a cell outside its size");
        return place.world(cell % place.sx(), cell / layer, cell / place.sx() % place.sz());
    }

    /** The two bytes of every cell; {@code packed}: with gzip, and never unpacked further than they should go. */
    private static byte[] blocks(byte[] stored, boolean packed, long expected) {
        byte[] raw = stored;
        if (packed) {
            try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(stored))) {
                raw = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, expected + 1));
            } catch (IOException bad) {
                throw new IllegalArgumentException("build file block data is not gzip: " + bad.getMessage());
            }
        }
        if (raw.length != expected) throw new IllegalArgumentException("build file block data does not match its size");
        return raw;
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
    public TemplateCells cells() {
        return cells;
    }

    /** The cells that are to have a block, not air. */
    public FixedCells blocks() {
        if (blocks == null) {
            blocks = having(state -> !States.AIR.contains(States.parse(state).name()));
        }
        return blocks;
    }

    /** The box round the template's cells; null when it has none. */
    public Box bounds() {
        if (bounds == null && !cells.isEmpty()) {
            Cell low = cells.cell(0), high = low;
            for (int i = 1, n = cells.size(); i < n; i++) {
                Cell c = cells.cell(i);
                if (c.x() < low.x() || c.y() < low.y() || c.z() < low.z()) {
                    low = new Cell(Math.min(low.x(), c.x()), Math.min(low.y(), c.y()), Math.min(low.z(), c.z()));
                }
                if (c.x() > high.x() || c.y() > high.y() || c.z() > high.z()) {
                    high = new Cell(Math.max(high.x(), c.x()), Math.max(high.y(), c.y()), Math.max(high.z(), c.z()));
                }
            }
            bounds = Box.of(low, high);
        }
        return bounds;
    }

    /** What cells hold, say or show beyond their state; only the cells that have any. */
    public Map<Cell, CellData> data() {
        return data;
    }

    /** The keys of the items its {@link #data()} asks for exactly: those that carry data of their own. */
    public Set<String> exactItems() {
        if (exactItems == null) exactItems = java.util.Collections.unmodifiableSet(exact());
        return exactItems;
    }

    private Set<String> exact() {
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
