package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.LOG;
import static org.junit.jupiter.api.Assertions.*;

/**
 * A tree is one place to work: the elbow another body gets is measured to the whole tree, and a walk to a tree is
 * for all its logs, so the navigator may take the ground stand and not the pillar a canopy-only goal needs.
 */
class TreeUnitTargetsTest {
    private static final String LEAVES = "minecraft:oak_leaves";
    private final GatherRig rig = new GatherRig();
    private final ScriptedBody body = new ScriptedBody("b0");
    private final ScriptedBody neighbour = new ScriptedBody("b1");

    private Set<Cell> tree(int x, int z, int height) {
        var logs = new LinkedHashSet<Cell>();
        for (int y = 64; y < 64 + height; y++) {
            rig.put(x, y, z, LOG);
            logs.add(new Cell(x, y, z));
        }
        rig.put(x, 64 + height, z, LEAVES).put(x, 63 + height, z + 1, LEAVES);
        return logs;
    }

    private void start(int want, double nx, double nz) {
        body.pose(new Pose(0.5, 64, 8.5, 0, 0, true));
        neighbour.pose(new Pose(nx, 64, nz, 0, 0, true));
        rig.hub.register(GatherJob.KIND, GatherJob.factory(rig.pack, ReachFixtures::world));
        rig.hub.start(new JobRequest("g", GatherJob.KIND, Map.of("want", Map.of(LOG, want), "starter_tools", false, "explore_cap", 0)),
            rig, new ArrayList<com.vulpine.mcb.core.body.Body>(List.of(body, neighbour)));
        rig.tick();
    }

    private Set<Cell> goal() {
        var walks = body.calls().stream().filter(c -> c.op().equals("goTo")).toList();
        assertFalse(walks.isEmpty(), "b0 walked: " + body.calls());
        return ((Goal.ReachAny) walks.getFirst().args().getFirst()).targets();
    }

    @Test
    void aTreeWhoseTopLogAloneClearsTheElbowIsNotWalkedToByItsCanopy() {
        var crowded = tree(0, 0, 5);
        var roomy = tree(3, 14, 5);
        start(4, -5.5, 0.5);
        var goal = goal();
        assertTrue(goal.stream().noneMatch(crowded::contains), "the neighbour is at the foot of that tree: " + goal);
        assertEquals(roomy, goal);
    }

    @Test
    void aWalkToATreeIsForAllItsLogsWhateverTheCandidateLimit() {
        var tall = tree(3, 14, 10);
        start(4, -5.5, 0.5);
        assertEquals(tall, goal());
        assertTrue(tall.size() > MineTargets.CANDIDATES);
    }

    @Test
    void whenEveryTreeIsCrowdedTheWalkIsStillForTheWholeTree() {
        var crowded = tree(0, 0, 5);
        start(4, -5.5, 0.5);
        assertEquals(crowded, goal());
    }
}
