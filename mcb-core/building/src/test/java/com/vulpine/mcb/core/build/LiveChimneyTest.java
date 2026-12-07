package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.job.JobStatus;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * The house as the details job of live run 20261207T102309873028Z (Java build driver, commit fcec3bf9) left it: 1214
 * of 1227, ended {@code blocked}. Left were the chimney on the roof (a hopper on its brick wall, a campfire on the
 * hopper, four trapdoors hung off the campfire), the attic's lantern on two chains, and both birch doors, which the
 * body carried the whole time. No stand reached the hopper or the top chain and no tower went up for them; the
 * trapdoors, with nothing to hang off, were never given up, so the doors waited on them for good. A player climbs up
 * to the roof, puts the chimney and the chain in, and hangs the doors last.
 */
class LiveChimneyTest {
    private static final String STAGE = "/stages/house-large-live_chimney.json.gz";
    private static final long CAP = 12_000;

    @Test
    void theBodyFinishesTheChimneyTheLanternAndTheDoors() {
        // the live crew smelted the barrel's raw iron for the last lantern; the bench hands the lantern over
        StageBench.Run r = StageBench.run(STAGE, 1, null, CAP, Map.of("minecraft:lantern", 1), j -> false, true);
        assertEquals(Map.of(), new TreeMap<>(r.left()), String.valueOf(r.job().snapshot()));
        assertEquals(JobStatus.DONE, r.job().status(), String.valueOf(r.job().snapshot()));
        assertTrue(r.job().board().scaffolds().isEmpty(), r.job().board().scaffolds().toString());
    }
}
