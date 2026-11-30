package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TemplateTest {
    private static final String BUILD = new String(TemplateGoldenTest.build(1, 2, 1, 1,
        "[\"minecraft:air\",\"minecraft:stone\"]", 1, 0), java.nio.charset.StandardCharsets.UTF_8);

    @Test
    void loadReadsAFileAndDefaultsToNoTurn(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("t.build.json");
        Files.writeString(file, BUILD);
        Template t = Template.load(file, new Cell(10, 64, 20));
        assertEquals(List.of(new Cell(10, 64, 20), new Cell(11, 64, 20)), List.copyOf(t.cells().keySet()));
        assertEquals("minecraft:stone", t.cells().get(new Cell(10, 64, 20)));
        assertEquals("t", t.name());
        assertTrue(t.materials().isEmpty(), "this file has no bill");
        assertEquals(t.cells(), Template.parse(BUILD.getBytes(java.nio.charset.StandardCharsets.UTF_8), new Cell(10, 64, 20)).cells());
        assertEquals(new Cell(10, 64, 20), t.origin());
    }

    @Test
    void loadOfAMissingFileFails(@TempDir Path dir) {
        assertThrows(UncheckedIOException.class, () -> Template.load(dir.resolve("none.json"), new Cell(0, 0, 0), 0, false));
    }

    @Test
    void handMadeTemplatesKeepTheirCells() {
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        cells.put(new Cell(2, 1, 0), "minecraft:stone");
        cells.put(new Cell(0, 1, 0), "minecraft:air");
        Template t = Template.of("hand", new Cell(0, 1, 0), new Cell(3, 1, 1), cells);
        assertEquals(List.of(new Cell(2, 1, 0), new Cell(0, 1, 0)), List.copyOf(t.cells().keySet()));
        assertEquals("hand", t.name());
        assertThrows(UnsupportedOperationException.class, () -> t.cells().clear());
    }

    @Test
    void turnedTemplatesSwapTheirFootprint() {
        byte[] bytes = BUILD.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Template t = Template.parse(bytes, new Cell(0, 0, 0), 90, false);
        assertEquals(new Cell(1, 1, 2), t.size());
        assertEquals("minecraft:stone", t.cells().get(new Cell(0, 0, 0)));
        assertEquals(new Cell(2, 1, 1), Template.parse(bytes, new Cell(0, 0, 0), 180, true).size());
    }
}
