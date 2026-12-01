package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** The walk rules of a job are made when what they hold changes, not at every walk. */
class GatherRulesTest {
    private final GatherRig rig = new GatherRig();
    private GatherJob job;

    private void start(Map<String, Object> payload) {
        var made = GatherJob.factory(rig.pack, ReachFixtures::world);
        rig.hub.register(GatherJob.KIND, (request, context) -> {
            Job created = made.create(request, context);
            job = (GatherJob) created;
            return created;
        });
        rig.hub.start(new JobRequest("g", GatherJob.KIND, payload), rig, List.copyOf(rig.bodies.values()));
    }

    private static List<List<Integer>> cells(int n) {
        var out = new ArrayList<List<Integer>>();
        for (int i = 0; i < n; i++) out.add(List.of(i, 70, 0));
        return out;
    }

    @Test
    void theRulesOfAWalkAreTheSameObjectWhileNothingChanges() {
        rig.body("bot", 0, 0);
        start(Map.of("want", Map.of(LOG, 1), "protected_cells", cells(2000)));
        var first = job.rules();
        assertSame(first, job.rules());
        assertEquals(2000, first.protectedCells().size());
    }

    @Test
    void aChestTheJobChoosesJoinsTheProtectedCells() {
        rig.body("bot", 0, 0);
        start(Map.of("want", Map.of(LOG, 1), "protected_cells", cells(3)));
        var before = job.rules();
        var chest = new Cell(5, 64, 5);
        job.chest.set(chest);
        var after = job.rules();
        assertNotSame(before, after);
        assertEquals(4, after.protectedCells().size());
        assertTrue(after.protectedCells().contains(chest));
        assertSame(after, job.rules());
    }
}
