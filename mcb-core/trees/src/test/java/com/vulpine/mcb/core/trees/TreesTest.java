package com.vulpine.mcb.core.trees;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** Tree finding and felling order (tests/test_tree_removal.py, the pure parts) plus the branches it does not cover. */
class TreesTest {
    private static final String LOG = "minecraft:oak_log";
    private static final String LEAF = "minecraft:oak_leaves";

    private static Cell c(int x, int y, int z) {
        return new Cell(x, y, z);
    }

    private static Map<Cell, String> oak(int x, int z, int height) {
        Map<Cell, String> w = new HashMap<>();
        w.put(c(x, 63, z), "minecraft:dirt");
        for (int i = 0; i < height; i++) w.put(c(x, 64 + i, z), LOG);
        w.put(c(x, 64 + height, z), LEAF);
        w.put(c(x + 1, 63 + height, z), LEAF);
        w.put(c(x - 1, 63 + height, z), LEAF);
        return w;
    }

    private static final Predicate<Cell> NONE = c -> false;

    @Test
    void namesAreMatchedOnTheBlockIdAlone() {
        assertTrue(Trees.isLog("minecraft:oak_log[axis=y]"));
        assertTrue(Trees.isLog("minecraft:cherry_wood"));
        assertFalse(Trees.isLog("minecraft:stripped_oak_log"));
        assertFalse(Trees.isLog(null));
        assertFalse(Trees.isLog(""));
        assertTrue(Trees.isLeaf("minecraft:azalea_leaves[distance=1]"));
        assertFalse(Trees.isLeaf(null));
        assertFalse(Trees.isLeaf(LOG));
        assertTrue(Trees.isSoft("minecraft:vine"));
        assertTrue(Trees.isSoft(LEAF));
        assertTrue(Trees.isSoft(LOG));
        assertFalse(Trees.isSoft("minecraft:stone"));
        assertFalse(Trees.isSoft(null));
    }

    @Test
    void findsTheTreeAroundASearchedLog() {
        Map<Cell, String> w = oak(5, 5, 5);
        List<Tree> trees = Trees.find(w::get, List.of(c(5, 65, 5)), 3, NONE, true);
        assertEquals(1, trees.size());
        Tree t = trees.get(0);
        assertEquals(c(5, 64, 5), t.base());
        assertEquals(List.of(c(5, 64, 5), c(5, 65, 5), c(5, 66, 5), c(5, 67, 5), c(5, 68, 5)), t.trunk());
        assertTrue(t.leaves().contains(c(5, 69, 5)));
        assertTrue(t.branches().isEmpty());
        assertEquals(5, t.allLogs().size());
    }

    @Test
    void nothingToSearchFindsNothing() {
        assertTrue(Trees.find(c -> null, List.of(), 3, NONE, true).isEmpty());
    }

    @Test
    void aLeafNearTheSearchPullsInItsTrunk() {
        Map<Cell, String> w = oak(5, 5, 4);
        List<Tree> trees = Trees.find(w::get, List.of(c(9, 66, 5)), 3, NONE, true);
        assertEquals(1, trees.size());
        assertEquals(c(5, 64, 5), trees.get(0).base());
    }

    @Test
    void branchesFollowTheLogsAndLeavesStayWithinFiveSteps() {
        Map<Cell, String> w = oak(0, 0, 3);
        w.put(c(1, 66, 0), LOG);
        w.put(c(2, 67, 0), LOG);
        w.put(c(2, 67, 6), LEAF);
        w.put(c(6, 67, 0), LOG); // 6 columns away: not part of this tree
        Tree t = Trees.find(w::get, List.of(c(0, 64, 0)), 0, NONE, true).get(0);
        assertEquals(List.of(c(0, 64, 0), c(0, 65, 0), c(0, 66, 0)), t.trunk());
        assertEquals(List.of(c(1, 66, 0), c(2, 67, 0)), t.branches());
        assertFalse(t.allLogs().contains(c(6, 67, 0)));
        assertFalse(t.leaves().contains(c(2, 67, 6)));
    }

    @Test
    void aDiagonalTrunkReanchorsOnItsLowestLog() {
        Map<Cell, String> w = new HashMap<>();
        w.put(c(0, 63, 0), "minecraft:dirt");
        w.put(c(0, 64, 0), "minecraft:acacia_log");
        w.put(c(0, 65, 0), "minecraft:acacia_log");
        w.put(c(1, 66, 0), "minecraft:acacia_log");
        w.put(c(2, 67, 0), "minecraft:acacia_log");
        // found from the top log, whose own column has nothing below it
        List<Tree> trees = Trees.find(w::get, List.of(c(2, 67, 0)), 0, NONE, true);
        assertEquals(1, trees.size());
        Tree t = trees.get(0);
        assertEquals(c(0, 64, 0), t.base());
        assertEquals(List.of(c(0, 64, 0), c(0, 65, 0)), t.trunk());
        assertEquals(List.of(c(1, 66, 0), c(2, 67, 0)), t.branches());
    }

    @Test
    void aLogStandWithNoCanopyIsABuildUnlessLeafless() {
        Map<Cell, String> w = new HashMap<>();
        for (int y = 64; y < 67; y++) w.put(c(0, y, 0), LOG);
        assertTrue(Trees.find(w::get, List.of(c(0, 64, 0)), 0, NONE, false).isEmpty());
        assertEquals(1, Trees.find(w::get, List.of(c(0, 64, 0)), 0, NONE, true).size());
    }

