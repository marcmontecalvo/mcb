package com.vulpine.mcb.core.build.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.BuildTask;
import com.vulpine.mcb.core.build.BuildTask.Kind;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BuildOrderTest {
    static final String PLANKS = "minecraft:oak_planks";
    static final String STONE = "minecraft:stone";

    final MemoryWorld world = new MemoryWorld();
    final LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
    final Map<String, Integer> stock = new HashMap<>(Map.of(PLANKS, 64, "minecraft:dirt", 64, "minecraft:scaffolding", 64));
    BuildBoard board;

    BuildOrderTest() {
        world.fill(new Box(new Cell(-6, 0, -6), new Cell(20, 0, 20)), STONE);
    }

    Pool pool() {
        return pool(Set.of());
    }

    Pool pool(Set<Cell> scaffolds) {
        Template t = Template.of("t", new Cell(0, 1, 0), new Cell(16, 4, 16), cells);
        board = new BuildBoard(t, Facts.vanilla(), world, BuildBoard.watchBox(t, 1));
        return BuildOrder.pool(new PlaceRules(board).plan(Stock.of(stock), Set.of(), scaffolds));
    }

    static List<Kind> kinds(Pool p) {
        return p.tasks().stream().map(BuildTask::kind).toList();
    }

    @Test
    void breaksComeFirstThenReadyPlacesInBaseRank() {
        cells.put(new Cell(0, 1, 0), "minecraft:air");
        world.set(new Cell(0, 1, 0), STONE);
        cells.put(new Cell(3, 1, 0), PLANKS);
        world.set(new Cell(4, 1, 0), PLANKS);
        cells.put(new Cell(4, 1, 0), PLANKS);
        cells.put(new Cell(4, 2, 0), PLANKS);
        Pool p = pool();
        assertEquals(List.of(Kind.BREAK, Kind.PLACE, Kind.PLACE), kinds(p));
        BuildTask brk = p.tasks().get(0);
        assertEquals(new Cell(0, 1, 0), brk.cell());
        assertTrue(brk.cost().isEmpty());
        BuildTask low = p.tasks().get(1), up = p.tasks().get(2);
        assertEquals(new Cell(3, 1, 0), low.cell());
        assertFalse(low.reachOnly());
        assertEquals(0, low.baseRank());
        assertEquals(PLANKS, low.state());
        assertEquals(PLANKS, low.item());
        assertEquals(Map.of(PLANKS, 1), low.cost());
        assertEquals(new Zone(0, 0), low.zone());
        assertTrue(low.structure() && !low.detail() && !low.door() && !low.permanent());
        assertTrue(up.reachOnly(), "above the zone's lowest layer: only a worker in reach");
        assertEquals(1, up.baseRank());
        assertTrue(p.needs().isEmpty());
        assertEquals(board.version(), p.version());
    }

    @Test
    void usesWaitForBreaksAndHoldThePlacesBack() {
        cells.put(new Cell(0, 1, 0), "minecraft:farmland[moisture=0]");
        world.set(new Cell(0, 1, 0), "minecraft:dirt");
        cells.put(new Cell(3, 1, 0), PLANKS);
        Pool p = pool();
        assertTrue(p.tasks().isEmpty(), "no hoe: the use waits and so do the places, as in Python");
        assertEquals(Map.of("minecraft:wooden_hoe", 1), p.needs());
        stock.put("minecraft:stone_hoe", 1);
        Pool q = pool();
        assertEquals(List.of(Kind.USE), kinds(q));
        assertEquals("minecraft:stone_hoe", q.tasks().get(0).item());
        cells.put(new Cell(5, 1, 0), "minecraft:air");
        world.set(new Cell(5, 1, 0), STONE);
        assertEquals(List.of(Kind.BREAK, Kind.PLACE), kinds(pool()));
    }

    @Test
    void onAWideSiteTheGroundToTillHoldsBackOnlyWhatGoesOnIt() {
        Cell field = new Cell(0, 1, 0);
        cells.put(field, "minecraft:farmland[moisture=0]");
        world.set(field, "minecraft:dirt");
        cells.put(field.offset(0, 1, 0), PLANKS);
        cells.put(new Cell(3, 1, 0), PLANKS);
        stock.put("minecraft:stone_hoe", 1);
        pool();
        Pool p = BuildOrder.pool(new PlaceRules(board).plan(Stock.of(stock), Set.of(), Set.of()), true);
        assertEquals(List.of(field, new Cell(3, 1, 0)), p.tasks().stream().filter(t -> !t.reachOnly()).map(BuildTask::cell).toList());
        assertTrue(p.tasks().stream().noneMatch(t -> t.cell().equals(field.offset(0, 1, 0))));
    }

    /** 46,000 windows, lamps and flower pots on 34 floors of the live tower waited for its roof (December 30). */
    @Test
    void theDetailsOfFinishedFloorsDoNotWaitForTheRoof() {
        Cell lamp = new Cell(0, 1, 0), high = new Cell(0, 4, 5);
        cells.put(lamp, "minecraft:lantern[hanging=false,waterlogged=false]");
        cells.put(high.offset(0, -1, 0), STONE);
        world.set(high.offset(0, -1, 0), STONE);
        cells.put(high, "minecraft:lantern[hanging=false,waterlogged=false]");
        cells.put(new Cell(9, 1, 9), PLANKS);
        stock.put("minecraft:lantern", 2);
        assertEquals(List.of(new Cell(9, 1, 9)), pool().tasks().stream().map(BuildTask::cell).toList(), "a house: first all of its structure");
        PlaceRules rules = new PlaceRules(board);
        rules.detailsUnder(() -> 3);
        Pool p = BuildOrder.pool(rules.plan(Stock.of(stock), Set.of(), Set.of()), true);
        assertEquals(Set.of(lamp, new Cell(9, 1, 9)), Set.copyOf(p.tasks().stream().map(BuildTask::cell).toList()));
    }

    /**
     * A door to shut does not hold the places back: the crew's walks open doors on the way. Run 20261207T074435634117Z
     * shut a door the next walk had opened, which hid the places and cancelled that walk, for two hours.
     */
    @Test
    void aDoorToShutSitsBesideThePlaces() {
        Cell door = new Cell(0, 1, 0);
        cells.put(door, "minecraft:oak_door[facing=south,half=lower,hinge=right,open=false,powered=false]");
        cells.put(door.offset(0, 1, 0), "minecraft:oak_door[facing=south,half=upper,hinge=right,open=false,powered=false]");
        world.set(door, "minecraft:oak_door[facing=south,half=lower,hinge=right,open=true,powered=false]");
        world.set(door.offset(0, 1, 0), "minecraft:oak_door[facing=south,half=upper,hinge=right,open=true,powered=false]");
        cells.put(new Cell(3, 1, 0), PLANKS);
        Pool p = pool();
        assertEquals(List.of(Kind.USE, Kind.PLACE), kinds(p));
        BuildTask shut = p.tasks().get(0);
        assertEquals(door, shut.cell());
        assertEquals(null, shut.item(), "an empty hand");
        assertTrue(shut.cost().isEmpty());
        assertTrue(shut.baseRank() > p.tasks().get(1).baseRank(), "ties go to the places");
    }

    @Test
    void aDoorToShutWaitsForTheBreaks() {
        Cell door = new Cell(0, 1, 0);
        cells.put(door, "minecraft:oak_door[facing=south,half=lower,hinge=right,open=false,powered=false]");
        world.set(door, "minecraft:oak_door[facing=south,half=lower,hinge=right,open=true,powered=false]");
        cells.put(new Cell(5, 1, 0), "minecraft:air");
        world.set(new Cell(5, 1, 0), STONE);
        assertEquals(List.of(Kind.BREAK), kinds(pool()));
    }

    /** Nobody got to a foothold between the walls of the mansion, and eight of its doors were never left open. */
    @Test
    void aFootholdThatIsClosedInKeepsNoDoorWaiting() {
        Cell door = new Cell(5, 1, 0), foothold = new Cell(0, 1, 0);
        cells.put(door, "minecraft:oak_door[facing=south,half=lower,hinge=right,open=false,powered=false]");
        world.set(door, "minecraft:oak_door[facing=south,half=lower,hinge=right,open=true,powered=false]");
        cells.put(foothold, "minecraft:air");
        world.set(foothold, "minecraft:dirt");
        cells.put(new Cell(0, 0, 0), PLANKS);
        world.set(new Cell(0, 0, 0), "minecraft:air");
        world.set(new Cell(0, 2, 0), STONE);
        assertTrue(kinds(pool(Set.of(foothold))).containsAll(List.of(Kind.BREAK, Kind.USE)));
    }

    @Test
    void aDoorToShutIsOfferedWhileTheCrewFetches() {
        Cell door = new Cell(0, 1, 0);
        cells.put(door, "minecraft:oak_door[facing=south,half=lower,hinge=right,open=false,powered=false]");
        world.set(door, "minecraft:oak_door[facing=south,half=lower,hinge=right,open=true,powered=false]");
        cells.put(new Cell(3, 1, 0), "minecraft:cobblestone");
        Pool p = pool();
        assertEquals(List.of(Kind.USE), kinds(p));
        assertEquals(Map.of("minecraft:cobblestone", 1), p.needs());
    }

    @Test
    void nothingReadyOffersTheScaffoldFallback() {
        cells.put(new Cell(0, 3, 0), PLANKS);
        Pool p = pool();
        assertEquals(List.of(Kind.SCAFFOLD), kinds(p));
        BuildTask s = p.tasks().get(0);
        assertEquals(new Cell(0, 1, -1), s.cell());
        assertEquals("minecraft:scaffolding", s.item());
        assertEquals("minecraft:scaffolding", s.state());
        assertEquals(Map.of("minecraft:scaffolding", 1), s.cost());
        assertFalse(s.permanent());
    }

    @Test
    void fillDirtIsAPermanentScaffold() {
        world.set(new Cell(0, 1, 0), "minecraft:water[level=0]");
        world.set(new Cell(1, 2, 0), STONE);
        cells.put(new Cell(0, 2, 0), PLANKS);
        BuildTask s = pool().tasks().get(0);
        assertEquals(Kind.SCAFFOLD, s.kind());
        assertTrue(s.permanent());
    }

    @Test
    void aShortfallAsksForEverythingRemaining() {
        cells.put(new Cell(0, 1, 0), PLANKS);
        cells.put(new Cell(1, 1, 0), "minecraft:cobblestone");
        Pool p = pool();
        assertEquals(List.of(Kind.PLACE), kinds(p), "the planks are ready, the cobblestone is short");
        assertTrue(p.needs().isEmpty());
        stock.remove(PLANKS);
        Pool q = pool();
        assertTrue(q.tasks().isEmpty());
        assertEquals(List.of(PLANKS, "minecraft:cobblestone"), List.copyOf(q.needs().keySet()));
    }

    @Test
    void noScaffoldItemAsksForDirtToScaffoldWith() {
        cells.put(new Cell(0, 3, 0), PLANKS);
        stock.remove("minecraft:dirt");
        stock.remove("minecraft:scaffolding");
        Pool p = pool();
        assertTrue(p.tasks().isEmpty());
        assertTrue(p.needScaffoldItem());
        assertEquals(Map.of("minecraft:dirt", 1), p.needs());
    }
}
