package com.vulpine.mcb.core.build.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.GateReason;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Readiness of single cells on hand-made templates over a stone floor at y=0 (air above). */
class PlaceRulesTest {
    static final String PLANKS = "minecraft:oak_planks";
    static final String COBBLE = "minecraft:cobblestone";
    static final String STONE = "minecraft:stone";
    static final String PANE = "minecraft:glass_pane[east=false,north=false,south=false,waterlogged=false,west=false]";
    static final String LANTERN = "minecraft:lantern[hanging=false,waterlogged=false]";
    static final String DOOR_LO = "minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]";
    static final String DOOR_UP = "minecraft:oak_door[facing=north,half=upper,hinge=left,open=false,powered=false]";

    final MemoryWorld world = new MemoryWorld();
    final LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
    Map<String, Integer> stock = new HashMap<>(Map.of(PLANKS, 64, COBBLE, 64, "minecraft:glass_pane", 64,
        "minecraft:lantern", 64, "minecraft:oak_door", 4, "minecraft:scaffolding", 64, "minecraft:dirt", 64,
        "minecraft:iron_hoe", 1));

    PlaceRulesTest() {
        world.fill(new Box(new Cell(-6, 0, -6), new Cell(20, 0, 20)), STONE);
    }

    Plan plan(Set<Cell> deferred, Set<Cell> scaffolds) {
        Template t = Template.of("t", new Cell(0, 1, 0), new Cell(16, 4, 16), cells);
        BuildBoard board = new BuildBoard(t, Facts.vanilla(), world, BuildBoard.watchBox(t, 1));
        return new PlaceRules(board).plan(Stock.of(stock), deferred, scaffolds);
    }

    Plan plan() {
        return plan(Set.of(), Set.of());
    }

    static PlaceCell at(Plan p, Cell c) {
        return p.places().stream().filter(x -> x.cell().equals(c)).findFirst().orElseThrow();
    }

    @Test
    void aSupportedBlockIsReady() {
        cells.put(new Cell(0, 1, 0), PLANKS);
        Plan p = plan();
        PlaceCell c = at(p, new Cell(0, 1, 0));
        assertEquals(PlaceStatus.READY, c.status());
        assertEquals(Map.of(PLANKS, 1), c.cost());
        assertEquals(PLANKS, c.item().item());
        assertEquals(new Zone(0, 0), c.zone());
        assertTrue(c.groundSupported() && c.structure() && !c.detail() && !c.door());
        assertEquals(1, p.lowest());
        assertEquals(Map.of(new Zone(0, 0), 1), p.zoneLowest());
        assertTrue(p.structureLeft() && p.othersLeft());
        assertTrue(p.shortfall().isEmpty());
        assertEquals(Map.of(PLANKS, 1), p.remaining());
        assertFalse(p.finished());
    }

    /**
     * A glass house without a door: the column for a block of its west wall went up inside, came out at once as a foothold about
     * to be sealed in, and went up again, for ever (live, December 29).
     */
    @Test
    void theColumnBesideAFloatingWallGoesUpOutsideARoomTheShellCloses() {
        String glass = "minecraft:glass";
        stock.put(glass, 64);
        for (Cell c : Box.of(new Cell(2, 1, 2), new Cell(6, 4, 6))) {
            cells.put(c, c.x() == 2 || c.x() == 6 || c.z() == 2 || c.z() == 6 || c.y() == 4 ? glass : "minecraft:air");
        }
        for (Cell c : Box.of(new Cell(2, 0, 2), new Cell(6, 0, 6))) cells.put(c, STONE); // the floor closes it below
        // all but a gap in the west wall, whose edges are set aside: its middle has nothing beside it
        Set<Cell> aside = new HashSet<>();
        for (int y = 1; y <= 3; y++) for (int z = 3; z <= 5; z++) aside.add(new Cell(2, y, z));
        cells.forEach((c, state) -> { if (!aside.contains(c)) world.set(c, state); });
        aside.remove(new Cell(2, 2, 4));
        Plan p = plan(aside, Set.of());
        List<Fallback> all = new ArrayList<>(p.zoneFallbacks().values());
        assertFalse(all.isEmpty(), "a column is wanted");
        for (Fallback f : all) assertFalse(cells.containsKey(f.cell()), "a column inside, at " + f.cell());
    }

