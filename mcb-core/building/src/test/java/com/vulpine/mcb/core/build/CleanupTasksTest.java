package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/**
 * The indoor strays are the scaffolds standing in the house's rooms when the details begin: once one is down it is no
 * stray any more, and a tower raised later in the same cell for a detail is the detail's, not one to break again.
 */
class CleanupTasksTest {
    static final String STONE = "minecraft:stone";
    static final String PLANKS = "minecraft:oak_planks";
    static final String SCAFFOLDING = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
    static final Cell FLOOR = new Cell(-5, 68, 63);
    static final Cell ROOM = new Cell(-5, 69, 63);
    static final Predicate<Cell> NO_TOWER = c -> false;

    final MemoryWorld world = new MemoryWorld();
    final Template template = BuildRig.template(Map.of(FLOOR, PLANKS, ROOM, BlockState.AIR));
    final BuildBoard board;
    final CleanupTasks cleanup = new CleanupTasks();

    CleanupTasksTest() {
        world.fill(Box.of(new Cell(-12, 60, 52), new Cell(4, 67, 72)), STONE);
        world.set(FLOOR, PLANKS);
        board = new BuildBoard(template, Facts.vanilla(), world, BuildBoard.watchBox(template, 6));
    }

    /** A body of the job puts a scaffold up in the cell; the board takes it for one of the job's. */
    void raise(Cell c) {
        board.expectScaffold(c, SCAFFOLDING, "a", 0);
        String was = world.state(c);
        world.set(c, SCAFFOLDING);
        board.onChange(c, was, SCAFFOLDING);
    }

    void breakDown(Cell c) {
        String was = world.state(c);
        world.set(c, BlockState.AIR);
        board.onChange(c, was, BlockState.AIR);
    }

    @Test
    void aStrayTakenDownIsNotBrokenAgainWhenADetailTowerStandsInItsCell() {
        raise(ROOM);
        assertEquals(List.of(ROOM), cleanup.indoorStrays(board, NO_TOWER), "a scaffold in the room is a stray");
        breakDown(ROOM);
        assertEquals(List.of(), cleanup.indoorStrays(board, NO_TOWER), "it is down");
        raise(ROOM); // a tower for a detail, raised after the strays came down
        assertEquals(List.of(), cleanup.indoorStrays(board, NO_TOWER), "the detail's tower is no stray");
    }

    /** Three bots watched the fourth carry the last door while fifty scaffolds stood about. */
    @Test
    void whatStandsClearOfTheLastWorkMayComeDownBeforeIt() {
        Cell near = new Cell(-8, 68, 60), far = new Cell(0, 68, 70);
        raise(near);
        raise(far);
        assertEquals(List.of(far), CleanupTasks.clearOf(board, List.of(ROOM), java.util.Set.of()));
        assertEquals(List.of(), CleanupTasks.clearOf(board, List.of(ROOM), java.util.Set.of(far)), "a teammate's way goes over it");
        assertEquals(List.of(), CleanupTasks.clearOf(board, List.of(ROOM, far.offset(0, 3, 0)), java.util.Set.of()));
    }

    @Test
    void aStrayATowerTookOverIsLeftToTheTower() {
        raise(ROOM);
        assertEquals(List.of(ROOM), cleanup.indoorStrays(board, NO_TOWER));
        assertEquals(List.of(), cleanup.indoorStrays(board, c -> c.equals(ROOM)), "a live tower owns the cell");
        assertEquals(List.of(ROOM), cleanup.indoorStrays(board, NO_TOWER), "once the tower is done with it, it is a stray again");
    }
}
