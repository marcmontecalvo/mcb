package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Marc: "make sure it doesn't take down scaffolding that another bot needs". */
class LastWaysTest {
    private static final String STONE = "minecraft:stone", SCAFFOLDING = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
    /** The last block goes on one end of a roof 20 long and 10 up; towers stand at the other end and out in the open. */
    private static final Cell LAST = new Cell(0, 75, 0);

    private final MemoryWorld world = new MemoryWorld();
    private final JobHub hub = new JobHub();
    private final BuildJob job;

    LastWaysTest() {
        world.fill(Box.of(new Cell(-16, 64, -16), new Cell(40, 64, 16)), STONE);
        Map<Cell, String> house = new HashMap<>();
        for (int x = 0; x <= 20; x++) house.put(new Cell(x, 74, 0), STONE);
        house.forEach(world::set);
        house.put(LAST, STONE);
        BuildRig rig = new BuildRig(world, hub);
        BuildContext ctx = BuildContext.live(world, BuildRig.NO_DROPS, Facts.vanilla(), hub, rig.ledger, ShapeTable.vanilla(), ReachFixtures.blocks(), BuildRig.DIMENSION, BuildRig.NOWHERE);
        job = BuildJob.create(BuildRig.JOB, BuildRig.template(house), BuildOptions.defaults(), ctx);
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(new ScriptedBody("a").pose(Puppet.at(new Cell(12, 65, 8)))));
    }

    private void tower(int x, int z) {
        for (int y = 65; y <= 74; y++) {
            Cell c = new Cell(x, y, z);
            job.crew().board.expectScaffold(c, SCAFFOLDING, "a", 0);
            world.set(c, SCAFFOLDING);
        }
    }

    private Set<Integer> spare() {
        Set<Integer> xs = new java.util.HashSet<>();
        for (Cell c : new LastWays(job.crew()).spare(List.of(LAST), Set.of(), 0)) xs.add(c.x());
        return xs;
    }

    @Test
    void theOnlyWayUpToTheLastWorkStaysHoweverFarOffItStands() {
        tower(21, 0);
        tower(12, 10);
        assertEquals(Set.of(12), spare(), "nobody needs the one in the open");
    }

    @Test
    void ofTwoWaysUpOneStays() {
        tower(21, 0);
        tower(14, 1);
        assertEquals(1, spare().size());
    }

    @Test
    void withNoWayToTheWorkYetNothingComesDown() {
        tower(12, 10);
        assertTrue(spare().isEmpty());
    }

    @Test
    void theWaysAreLookedForAgainWhenOneOfThemIsGone() {
        tower(21, 0);
        tower(14, 1);
        LastWays ways = new LastWays(job.crew());
        int first = ways.spare(List.of(LAST), Set.of(), 0).getFirst().x(), kept = first == 21 ? 14 : 21;
        for (int y = 74; y >= 65; y--) world.set(new Cell(kept, y, kept == 21 ? 0 : 1), BlockState.AIR); // a person broke it
        assertTrue(ways.spare(List.of(LAST), Set.of(), 0).isEmpty(), "the other is the only way up now");
    }
}
