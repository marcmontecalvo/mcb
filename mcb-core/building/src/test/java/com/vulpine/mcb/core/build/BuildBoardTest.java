package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.rules.BlockFacts;
import com.vulpine.mcb.core.build.rules.Diff;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BuildBoardTest {
    static final String PLANKS = "minecraft:oak_planks";
    static final String STONE = "minecraft:stone";
    static final String AIR = "minecraft:air";
    static final String DOOR_OPEN = "minecraft:oak_door[facing=north,half=lower,hinge=left,open=true,powered=false]";
    static final String DOOR_SHUT = "minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]";

    static final Cell P = new Cell(0, 1, 0); // planks to place (air now)
    static final Cell B = new Cell(1, 1, 0); // template air with stone in it
    static final Cell OK = new Cell(2, 1, 0); // planks already there
    static final Cell U = new Cell(3, 1, 0); // not loaded
    static final Cell D = new Cell(4, 1, 0); // door to open
    static final Cell OUT = new Cell(2, 1, 2); // outside the template, inside the watch box

    MemoryWorld world;
    BuildBoard board;

    @BeforeEach
    void setUp() {
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        cells.put(P, PLANKS);
        cells.put(B, AIR);
        cells.put(OK, PLANKS);
        cells.put(U, PLANKS);
        cells.put(D, DOOR_OPEN);
        Template t = Template.of("t", new Cell(0, 1, 0), new Cell(5, 1, 1), cells);
        world = new MemoryWorld();
        world.set(B, STONE).set(OK, PLANKS).set(D, DOOR_SHUT).unload(U);
        board = new BuildBoard(t, BlockFacts.empty(), world, BuildBoard.watchBox(t, 1));
        world.listen(board);
    }

    @Test
    void watchBoxIsTheTemplateBoundsGrownByTheMarginPlusOne() {
        assertEquals(new Box(new Cell(-2, -1, -2), new Cell(6, 3, 2)), board.watch());
    }

    @Test
    void initialVerdictsComeFromTheLiveWorld() {
        assertEquals(Verdict.PLACE, board.verdict(P));
        assertEquals(Verdict.BREAK, board.verdict(B));
        assertEquals(Verdict.OK, board.verdict(OK));
        assertEquals(Verdict.UNKNOWN, board.verdict(U));
        assertEquals(Verdict.USE, board.verdict(D));
        assertNull(board.verdict(OUT));
        assertEquals(List.of(P), board.cells(Verdict.PLACE));
        assertEquals(1, board.count(Verdict.UNKNOWN));
        assertEquals(new Diff.Progress(1, 2, 1, 1), board.progress());
        assertEquals(5, board.size());
        assertEquals(0, board.index(P));
        assertEquals(-1, board.index(OUT));
        assertEquals(B, board.cell(1));
        assertEquals(AIR, board.target(1));
        assertTrue(board.indices(Verdict.OK).get(2));
    }

    @Test
    void progressMatchesDiffProgressOnTheSameWorld() {
        assertEquals(Diff.progress(board.template(), world, false), board.progress());
        world.set(P, PLANKS).set(B, AIR).set(U, STONE);
        assertEquals(Diff.progress(board.template(), world, false), board.progress());
        assertEquals(List.of(U), board.cells(Verdict.BREAK));
    }

    @Test
    void changesUpdateTheVerdictAndBumpTheVersion() {
        long v = board.version();
        world.set(P, PLANKS);
        assertEquals(Verdict.OK, board.verdict(P));
        assertTrue(board.version() > v);
        long v2 = board.version();
        world.set(new Cell(0, 0, 0), STONE); // ground under a cell: gates change, so the version does
        assertTrue(board.version() > v2);
        assertEquals(Map.of(new Cell(0, 0, 0), STONE), board.foreign());
    }

    @Test
    void changesOutsideTheWatchBoxAreIgnored() {
        long v = board.version();
        world.set(new Cell(40, 1, 0), STONE);
        assertEquals(v, board.version());
        assertTrue(board.foreign().isEmpty());
    }

    @Test
    void anUnloadedCellIsUnknownUntilAChangeLoadsIt() {
        world.set(U, PLANKS);
        assertEquals(Verdict.OK, board.verdict(U));
        board.onChange(U, PLANKS, null);
        assertEquals(Verdict.UNKNOWN, board.verdict(U));
    }

    @Test
    void aPersonsBlocksInTemplateCellsAreVerdictsNeverForeign() {
        world.set(P, STONE);
        assertEquals(Verdict.BREAK, board.verdict(P));
        world.set(P, PLANKS);
        assertEquals(Verdict.OK, board.verdict(P));
        assertTrue(board.foreign().isEmpty());
    }

    @Test
    void anUnexpectedBlockOutsideTheTemplateIsForeignUntilItGoes() {
        world.set(OUT, STONE);
        assertEquals(Map.of(OUT, STONE), board.foreign());
        world.set(OUT, AIR);
        assertTrue(board.foreign().isEmpty());
    }

    @Test
    void anExpectedEditIsTheJobsOwn() {
        board.expect(OUT, "minecraft:dirt", "bot1", 5);
        world.set(OUT, "minecraft:dirt");
        assertTrue(board.foreign().isEmpty());
        assertTrue(board.scaffolds().isEmpty());
        // consumed: the next unexpected change there is foreign
        world.set(OUT, STONE);
        assertEquals(Map.of(OUT, STONE), board.foreign());
    }

    @Test
    void aChangeThatDoesNotMatchTheExpectationIsForeign() {
        board.expect(OUT, "minecraft:oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]", "bot1", 5);
        world.set(OUT, STONE);
        assertEquals(Map.of(OUT, STONE), board.foreign());
    }

    @Test
    void scaffoldsAreRecordedWithOwnerUntilTheyBecomeAir() {
        board.expectScaffold(OUT, "minecraft:scaffolding", "bot2", 7);
        world.set(OUT, "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]");
        ScaffoldMark m = board.scaffolds().get(OUT);
        assertEquals("bot2", m.owner());
        assertEquals(7, m.tick());
        assertEquals("minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]", m.state());
        assertTrue(board.foreign().isEmpty());
        // the server re-states it (distance): still the same scaffold
        world.set(OUT, "minecraft:scaffolding[bottom=false,distance=1,waterlogged=false]");
        assertEquals("minecraft:scaffolding[bottom=false,distance=1,waterlogged=false]", board.scaffolds().get(OUT).state());
        // anyone may take it down
        world.set(OUT, AIR);
        assertTrue(board.scaffolds().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> board.scaffolds().clear());
    }

    @Test
    void aScaffoldReplacedByAnotherBlockLeavesTheSet() {
        board.expectScaffold(OUT, "minecraft:dirt", "bot2", 7);
        world.set(OUT, "minecraft:dirt");
        world.set(OUT, STONE);
        assertFalse(board.scaffolds().containsKey(OUT));
        assertEquals(Map.of(OUT, STONE), board.foreign());
    }

    @Test
    void aScaffoldInsideTheTemplateIsAScaffoldAndABreak() {
        board.expectScaffold(B.offset(0, 0, 0), "minecraft:dirt", "bot1", 3);
        world.set(B, "minecraft:dirt");
        assertTrue(board.scaffolds().containsKey(B));
        assertEquals(Verdict.BREAK, board.verdict(B));
    }

    @Test
    void anUnloadedChangeKeepsWhatIsKnown() {
        board.expectScaffold(OUT, "minecraft:dirt", "bot1", 3);
        world.set(OUT, "minecraft:dirt");
        board.onChange(OUT, "minecraft:dirt", null);
        assertTrue(board.scaffolds().containsKey(OUT));
    }

    @Test
    void staleExpectationsArePruned() {
        board.expect(OUT, "minecraft:dirt", "bot1", 10);
        board.prune(10 + BuildBoard.EXPECT_TICKS); // still fresh
        board.prune(11 + BuildBoard.EXPECT_TICKS);
        world.set(OUT, "minecraft:dirt");
        assertEquals(Map.of(OUT, "minecraft:dirt"), board.foreign());
    }
}
