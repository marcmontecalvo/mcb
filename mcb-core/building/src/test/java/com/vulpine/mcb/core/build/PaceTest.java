package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * No crew thinks the server to death. Live on 2026-12-29 an idle body looked through the whole house again on every tick
 * a teammate walked, some 280 ms each time; after a minute of it the server was 60 s behind and stopped itself.
 */
class PaceTest {
    private static final String PLANKS = "minecraft:oak_planks";
    /** What one search reads here: with a handful to a decision, the hardest decision measured in a large house. */
    private static final int HARD = 1_000_000;

    @Test
    void aBodyThinksAgainOnceItsLastDecisionIsPaidFor() {
        Pace pace = new Pace();
        assertTrue(pace.free(true, 0));
        pace.spent(100 * Pace.READS_PER_TICK, 1, 0);
        assertFalse(pace.free(true, 99));
        assertTrue(pace.free(true, 100));
        assertFalse(pace.free(false, 99 - Pace.GRACE));
        assertTrue(pace.free(false, 100 - Pace.GRACE), "one that comes from its work owes some of it");
    }

    @Test
    void theBodiesOfACrewShareWhatItMayRead() {
        Pace pace = new Pace();
        pace.spent(10 * Pace.READS_PER_TICK, 3, 0);
        assertFalse(pace.free(true, 29));
        assertTrue(pace.free(true, 30));
    }

    /**
     * Of ten bots on the live tower one laid a ceiling, two or three blocks from each step, and looked at two million cells for the next step. It
     * stood still for 80 ticks after each 16 of work to pay for that, while the crew used a tenth of what it may read (December 30).
     */
    @Test
    void whatTheOthersDoNotReadIsForTheOneThatWorks() {
        Pace.Common crew = new Pace.Common();
        Pace hard = new Pace(crew), light = new Pace(crew);
        hard.spent(9 * Pace.READS_PER_TICK, 10, 0);
        assertFalse(hard.free(false, 8), "nobody has paid for it yet");
        assertTrue(hard.free(false, 9));
        assertFalse(hard.free(true, 9), "one that only waits has its own share");
        assertTrue(light.free(false, 1), "and the others have theirs");
        for (int t = 9; t < 200; t++) light.spent(Pace.READS_PER_TICK, 10, t);
        assertFalse(hard.free(false, 45), "nothing is left over");
    }

    /**
     * Three bodies, every search as hard as the hardest seen, and the tops of the posts out of everybody's reach: what
     * can be built is built, and the job ends as it does where searches cost nothing.
     */
    @Test
    void howeverHardTheSearchesACrewReadsNoMoreThanItsShareAndTheJobEnds() {
        SimWorld w = new SimWorld().rest(c -> c.y() < 65 ? "minecraft:stone" : "minecraft:air");
        Map<Cell, String> posts = new LinkedHashMap<>();
        // each layer waits for the one below, at both ends: while two bodies walk, the third looks for work again and again
        for (int y = 65; y < 69; y++) for (int x : new int[] {0, 40}) posts.put(new Cell(x, y, 0), PLANKS);
        SimBuild b = new SimBuild(w, BuildRig.template(posts), BuildOptions.defaults(), List.of());
        for (int i = 0; i < 3; i++) b.add("b" + i, new Cell(-3, 65, i * 2), Map.of(PLANKS, 16));
        b.rig.reach.burden(HARD);
        b.start();
        List<Long> reads = new ArrayList<>(List.of(0L));
        b.run(j -> {
            reads.add(b.rig.reach.effort().reads());
            return false;
        }, 4_000);
        assertTrue(b.job.status().terminal(), String.valueOf(b.job.snapshot()));
        posts.forEach((c, s) -> assertEquals(c.y() < 67 ? s : "minecraft:air", w.state(c), c.text()));

        long hardest = 0;
        for (int i = 1; i < reads.size(); i++) hardest = Math.max(hardest, reads.get(i) - reads.get(i - 1));
        int window = 400;
        for (int i = window; i < reads.size(); i++) {
            long read = reads.get(i) - reads.get(i - window);
            assertTrue(read <= (window + Pace.GRACE) * Pace.READS_PER_TICK + 3 * hardest, "ticks " + (i - window) + " to " + i + " read " + read);
        }
        assertTrue(reads.getLast() <= (reads.size() + Pace.GRACE) * Pace.READS_PER_TICK + 3 * hardest, "read " + reads.getLast() + " in " + reads.size() + " ticks");
    }
}