    /** The layers keep walls and floors in order; a lantern two floors up is hung by whoever is next to it. */
    @Test
    void aDetailIsNotHeldByTheLayerRule() {
        for (int y = 1; y <= 3; y++) {
            cells.put(new Cell(0, y, 0), PLANKS);
            world.set(new Cell(0, y, 0), PLANKS);
        }
        cells.put(new Cell(2, 1, 0), LANTERN);
        cells.put(new Cell(0, 4, 0), LANTERN);
        Plan p = plan();
        assertEquals(PlaceStatus.READY, at(p, new Cell(2, 1, 0)).status());
        assertEquals(PlaceStatus.READY, at(p, new Cell(0, 4, 0)).status());
        // while the structure can go on they all wait for it
        cells.put(new Cell(1, 3, 0), PLANKS);
        assertEquals(PlaceStatus.DETAIL_HELD, at(plan(), new Cell(0, 4, 0)).status());
    }

    @Test
    void aCellAboveTheZonesLowestLayerIsForAWorkerInReach() {
        world.set(new Cell(0, 1, 0), PLANKS);
        cells.put(new Cell(0, 1, 0), PLANKS);
        cells.put(new Cell(1, 1, 0), PLANKS);
        cells.put(new Cell(0, 2, 0), PLANKS);
        cells.put(new Cell(1, 2, 0), PLANKS);
        Plan p = plan();
        assertEquals(PlaceStatus.READY, at(p, new Cell(1, 1, 0)).status());
        PlaceCell up = at(p, new Cell(0, 2, 0));
        assertEquals(PlaceStatus.ABOVE_LAYER, up.status());
        assertFalse(up.pendingBelow());
        assertTrue(at(p, new Cell(1, 2, 0)).pendingBelow());
        // Python's order: y, ground-supported first, inside corners first, x, z
        assertEquals(List.of(new Cell(1, 1, 0), new Cell(0, 2, 0), new Cell(1, 2, 0)),
            p.places().stream().map(PlaceCell::cell).toList());
    }

    /** On a wide site what is missing far below is no reason to wait: it holds what is right above it. */
    @Test
    void aMissingBlockHoldsOnlySoManyLayers() {
        Cell low = new Cell(0, 1, 0);
        cells.put(low, PLANKS);
        for (int y = 1; y <= 12; y++) {
            world.set(new Cell(3, y, 3), PLANKS);
            cells.put(new Cell(3, y, 3), PLANKS);
        }
        Cell near = new Cell(4, 4, 3), far = new Cell(4, 7, 3);
        cells.put(near, PLANKS);
        cells.put(far, PLANKS); // within four of the near one, but that one waits itself
        Template t = Template.of("t", new Cell(0, 1, 0), new Cell(16, 14, 16), cells);
        PlaceRules rules = new PlaceRules(new BuildBoard(t, Facts.vanilla(), world, BuildBoard.watchBox(t, 1)));
        assertEquals(PlaceStatus.ABOVE_LAYER, at(rules.plan(Stock.of(stock), Set.of(), Set.of()), far).status());
        rules.layersHeld(4);
        Plan p = rules.plan(Stock.of(stock), Set.of(), Set.of());
        assertEquals(PlaceStatus.ABOVE_LAYER, at(p, near).status());
        assertEquals(PlaceStatus.READY, at(p, far).status());
        world.set(low, PLANKS);
        rules = new PlaceRules(new BuildBoard(t, Facts.vanilla(), world, BuildBoard.watchBox(t, 1)));
        rules.layersHeld(4);
        p = rules.plan(Stock.of(stock), Set.of(), Set.of());
        assertEquals(PlaceStatus.READY, at(p, near).status());
        assertEquals(PlaceStatus.ABOVE_LAYER, at(p, far).status());
    }

    /** A lamp on a wall or a step is put up with the other lamps. */
    @Test
    void anEndRodHoldsNothingUp() {
        cells.put(new Cell(0, 1, 0), "minecraft:end_rod[facing=up]");
        cells.put(new Cell(1, 1, 0), PLANKS);
        cells.put(new Cell(1, 2, 0), PLANKS);
        world.set(new Cell(1, 1, 0), PLANKS);
        stock.put("minecraft:end_rod", 1);
        assertEquals(PlaceStatus.READY, at(plan(), new Cell(1, 2, 0)).status());
        assertEquals(PlaceStatus.DETAIL_HELD, at(plan(), new Cell(0, 1, 0)).status());
    }

