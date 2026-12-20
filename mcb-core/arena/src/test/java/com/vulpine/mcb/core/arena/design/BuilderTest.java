package com.vulpine.mcb.core.arena.design;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.arena.plan.Grid;
import com.vulpine.mcb.core.arena.plan.Light;
import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import com.vulpine.mcb.core.arena.plan.Reach;
import com.vulpine.mcb.core.arena.plan.Walker;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BuilderTest {
    private static final String STONE = "minecraft:stone";
    private static final String BRICKS = "minecraft:stone_bricks";
    private static final String STAIRS = "minecraft:stone_brick_stairs";

    private static Builder make() {
        return new Builder("t", new Cell(20, 16, 20));
    }

    private static Grid grid(Builder b) {
        return b.grid();
    }

    @Test
    void aBoxSplitsBigFillsAndOrdersItsCorners() {
        Builder b = new Builder("t", new Cell(60, 40, 60));
        b.box(59, 39, 59, 0, 0, 0, STONE);
        assertTrue(b.fills().stream().allMatch(f -> f.volume() <= PlanLimits.MAX_FILL_VOLUME));
        assertTrue(b.fills().stream().noneMatch(Plan.Fill::reversed));
        Grid grid = grid(b);
        assertEquals("stone", grid.base(0, 0, 0));
        assertEquals("stone", grid.base(59, 39, 59));
    }

    @Test
    void theStartingClearIsSplitToo() {
        Builder b = new Builder("t", new Cell(100, 50, 100));
        assertTrue(b.fills().size() > 1);
        assertEquals(100L * 50 * 100, b.fills().stream().mapToLong(Plan.Fill::volume).sum());
        assertTrue(b.fills().stream().allMatch(f -> f.block().equals(PlanLimits.AIR)));
    }

    @Test
    void outOfBoundsFillsAreRefusedWithTheBounds() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> make().box(0, 0, 0, 20, 1, 1, STONE));
        assertEquals("t: fill [0, 0, 0]..[20, 1, 1] leaves the bounds [20, 16, 20]", e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> make().box(-1, 0, 0, 3, 1, 1, STONE));
    }

    @Test
    void aPillarRunsFloorToCeilingWithLightBands() {
        Builder b = make();
        b.pillar(5, 5, 2, 12, BRICKS, 2, new int[] {4}, "minecraft:sea_lantern");
        Grid grid = grid(b);
        for (int y = 2; y <= 12; y++) {
            String want = y == 4 ? "sea_lantern" : "stone_bricks";
            assertEquals(want, grid.base(5, y, 5));
            assertEquals(want, grid.base(6, y, 6));
        }
        assertEquals("air", grid.base(7, 5, 5));
    }

    @Test
    void aPlainPillarIsTwoWideAndLightless() {
        Builder b = make();
        b.pillar(5, 5, 2, 6, BRICKS);
        Grid grid = grid(b);
        assertEquals("stone_bricks", grid.base(6, 6, 6));
        assertEquals("air", grid.base(7, 6, 6));
    }

    @Test
    void aTwoHighLowWallEndsInSteps() {
        Builder b = make();
        b.box(0, 0, 0, 19, 1, 19, STONE);
        b.lowWall(5, 5, 5, 10, 2, BRICKS, 2);
        Grid grid = grid(b);
        assertEquals("stone_bricks", grid.base(5, 2, 5));
        assertEquals("air", grid.base(5, 3, 5));
        assertEquals("stone_bricks", grid.base(5, 3, 7));
        assertEquals("stone_bricks", grid.base(5, 2, 10));
        assertEquals("air", grid.base(5, 3, 10));
        assertTrue(Reach.flood(grid, Walker.PLAYER, new Cell(2, 2, 7)).contains(new Cell(5, 4, 7)));
    }

    @Test
    void aOneHighLowWallIsFlat() {
        Builder b = make();
        b.lowWall(3, 4, 7, 4, 2, BRICKS, 1);
        Grid grid = grid(b);
        for (int x = 3; x <= 7; x++) {
            assertEquals("stone_bricks", grid.base(x, 2, 4));
            assertEquals("air", grid.base(x, 3, 4));
        }
    }

    @Test
    void lowWallsRefuseDiagonalsBadHeightsAndTinyStepWalls() {
        Builder b = make();
        assertEquals("a low wall runs along one axis",
                assertThrows(IllegalArgumentException.class, () -> b.lowWall(1, 1, 4, 4, 2, STONE, 1)).getMessage());
        assertEquals("a low wall is 1 or 2 blocks high",
                assertThrows(IllegalArgumentException.class, () -> b.lowWall(1, 1, 4, 1, 2, STONE, 3)).getMessage());
        assertEquals("a two-high wall needs at least 3 cells for its steps",
                assertThrows(IllegalArgumentException.class, () -> b.lowWall(1, 1, 2, 1, 2, STONE, 2)).getMessage());
    }

    @Test
    void aStairRampRisesOnePerCellAndCanBeWalked() {
        Builder b = make();
        b.box(0, 0, 0, 19, 1, 19, STONE);
        b.box(8, 2, 0, 19, 3, 19, BRICKS);
        b.stairRamp(6, 2, "east", 3, 2, 1, BRICKS, STAIRS);
        Grid grid = grid(b);
        assertEquals("minecraft:stone_brick_stairs[facing=east]", grid.block(6, 2, 3));
        assertEquals("stone_bricks", grid.base(7, 2, 3));
        assertEquals("minecraft:stone_brick_stairs[facing=east]", grid.block(7, 3, 3));
        assertTrue(Reach.flood(grid, Walker.PLAYER, new Cell(2, 2, 3)).contains(new Cell(10, 4, 3)));
    }

    @ParameterizedTest
    @CsvSource({"east", "west", "north", "south"})
    void aRampFacesTheClimb(String direction) {
        Builder b = new Builder("t", new Cell(24, 12, 24));
        b.stairRamp(10, 10, direction, 1, 1, 1, STONE, "minecraft:stone_stairs");
        assertEquals("minecraft:stone_stairs[facing=" + direction + "]", grid(b).block(10, 2, 10));
    }

    @Test
    void anUnknownDirectionIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> make().stairRamp(5, 5, "up", 1, 1, 1, STONE, STAIRS));
    }

    @Test
    void scatterBandAndBannerPlaceBlocks() {
        Builder b = make();
        b.box(0, 0, 0, 19, 15, 19, STONE);
        b.scatter(new int[][] {{3, 3}, {9, 3}}, 1, "minecraft:glowstone");
        b.band(5, "minecraft:gold_block", 0);
        b.banner(2, 6, 2, "red", "east");
        b.wallSign(2, 7, 2, "dark_oak", "south");
        b.button(2, 8, 2, "stone", "north");
        Grid grid = grid(b);
        assertEquals("glowstone", grid.base(3, 1, 3));
        assertEquals("glowstone", grid.base(9, 1, 3));
        assertEquals("gold_block", grid.base(0, 5, 7));
        assertEquals("gold_block", grid.base(19, 5, 7));
        assertEquals("minecraft:red_wall_banner[facing=east]", grid.block(2, 6, 2));
        assertEquals("minecraft:dark_oak_wall_sign[facing=south]", grid.block(2, 7, 2));
        assertEquals("minecraft:stone_button[face=wall,facing=north]", grid.block(2, 8, 2));
    }

    @Test
    void discsAndRings() {
        Builder b = make();
        b.disc(10, 10, 4, 1, 1, STONE);
        b.disc(10, 10, 2, 1, 1, "minecraft:gold_block", 0);
        b.disc(10, 10, 4, 5, 5, STONE, 3);
        Grid grid = grid(b);
        assertEquals("gold_block", grid.base(10, 1, 10));
        assertEquals("stone", grid.base(14, 1, 10));
        assertEquals("air", grid.base(15, 1, 10));
        assertEquals("air", grid.base(10, 5, 10));
        assertEquals("stone", grid.base(10, 5, 14));
        assertEquals("air", grid.base(13, 1, 13));
    }

    @Test
    void rotationTurnsBoxesAndFacings() {
        Builder b = new Builder("t", new Cell(21, 12, 21));
        b.rotated(1, 10, 10, () -> {
            b.box(8, 1, 2, 8, 1, 2, STONE);
            b.stairRamp(10, 3, "north", 1, 1, 0, STONE, "minecraft:stone_stairs");
            b.banner(10, 5, 1, "blue", "south");
            assertEquals(new Cell(18, 4, 8), b.at(8, 4, 2));
        });
        Grid grid = grid(b);
        assertEquals("stone", grid.base(18, 1, 8));
        assertEquals("minecraft:stone_stairs[facing=east]", grid.block(17, 1, 10));
        assertEquals("minecraft:blue_wall_banner[facing=west]", grid.block(19, 5, 10));
        // outside the block the turn is undone
        assertEquals(new Cell(8, 4, 2), b.at(8, 4, 2));
        assertEquals("north", b.facing("north"));
    }

    @Test
    void rotationIsRestoredWhenTheBodyThrows() {
        Builder b = make();
        assertThrows(IllegalStateException.class, () -> b.rotated(2, 5, 5, () -> {
            throw new IllegalStateException("x");
        }));
        assertEquals(new Cell(1, 1, 1), b.at(1, 1, 1));
    }

    @Test
    void ensureLightAddsFloorLampsUntilLit() {
        Builder b = new Builder("t", new Cell(20, 10, 20));
        b.box(0, 0, 0, 19, 9, 19, STONE);
        b.box(2, 2, 2, 17, 7, 17, PlanLimits.AIR);
        b.ensureLight("minecraft:sea_lantern");
        Grid grid = grid(b);
        byte[] light = Light.levels(grid);
        List<Cell> floor = grid.standable(Walker.PLAYER).stream().filter(c -> c.y() == 2).toList();
        assertFalse(floor.isEmpty());
        assertTrue(floor.stream().allMatch(c -> light[grid.idx(c.x(), c.y(), c.z())] >= PlanLimits.MIN_LIGHT));
    }

    @Test
    void ensureLightGivesUpLoudlyWhenItCannot() {
        Builder b = new Builder("t", new Cell(20, 10, 20));
        b.box(0, 0, 0, 19, 9, 19, STONE);
        b.box(2, 2, 2, 17, 7, 17, PlanLimits.AIR);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> b.ensureLight("minecraft:stone", 8, 2));
        assertEquals("t: could not light every floor cell in 2 rounds", e.getMessage());
    }

    @Test
    void hangLanternsOnlyWhereThereIsAFreeCellUnderACeiling() {
        Builder b = make();
        b.box(0, 0, 0, 19, 15, 19, STONE);
        b.box(2, 2, 2, 17, 13, 17, PlanLimits.AIR);
        b.hangLanterns(new int[][] {{5, 5}, {0, 0}});
        Grid grid = grid(b);
        assertEquals("lantern", grid.base(5, b.top(), 5));
        assertEquals("stone", grid.base(0, b.top(), 0));
    }

    @Test
    void aGalleryIsASealedWindowBox() {
        Builder b = new Builder("t", new Cell(30, 14, 30));
        b.shell(BRICKS, 2, 2, 2, 27, 11, 27);
        Cell spectator = b.galleryNorth(15, 5, 5, 2, BRICKS, 1);
        assertEquals(new Cell(15, 4, 4), spectator);
        assertEquals(spectator, b.spectator());
        Grid grid = grid(b);
        assertTrue(IntStream.range(0, grid.size()).anyMatch(grid::isGlass));
        Set<Cell> reach = Reach.flood(grid, Walker.PLAYER, spectator);
        assertTrue(reach.stream().allMatch(c -> c.z() < 8), reach.stream().filter(c -> c.z() >= 8).limit(3).collect(Collectors.toList()).toString());
    }

    @Test
    void toPlanFallsBackToTheOriginWhenThereIsNoSpectator() {
        Builder b = make();
        Plan plan = b.toPlan(new Plan.Capacity(1, 1, 0));
        assertEquals(new Cell(0, 0, 0), plan.spectator());
        assertEquals(new Cell(3, 3, 3), b.toPlan(new Plan.Capacity(1, 1, 0), new Cell(3, 3, 3)).spectator());
        b.team("red", List.of(new Cell(3, 2, 3)), new Cell(4, 2, 3));
        b.spawns(new Cell(10, 2, 10));
        assertEquals(List.of(new Cell(3, 2, 3)), b.toPlan(new Plan.Capacity(1, 1, 1)).teams().get("red").pads());
        assertEquals(List.of(new Cell(10, 2, 10)), b.toPlan(new Plan.Capacity(1, 1, 1)).mobSpawns());
    }

    @Test
    void aSpawnPadMarksTheFloorAndRegistersTheSpawnInTheCurrentTurn() {
        Builder b = new Builder("t", new Cell(21, 12, 21));
        b.rotated(1, 10, 10, () -> b.spawnPad(new Cell(8, 2, 2), STONE, "minecraft:glowstone"));
        Plan plan = b.toPlan(new Plan.Capacity(1, 1, 1));
        assertEquals(List.of(new Cell(18, 2, 8)), plan.mobSpawns());
        Grid grid = Grid.of(plan);
        assertEquals("glowstone", grid.base(18, 1, 8));
        assertEquals("stone", grid.base(17, 1, 7));
    }
}
