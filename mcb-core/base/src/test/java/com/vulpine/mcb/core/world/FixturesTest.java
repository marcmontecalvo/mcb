package com.vulpine.mcb.core.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.Golden;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The shared test equipment in base's test fixtures. */
class FixturesTest {
    private static final Cell C = new Cell(1, 64, 1);

    @Test
    void memoryWorldIsAirWhereNothingWasSet() {
        assertEquals(BlockState.AIR, new MemoryWorld().state(C));
    }

    @Test
    void memoryWorldStoresCanonicalStatesAndReportsEveryChange() {
        List<String> seen = new ArrayList<>();
        MemoryWorld world = new MemoryWorld().listen((c, was, now) -> seen.add(c.text() + " " + was + " -> " + now));
        world.set(C, "oak_stairs[half=bottom,facing=east]");
        world.set(C, "minecraft:oak_stairs[facing=east,half=bottom]"); // same state: no change
        world.set(C, "air");
        assertEquals(List.of(
            "1,64,1 minecraft:air -> minecraft:oak_stairs[facing=east,half=bottom]",
            "1,64,1 minecraft:oak_stairs[facing=east,half=bottom] -> minecraft:air"), seen);
        assertEquals(BlockState.AIR, world.state(C));
    }

    @Test
    void memoryWorldUnloadedCellsReadNullUntilSet() {
        List<String> seen = new ArrayList<>();
        MemoryWorld world = new MemoryWorld().listen((c, was, now) -> seen.add(was + " -> " + now));
        world.unload(C);
        assertNull(world.state(C));
        world.set(C, "stone");
        assertEquals("minecraft:stone", world.state(C));
        assertEquals(List.of("null -> minecraft:stone"), seen);
    }

    @Test
    void memoryWorldFillsABox() {
        MemoryWorld world = new MemoryWorld().fill(Box.of(new Cell(0, 0, 0), new Cell(1, 0, 1)), "dirt");
        assertEquals("minecraft:dirt", world.state(new Cell(1, 0, 1)));
        assertEquals(BlockState.AIR, world.state(new Cell(2, 0, 0)));
    }

    @Test
    void goldenFolderComesFromTheBuild() {
        Path dir = Golden.dir();
        assertTrue(Files.isDirectory(dir), dir.toString());
        assertTrue(dir.endsWith("golden"));
    }

    @Test
    void goldenReadsPlainAndGzippedText(@TempDir Path tmp) throws IOException {
        Files.writeString(tmp.resolve("a.json"), "{\"x\": 1}");
        try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(tmp.resolve("b.json.gz")))) {
            out.write("[1, 2]".getBytes(StandardCharsets.UTF_8));
        }
        Golden golden = new Golden(tmp);
        assertEquals("{\"x\": 1}", golden.text("a.json"));
        assertEquals("[1, 2]", golden.text("b.json.gz"));
        assertEquals(1, golden.json("a.json").getAsJsonObject().get("x").getAsInt());
        assertEquals(2, golden.json("b.json.gz").getAsJsonArray().size());
    }

    @Test
    void goldenNamesAMissingFile(@TempDir Path tmp) {
        UncheckedIOException e = assertThrows(UncheckedIOException.class, () -> new Golden(tmp).text("nope.json"));
        assertTrue(e.getMessage().contains("nope.json"), e.getMessage());
    }

    @Test
    void goldenRefusesPathsOutsideItsFolder(@TempDir Path tmp) {
        assertThrows(IllegalArgumentException.class, () -> new Golden(tmp).path("../x"));
        assertFalse(new Golden(tmp).path("a/b.json").toString().contains(".."));
    }
}
