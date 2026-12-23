package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;

/** The cells of a build file, packed, against the same file laid out one cell at a time in a map. */
class TemplateCellsTest {
    private static final Cell ORIGIN = new Cell(-3, 60, 11);
    private static final String[] PALETTE = {"minecraft:air", "minecraft:stone", "minecraft:oak_log[axis=x]",
        "minecraft:structure_void", "minecraft:chest[facing=north]"};

    private record Box(int sx, int sy, int sz, int[] cells) {
        static Box random(long seed, int sx, int sy, int sz, int kinds) {
            return new Box(sx, sy, sz, new Random(seed).ints((long) sx * sy * sz, 0, kinds).toArray());
        }

        byte[] file(int schema, String extra) {
            byte[] raw = new byte[cells.length * 2];
            for (int i = 0; i < cells.length; i++) raw[2 * i] = (byte) cells[i];
            if (schema == 2) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                try (GZIPOutputStream zip = new GZIPOutputStream(out)) {
                    zip.write(raw);
                } catch (IOException impossible) {
                    throw new AssertionError(impossible);
                }
                raw = out.toByteArray();
            }
            return ("{\"schema\":" + schema + ",\"size\":[" + sx + "," + sy + "," + sz + "],\"palette\":[\""
                + String.join("\",\"", PALETTE) + "\"],\"blocks\":\"" + Base64.getEncoder().encodeToString(raw) + "\"" + extra + "}")
                .getBytes(StandardCharsets.UTF_8);
        }

