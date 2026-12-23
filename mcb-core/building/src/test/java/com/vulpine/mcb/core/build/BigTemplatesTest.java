package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The boxes of millions of cells start a job inside this unit's own heap (512 MB): {@code BigTemplateBenchTest} measures them. */
class BigTemplatesTest {
    private static Template load(String name, int y) {
        return Template.load(Golden.dir().toAbsolutePath().getParent().getParent()
            .resolve("tests/fixtures/schematics/" + name + ".build.json"), new Cell(0, y, 0), 0, false);
    }

    private static SimWorld flat(int floor) {
        SimWorld w = new SimWorld();
        w.rest(c -> c.y() < floor - 1 ? "minecraft:dirt" : c.y() == floor - 1 ? "minecraft:grass_block[snowy=false]" : BlockState.AIR);
        return w;
    }

    /** {@code placed}: a tree that is grown is one sapling, however many blocks it is drawn with. */
    @ParameterizedTest
    @CsvSource({"dome-base, 63, 63, 3744000, 844297, 837334", "tower-large, 47, 47, 3728907, 337464, 337464", "dome-base-only, 49, 63, 2945994, 206317, 201663"})
    void aBuildJobStartsAndIsWorkedOn(String name, int y, int floor, int cells, int blocks, int placed) {
        Template t = load(name, y);
        assertEquals(cells, t.cells().size());
        assertEquals(blocks, t.blocks().size());
        SimWorld w = flat(floor);
        Cell chest = new Cell(-6, floor, -6);
        w.putContainer(chest, "minecraft:chest", Map.of("minecraft:dirt", 64));
        SimBuild b = new SimBuild(w, t, BuildOptions.defaults(), List.of(chest));
        b.add("b0", new Cell(-4, floor, -4), Map.of());
        b.start();
        for (int i = 0; i < 20; i++) b.sim.step();
        assertEquals(JobStatus.RUNNING, b.job.status());
        assertEquals(placed, b.job.snapshot().get("total"));
    }

    /** Sunk into flat ground without its hill: only its cellars are dug, the ground round them is nobody's business. */
    @Test
    void theGroundADomeIsSunkIntoStays() {
        Template t = load("dome-base-only", 49);
        BuildBoard board = new BuildBoard(t, Facts.vanilla(), flat(63), BuildBoard.watchBox(t, 1));
        assertTrue(board.count(Verdict.BREAK) < 70_000, "to dig: " + board.count(Verdict.BREAK));
        var plan = com.vulpine.mcb.core.build.site.SitePlan.plan(com.vulpine.mcb.core.build.site.Site.of(t), t, flat(63), java.util.Set.of(),
            null, java.util.Set.of());
        assertTrue(plan.breaks().size() < 70_000 && plan.fills().isEmpty(), plan.breaks().size() + " cut, " + plan.fills().size() + " filled");
        // beside the box the margin is cut only where the dome itself comes to its edge
        plan.breaks().forEach(c -> assertTrue(t.cells().containsKey(c) || !t.cells().asIs(c), c::text));
    }

    /** Of what is not loaded one cell a chunk is asked, and its others are read once it answers. */
    @Test
    void aChunkThatLoadsIsNoticedByOneOfItsCells() {
        Template t = load("mansion-large", 63);
        boolean[] loaded = {false};
        int[] asked = {0};
        SimWorld ground = flat(63);
        WorldView world = c -> {
            asked[0]++;
            return c.x() >= 32 && !loaded[0] ? null : ground.state(c);
        };
        BuildBoard board = new BuildBoard(t, Facts.vanilla(), world, BuildBoard.watchBox(t, 1));
        int waiting = board.count(Verdict.UNKNOWN);
        assertEquals((169 - 32) * 40 * 142, waiting);
        asked[0] = 0;
        assertEquals(null, board.lit());
        assertTrue(asked[0] <= 9 * 9, "asked " + asked[0]);
        loaded[0] = true;
        Predicate<Cell> lit = board.lit();
        List<Cell> seen = new ArrayList<>(board.cells(Verdict.UNKNOWN));
        assertTrue(seen.stream().allMatch(lit));
        assertTrue(board.recheck(seen));
        assertEquals(0, board.count(Verdict.UNKNOWN));
        assertEquals(null, board.lit());
    }
}
