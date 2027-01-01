package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.rules.Diff;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.item.BlockFacts;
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
    void aPlantThatGrowsOnIsLeftAlone() {
        String cane = "minecraft:sugar_cane[age=0]";
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        cells.put(P, cane);
        for (int y = 2; y <= 4; y++) cells.put(new Cell(0, y, 0), AIR);
        cells.put(B, STONE);
        cells.put(new Cell(1, 2, 0), AIR);
        MemoryWorld farm = new MemoryWorld().set(P, cane).set(new Cell(0, 2, 0), cane).set(B, STONE).set(new Cell(1, 2, 0), cane);
        BuildBoard grown = new BuildBoard(Template.of("t", P, new Cell(2, 4, 1), cells), BlockFacts.empty(), farm, new Box(new Cell(-1, 0, -1), new Cell(3, 6, 2)));
        farm.listen(grown);
        assertEquals(Verdict.OK, grown.verdict(new Cell(0, 2, 0)));
        assertEquals(Verdict.BREAK, grown.verdict(new Cell(1, 2, 0)), "nothing of the plan grows there");
        farm.set(new Cell(0, 3, 0), cane);
        assertEquals(Verdict.OK, grown.verdict(new Cell(0, 3, 0)));
    }

    /** A sheep eats it, or it dies under a block. Dirt that was there before the build is another matter. */
    @Test
    void grassThatTurnsToDirtStaysRight() {
        String grass = "minecraft:grass_block[snowy=false]", dirt = "minecraft:dirt";
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        Cell far = new Cell(5, 1, 0);
        cells.put(P, grass);
        cells.put(B, grass);
        cells.put(far, grass);
        MemoryWorld lawn = new MemoryWorld().set(P, grass).set(B, dirt).set(far, dirt);
        BuildBoard kept = new BuildBoard(Template.of("t", P, new Cell(6, 1, 1), cells), BlockFacts.empty(), lawn, new Box(new Cell(-1, 0, -1), new Cell(7, 6, 2)));
        lawn.listen(kept);
        assertEquals(Verdict.OK, kept.verdict(B), "the grass beside it grows over it");
        assertEquals(Verdict.BREAK, kept.verdict(far));
        lawn.set(P, dirt);
        assertEquals(Verdict.OK, kept.verdict(P));
        lawn.set(P, STONE);
        assertEquals(Verdict.BREAK, kept.verdict(P));
    }

    /** The game freezes it at once, however often it is taken out. */
    @Test
    void waterThatBlueIceFreezesIsLeftAlone() {
        String water = "minecraft:water[level=0]", ice = "minecraft:brittle_ice[age=0]";
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        Cell far = new Cell(5, 1, 0);
        cells.put(P, water);
        cells.put(B, "minecraft:blue_ice");
        cells.put(far, water);
        MemoryWorld pond = new MemoryWorld().set(P, ice).set(B, "minecraft:blue_ice").set(far, ice);
        BuildBoard cold = new BuildBoard(Template.of("t", P, new Cell(6, 1, 1), cells), BlockFacts.empty(), pond, new Box(new Cell(-1, 0, -1), new Cell(7, 6, 2)));
        assertEquals(Verdict.OK, cold.verdict(P));
        assertTrue(cold.verdict(far) != Verdict.OK, "nothing freezes it there");
    }

    /** A piston pulls its column in: put right, the machine would have a block too many. */
    @Test
    void whatAPistonHasMovedIsLeftAlone() {
        String slime = "minecraft:slime_block";
        List<String> drawn = List.of("minecraft:sticky_piston[extended=true,facing=up]", "minecraft:piston_head[facing=up,short=false,type=sticky]", slime, slime, STONE, AIR);
        List<String> after = List.of("minecraft:sticky_piston[extended=false,facing=up]", slime, slime, STONE, AIR, AIR);
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        MemoryWorld machine = new MemoryWorld();
        for (int y = 0; y < drawn.size(); y++) {
            cells.put(new Cell(0, y + 1, 0), drawn.get(y));
            machine.set(new Cell(0, y + 1, 0), drawn.get(y));
        }
        BuildBoard column = new BuildBoard(Template.of("t", P, new Cell(1, 6, 1), cells), BlockFacts.empty(), machine, new Box(new Cell(-1, 0, -1), new Cell(2, 8, 2)));
        machine.listen(column);
        for (int y = 0; y < after.size(); y++) machine.set(new Cell(0, y + 1, 0), after.get(y));
        for (int y = 1; y <= 6; y++) assertEquals(Verdict.OK, column.verdict(new Cell(0, y, 0)), "y " + y);
        machine.set(new Cell(0, 4, 0), AIR);
        assertEquals(Verdict.PLACE, column.verdict(new Cell(0, 5, 0)), "the stone is gone");
    }

    @Test
    void kelpThatGrowsInItsWaterIsLeftAlone() {
        String water = "minecraft:water[level=0]", kelp = "minecraft:kelp[age=3]";
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        cells.put(P, "minecraft:kelp[age=0]");
        cells.put(new Cell(0, 2, 0), water);
        cells.put(new Cell(0, 3, 0), water);
        MemoryWorld farm = new MemoryWorld().set(P, "minecraft:kelp_plant").set(new Cell(0, 2, 0), kelp).set(new Cell(0, 3, 0), water);
        BuildBoard grown = new BuildBoard(Template.of("t", P, new Cell(1, 3, 1), cells), BlockFacts.empty(), farm, new Box(new Cell(-1, 0, -1), new Cell(2, 5, 2)));
        for (int y = 1; y <= 3; y++) assertEquals(Verdict.OK, grown.verdict(new Cell(0, y, 0)), "y " + y);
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
    void aMachineAtWorkIsNoLastingChange() {
        world.set(U, "minecraft:redstone_lamp[lit=false]");
        long v = board.version(), lasting = board.lasting();
        assertEquals(v, lasting);
        world.set(U, "minecraft:redstone_lamp[lit=true]");
        assertTrue(board.version() > v);
        assertEquals(board.index(U) >= 0 ? lasting : board.version(), board.lasting());
        world.set(P, PLANKS);
        assertEquals(board.version(), board.lasting());
    }

    @Test
    void rereadTakesTheVerdictOfACellFromTheWorldWithoutAChangeHeard() {
        BuildBoard deaf = new BuildBoard(board.template(), BlockFacts.empty(), world, BuildBoard.watchBox(board.template(), 1));
        world.set(P, PLANKS).set(D, DOOR_OPEN); // nothing tells this board
        assertEquals(Verdict.PLACE, deaf.verdict(P));
        assertEquals(Verdict.USE, deaf.verdict(D));
        long v = deaf.version();
        assertTrue(deaf.reread(P));
        assertTrue(deaf.reread(D));
        assertEquals(Verdict.OK, deaf.verdict(P));
        assertEquals(Verdict.OK, deaf.verdict(D));
        assertTrue(deaf.version() > v);
        assertEquals(Diff.progress(deaf.template(), world, false), deaf.progress());
        long v2 = deaf.version();
        assertFalse(deaf.reread(P), "nothing changed since");
        assertFalse(deaf.reread(U), "a cell that is not loaded reads nothing");
        assertFalse(deaf.reread(OUT), "not a template cell");
        assertEquals(v2, deaf.version());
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

    /** A slab a body propped with, doubled into the template's own block: the name is the same, the mark is not. */
    @Test
    void aPermanentBlockTheTemplateWantsIsNoScaffoldThoughItsNameIsTheScaffoldsName() {
        String bottom = "minecraft:oak_slab[type=bottom,waterlogged=false]";
        String full = "minecraft:oak_slab[type=double,waterlogged=false]";
        Cell cell = new Cell(0, 1, 0);
        MemoryWorld w = new MemoryWorld();
        BuildBoard b = new BuildBoard(Template.of("t", cell, new Cell(1, 1, 1), new LinkedHashMap<>(Map.of(cell, full))),
            BlockFacts.empty(), w, new Box(new Cell(-2, -1, -2), new Cell(2, 3, 2)));
        w.listen(b);
        b.expectScaffold(cell, bottom, "b0", 1);
        w.set(cell, bottom);
        assertTrue(b.scaffolds().containsKey(cell));
        w.set(cell, full);
        assertEquals(Verdict.OK, b.verdict(cell));
        assertFalse(b.scaffolds().containsKey(cell), "it is the house's own block now");
    }

    /** If a scaffold expectation is registered on a template cell that ends up matching the template, it never enters scaffolds. */
    @Test
    void expectScaffoldDoesNotMarkTemplateCellWhenNewStateMatchesTemplate() {
        board.expectScaffold(P, PLANKS, "b0", 1);
        board.onChange(P, AIR, PLANKS);
        assertEquals(Verdict.OK, board.verdict(P));
        assertFalse(board.scaffolds().containsKey(P));
    }
}
