package com.vulpine.mcb.core.build.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.BuildTask;
import com.vulpine.mcb.core.build.order.FillCell.Status;
import com.vulpine.mcb.core.build.rules.CellData;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SignText.Side;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** When the containers of a build are filled, and with how much at a time. */
class FillRulesTest {
    static final String CHEST = "minecraft:chest[facing=north,type=single,waterlogged=false]";
    static final String HOPPER = "minecraft:hopper[enabled=true,facing=down]";
    static final String COBBLE = "minecraft:cobblestone", DIRT = "minecraft:dirt", IRON = "minecraft:iron_ingot";
    static final Cell BOX = new Cell(0, 1, 0), FUNNEL = new Cell(4, 1, 0), WALL = new Cell(8, 1, 0);

    final MemoryWorld world = new MemoryWorld();
    final LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
    final Map<Cell, CellData> data = new HashMap<>();
    final Map<String, Integer> stock = new HashMap<>(Map.of(COBBLE, 64, DIRT, 64, IRON, 64, "minecraft:chest", 4, "minecraft:hopper", 4));
    BuildBoard board;

    FillRulesTest() {
        world.fill(new Box(new Cell(-6, 0, -6), new Cell(20, 0, 20)), "minecraft:stone");
        cells.put(BOX, CHEST);
        data.put(BOX, holds(new SlotItem(2, DIRT, 10)));
    }

    static CellData holds(SlotItem... slots) {
        return new CellData(List.of(slots), null, null);
    }

    void start() {
        Template t = BuildRig.template(cells, data);
        board = new BuildBoard(t, Facts.vanilla(), world, BuildBoard.watchBox(t, 1));
        world.listen(board);
    }

    Plan plan(Cell... deferred) {
        if (board == null) start();
        return new PlaceRules(board).plan(Stock.of(stock), Set.of(deferred), Set.of());
    }

    static FillCell fill(Plan p, Cell c) {
        return p.fills().stream().filter(f -> f.cell().equals(c)).findFirst().orElseThrow();
    }

    static List<BuildTask> tasks(Plan p) {
        return BuildOrder.pool(p).tasks().stream().filter(t -> t.kind() == BuildTask.Kind.FILL).toList();
    }

    @Test
    void aChestIsFilledOnceItStandsAndItsItemsAreOnTheBillBefore() {
        Plan before = plan();
        assertTrue(before.fills().isEmpty());
        assertEquals(10, before.remaining().get(DIRT));
        world.set(BOX, CHEST);
        Plan p = plan();
        assertEquals(new FillCell(BOX, List.of(new SlotItem(2, DIRT, 10)), null, Map.of(DIRT, 10), fill(p, BOX).zone(), Status.READY), fill(p, BOX));
        assertFalse(p.finished());
        BuildTask t = tasks(p).getFirst();
        assertEquals(Map.of(DIRT, 10), t.cost());
        assertTrue(t.detail());
        board.inside(BOX, List.of(new SlotItem(2, DIRT, 10)));
        assertTrue(plan().finished());
        assertTrue(plan().remaining().isEmpty());
    }

    @Test
    void aSignIsWrittenSideBySideAndWaxedLast() {
        Side ores = new Side(List.of("", "Ores"), "orange", true), exit = new Side(List.of("Exit"), "black", false);
        SignText wanted = new SignText(ores, exit, true);
        sign(wanted);
        assertEquals(Map.of("minecraft:orange_dye", 1, "minecraft:glow_ink_sac", 1, "minecraft:honeycomb", 1), signItems(plan().remaining()));
        world.set(BOX, SIGN);
        BuildTask t = tasks(plan()).getFirst();
        assertEquals(new BuildTask.Writing(true, wanted), t.sign());
        assertEquals(Map.of("minecraft:orange_dye", 1, "minecraft:glow_ink_sac", 1), t.cost());
        board.says(BOX, new SignText(ores, null, false));
        t = tasks(plan()).getFirst();
        assertEquals(new BuildTask.Writing(false, wanted), t.sign());
        assertEquals(Map.of("minecraft:honeycomb", 1), t.cost());
        board.says(BOX, wanted);
        assertTrue(plan().finished());
    }

