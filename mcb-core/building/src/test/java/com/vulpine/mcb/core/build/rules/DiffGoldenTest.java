package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** diff() and progress() on every recorded case, default and keep_existing. */
class DiffGoldenTest {
    static Stream<String> files() {
        return Stream.of("diff/small-house.json", "diff/floating-bridge.json", "diff/house-large.json.gz");
    }

    private static List<Cell> cells(JsonArray a) {
        List<Cell> out = new ArrayList<>();
        a.forEach(e -> out.add(GoldenWorlds.cell(e)));
        return out;
    }

    private static void sameDiff(JsonObject want, Diff got, String at) {
        assertEquals(cells(want.getAsJsonArray("breaks")), got.breaks(), at + " breaks");
        assertEquals(cells(want.getAsJsonArray("unknown")), got.unknown(), at + " unknown");
        JsonArray places = want.getAsJsonArray("places");
        assertEquals(places.size(), got.places().size(), at + " places");
        for (int i = 0; i < places.size(); i++) {
            JsonArray p = places.get(i).getAsJsonArray();
            assertEquals(GoldenWorlds.cell(p.get(0)), got.places().get(i).cell(), at + " place " + i);
            assertEquals(p.get(1).getAsString(), got.places().get(i).state(), at + " place state " + i);
        }
        JsonArray uses = want.getAsJsonArray("uses");
        assertEquals(uses.size(), got.uses().size(), at + " uses");
        for (int i = 0; i < uses.size(); i++) {
            JsonArray u = uses.get(i).getAsJsonArray();
            assertEquals(GoldenWorlds.cell(u.get(0)), got.uses().get(i).cell(), at + " use " + i);
            assertEquals(u.get(1).isJsonNull() ? null : u.get(1).getAsString(), got.uses().get(i).item(), at + " use item " + i);
        }
    }

    private static void sameProgress(JsonObject want, Diff.Progress got, String at) {
        assertEquals(want.get("correct").getAsInt(), got.correct(), at + " correct");
        assertEquals(want.get("wrong").getAsInt(), got.wrong(), at + " wrong");
        assertEquals(want.get("missing").getAsInt(), got.missing(), at + " missing");
        assertEquals(want.get("unknown").getAsInt(), got.unknown(), at + " unknown");
    }

    @ParameterizedTest
    @MethodSource("files")
    void everyCaseMatchesPython(String file) throws IOException {
        JsonObject golden = Golden.files().json(file).getAsJsonObject();
        Path repo = Golden.dir().toAbsolutePath().getParent().getParent();
        byte[] bytes = Files.readAllBytes(repo.resolve("tests/fixtures/schematics").resolve(golden.get("fixture").getAsString()));
        Template tpl = Template.parse(bytes, GoldenWorlds.cell(golden.get("origin")),
            golden.get("rotation").getAsInt(), golden.get("mirror").getAsBoolean());
        assertEquals(golden.get("template_cell_count").getAsInt(), tpl.cells().size());
        int cases = 0;
        for (JsonElement e : golden.getAsJsonArray("cases")) {
            JsonObject c = e.getAsJsonObject();
            String at = file + " " + c.get("label").getAsString();
            WorldView world = GoldenWorlds.of(c.get("world_cells"));
            sameDiff(c.getAsJsonObject("diff_default"), Diff.compute(tpl, world, false), at + " default");
            sameDiff(c.getAsJsonObject("diff_keep_existing"), Diff.compute(tpl, world, true), at + " keep");
            sameProgress(c.getAsJsonObject("progress_default"), Diff.progress(tpl, world, false), at + " default");
            sameProgress(c.getAsJsonObject("progress_keep_existing"), Diff.progress(tpl, world, true), at + " keep");
            cases++;
        }
        assertEquals(golden.getAsJsonArray("cases").size(), cases);
    }
}