    /** Nobody finds a way to the one below: the others go up all the same (live tower, December 30). */
    @Test
    void aCellNothingWaitsForHoldsNeitherItsLayerNorItsColumn() {
        Cell low = new Cell(0, 1, 0), above = new Cell(1, 2, 0), beside = new Cell(1, 1, 0);
        world.set(beside, PLANKS);
        cells.put(beside, PLANKS);
        cells.put(low, PLANKS);
        cells.put(above, PLANKS);
        assertEquals(PlaceStatus.ABOVE_LAYER, at(plan(), above).status());
        Template t = Template.of("t", new Cell(0, 1, 0), new Cell(16, 4, 16), cells);
        PlaceRules rules = new PlaceRules(new BuildBoard(t, Facts.vanilla(), world, BuildBoard.watchBox(t, 1)));
        rules.unwaited(low::equals);
        Plan p = rules.plan(Stock.of(stock), Set.of(), Set.of());
        assertEquals(PlaceStatus.READY, at(p, above).status());
        assertEquals(PlaceStatus.READY, at(p, low).status(), "whoever gets there still places it");
    }

    @Test
    void aCellTheStockCannotCoverIsShortAndCountsInTheShortfall() {
        cells.put(new Cell(0, 1, 0), PLANKS);
        stock.remove(PLANKS);
        Plan p = plan();
        assertEquals(PlaceStatus.SHORT, at(p, new Cell(0, 1, 0)).status());
        assertTrue(at(p, new Cell(0, 1, 0)).shortOfStock());
        assertEquals(Map.of(PLANKS, 1), p.shortfall());
        assertNull(p.lowest());
    }

    @Test
    void aShortStructureCellHoldsItsColumn() {
        world.set(new Cell(1, 2, 0), STONE);
        cells.put(new Cell(0, 1, 0), COBBLE);
        cells.put(new Cell(0, 2, 0), PLANKS);
        stock.remove(COBBLE);
        Plan p = plan();
        assertEquals(PlaceStatus.SHORT, at(p, new Cell(0, 1, 0)).status());
        assertEquals(PlaceStatus.SHORT_BELOW, at(p, new Cell(0, 2, 0)).status());
    }

    @Test
    void doorsWaitForEveryOtherCell() {
        cells.put(new Cell(0, 1, 0), DOOR_LO);
        cells.put(new Cell(0, 2, 0), DOOR_UP);
        cells.put(new Cell(2, 1, 0), PLANKS);
        Plan p = plan();
        PlaceCell door = at(p, new Cell(0, 1, 0));
        assertEquals(PlaceStatus.DOOR_HELD, door.status());
        assertTrue(door.door() && !door.structure());
        assertEquals(2, p.places().size(), "the upper half costs nothing and is not a cell to place");
        cells.remove(new Cell(2, 1, 0));
        assertEquals(PlaceStatus.READY, at(plan(), new Cell(0, 1, 0)).status());
    }

    @Test
    void aDeferredCellDoesNotKeepTheDoorsOut() {
        cells.put(new Cell(0, 1, 0), DOOR_LO);
        cells.put(new Cell(2, 1, 0), PLANKS);
        Plan p = plan(Set.of(new Cell(2, 1, 0)), Set.of());
        assertEquals(PlaceStatus.DEFERRED, at(p, new Cell(2, 1, 0)).status());
        assertTrue(p.givenUp().contains(new Cell(2, 1, 0)));
        assertFalse(p.othersLeft());
        assertEquals(PlaceStatus.READY, at(p, new Cell(0, 1, 0)).status());
    }

    @Test
    void detailsWaitWhileStructureIsReady() {
        cells.put(new Cell(0, 1, 0), LANTERN);
        cells.put(new Cell(4, 1, 0), PLANKS);
        Plan p = plan();
        PlaceCell lantern = at(p, new Cell(0, 1, 0));
        assertEquals(PlaceStatus.DETAIL_HELD, lantern.status());
        assertTrue(p.structureLeft() && lantern.detail());
        assertEquals(Set.of(new Zone(0, 0)), p.structureZones());
    }

    @Test
    void glassWaitsForAReadyDetailBesideIt() {
        cells.put(new Cell(0, 1, 0), PANE);
        cells.put(new Cell(2, 1, 0), LANTERN);
        Plan p = plan();
        assertEquals(PlaceStatus.GLAZING_HELD, at(p, new Cell(0, 1, 0)).status());
        assertTrue(at(p, new Cell(0, 1, 0)).glazing());
        assertEquals(PlaceStatus.READY, at(p, new Cell(2, 1, 0)).status());
    }

