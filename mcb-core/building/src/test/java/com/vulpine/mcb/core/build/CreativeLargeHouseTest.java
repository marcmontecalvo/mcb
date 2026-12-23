package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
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
    private static final long WHOLE_CAP = 20_000;

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void theCrewFinishesTheDetails(int bodies) {
        StageBench.Run r = StageBench.creative(STAGE, bodies, CAP, BuildBenchTest::allDone);
        assertEquals(Map.of(), new TreeMap<>(r.left()), String.valueOf(r.job().snapshot()));
        assertTrue(r.job().board().scaffolds().isEmpty(), r.job().board().scaffolds().toString());
    }

    /** One of three leaves as the details begin, as the lead of live run 20261223T001318916876Z did: 1,221 of 1,227. */
    @ParameterizedTest
    @ValueSource(ints = {1, 20, 100, 300})
    void theRestFinishTheDetailsWhenOneLeaves(int after) {
        int[] ticks = {0};
        StageBench.Run r = StageBench.creative(STAGE, 3, CAP, job -> {
            if (++ticks[0] == after) job.leave("b0");
            return BuildBenchTest.allDone(job);
        });
        assertEquals(Map.of(), new TreeMap<>(r.left()), String.valueOf(r.job().snapshot()));
        assertTrue(r.job().board().scaffolds().isEmpty(), r.job().board().scaffolds().toString());
    }

    /**
     * The whole structure and its details from the cleared site, printing the slowest ticks. It passed before flying
     * crews stopped planning towers too, so it does not reproduce the freeze of live run 20261222T235815719797Z:
     * {@code ScaffoldUpTest.aFlyingCrewPlansNoTower} covers that.
     */
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void theCrewBuildsItFromTheClearedSite(int bodies) {
        long[] last = {System.nanoTime()};
        List<Long> ticks = new ArrayList<>();
        StageBench.Run r = StageBench.creative(StageBench.SITE_READY, bodies, WHOLE_CAP, job -> {
            long now = System.nanoTime();
            ticks.add((now - last[0]) / 1_000_000);
            last[0] = now;
            return BuildBenchTest.allDone(job);
        });
        List<Long> slow = ticks.stream().sorted(Comparator.reverseOrder()).limit(8).toList();
        System.out.println("creative whole house, " + bodies + " bodies: " + ticks.size() + " ticks in " + r.wallMillis()
            + " ms, slowest " + slow);
        assertEquals(Map.of(), new TreeMap<>(r.left()), String.valueOf(r.job().snapshot()));
        assertTrue(r.job().board().scaffolds().isEmpty(), r.job().board().scaffolds().toString());
    }
}