    @Test
    void keptLogsAreNeverATree() {
        Map<Cell, String> w = new HashMap<>();
        w.put(c(0, 64, 0), LOG);
        w.put(c(0, 65, 0), LOG);
        w.put(c(0, 66, 0), LOG);
        w.put(c(0, 67, 0), LEAF);
        Predicate<Cell> house = p -> p.y() < 67;
        assertTrue(Trees.find(w::get, List.of(c(0, 65, 0)), 1, house, true).isEmpty());
        assertFalse(Trees.find(w::get, List.of(c(0, 65, 0)), 1, NONE, true).isEmpty());
        assertFalse(Trees.find(w::get, List.of(c(0, 65, 0)), 1, p -> p.x() == 5, true).isEmpty());
    }

    @Test
    void aTrunkOnAKeptLogIsNotTraced() {
        // the log under (0,65,0) belongs to the house, so the stand above it has no free base
        Map<Cell, String> w = new HashMap<>();
        w.put(c(0, 64, 0), LOG);
        w.put(c(0, 65, 0), LOG);
        assertTrue(Trees.find(w::get, List.of(c(0, 65, 0)), 0, p -> p.equals(c(0, 64, 0)), true).isEmpty());
    }

    @Test
    void treeAtFindsTheTreeOwningALog() {
        Map<Cell, String> w = oak(5, 5, 3);
        assertEquals(c(5, 64, 5), Trees.treeAt(w::get, c(5, 66, 5), NONE).base());
        assertNull(Trees.treeAt(w::get, c(5, 80, 5), NONE));
    }

    @Test
    void leavesSomebodyPutThereAreNoGrownCanopy() {
        Map<Cell, String> w = oak(0, 0, 3);
        Tree t = Trees.treeAt(w::get, c(0, 64, 0), NONE);
        assertTrue(Trees.grown(w::get, t));
        w.replaceAll((c, s) -> s.equals(LEAF) ? LEAF + "[persistent=true]" : s);
        assertFalse(Trees.grown(w::get, t));
        w.values().removeIf(s -> s.startsWith(LEAF));
        assertFalse(Trees.grown(w::get, t));
    }

    @Test
    void aTreeIsClaimedByTheLogItStandsOn() {
        assertEquals(new ClaimKey("tree", "0,64,0"), Trees.treeAt(oak(0, 0, 3)::get, c(0, 65, 0), NONE).claim());
    }

    @Test
    void hugeMeansTwoByTwoOrMoreThanFortyLogs() {
        Map<Cell, String> w = new HashMap<>();
        for (int y = 64; y < 67; y++) {
            for (int dx = 0; dx < 2; dx++) for (int dz = 0; dz < 2; dz++) w.put(c(dx, y, dz), LOG);
        }
        Tree big = Trees.find(w::get, List.of(c(0, 64, 0)), 0, NONE, true).get(0);
        assertTrue(Trees.isHuge(big));
        Map<Cell, String> slim = oak(0, 0, 5);
        assertFalse(Trees.isHuge(Trees.find(slim::get, List.of(c(0, 64, 0)), 0, NONE, true).get(0)));
        List<Cell> trunk = new ArrayList<>();
        for (int y = 0; y < 41; y++) trunk.add(c(0, 64 + y, 0));
        assertTrue(Trees.isHuge(new Tree(trunk.get(0), trunk, List.of(), java.util.Set.of())));
    }

    @Test
    void treesInTheWayNeedALogOrLeafInTheFootprintOrARootInItsColumns() {
        Map<Cell, String> w = oak(0, 0, 3);
        w.putAll(oak(20, 20, 3));
        // the first tree's canopy reaches into the footprint, the second is far away
        List<Cell> footprint = List.of(c(1, 66, 0));
        Map<Cell, Tree> hit = Trees.inTheWay(w::get, footprint, NONE, true);
        assertEquals(List.of(c(0, 64, 0)), List.copyOf(hit.keySet()));
        // rooted in a footprint column although nothing of it is in the footprint cells
        Map<Cell, Tree> rooted = Trees.inTheWay(w::get, List.of(c(0, 80, 0), c(0, 64, 0)), NONE, true);
        assertEquals(List.of(c(0, 64, 0)), List.copyOf(rooted.keySet()));
        assertTrue(Trees.inTheWay(w::get, List.of(c(10, 64, 10)), NONE, true).isEmpty());
    }

    @Test
    void fellingGoesNearestFirstTiesByBase() {
        Map<Cell, String> w = oak(0, 0, 3);
        w.putAll(oak(10, 0, 3));
        w.putAll(oak(0, 10, 3));
        Map<Cell, Tree> trees = Trees.inTheWay(w::get, List.of(c(0, 64, 0), c(10, 64, 0), c(0, 64, 10)), NONE, true);
        List<Cell> order = Trees.fellingOrder(trees, c(9, 64, 0)).stream().map(Tree::base).toList();
        assertEquals(List.of(c(10, 64, 0), c(0, 64, 0), c(0, 64, 10)), order);
        // equal distance: the smaller base first
        assertEquals(c(0, 64, 0), Trees.fellingOrder(trees, c(5, 64, 5)).get(0).base());
    }

    @Test
    void logsAreFelledLowestFirstBranchesIncluded() {
        Map<Cell, String> w = oak(0, 0, 3);
        w.put(c(1, 66, 0), LOG);
        Tree t = Trees.find(w::get, List.of(c(0, 64, 0)), 0, NONE, true).get(0);
        WorldView standing = w::get;
        assertEquals(List.of(c(0, 64, 0), c(0, 65, 0), c(0, 66, 0), c(1, 66, 0)), t.logsBottomUp(standing));
        w.put(c(0, 64, 0), "minecraft:air");
        assertEquals(List.of(c(0, 65, 0), c(0, 66, 0), c(1, 66, 0)), t.logsBottomUp(standing));
    }
}
