package com.vulpine.mcb.core.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.Golden;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WavePresetsTest {
    private static Path shipped() { return Golden.dir().toAbsolutePath().getParent().getParent().resolve("arenas/waves"); }

    @Test void theShippedPresetsAllPlay() {
        var presets = WavePresets.read(shipped());
        assertEquals(List.of("mixed-10", "raid-gauntlet", "raid-ladder", "raid-siege", "vault-raid"), presets.names());
        assertEquals(60, presets.waves("mixed-10").getFirst().delayTicks());
        assertTrue(presets.names().stream().noneMatch(name -> presets.waves(name).isEmpty()));
    }

    @Test void aFileIsAListOfWavesOrHoldsOne(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("b.json"), "[{\"mobs\": {\"minecraft:zombie\": 2}}]");
        Files.writeString(dir.resolve("a.json"), "{\"waves\": [{\"mobs\": {\"minecraft:husk\": 1}}]}");
        Files.writeString(dir.resolve("notes.txt"), "not a preset");
        var presets = WavePresets.read(dir);
        assertEquals(List.of("a", "b"), presets.names());
        assertEquals(Map.of("minecraft:zombie", 2), presets.waves("b").getFirst().mobs());
        assertEquals("unknown wave preset 'c'", assertThrows(IllegalArgumentException.class, () -> presets.waves("c")).getMessage());
    }

    @Test void aBrokenPresetNamesItsFile(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("odd.json"), "{\"waves\": 3}");
        assertEquals("wave preset odd: waves must be a list", refused(dir));
        Files.writeString(dir.resolve("odd.json"), "[{\"mobs\": {}}]");
        assertEquals("wave preset odd: waves[0].mobs must name mob types and counts", refused(dir));
        Files.writeString(dir.resolve("odd.json"), "{");
        assertTrue(refused(dir).startsWith("wave preset odd: "));
        assertThrows(IllegalStateException.class, () -> WavePresets.read(dir.resolve("missing")));
    }

    private static String refused(Path dir) {
        return assertThrows(IllegalStateException.class, () -> WavePresets.read(dir)).getMessage();
    }
}
