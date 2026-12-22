package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The large house as three creative bodies had it with the structure up (live run 20261222T231940567488Z): that run
 * placed 1,225 of 1,227 blocks and then stood still with nobody given a move.
 */
class CreativeLargeHouseTest {
    private static final String STAGE = "/stages/house-large-creative_structure_done.json.gz";
    private static final long CAP = 6_000;

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void theCrewFinishesTheDetails(int bodies) {
        StageBench.Run r = StageBench.creative(STAGE, bodies, CAP, BuildBenchTest::allDone);
        assertEquals(Map.of(), new TreeMap<>(r.left()), String.valueOf(r.job().snapshot()));
        assertTrue(r.job().board().scaffolds().isEmpty(), r.job().board().scaffolds().toString());
    }
}