    @Test
    void aSignThatStoodAlreadyIsReadFirstAndOneWithoutItsDyeWaits() {
        world.set(BOX, SIGN);
        sign(new SignText(new Side(List.of("Ores"), "lime", false), null, false));
        assertEquals(new BuildTask.Writing(true, null), tasks(plan()).getFirst().sign());
        board.says(BOX, SignText.BLANK);
        assertEquals(Status.SHORT, fill(plan(), BOX).status());
        assertEquals(Map.of("minecraft:lime_dye", 1), plan().shortfall());
    }

    static final String SIGN = "minecraft:oak_sign[rotation=0,waterlogged=false]";

    void sign(SignText text) {
        cells.put(BOX, SIGN);
        data.put(BOX, new CellData(List.of(), null, text));
        stock.putAll(Map.of("minecraft:oak_sign", 1, "minecraft:orange_dye", 1, "minecraft:glow_ink_sac", 1, "minecraft:honeycomb", 1));
    }

    static Map<String, Integer> signItems(Map<String, Integer> bill) {
        Map<String, Integer> out = new HashMap<>(bill);
        out.remove("minecraft:oak_sign");
        return out;
    }

    @Test
    void oneThatStoodAlreadyIsLookedIntoFirst() {
        world.set(BOX, CHEST);
        Plan p = plan();
        assertEquals(List.of(), fill(p, BOX).slots());
        assertEquals(Map.of(), tasks(p).getFirst().cost());
        board.inside(BOX, List.of(new SlotItem(2, DIRT, 4)));
        assertEquals(List.of(new SlotItem(2, DIRT, 10)), fill(plan(), BOX).slots());
    }

    @Test
    void aBrokenOneIsFilledAgain() {
        start();
        world.set(BOX, CHEST);
        board.inside(BOX, List.of(new SlotItem(2, DIRT, 10)));
        world.set(BOX, "minecraft:air");
        world.set(BOX, CHEST);
        assertEquals(1, fill(plan(), BOX).slots().size());
    }

    @Test
    void whatItHoldsIsAskedOnlyOnce() {
        start();
        world.set(BOX, CHEST);
        board.inside(BOX, List.of(new SlotItem(2, DIRT, 10)));
        board.inside(BOX, List.of()); // a hopper below has drained it since
        assertTrue(plan().finished());
    }

    @Test
    void aBigOneIsFilledInLoads() {
        List<SlotItem> all = new ArrayList<>();
        for (int i = 0; i < 27; i++) all.add(new SlotItem(i, DIRT, 1));
        data.put(BOX, holds(all.toArray(new SlotItem[0])));
        start();
        world.set(BOX, CHEST);
        Plan p = plan();
        assertEquals(all.subList(0, FillRules.LOAD), fill(p, BOX).slots());
        assertEquals(27, p.remaining().get(DIRT));
        board.inside(BOX, all.subList(0, FillRules.LOAD));
        assertEquals(all.subList(FillRules.LOAD, 2 * FillRules.LOAD), fill(plan(), BOX).slots());
    }

    @Test
    void whatTheStockLacksDoesNotHoldUpTheRest() {
        data.put(BOX, holds(new SlotItem(0, "minecraft:diamond", 1), new SlotItem(1, DIRT, 1)));
        start();
        world.set(BOX, CHEST);
        assertEquals(List.of(new SlotItem(1, DIRT, 1)), fill(plan(), BOX).slots());
        board.inside(BOX, List.of(new SlotItem(1, DIRT, 1)));
        Plan p = plan();
        assertEquals(Status.SHORT, fill(p, BOX).status());
        assertTrue(tasks(p).isEmpty());
        assertEquals(Map.of("minecraft:diamond", 1), p.shortfall());
        assertEquals(Map.of("minecraft:diamond", 1), BuildOrder.pool(p).needs());
    }

