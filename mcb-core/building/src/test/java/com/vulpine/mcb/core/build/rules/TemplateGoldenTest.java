package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Template.from_build on every recorded transform of every fixture, cell order included. */
class TemplateGoldenTest {
    static Stream<String> fixtures() {
        return Stream.of("template/small-house.json", "template/floating-bridge.json", "template/house-large.json.gz");
    }

    /** The build file a golden file was recorded from ({@link GoldenWorlds#buildFile}). */
    static byte[] sourceBytes(JsonObject golden) throws IOException {
        byte[] bytes = Files.readAllBytes(GoldenWorlds.buildFile(Path.of(golden.get("source_file").getAsString()).getFileName().toString()));
        try {
            String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            assertEquals(golden.get("source_sha256").getAsString(), sha, "fixture is not the recorded file");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        return bytes;
    }

    @ParameterizedTest
    @MethodSource("fixtures")
    void everyTransformMatchesPythonCellForCell(String file) throws IOException {
        JsonObject golden = Golden.files().json(file).getAsJsonObject();
        byte[] bytes = sourceBytes(golden);
        for (JsonElement t : golden.getAsJsonArray("transforms")) {
            JsonObject tr = t.getAsJsonObject();
            Cell origin = GoldenWorlds.cell(tr.get("origin"));
            String label = file + " rot=" + tr.get("rotation") + " mirror=" + tr.get("mirror") + " at " + origin;
            Template tpl = Template.parse(bytes, origin, tr.get("rotation").getAsInt(), tr.get("mirror").getAsBoolean());
            assertEquals(GoldenWorlds.cell(tr.get("size")), tpl.size(), label);
            assertEquals(tr.get("name").getAsString(), tpl.name(), label);
            assertEquals(origin, tpl.origin(), label);
            JsonArray cells = tr.getAsJsonArray("cells");
            assertEquals(cells.size(), tpl.cells().size(), label);
            int i = 0;
            for (Map.Entry<Cell, String> e : tpl.cells().entrySet()) {
                JsonArray c = cells.get(i++).getAsJsonArray();
                assertEquals(GoldenWorlds.cell(c), e.getKey(), label + " order at " + i);
                assertEquals(c.get(3).getAsString(), e.getValue(), label + " state at " + i);
            }
        }
    }

    @ParameterizedTest
    @MethodSource("fixtures")
    void materialsBillKeepsTheFilesOrder(String file) throws IOException {
        JsonObject golden = Golden.files().json(file).getAsJsonObject();
        Template tpl = Template.parse(sourceBytes(golden), new Cell(0, 0, 0), 0, false);
        List<String> want = new ArrayList<>();
        JsonElement bill = golden.getAsJsonObject("from_build_json").get("materials");
        if (!bill.isJsonNull()) { // a file without a bill (floating-bridge) records null
            bill.getAsJsonObject().entrySet().forEach(e -> want.add(e.getKey() + "=" + e.getValue().getAsInt()));
        }
        List<String> got = new ArrayList<>();
        tpl.materials().forEach((k, v) -> got.add(k + "=" + v));
        assertEquals(want, got);
    }

    @Test
    void recordedRotationErrors() throws IOException {
        byte[] bytes = sourceBytes(Golden.files().json("template/small-house.json").getAsJsonObject());
        int seen = 0;
        for (JsonElement e : Golden.files().json("template/transform_state_extra.json")
            .getAsJsonObject().getAsJsonArray("errors")) {
            JsonObject err = e.getAsJsonObject();
            if (!err.get("call").getAsString().equals("Template.from_build")) continue;
            seen++;
            int rotation = err.get("rotation").getAsInt();
            var ex = assertThrows(IllegalArgumentException.class,
                () -> Template.parse(bytes, new Cell(0, 0, 0), rotation, false));
            assertEquals(err.get("message").getAsString(), ex.getMessage());
        }
        assertEquals(4, seen);
    }

    /** A build file with the given header values; indices are written as little-endian uint16. */
    static byte[] build(int schema, int sx, int sy, int sz, String palette, int... indices) {
        byte[] raw = new byte[indices.length * 2];
        for (int i = 0; i < indices.length; i++) {
            raw[2 * i] = (byte) indices[i];
            raw[2 * i + 1] = (byte) (indices[i] >> 8);
        }
        String json = "{\"schema\":" + schema + ",\"name\":\"t\",\"size\":[" + sx + "," + sy + "," + sz + "],"
            + "\"palette\":" + palette + ",\"blocks\":\"" + Base64.getEncoder().encodeToString(raw) + "\"}";
        return json.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void recordedBuildFileErrors() {
        Cell o = new Cell(0, 0, 0);
        // the Python knew schema 1 only; 2 is the packed file, so 3 is the unknown one now
        String air = "\"minecraft:air\"";
        Map<String, byte[]> bad = Map.of(
            "schema_2", build(3, 1, 1, 1, "[" + air + "]", 0),
            "size_mismatch", build(1, 2, 1, 1, "[" + air + "]", 0),
            "palette_0_not_air", build(1, 1, 1, 1, "[\"minecraft:stone\"]", 0),
            "empty_palette", build(1, 1, 1, 1, "[]", 0),
            "index_outside_palette", build(1, 1, 1, 1, "[" + air + "]", 1));
        int seen = 0;
        for (JsonElement e : Golden.files().json("template/transform_state_extra.json")
            .getAsJsonObject().getAsJsonArray("errors")) {
            JsonObject err = e.getAsJsonObject();
            if (!err.has("case")) continue;
            seen++;
            byte[] bytes = bad.get(err.get("case").getAsString());
            var ex = assertThrows(IllegalArgumentException.class, () -> Template.parse(bytes, o, 0, false));
            assertEquals(err.get("message").getAsString(), ex.getMessage(), err.get("case").getAsString());
        }
        assertEquals(bad.size(), seen);
    }
}