    /** The wall above a window gap is built from its own support; the gap does not hold it up. */
    @Test
    void aWindowGapDoesNotHoldUpTheWallAbove() {
        world.set(new Cell(1, 2, 0), STONE);
        cells.put(new Cell(0, 1, 0), PANE);
        cells.put(new Cell(0, 2, 0), PLANKS);
        Plan p = plan();
        PlaceCell wall = at(p, new Cell(0, 2, 0));
        assertEquals(PlaceStatus.READY, wall.status());
        assertFalse(wall.pendingBelow());
        assertEquals(PlaceStatus.DETAIL_HELD, at(p, new Cell(0, 1, 0)).status());
        assertEquals(2, p.lowest());
    }

    @Test
    void aDetailALayerUpHoldsThePaneBelowIt() {
        world.set(new Cell(1, 1, 0), STONE);
        cells.put(new Cell(0, 1, 0), PANE);
        cells.put(new Cell(1, 2, 0), LANTERN);
        Plan p = plan();
        assertEquals(PlaceStatus.READY, at(p, new Cell(1, 2, 0)).status());
        PlaceCell pane = at(p, new Cell(0, 1, 0));
        assertEquals(PlaceStatus.GLAZING_HELD, pane.status());
        assertTrue(pane.glazingHeld());
        assertEquals(2, p.lowest());
        // a detail far above the pane does not hold it
        cells.remove(new Cell(1, 2, 0));
        world.set(new Cell(1, 3, 0), STONE);
        cells.put(new Cell(1, 4, 0), LANTERN);
        assertEquals(PlaceStatus.READY, at(plan(), new Cell(0, 1, 0)).status());
    }

    @Test
    void heldPanesAndBarsCauseNoFetchTrip() {
        for (String glazing : List.of(PANE, "minecraft:iron_bars[east=false,north=false,south=false,waterlogged=false,west=false]")) {
            cells.clear();
            stock.remove("minecraft:glass_pane");
            stock.remove("minecraft:iron_bars");
            cells.put(new Cell(0, 1, 0), glazing);
            cells.put(new Cell(2, 1, 0), LANTERN);
            Plan p = plan();
            PlaceCell g = at(p, new Cell(0, 1, 0));
            assertEquals(PlaceStatus.GLAZING_HELD, g.status(), glazing);
            assertTrue(g.shortOfStock());
            assertTrue(BuildOrder.pool(p).needs().isEmpty(), "the lantern can still be placed: " + glazing);
        }
    }

    @Test
    void anUnplaceableDetailReleasesTheGlassItHeld() {
        cells.put(new Cell(0, 1, 0), PANE);
        cells.put(new Cell(2, 3, 0), LANTERN); // floating: gated
        Plan floating = plan();
        assertEquals(GateReason.FLOATING, at(floating, new Cell(2, 3, 0)).gate());
        assertEquals(PlaceStatus.READY, at(floating, new Cell(0, 1, 0)).status());
        assertFalse(at(floating, new Cell(0, 1, 0)).glazingHeld());

        cells.put(new Cell(2, 1, 0), LANTERN); // placeable: holds the pane again...
        assertEquals(PlaceStatus.GLAZING_HELD, at(plan(), new Cell(0, 1, 0)).status());
        stock.remove("minecraft:lantern"); // ...until the lantern cannot be had
        Plan none = plan();
        assertEquals(PlaceStatus.READY, at(none, new Cell(0, 1, 0)).status());
        assertFalse(at(none, new Cell(0, 1, 0)).glazingHeld());
    }

    @Test
    void aFloatingCellIsGatedAndTheFallbackScaffoldsUnderIt() {
        cells.put(new Cell(0, 3, 0), PLANKS);
        Plan p = plan();
        PlaceCell c = at(p, new Cell(0, 3, 0));
        assertEquals(PlaceStatus.GATED, c.status());
        assertEquals(GateReason.FLOATING, c.gate());
        // scaffolding is preferred, placed level beside the cell (its side is clicked to go up)
        assertEquals(new Fallback(Fallback.Kind.SCAFFOLD, new Cell(0, 1, -1), "minecraft:scaffolding", new Cell(0, 3, 0)), p.fallback());
        assertEquals(p.fallback(), p.zoneFallbacks().get(new Zone(0, 0)));
        stock.remove("minecraft:scaffolding");
        assertEquals(new Fallback(Fallback.Kind.SCAFFOLD, new Cell(0, 1, 0), "minecraft:dirt", new Cell(0, 3, 0)), plan().fallback());
        stock.remove("minecraft:dirt");
        stock.remove(COBBLE);
        assertEquals(Fallback.Kind.NEED_SCAFFOLD_ITEM, plan().fallback().kind());
    }