    @Test
    void aHopperWaitsForAllTheRest() {
        cells.put(FUNNEL, HOPPER);
        cells.put(FUNNEL.offset(0, 1, 0), CHEST); // it drains into the hopper
        cells.put(WALL, COBBLE);
        data.put(FUNNEL, holds(new SlotItem(0, IRON, 41)));
        data.put(FUNNEL.offset(0, 1, 0), holds(new SlotItem(0, IRON, 1)));
        start();
        world.set(FUNNEL, HOPPER);
        world.set(FUNNEL.offset(0, 1, 0), CHEST);
        assertEquals(Status.WAITS, fill(plan(), FUNNEL).status());
        assertEquals(Status.WAITS, fill(plan(), FUNNEL.offset(0, 1, 0)).status());
        world.set(WALL, COBBLE);
        world.set(BOX, CHEST);
        Plan p = plan();
        assertEquals(List.of(FUNNEL, BOX, FUNNEL.offset(0, 1, 0)), tasks(p).stream().map(BuildTask::cell).toList());
    }

    @Test
    void aChestWaitsWithTheDetailsForTheStructure() {
        cells.put(WALL, COBBLE);
        start();
        world.set(BOX, CHEST);
        assertEquals(Status.WAITS, fill(plan(), BOX).status());
        assertEquals(Status.READY, fill(plan(WALL), BOX).status());
    }

    @Test
    void aFrameWaitsForTheChestsAndForSomebodyToLook() {
        String frame = "minecraft:item_frame";
        Fixture label = new Fixture(frame, BOX.offset(0, 0, -1), "north", IRON, 2, null, 0, Map.of(), List.of());
        cells.put(label.cell(), "minecraft:air");
        data.put(label.cell(), new CellData(List.of(), null, null, List.of(label)));
        stock.put(frame, 1);
        start();
        assertEquals(1, plan().remaining().get(frame), "on the bill before its chest stands");
        world.set(BOX, CHEST);
        List<Fixture> there = new ArrayList<>();
        assertEquals(Status.WAITS, fill(plan(), label.cell()).status(), "nobody has looked");
        com.vulpine.mcb.core.world.EntityView view = new com.vulpine.mcb.core.world.EntityView() {
            @Override public List<com.vulpine.mcb.core.world.Entity> near(double x, double y, double z, double radius) { return List.of(); }
            @Override public List<Fixture> fixtures(Cell c) { return there; }
        };
        board.look(view);
        assertEquals(Status.WAITS, fill(plan(), label.cell()).status(), "the chest is filled first");
        board.inside(BOX, List.of(new SlotItem(2, DIRT, 10)));
        assertEquals(List.of(label), tasks(plan()).stream().map(BuildTask::fixture).toList());
        stock.put(IRON, 0);
        assertEquals(List.of(label.bare()), tasks(plan()).stream().map(BuildTask::fixture).toList(), "empty for now");
        there.add(label.bare());
        board.look(view);
        assertEquals(Status.SHORT, fill(plan(), label.cell()).status());
        assertEquals(Map.of(IRON, 1), plan().shortfall());
        there.set(0, label);
        board.look(view);
        assertTrue(plan().finished());
        there.clear();
        board.look(view);
        assertFalse(plan().finished(), "somebody knocked it down");
    }

    @Test
    void aCellSetAsideIsNoTask() {
        start();
        world.set(BOX, CHEST);
        Plan p = plan(BOX);
        assertEquals(Status.DEFERRED, fill(p, BOX).status());
        assertTrue(tasks(p).isEmpty());
        assertFalse(p.finished());
        assertEquals(10, p.unbuilt().get(DIRT));
    }
}
