package com.vulpine.mcb.core.build.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The house loop of {@link NextActionsSequenceGoldenTest} on the same fixtures turned 90/180/270 and
 * mirrored. The recorded sequence is not transform-invariant (ties break by cell order, the body starts
 * at a fixed offset), so what must survive a turn is the shape the golden summary records: every cell
 * of the turned template placed exactly once, nothing missing, the same counts, no floating stances,
 * and the loop ending because the plan is done.
 */
class NextActionsTurnedSequenceTest {
    static final List<String> HOUSES = List.of("order/small-house.json.gz", "order/house-large.json.gz");

    static Stream<org.junit.jupiter.params.provider.Arguments> turns() {
        return HOUSES.stream().flatMap(f -> Stream.of(0, 90, 180, 270).flatMap(r ->
            Stream.of(false, true).filter(m -> r != 0 || m).map(m -> org.junit.jupiter.params.provider.Arguments.of(f, r, m))));
    }

    @ParameterizedTest(name = "{0} rot={1} mirror={2}")
    @MethodSource("turns")
    void aTurnedHouseIsBuiltWithTheSameShape(String file, int rotation, boolean mirror) {
        JsonObject golden = OrderGoldens.load(file);
        JsonObject summary = golden.getAsJsonObject("sequence_zones").getAsJsonObject("summary");
        Template turned = OrderGoldens.template(golden, rotation, mirror);
        String label = file + " rot=" + rotation + " mirror=" + mirror;

        Set<Cell> wanted = new HashSet<>();
        turned.cells().forEach((p, s) -> {
            if (!States.AIR.contains(States.parse(s).name())) wanted.add(p);
        });
        assertEquals(summary.get("cells").getAsInt(), wanted.size(), label + " cells survive the turn");

        OrderSim.Result got = new OrderSim(turned, Facts.vanilla()).run(20_000);

        assertEquals(summary.get("cells").getAsInt(), got.cells(), label + " cells");
        assertEquals(summary.get("placed").getAsInt(), got.placed(), label + " placed");
        assertEquals(summary.get("missing").getAsInt(), got.missing(), label + " missing");
        assertEquals("done", got.stop(), label + " stop");
        assertEquals(0, got.floatingStances(), label + " floating stances");
        // Two-part blocks (doors, beds) are one placement for two cells, so compare with the unturned run.
        int unturned = new OrderSim(OrderGoldens.template(golden), Facts.vanilla()).run(20_000).placements().size();
        assertEquals(unturned, got.placements().size(), label + " placements");
        assertEquals(got.placements().size(), new HashSet<>(got.placements()).size(), label + " no cell placed twice");
        assertTrue(wanted.containsAll(got.placements()), label + " every placement is a turned template cell");
        assertTrue(got.stances().size() > 1, label + " the body walked");
    }
}
