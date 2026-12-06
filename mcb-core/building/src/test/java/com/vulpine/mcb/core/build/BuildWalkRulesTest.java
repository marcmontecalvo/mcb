package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * What a build's walks may do to the build. Leaves grown into a cell of the house are in the way, not the house: they
 * are cut like any leaves. The house itself is never a shortcut: its blocks stay protected, laid or not, and a body
 * walled in breaks out through them only as the last resort (DECISIONS "A shut-in build bot breaks out through its own
 * block"; {@link BreakOutTest}).
 */
class BuildWalkRulesTest {
    static final String PLANKS = BuildJobTest.PLANKS;
    static final String LEAVES = "minecraft:oak_leaves[distance=1,persistent=false,waterlogged=false]";

    final MemoryWorld world = new MemoryWorld();
    final JobHub hub = new JobHub();
    final BuildRig rig = new BuildRig(world, hub);
    long tick;
    BuildJob job;

    BuildWalkRulesTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), BuildJobTest.STONE);
    }

    /** The job's first rules, its one body far off with what it needs. */
    WalkRules rulesOf(Map<Cell, String> cells, BuildOptions options) {
        ScriptedBody a = BuildJobTest.body("a", new Cell(12, 65, 12), PLANKS, 8);
        job = rig.job(BuildRig.template(cells), options);
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(a));
        hub.tick(++tick);
        return job.walkRules();
    }

    WalkRules rulesOf(Map<Cell, String> cells) {
        return rulesOf(cells, BuildOptions.defaults());
    }

    static Map<Cell, String> cells(Object... cellsAndStates) {
        Map<Cell, String> out = new LinkedHashMap<>();
        for (int i = 0; i < cellsAndStates.length; i += 2) out.put((Cell) cellsAndStates[i], (String) cellsAndStates[i + 1]);
        return out;
    }

    static final Cell A = new Cell(0, 65, 0), B = new Cell(1, 65, 0), C = new Cell(2, 65, 0);

    @Test
    void leavesGrownIntoACellOfTheHouseAreCutLikeAnyLeaves() {
        world.set(B, LEAVES);
        WalkRules rules = rulesOf(BuildJobTest.row(3));

        assertFalse(rules.protectedCells().contains(B), rules.toString());
        assertTrue(rules.costlyCells().isEmpty(), "leaves the build cuts anyway carry no price");
        assertTrue(rules.protectedCells().containsAll(Set.of(A, C)), "no foothold goes where a block is still to come");
    }

    @Test
    void theHousesOwnLeavesStayAsTheyAre() {
        world.set(A, LEAVES);
        WalkRules rules = rulesOf(cells(A, LEAVES));

        assertTrue(rules.protectedCells().contains(A));
    }

    @Test
    void leavesInACellTheCallerProtectsStay() {
        world.set(A, LEAVES);
        WalkRules rules = rulesOf(BuildJobTest.row(1), BuildOptions.defaults().withProtected(Set.of(A)));

        assertTrue(rules.protectedCells().contains(A));
    }

    @Test
    void aBlockTheBuildHasLaidIsNoShortcut() {
        world.set(A, PLANKS);
        WalkRules rules = rulesOf(BuildJobTest.row(3));

        assertTrue(rules.protectedCells().containsAll(Set.of(A, B, C)));
        assertTrue(rules.costlyCells().isEmpty(), "a walled-in body breaks out only as the last resort (BreakOut)");
    }

    @Test
    void leavesCutMakeNewRulesAndAnythingElseKeepsThem() {
        world.set(B, LEAVES);
        WalkRules before = rulesOf(BuildJobTest.row(3));

        world.set(new Cell(10, 65, 10), "minecraft:dirt"); // a walk's own block, elsewhere in the watch box
        assertSame(before, job.walkRules(), "what the rules protect did not change");

        world.set(B, PLANKS); // the leaves are gone and the plank is in
        WalkRules after = job.walkRules();
        assertNotSame(before, after);
        assertTrue(after.protectedCells().contains(B));
        assertSame(after, job.walkRules());
    }
}