    /** The side of a column beside it lays a log down: one that stands is put on top of a column. */
    @Test
    void aFloatingLogThatStandsGetsItsColumnUnderIt() {
        String log = "minecraft:oak_log[axis=y]";
        cells.put(new Cell(0, 2, 0), "minecraft:air"); // as a schematic draws it
        cells.put(new Cell(0, 3, 0), log);
        stock.put("minecraft:oak_log", 1);
        Plan p = plan();
        assertEquals(GateReason.FLOATING, at(p, new Cell(0, 3, 0)).gate());
        assertEquals(new Fallback(Fallback.Kind.SCAFFOLD, new Cell(0, 1, 0), "minecraft:scaffolding", new Cell(0, 3, 0)), p.fallback());
    }

    @Test
    void waterUnderACellIsFilledWithDirtThatStays() {
        world.set(new Cell(0, 1, 0), "minecraft:water[level=0]");
        world.set(new Cell(1, 2, 0), STONE);
        cells.put(new Cell(0, 2, 0), PLANKS);
        Plan p = plan();
        assertEquals(GateReason.UNFILLED, at(p, new Cell(0, 2, 0)).gate());
        assertEquals(new Fallback(Fallback.Kind.FILL, new Cell(0, 1, 0), "minecraft:dirt", new Cell(0, 2, 0)), p.fallback());
        stock.remove("minecraft:dirt");
        assertEquals(Fallback.Kind.NEED_FILL, plan().fallback().kind());
    }

    @Test
    void fluidsArePouredNotPlaced() {
        cells.put(new Cell(0, 1, 0), "minecraft:water[level=0]");
        stock.put("minecraft:water_bucket", 1);
        Plan p = plan();
        assertTrue(p.places().stream().noneMatch(c -> c.cell().equals(new Cell(0, 1, 0))));
        assertEquals(List.of(new Cell(0, 1, 0)), p.pours().stream().map(PourCell::cell).toList());
    }

    @Test
    void breaksPutCanopyLeavesLastAndUsesResolveTools() {
        cells.put(new Cell(0, 1, 0), "minecraft:air");
        cells.put(new Cell(1, 2, 0), "minecraft:air");
        cells.put(new Cell(3, 1, 0), "minecraft:farmland[moisture=0]");
        cells.put(new Cell(4, 1, 0), "minecraft:oak_trapdoor[facing=north,half=bottom,open=true,powered=false,waterlogged=false]");
        world.set(new Cell(0, 1, 0), "minecraft:oak_leaves[distance=1,persistent=false,waterlogged=false]");
        world.set(new Cell(1, 2, 0), STONE);
        world.set(new Cell(3, 1, 0), "minecraft:dirt");
        world.set(new Cell(4, 1, 0), "minecraft:oak_trapdoor[facing=north,half=bottom,open=false,powered=false,waterlogged=false]");
        Plan p = plan();
        assertEquals(List.of(new BreakCell(new Cell(1, 2, 0), false, false), new BreakCell(new Cell(0, 1, 0), true, false)), p.breaks());
        assertEquals(List.of(new UseCell(new Cell(3, 1, 0), "minecraft:iron_hoe", null), new UseCell(new Cell(4, 1, 0), null, null)), p.uses());
        stock.remove("minecraft:iron_hoe");
        assertEquals(new UseCell(new Cell(3, 1, 0), null, "minecraft:wooden_hoe"), plan().uses().get(0));
        Plan none = plan(Set.of(new Cell(0, 1, 0), new Cell(1, 2, 0), new Cell(3, 1, 0), new Cell(4, 1, 0)), Set.of());
        assertTrue(none.finished());
        assertNull(none.fallback());
    }

    @Test
    void breaksGoBottomUpThenAlongXAndZ() {
        cells.put(new Cell(2, 3, 0), "minecraft:air");
        cells.put(new Cell(2, 1, 1), "minecraft:air");
        cells.put(new Cell(1, 1, 0), "minecraft:air");
        cells.put(new Cell(0, 2, 0), "minecraft:air");
        cells.put(new Cell(0, 1, 0), "minecraft:air"); // a canopy leaf at the very bottom still goes last
        for (Cell c : cells.keySet()) world.set(c, STONE);
        world.set(new Cell(0, 1, 0), "minecraft:oak_leaves[distance=1,persistent=false,waterlogged=false]");
        assertEquals(List.of(new Cell(1, 1, 0), new Cell(2, 1, 1), new Cell(0, 2, 0), new Cell(2, 3, 0), new Cell(0, 1, 0)),
            plan().breaks().stream().map(BreakCell::cell).toList());
    }

