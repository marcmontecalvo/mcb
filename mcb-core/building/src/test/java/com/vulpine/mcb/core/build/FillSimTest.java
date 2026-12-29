package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SignText.Side;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Containers that are filled as the build has them, end to end in the simulator. */
class FillSimTest {
    private static final String PLANKS = "minecraft:oak_planks", DIRT = "minecraft:dirt", IRON = "minecraft:iron_ingot";
    private static final String TAG = "minecraft:stick{\"minecraft:custom_name\":\"Item filter\"}";
    private static final String CHEST = "minecraft:chest[facing=north,type=single,waterlogged=false]";
    private static final String HOPPER = "minecraft:hopper[enabled=true,facing=down]";
    private static final Cell STORE = new Cell(-4, 65, -4), BOX = new Cell(2, 65, 2), FUNNEL = new Cell(4, 65, 2), SHELF = new Cell(6, 65, 2);

    private final SimWorld world = new SimWorld();
    private final Map<Cell, String> cells = new LinkedHashMap<>();
    private final Map<Cell, CellData> data = new HashMap<>();

    FillSimTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
    }

    private void holds(Cell c, String state, List<SlotItem> slots) {
        cells.put(c, state);
        data.put(c, new CellData(slots, null, null));
    }

    private SimBuild build(int bodies, Map<String, Integer> store) {
        world.putContainer(STORE, "minecraft:chest", store);
        SimBuild b = new SimBuild(world, BuildRig.template(cells, data), BuildOptions.defaults(), List.of(STORE));
        for (int i = 0; i < bodies; i++) b.add("b" + i, new Cell(-6 + i, 65, -2), Map.of());
        b.start();
        b.run(6000);
        return b;
    }

    private void done(SimBuild b) {
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        data.forEach((c, d) -> assertEquals(d.slots(), world.inside(c), c.text()));
    }

    private void storeroom() {
        List<SlotItem> all = new ArrayList<>();
        for (int i = 0; i < 27; i++) all.add(new SlotItem(i, i % 2 == 0 ? DIRT : IRON, 1 + i));
        holds(BOX, CHEST, all);
        holds(FUNNEL, HOPPER, List.of(new SlotItem(0, IRON, 41), new SlotItem(1, TAG, 1), new SlotItem(2, TAG, 1),
            new SlotItem(3, TAG, 1), new SlotItem(4, TAG, 1)));
        holds(SHELF, "minecraft:chiseled_bookshelf[facing=north]", List.of(new SlotItem(1, "minecraft:book", 1), new SlotItem(4, "minecraft:enchanted_book", 1)));
    }

    private static final Map<String, Integer> SUPPLIES = Map.of("minecraft:chest", 1, "minecraft:hopper", 1, "minecraft:chiseled_bookshelf", 1,
        DIRT, 200, IRON, 250, TAG, 4, "minecraft:book", 1, "minecraft:enchanted_book", 1);

    @Test
    void everySlotGetsItsItem() {
        storeroom();
        done(build(1, SUPPLIES));
    }

    /**
     * A shelf in a corner: from the side a body comes from, only part of the front is in view, and a book goes into the slot
     * the click lands on. Live, 2026-12-29: every stand that saw some of the shelf was tried in turn, and then the finished
     * house waited for one book for good.
     */
    @Test
    void aShelfIsFilledFromAStandThatSeesTheSlotsThatAreLeft() {
        Cell shelf = new Cell(2, 65, 2);
        List<SlotItem> books = new ArrayList<>();
        for (int i = 0; i < 6; i++) books.add(new SlotItem(i, "minecraft:book", 1));
        holds(shelf, "minecraft:chiseled_bookshelf[facing=north]", books);
        for (int y = 65; y <= 66; y++) for (int z = 0; z <= 1; z++) cells.put(new Cell(1, y, z), PLANKS);
        SimBuild b = build(1, Map.of(PLANKS, 4, "minecraft:chiseled_bookshelf", 1, "minecraft:book", 6));
        done(b);
        assertFalse(String.valueOf(b.job.snapshot().get("bodies")).contains("no_line_of_sight"), String.valueOf(b.job.snapshot()));
    }

    @Test
    void twoBodiesShareTheFilling() {
        storeroom();
        done(build(2, SUPPLIES));
    }

    /** The box is closed in on all sides: a block comes out for it and goes back. */
    @Test
    void aContainerInAWallIsReachedByTakingABlockOut() {
        for (int x = 1; x <= 3; x++) for (int y = 65; y <= 67; y++) for (int z = 1; z <= 3; z++) cells.put(new Cell(x, y, z), PLANKS);
        holds(new Cell(2, 66, 2), "minecraft:barrel[facing=north,open=false]", List.of(new SlotItem(7, DIRT, 5)));
        SimBuild b = build(1, Map.of(PLANKS, 26, "minecraft:barrel", 1, DIRT, 5, "minecraft:scaffolding", 16));
        done(b);
        cells.forEach((c, s) -> assertEquals(s.replaceAll("\\[.*", ""), world.state(c).replaceAll("\\[.*", ""), c.text()));
    }

    @Test
    void signsSayWhatTheBuildHasThemSayOnBothSides() {
        Side ores = new Side(List.of("", "Ores"), "orange", true), exit = new Side(List.of("Exit"), "black", false);
        Map<Cell, SignText> says = Map.of(BOX, new SignText(ores, exit, true), FUNNEL, new SignText(exit, null, true),
            SHELF, new SignText(null, ores, false), new Cell(8, 66, 2), new SignText(ores, null, false));
        says.forEach((c, text) -> {
            cells.put(c, c.y() == 66 ? "minecraft:oak_wall_sign[facing=north,waterlogged=false]" : "minecraft:oak_sign[rotation=6,waterlogged=false]");
            data.put(c, new CellData(List.of(), null, text));
        });
        cells.put(new Cell(8, 65, 3), PLANKS);
        cells.put(new Cell(8, 66, 3), PLANKS);
        SimBuild b = build(2, Map.of(PLANKS, 2, "minecraft:oak_sign", 4, "minecraft:orange_dye", 3, "minecraft:glow_ink_sac", 3, "minecraft:honeycomb", 2));
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        says.forEach((c, text) -> assertEquals(text, world.sign(c), c.text()));
        assertEquals(Map.of(), world.container(STORE).orElseThrow().contents(), "each dye, ink and comb went where it belongs");
        SimBuild again = new SimBuild(world, BuildRig.template(cells, data), BuildOptions.defaults(), List.of(STORE));
        again.add("c", new Cell(-6, 65, 2), Map.of());
        again.start();
        again.run(2000);
        assertEquals(JobStatus.DONE, again.job.status(), "a second job only reads them: " + again.job.snapshot());
    }

    @Test
    void aJobOverAFinishedRoomOnlyLooks() {
        storeroom();
        done(build(1, SUPPLIES));
        SimBuild again = new SimBuild(world, BuildRig.template(cells, data), BuildOptions.defaults(), List.of(STORE));
        again.add("c", new Cell(-6, 65, 2), Map.of());
        again.start();
        again.run(2000);
        done(again);
    }

    /** A named item is the owner's to supply: it is told at the start and at the end, and the job is done without it. */
    @Test
    void aSpecialItemNobodyHasIsLeftForTheOwnerAndTheJobIsDone() {
        holds(BOX, CHEST, List.of(new SlotItem(0, TAG, 1), new SlotItem(1, DIRT, 3)));
        SimBuild b = build(1, Map.of("minecraft:chest", 1, DIRT, 3, "minecraft:stick", 5));
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(new SlotItem(1, DIRT, 3)), world.inside(BOX));
        assertEquals(Map.of(TAG, 1), b.job.snapshot().get("special_items"));
        assertEquals(List.of(Map.of("cell", BOX.text(), "item", TAG, "count", 1)), b.job.snapshot().get("special_left"));
        assertEquals(Map.of(), b.job.shortfall(), "nothing the crew could get is missing");
        List<JobEvent> told = b.sim.hub().events(0).stream().filter(e -> e.type().equals("job_special_items")).toList();
        assertEquals(1, told.size());
        assertEquals(Map.of(TAG, 1), told.getFirst().data().get("items"));
    }

    @Test
    void theSpecialItemsThatAreThereGoInAndOnlyTheRestIsLeft() {
        holds(FUNNEL, HOPPER, List.of(new SlotItem(0, IRON, 41), new SlotItem(1, TAG, 1), new SlotItem(2, TAG, 1)));
        SimBuild b = build(1, Map.of("minecraft:hopper", 1, IRON, 41, TAG, 1));
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(new SlotItem(0, IRON, 41), new SlotItem(1, TAG, 1)), world.inside(FUNNEL));
        assertEquals(List.of(Map.of("cell", FUNNEL.text(), "item", TAG, "count", 1)), b.job.snapshot().get("special_left"));
    }

    @Test
    void aPlainItemNobodyHasStillFailsTheJob() {
        holds(BOX, CHEST, List.of(new SlotItem(0, TAG, 1), new SlotItem(1, DIRT, 3)));
        SimBuild b = build(1, Map.of("minecraft:chest", 1));
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(Map.of(DIRT, 3), b.job.shortfall());
    }
}
