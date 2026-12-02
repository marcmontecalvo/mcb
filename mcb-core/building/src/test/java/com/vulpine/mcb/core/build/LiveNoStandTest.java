package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * The house as the live run 20261201T065619414437Z found it (Python builder, mod ff2fa19, 91 scaffolds up): that run
 * ended with 19 cells missing, five of the structure without a stand and the others behind them or without a prop.
 * This job finishes it, and takes the scaffolds down.
 */
class LiveNoStandTest {
    private static final String STAGE = "/stages/house-large-live_no_stand.json.gz";
    private static final long CAP = 12_000;

    /** The cells that run gave up, in its order: five with no stand, a barrel, a lantern, a hopper facing a hopper. */
    private static final List<Cell> GIVEN_UP = List.of(new Cell(-14, 73, 66), new Cell(-13, 74, 62), new Cell(-12, 74, 64),
        new Cell(-13, 74, 64), new Cell(-7, 68, 60), new Cell(-8, 65, 63), new Cell(-6, 68, 58), new Cell(-16, 67, 60));

    @Test
    void oneBodyFinishesIt() {
        finishes(1);
    }

    @Test
    void threeBodiesFinishIt() {
        finishes(3);
    }

    private static void finishes(int bodies) {
        StageBench.Run r = StageBench.run(STAGE, bodies, null, CAP, SHORT, BuildBenchTest::allDone);
        SimWorld world = (SimWorld) r.job().board().world();
        Map<Cell, String> template = r.job().board().template().cells(), expected = new LinkedHashMap<>(), found = new LinkedHashMap<>();
        for (Cell c : GIVEN_UP) {
            expected.put(c, template.get(c));
            found.put(c, world.state(c));
        }
        assertEquals(expected, found, String.valueOf(r.job().snapshot().get("shortfall")));
        assertEquals(Map.of(), new TreeMap<>(r.left()));
        assertTrue(r.job().board().scaffolds().isEmpty(), r.job().board().scaffolds().toString());
    }

    /** What the live operator still had to hand over. */
    private static final Map<String, Integer> SHORT = Map.of();
}
