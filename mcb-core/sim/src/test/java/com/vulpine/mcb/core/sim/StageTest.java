package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StageTest {
    private static Path resource(String name) {
        try {
            return Path.of(StageTest.class.getResource("/stages/" + name).toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int countCells(SimWorld w) {
        int n = 0;
        for (int x = -40; x <= 0; x++) {
            for (int y = 50; y <= 90; y++) {
                for (int z = 40; z <= 80; z++) if (w.state(new Cell(x, y, z)) != null) n++;
            }
        }
        return n;
    }

    @Test
    void loadsSiteReady() {
        Stage s = Stage.load(resource("site_ready.json.gz"));
        assertEquals(2, s.version());
        assertEquals("site_ready", s.stage());
        assertEquals(31415926L, s.seed());
        assertEquals(new Cell(-24, 64, 56), s.start());
        assertEquals(new Cell(-21, 64, 58), s.origin());
        assertEquals(0, s.rotation());
        assertEquals("tests/fixtures/schematics/house-large.build.json", s.build());
        assertEquals("8ce2ce36bd26be45735fbb1aa1409ad7d75d5e2baee5a9032fbc55ae2053bfbd", s.buildSha256());
        assertEquals("20261122T151804484862Z", s.sourceRun());
        assertTrue(s.scaffolds().isEmpty());
        assertEquals(19, s.inventory().size());
        assertEquals(126, s.inventory().get("minecraft:scaffolding"));
        assertEquals("minecraft:iron_axe", s.inventory().keySet().iterator().next(), "file order is kept");
        assertThrows(UnsupportedOperationException.class, () -> s.inventory().put("minecraft:x", 1));
    }

    @Test
    void siteReadyWorldHasEveryListedCellAndContainers() {
        SimWorld w = Stage.load(resource("site_ready.json.gz")).world();
        assertEquals(10307, countCells(w));
        assertEquals("minecraft:stone", w.state(new Cell(-22, 55, 57)));
        assertNull(w.state(new Cell(0, 0, 0)));
        assertEquals("minecraft:chest[facing=east,type=single,waterlogged=false]", w.state(new Cell(-27, 64, 56)));
        SimInventory first = w.container(new Cell(-27, 64, 56)).orElseThrow();
        assertEquals(40, first.count("minecraft:stripped_oak_log"));
        assertEquals(35, first.count("minecraft:orange_tulip"));
        assertEquals(136, first.contents().values().stream().mapToInt(Integer::intValue).sum());
        SimInventory barrel = w.container(new Cell(-26, 64, 55)).orElseThrow();
        assertEquals(287, barrel.count("minecraft:oak_planks"));
        assertEquals(459, barrel.contents().values().stream().mapToInt(Integer::intValue).sum());
        assertEquals(253, w.container(new Cell(-26, 64, 56)).orElseThrow()
            .contents().values().stream().mapToInt(Integer::intValue).sum());
    }

    @Test
    void loadsStructureDoneWithScaffolds() {
        Stage s = Stage.load(resource("structure_done.json.gz"));
        assertEquals("structure_done", s.stage());
        assertEquals("20261122T224723178689Z", s.sourceRun());
        assertEquals(97, s.scaffolds().size());
        assertEquals(new Cell(-22, 64, 60), s.scaffolds().get(0));
        assertEquals(12, s.inventory().size());
        assertEquals(40, s.inventory().get("minecraft:scaffolding"));
        SimWorld w = s.world();
        assertEquals(10307, countCells(w));
        assertEquals(95, w.container(new Cell(-27, 64, 56)).orElseThrow()
            .contents().values().stream().mapToInt(Integer::intValue).sum());
    }

    @Test
    void loadsPlainJsonToo(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("s.json");
        Files.writeString(file, minimal(2));
        Stage s = Stage.load(file);
        assertEquals("t", s.stage());
    }

    @Test
    void missingFileIsUnchecked(@TempDir Path dir) {
        assertThrows(UncheckedIOException.class, () -> Stage.load(dir.resolve("nope.json")));
    }

    @Test
    void readsAMinimalStage() {
        Stage s = Stage.read(new StringReader(minimal(2)));
        assertEquals("minecraft:oak_log[axis=y]", s.world().state(new Cell(1, 2, 3)));
        assertEquals(List.of(new Cell(4, 5, 6)), s.scaffolds());
        assertEquals(3, s.world().container(new Cell(0, 0, 0)).orElseThrow().count("minecraft:stone"));
        assertEquals(1, s.world().container(new Cell(0, 0, 0)).orElseThrow().contents().size());
    }

    @Test
    void rejectsOtherVersions() {
        assertThrows(IllegalArgumentException.class, () -> Stage.read(new StringReader(minimal(1))));
        assertThrows(IllegalArgumentException.class, () -> Stage.read(new StringReader("{\"cells\": []}")));
    }

    @Test
    void containerOnANonContainerNamesThePosition() {
        String json = "{\"version\":2,\"cells\":[[0,0,0,\"minecraft:stone\"]],"
            + "\"containers\":[{\"pos\":[0,0,0],\"contents\":{}}]}";
        var e = assertThrows(IllegalArgumentException.class, () -> Stage.read(new StringReader(json)));
        assertTrue(e.getMessage().contains("0,0,0"), e.getMessage());
        String unlisted = "{\"version\":2,\"cells\":[],\"containers\":[{\"pos\":[7,8,9],\"contents\":{}}]}";
        e = assertThrows(IllegalArgumentException.class, () -> Stage.read(new StringReader(unlisted)));
        assertTrue(e.getMessage().contains("7,8,9"), e.getMessage());
    }

    @Test
    void optionalFieldsMayBeMissing() {
        Stage s = Stage.read(new StringReader("{\"version\":2}"));
        assertNull(s.start());
        assertNull(s.origin());
        assertEquals("", s.sourceRun());
        assertEquals("", s.stage());
        assertTrue(s.inventory().isEmpty());
        assertFalse(s.world().state(new Cell(0, 0, 0)) != null);
    }

    private static String minimal(int version) {
        return "{\"version\":" + version + ",\"seed\":7,\"start\":[1,2,3],\"build\":\"b\",\"build_sha256\":\"h\","
            + "\"origin\":[0,0,0],\"rotation\":1,\"stop\":\"\",\"inventory\":{\"minecraft:stone\":2},"
            + "\"cells\":[[0,0,0,\"minecraft:chest\"],[1,2,3,\"minecraft:oak_log[axis=y]\"]],"
            + "\"containers\":[{\"pos\":[0,0,0],\"contents\":{\"minecraft:stone\":3}}],\"stage\":\"t\","
            + "\"source\":{\"run\":\"r\",\"commit\":\"c\",\"dirty\":false},\"scaffolds\":[[4,5,6]]}";
    }
}