    @Test
    void sandIsNotPlacedOverAirButOnceItHasSupport() {
        String sand = "minecraft:sand";
        stock.put(sand, 8);
        world.set(new Cell(1, 2, 0), STONE); // a side neighbour, so only the missing support gates it
        cells.put(new Cell(0, 2, 0), sand);
        PlaceCell c = at(plan(), new Cell(0, 2, 0));
        assertEquals(GateReason.BELOW, c.gate());
        assertEquals(PlaceStatus.GATED, c.status());
        world.set(new Cell(0, 1, 0), STONE);
        assertEquals(PlaceStatus.READY, at(plan(), new Cell(0, 2, 0)).status());
    }

    @Test
    void gravelNextToAGapIsAlsoHeldUntilItsFloorIsThere() {
        stock.put("minecraft:gravel", 8);
        world.set(new Cell(1, 2, 0), STONE);
        cells.put(new Cell(0, 2, 0), "minecraft:gravel");
        assertEquals(GateReason.BELOW, at(plan(), new Cell(0, 2, 0)).gate());
    }

    @Test
    void aHangingLanternIsPlacedFromTheBlockAbove() {
        String hanging = "minecraft:lantern[hanging=true,waterlogged=false]";
        cells.put(new Cell(0, 2, 0), hanging);
        world.set(new Cell(1, 2, 0), STONE); // something beside it, but nothing above
        PlaceCell c = at(plan(), new Cell(0, 2, 0));
        assertEquals(GateReason.SUPPORT, c.gate());
        world.set(new Cell(0, 3, 0), STONE); // the ceiling it hangs from; the cell below stays air
        PlaceCell hung = at(plan(), new Cell(0, 2, 0));
        assertNull(hung.gate());
        assertEquals(PlaceStatus.READY, hung.status());
        assertEquals("minecraft:lantern", hung.item().item());
    }

    @Test
    void aStandingLanternStillNeedsTheBlockBelow() {
        cells.put(new Cell(0, 2, 0), LANTERN);
        world.set(new Cell(1, 2, 0), STONE);
        assertEquals(GateReason.BELOW, at(plan(), new Cell(0, 2, 0)).gate());
    }

    @Test
    void anUnloadedNeighbourGivesNoSupportAndNoGuess() {
        cells.put(new Cell(0, 1, 0), PLANKS);
        world.unload(new Cell(1, 1, 0));
        PlaceCell c = at(plan(), new Cell(0, 1, 0));
        assertEquals(GateReason.UNKNOWN, c.gate());
        assertEquals(PlaceStatus.GATED, c.status());
        assertFalse(c.open());
    }

    @Test
    void anOpenDoorInTheTemplateIsPlacedClosed() {
        cells.put(new Cell(0, 1, 0), DOOR_LO.replace("open=false", "open=true"));
        cells.put(new Cell(0, 2, 0), DOOR_UP.replace("open=false", "open=true"));
        PlaceCell door = at(plan(), new Cell(0, 1, 0));
        assertTrue(door.state().contains("open=false"), door.state());
        assertTrue(door.target().contains("open=true"));
    }

    @Test
    void aHalfSlabIsCompletedNotBroken() {
        String half = "minecraft:oak_slab[type=bottom,waterlogged=false]";
        String full = "minecraft:oak_slab[type=double,waterlogged=false]";
        stock.put("minecraft:oak_slab", 8);
        cells.put(new Cell(0, 1, 0), full);
        world.set(new Cell(0, 1, 0), half);
        Plan p = plan();
        assertTrue(p.breaks().isEmpty());
        assertEquals(PlaceStatus.READY, at(p, new Cell(0, 1, 0)).status());
        // a waterlogged half cannot be completed: it is cleared first
        world.set(new Cell(0, 1, 0), "minecraft:oak_slab[type=bottom,waterlogged=true]");
        assertEquals(List.of(new Cell(0, 1, 0)), plan().breaks().stream().map(BreakCell::cell).toList());
    }

    @Test
    void aMissingToolCountsInTheRemaining() {
        cells.put(new Cell(0, 1, 0), "minecraft:farmland[moisture=0]");
        stock.remove("minecraft:iron_hoe");
        Plan p = plan();
        assertEquals(List.of("minecraft:dirt", "minecraft:wooden_hoe"), List.copyOf(p.remaining().keySet()));
        assertEquals(Map.of("minecraft:wooden_hoe", 1), p.shortfall());
    }

