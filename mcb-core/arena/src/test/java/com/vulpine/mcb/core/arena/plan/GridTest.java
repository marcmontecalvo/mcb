package com.vulpine.mcb.core.arena.plan;

import static com.vulpine.mcb.core.arena.plan.TestPlans.AIR;
import static com.vulpine.mcb.core.arena.plan.TestPlans.GLASS;
import static com.vulpine.mcb.core.arena.plan.TestPlans.LAMP;
import static com.vulpine.mcb.core.arena.plan.TestPlans.STONE;
import static com.vulpine.mcb.core.arena.plan.TestPlans.bare;
import static com.vulpine.mcb.core.arena.plan.TestPlans.fill;
import static com.vulpine.mcb.core.arena.plan.TestPlans.good;
import static com.vulpine.mcb.core.arena.plan.TestPlans.point;
import static com.vulpine.mcb.core.arena.plan.TestPlans.terrain;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Voxelising, the walking rules (player and ravager), flood fill and block light. */
class GridTest {
    private static Set<Integer> reachX(Grid grid, Walker walker, Cell start) {
        return Reach.flood(grid, walker, start).stream().map(Cell::x).collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<Integer> reachX(Walker walker, int z, int... heights) {
        return reachX(terrain(4, 14, heights), walker, new Cell(0, heights[0] + 1, z));
    }

    @Test
    void laterFillWinsAndStatesAreStrippedForTheBase() {
        Grid grid = Grid.of(good());
        assertEquals("stone_bricks", grid.base(0, 0, 0));
        assertEquals("air", grid.base(5, 5, 5));
        assertEquals(GLASS, grid.block(11, 6, 5));
        assertEquals("sea_lantern", grid.base(10, 4, 3));
        assertFalse(grid.inBounds(24, 0, 0));
        assertTrue(grid.inBounds(23, 11, 31));
    }

    @Test
    void blockStatesAreKept() {
        Grid grid = Grid.of(TestPlans.withFills(good(), point(5, 4, 5, "minecraft:stone_brick_stairs[facing=north]")));
        assertEquals("minecraft:stone_brick_stairs[facing=north]", grid.block(5, 4, 5));
        assertEquals("stone_brick_stairs", grid.base(5, 4, 5));
    }

    @Test
    void outOfBoundsCountsAsSolid() {
        Grid grid = Grid.of(good());
        assertTrue(grid.isSolid(-1, 0, 0));
        assertTrue(grid.isSolid(0, 0, 0));
        assertFalse(grid.isSolid(5, 5, 5));
    }

    @Test
    void indexesRoundTrip() {
        Grid grid = Grid.of(good());
        Cell cell = new Cell(7, 5, 11);
        assertEquals(cell, grid.cell(grid.idx(7, 5, 11)));
    }

    @Test
    void playerClimbsOneBlockStepsButNotTwo() {
        assertEquals(Set.of(0, 1, 2, 3), reachX(Walker.PLAYER, 1, 0, 1, 2, 3));
        assertEquals(Set.of(0), reachX(Walker.PLAYER, 1, 0, 2, 2));
    }

    @Test
    void playerDropsThreeButNotFour() {
        assertEquals(Set.of(0, 1, 2), reachX(Walker.PLAYER, 1, 4, 1, 1));
        assertEquals(Set.of(0), reachX(Walker.PLAYER, 1, 5, 1, 1));
    }

    @Test
    void playerNeedsTwoAirToPass() {
        Grid grid = Grid.of(bare(6, 8, 4,
                fill(0, 0, 0, 5, 7, 3, AIR), fill(0, 0, 0, 5, 0, 3, STONE), fill(3, 2, 0, 3, 2, 3, STONE)));
        assertEquals(Set.of(0, 1, 2), reachX(grid, Walker.PLAYER, new Cell(0, 1, 1)));
    }

    @Test
    void ravagerNeedsATwoWideFourHighLane() {
        Plan.Fill wide = fill(0, 0, 0, 9, 9, 5, AIR);
        Plan.Fill floor = fill(0, 0, 0, 9, 0, 5, STONE);
        Plan.Fill wall = fill(5, 1, 0, 5, 8, 5, STONE);
        assertFalse(ravagerReaches(wide, floor, wall, fill(5, 1, 2, 5, 8, 2, AIR)));
        assertTrue(ravagerReaches(wide, floor, wall, fill(5, 1, 2, 5, 8, 3, AIR)));
        assertFalse(ravagerReaches(wide, floor, wall, fill(5, 1, 2, 5, 3, 3, AIR)));
    }

    private static boolean ravagerReaches(Plan.Fill... fills) {
        Grid grid = Grid.of(bare(10, 10, 6, fills));
        return reachX(grid, Walker.RAVAGER, new Cell(1, 1, 1)).contains(8);
    }

    @Test
    void ravagerStraddlesAStairEdgeButNotATwoDeepDrop() {
        Grid up = terrain(6, 14, 1, 1, 2, 3, 3, 3, 3, 3);
        assertTrue(reachX(up, Walker.RAVAGER, new Cell(0, 2, 1)).contains(5));
        Grid wall = terrain(6, 14, 1, 1, 3, 3, 3, 3, 3, 3);
        assertFalse(reachX(wall, Walker.RAVAGER, new Cell(0, 2, 1)).contains(7));
    }

    @Test
    void floodIgnoresStartsThatDoNotFit() {
        Grid grid = terrain(4, 14, 0, 0);
        assertEquals(Set.of(), Reach.flood(grid, Walker.PLAYER, new Cell(0, 5, 1)));
        assertEquals(Set.of(), Reach.flood(grid, Walker.PLAYER, new Cell(0, 0, 1)));
    }

    @Test
    void theReachGraphListsMovesBothWays() {
        Grid grid = terrain(4, 14, 0, 1);
        ReachGraph graph = Reach.graph(grid, Walker.PLAYER, new Cell(0, 1, 1));
        assertTrue(graph.contains(new Cell(1, 2, 1)));
        assertFalse(graph.contains(new Cell(1, 1, 1)));
        assertTrue(graph.moves(new Cell(0, 1, 1)).contains(new Cell(1, 2, 1)));
        assertTrue(graph.moves(new Cell(1, 2, 1)).contains(new Cell(0, 1, 1)));
        assertEquals(graph.cells().size(), graph.size());
        assertEquals(Set.of(), graph.moves(new Cell(9, 9, 9)));
    }

    @Test
    void standableListsEveryFloorCell() {
        Grid grid = terrain(2, 6, 0, 0, 1);
        Set<Cell> standable = Set.copyOf(grid.standable(Walker.PLAYER));
        assertEquals(6, standable.size());
        assertTrue(standable.contains(new Cell(2, 2, 1)));
        assertFalse(standable.contains(new Cell(2, 1, 1)));
    }

    @Test
    void lightSpreadsAndStopsAtSolid() {
        Grid grid = Grid.of(bare(12, 6, 5,
                fill(0, 0, 0, 11, 5, 4, AIR), fill(0, 0, 0, 11, 0, 4, STONE), point(0, 1, 2, LAMP),
                fill(3, 1, 0, 3, 5, 4, STONE)));
        byte[] light = Light.levels(grid);
        assertEquals(15, light[grid.idx(0, 1, 2)]);
        assertEquals(14, light[grid.idx(1, 1, 2)]);
        assertEquals(13, light[grid.idx(2, 1, 2)]);
        assertEquals(0, light[grid.idx(5, 1, 2)]);
    }

    @Test
    void lightPassesGlassAndEdgesOfTheGrid() {
        Grid grid = Grid.of(bare(6, 4, 3,
                fill(0, 0, 0, 5, 3, 2, AIR), point(2, 1, 1, LAMP), fill(3, 1, 0, 3, 3, 2, GLASS)));
        byte[] light = Light.levels(grid);
        assertEquals(14, light[grid.idx(3, 1, 1)]);
        assertEquals(13, light[grid.idx(4, 1, 1)]);
        assertEquals(12, light[grid.idx(5, 1, 1)]);
        assertEquals(13, light[grid.idx(0, 1, 1)]);
        assertEquals(12, light[grid.idx(2, 3, 2)]);
    }
}
