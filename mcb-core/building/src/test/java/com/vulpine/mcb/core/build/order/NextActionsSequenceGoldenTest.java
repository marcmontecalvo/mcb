package com.vulpine.mcb.core.build.order;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;

/**
 * Replays {@code sequence_zones} of golden/order/* through the port of build_order_sim's loop: every
 * batch (near, focus, actions and whether the oracle applied them), the placements in order and the
 * summary. {@code sequence_storeys} is not replayed: the storeys order is not ported.
 */
class NextActionsSequenceGoldenTest {
    static final List<String> FILES = OrderGoldens.FILES;

    @ParameterizedTest
    @FieldSource("FILES")
    void theZonesSequenceMatchesPython(String file) {
        JsonObject golden = OrderGoldens.load(file);
        Template template = OrderGoldens.template(golden);
        JsonObject seq = golden.getAsJsonObject("sequence_zones");
        OrderSim.Result got = new OrderSim(template, Facts.vanilla()).run(20_000);

        JsonArray wantBatches = seq.getAsJsonArray("batches");
        int same = 0;
        for (int i = 0; i < Math.min(wantBatches.size(), got.batchLog().size()); i++) {
            JsonObject w = wantBatches.get(i).getAsJsonObject(), g = got.batchLog().get(i).getAsJsonObject();
            assertEquals(w.get("near"), g.get("near"), file + " batch " + i + " near");
            assertEquals(w.get("focus"), g.get("focus"), file + " batch " + i + " focus");
            JsonArray wa = new JsonArray();
            for (JsonElement a : w.getAsJsonArray("actions")) {
                JsonObject o = a.getAsJsonObject().deepCopy();
                o.remove("phase");
                wa.add(o);
            }
            assertEquals("", OrderGoldens.difference(wa, g.getAsJsonArray("actions")), file + " batch " + i);
            same++;
        }
        assertEquals(wantBatches.size(), got.batchLog().size(), file + " batches recorded");
        assertEquals(seq.get("calls").getAsInt(), got.calls(), file + " calls");

        List<Cell> placements = new ArrayList<>();
        seq.getAsJsonArray("placements_in_order").forEach(e -> placements.add(GoldenWorlds.cell(e)));
        assertEquals(placements, got.placements(), file + " placements_in_order");

        JsonObject s = seq.getAsJsonObject("summary");
        Map<String, Double> m = OrderSim.measure(got.stances());
        assertEquals(s.get("cells").getAsInt(), got.cells());
        assertEquals(s.get("placed").getAsInt(), got.placed());
        assertEquals(s.get("missing").getAsInt(), got.missing());
        assertEquals(s.get("walks").getAsDouble(), m.get("walks"));
        assertEquals(s.get("walk_distance").getAsDouble(), m.get("walk_distance"), 1e-9);
        assertEquals(s.get("climb").getAsDouble(), m.get("climb"));
        assertEquals(s.get("descent").getAsDouble(), m.get("descent"));
        assertEquals(s.get("swings").getAsDouble(), m.get("swings"));
        assertEquals(s.get("floating_stances").getAsInt(), got.floatingStances());
        assertEquals(s.get("scaffolds").getAsInt(), got.scaffolds());
        assertEquals(s.get("batches").getAsInt(), got.batches());
        assertEquals(s.get("stop").getAsString(), got.stop());
        System.out.printf("[order-sequence] %s: %d/%d batches, %d placements, plan %.1f ms total, %.3f ms per call%n",
            file, same, wantBatches.size(), placements.size(), got.planNanos() / 1e6, got.planNanos() / 1e6 / got.calls());
    }
}