    @Test
    void ownScaffoldsAreNotBrokenUnlessSealedIn() {
        cells.put(new Cell(0, 1, 0), "minecraft:air");
        world.set(new Cell(0, 1, 0), "minecraft:dirt");
        assertTrue(plan(Set.of(), Set.of(new Cell(0, 1, 0))).breaks().isEmpty());
        // a foothold with a ceiling over it and a cell to place under it would be sealed in
        cells.put(new Cell(0, 0, 0), PLANKS);
        world.set(new Cell(0, 0, 0), "minecraft:air");
        world.set(new Cell(1, 0, 0), STONE);
        world.set(new Cell(0, 2, 0), STONE);
        Plan p = plan(Set.of(), Set.of(new Cell(0, 1, 0)));
        assertEquals(List.of(new BreakCell(new Cell(0, 1, 0), false, true)), p.breaks());
        assertEquals(Set.of(new Cell(0, 0, 0)), p.sealedBlockers());
        assertEquals(PlaceStatus.SEALED_BLOCKER, at(p, new Cell(0, 0, 0)).status());
    }

    /**
     * A scaffold set aside for now (no stand sees it) is still inside the shell the roof plank would close: the plank
     * waits, or the body that builds the roof is shut in with it (house-large, the attic's dirt).
     */
    @Test
    void aSetAsideScaffoldInSealedAirStillHoldsTheRoofBack() {
        Cell scaffold = new Cell(1, 2, 1), roof = new Cell(1, 3, 1);
        for (int x = 0; x < 3; x++) {
            for (int y = 1; y <= 3; y++) {
                for (int z = 0; z < 3; z++) {
                    Cell c = new Cell(x, y, z);
                    cells.put(c, c.equals(scaffold) ? "minecraft:air" : c.equals(roof) ? PLANKS : STONE);
                    if (!c.equals(scaffold) && !c.equals(roof)) world.set(c, STONE);
                }
            }
        }
        world.set(scaffold, "minecraft:dirt");
        Plan p = plan(Set.of(scaffold), Set.of(scaffold));
        assertEquals(Set.of(roof, new Cell(0, 2, 1), new Cell(2, 2, 1), new Cell(1, 2, 0), new Cell(1, 2, 2), new Cell(1, 1, 1)),
            p.sealedBlockers());
        assertEquals(PlaceStatus.SEALED_BLOCKER, at(p, roof).status());
        assertTrue(p.breaks().isEmpty(), "set aside: nobody breaks it now");
        // as the same scaffold not set aside: the roof waits as well
        assertEquals(PlaceStatus.SEALED_BLOCKER, at(plan(Set.of(), Set.of(scaffold)), roof).status());
    }

    /** A house half built: what stands is not placed again, and the bill is only the rest. */
    @Test
    void aHalfBuiltHouseNeedsOnlyTheRest() {
        for (int x = 0; x < 6; x++) cells.put(new Cell(x, 1, 0), x % 2 == 0 ? PLANKS : COBBLE);
        for (int x = 0; x < 3; x++) world.set(new Cell(x, 1, 0), x % 2 == 0 ? PLANKS : COBBLE);
        Plan p = plan();
        assertEquals(List.of(new Cell(3, 1, 0), new Cell(4, 1, 0), new Cell(5, 1, 0)), p.places().stream().map(PlaceCell::cell).toList());
        assertEquals(Map.of(COBBLE, 2, PLANKS, 1), p.remaining());
        assertTrue(p.shortfall().isEmpty());
        stock.put(PLANKS, 1);
        stock.put(COBBLE, 2);
        assertTrue(plan().shortfall().isEmpty(), "a carry of exactly the rest is enough");
    }

    /** The place order: lower layers first, ground-supported before the rest of a layer, then along x and z. */
    @Test
    void placesAreOrderedBottomUpGroundFirstThenAlongTheWall() {
        cells.put(new Cell(4, 2, 0), PLANKS);
        cells.put(new Cell(1, 2, 0), PLANKS);
        cells.put(new Cell(4, 1, 0), PLANKS);
        cells.put(new Cell(1, 1, 0), PLANKS);
        world.set(new Cell(1, 1, 0), "minecraft:air");
        assertEquals(List.of(new Cell(1, 1, 0), new Cell(4, 1, 0), new Cell(1, 2, 0), new Cell(4, 2, 0)),
            plan().places().stream().map(PlaceCell::cell).toList());
    }