        /** As the template was read before: a quarter turn at a time, every cell in a map. */
        Map<Cell, String> laidOut(int turns, boolean mirror) {
            Map<Cell, String> out = new LinkedHashMap<>();
            int i = 0;
            for (int y = 0; y < sy; y++) {
                for (int z = 0; z < sz; z++) {
                    for (int x = 0; x < sx; x++) {
                        String state = PALETTE[cells[i++]];
                        if (state.equals("minecraft:structure_void")) continue;
                        int px = mirror ? sx - 1 - x : x, pz = z, w = sx, d = sz;
                        for (int t = 0; t < turns; t++) {
                            int nx = d - 1 - pz;
                            pz = px;
                            px = nx;
                            int was = w;
                            w = d;
                            d = was;
                        }
                        out.put(ORIGIN.offset(px, y, pz), Transform.state(state, turns, mirror));
                    }
                }
            }
            return out;
        }
    }

    private static void same(Map<Cell, String> want, Template t) {
        TemplateCells got = t.cells();
        assertEquals(want, got);
        assertEquals(new ArrayList<>(want.keySet()), new ArrayList<>(got.keySet()), "in the file's order");
        assertEquals(new ArrayList<>(want.values()), new ArrayList<>(got.values()));
        assertEquals(new ArrayList<>(want.entrySet()), new ArrayList<>(got.entrySet()));
        Map<Cell, String> each = new LinkedHashMap<>();
        got.forEach(each::put);
        assertEquals(want, each);
        int i = 0;
        for (Cell c : want.keySet()) {
            assertEquals(c, got.cell(i));
            assertEquals(i, got.index(c));
            assertEquals(want.get(c), got.state(i));
            assertEquals(got.kinds().get(got.kind(i)), got.state(i));
            i++;
        }
        Cell size = t.size();
        for (int x = -1; x <= size.x(); x++) {
            for (int y = -1; y <= size.y(); y++) {
                for (int z = -1; z <= size.z(); z++) {
                    Cell c = ORIGIN.offset(x, y, z);
                    assertEquals(want.containsKey(c), got.containsKey(c), c::text);
                    assertEquals(want.get(c), got.get(c));
                }
            }
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        want.values().forEach(s -> counts.merge(s, 1, Integer::sum));
        assertEquals(new ArrayList<>(counts.entrySet()), new ArrayList<>(got.counts().entrySet()));
        var blocks = new LinkedHashSet<Cell>();
        want.forEach((c, s) -> { if (!s.equals("minecraft:air")) blocks.add(c); });
        assertEquals(blocks, t.blocks());
    }

    @Test
    void everyTurnIsTheMapItWas() {
        for (int kinds : new int[] {3, 5}) { // without cells left as they are, and with
            for (int turns = 0; turns < 4; turns++) {
                for (boolean mirror : new boolean[] {false, true}) {
                    Box box = Box.random(turns + kinds, 7, 5, 4, kinds);
                    same(box.laidOut(turns, mirror), Template.parse(box.file(1, ""), ORIGIN, turns * 90, mirror));
                    same(box.laidOut(turns, mirror), Template.parse(box.file(2, ""), ORIGIN, turns * 90, mirror));
                }
            }
        }
    }

    @Test
    void longRunsLeftAsTheyAreAreSteppedOver() {
        int[] cells = new int[8 * 9 * 10];
        java.util.Arrays.fill(cells, 3);
        for (int i : new int[] {5, 6, 300, 301, 511, 700}) cells[i] = 1;
        Box box = new Box(8, 9, 10, cells);
        same(box.laidOut(1, false), Template.parse(box.file(2, ""), ORIGIN, 90, false));
    }

    @Test
    void whatIsLeftAsItIsGoesOnPastTheBox() {
        int[] cells = {3, 1, 0, 3}; // two by two: void, stone / air, void
        TemplateCells t = Template.parse(new Box(2, 1, 2, cells).file(1, ""), ORIGIN).cells();
        assertTrue(t.asIs(ORIGIN) && t.asIs(ORIGIN.offset(-1, -5, 0)) && t.asIs(ORIGIN.offset(1, 9, 3)));
        assertFalse(t.asIs(ORIGIN.offset(1, 0, 0)) || t.asIs(ORIGIN.offset(2, 0, -1)) || t.asIs(ORIGIN.offset(0, 0, 1)));
        TemplateCells whole = Template.parse(new Box(2, 1, 2, new int[] {1, 1, 0, 1}).file(1, ""), ORIGIN).cells();
        assertFalse(whole.asIs(ORIGIN) || whole.asIs(ORIGIN.offset(-1, 0, 0)));
        assertFalse(TemplateCells.of(Map.of(ORIGIN, "minecraft:stone")).asIs(ORIGIN.offset(1, 0, 0)));
    }

    @Test
    void aBadFileIsRefused() {
        Box box = new Box(2, 1, 2, new int[] {3, 1, 0, 3});
        String gz = new String(box.file(2, ""), StandardCharsets.UTF_8), plain = new String(box.file(1, ""), StandardCharsets.UTF_8);
        for (String bad : List.of(plain.replace("\"schema\":1", "\"schema\":2"), gz.replace("[2,1,2]", "[2,1,1]"),
            gz.replace("[2,1,2]", "[2,2,2]"), gz.replace("\"schema\":2", "\"schema\":3"), gz.replace(",\"minecraft:chest[facing=north]\"", "")
                .replace("\"minecraft:structure_void\"", "\"minecraft:dirt\"").replace("\"minecraft:oak_log[axis=x]\",", ""),
            new String(box.file(2, ",\"items\":[\"minecraft:dirt\"],\"data\":[{\"cell\":0,\"item\":0}]"), StandardCharsets.UTF_8))) {
            assertThrows(IllegalArgumentException.class, () -> Template.parse(bad.getBytes(StandardCharsets.UTF_8), ORIGIN), bad);
        }
    }

    @Test
    void itIsAReadOnlyMap() {
        TemplateCells t = Template.parse(new Box(2, 1, 1, new int[] {1, 0}).file(1, ""), ORIGIN).cells();
        assertThrows(UnsupportedOperationException.class, () -> t.put(ORIGIN, "minecraft:stone"));
        assertThrows(UnsupportedOperationException.class, () -> t.remove(ORIGIN));
        assertNull(t.get("a cell"));
        assertFalse(t.containsKey(null));
        var it = t.keySet().iterator();
        it.next();
        it.next();
        assertThrows(NoSuchElementException.class, it::next);
    }
}