    /** A shell closed round an attic: the air inside is no cell to place, break or fill, and no scaffold goes in it. */
    @Test
    void sealedAtticAirIsNotAFill() {
        for (int x = 0; x < 3; x++) {
            for (int y = 1; y <= 3; y++) {
                for (int z = 0; z < 3; z++) {
                    Cell c = new Cell(x, y, z);
                    boolean attic = x == 1 && y == 2 && z == 1;
                    cells.put(c, attic ? "minecraft:air" : STONE);
                    if (!attic) world.set(c, STONE);
                }
            }
        }
        Template t = Template.of("t", new Cell(0, 1, 0), new Cell(16, 4, 16), cells);
        assertEquals(Set.of(new Cell(1, 2, 1)), com.vulpine.mcb.core.build.scaffold.SealedAir.of(t, Facts.vanilla()));
        Plan p = plan();
        assertTrue(p.places().isEmpty());
        assertTrue(p.breaks().isEmpty());
        assertNull(p.fallback());
        assertTrue(p.remaining().isEmpty() && p.shortfall().isEmpty());
        assertTrue(BuildOrder.pool(p).needs().isEmpty());
        assertTrue(BuildOrder.pool(p).tasks().isEmpty());
    }

    /** Structure before decor: a lantern waits while a structure cell can still go in, then goes. */
    @Test
    void decorWaitsForTheStructure() {
        cells.put(new Cell(0, 1, 0), PLANKS);
        cells.put(new Cell(3, 1, 0), LANTERN);
        Plan p = plan();
        assertEquals(PlaceStatus.READY, at(p, new Cell(0, 1, 0)).status());
        assertTrue(at(p, new Cell(3, 1, 0)).detail());
        assertEquals(PlaceStatus.DETAIL_HELD, at(p, new Cell(3, 1, 0)).status());
        world.set(new Cell(0, 1, 0), PLANKS);
        Plan after = plan();
        assertEquals(PlaceStatus.READY, at(after, new Cell(3, 1, 0)).status());
    }

    @Test
    void aZoneWithoutReadyWorkOffersItsOwnFallback() {
        cells.put(new Cell(0, 1, 0), PLANKS);
        cells.put(new Cell(9, 3, 0), PLANKS);
        Plan p = plan();
        assertEquals(PlaceStatus.READY, at(p, new Cell(0, 1, 0)).status());
        assertEquals(Set.of(new Zone(1, 0)), p.zoneFallbacks().keySet());
        assertEquals(new Cell(9, 3, 0), p.zoneFallbacks().get(new Zone(1, 0)).forCell());
    }

    /** On a tower of 337,000 blocks every plan went through all of them. */
    @Test
    void aLargeBuildIsLookedAtFromTheBottomAndCountedWhole() {
        for (int y = 1; y <= 4; y++) for (int x = 0; x < 3; x++) cells.put(new Cell(x, y, 0), y == 4 ? COBBLE : PLANKS);
        Template t = Template.of("t", new Cell(0, 1, 0), new Cell(16, 4, 16), cells);
        BuildBoard board = new BuildBoard(t, Facts.vanilla(), world, BuildBoard.watchBox(t, 1));
        world.listen(board::onChange);
        PlaceRules rules = new PlaceRules(board, 4); // two layers hold them
        Plan p = rules.plan(Stock.of(stock), Set.of(), Set.of());
        assertEquals(6, p.places().size());
        assertEquals(6, p.placeList().far());
        assertEquals(6, p.placeList().farStructure());
        assertEquals(Map.of(PLANKS, 9, COBBLE, 3), p.remaining());
        assertEquals(Map.of(PLANKS, 9, COBBLE, 3), p.unbuilt());
        assertFalse(p.finished());
        assertTrue(p.othersLeft());
        assertEquals(null, p.place(new Cell(0, 3, 0)));

        for (int x = 0; x < 3; x++) world.set(new Cell(x, 1, 0), PLANKS);
        p = rules.plan(Stock.of(stock), Set.of(), Set.of());
        assertEquals(6, p.places().size());
        assertEquals(3, p.placeList().far());
        assertEquals(PlaceStatus.READY, at(p, new Cell(0, 2, 0)).status());

        assertTrue(rules.lookFurther());
        p = rules.plan(Stock.of(stock), Set.of(), Set.of());
        assertEquals(9, p.places().size());
        assertEquals(0, p.placeList().far());
        assertFalse(rules.lookFurther());
        cells.forEach(world::set);
        assertTrue(rules.plan(Stock.of(stock), Set.of(), Set.of()).finished());
    }
}
