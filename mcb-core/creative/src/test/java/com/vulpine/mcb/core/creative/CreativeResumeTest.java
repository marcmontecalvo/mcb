package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.ReachRules;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldChanges;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The server goes down during a creative build: a new job with new bodies goes on from what the old one saved. */
class CreativeResumeTest {
    private static final String STONE = "minecraft:stone", AIR = "minecraft:air", DIRT = "minecraft:dirt", GLASS = "minecraft:glass";
    private static final Cell HOME = new Cell(-4, 1, 0);
    private static final Box AREA = Box.of(new Cell(-16, 0, -16), new Cell(24, 14, 24));

    private final SimWorld world = SimWorld.sparse().rest(cell -> AIR);
    private final Map<Cell, String> targets = new LinkedHashMap<>();
    private final Map<Cell, CellData> data = new LinkedHashMap<>();
    /** What stood outside the plan before the build, which has to stand there after it. */
    private final Map<Cell, String> before = new LinkedHashMap<>();
    private Simulation sim;
    private CreativeBuildJob job;
    private WorldChanges changes;
    private List<String> crew = List.of("Ada");
    private int restarts;

    @BeforeEach
    void ground() {
        world.fill(Box.of(new Cell(-16, 0, -16), new Cell(24, 0, 24)), DIRT);
    }

    private void want(Box box, String state) {
        for (Cell cell : box) targets.put(cell, state);
    }

    private static Map<String, Object> throughAFile(Map<String, Object> progress) {
        return new Gson().fromJson(new Gson().toJson(progress), new TypeToken<Map<String, Object>>() { }.getType());
    }

    private void start(Map<String, Object> progress, List<Cell> at) {
        sim = new Simulation(world);
        sim.hub().onError((failed, where, error) -> {
            throw new AssertionError(where, error);
        });
        for (int i = 0; i < crew.size(); i++) sim.addBody(crew.get(i) + restarts, footing(at.get(i)), Map.of()).creative(true);
        job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets, data, world.entities());
        if (progress != null) job.goOn(progress);
        changes = job.changes();
        world.listen(changes);
        sim.start(job);
    }

    /** Where a body that hung in the air comes down when it is back. */
    private Cell footing(Cell at) {
        for (int r = 0; r < 16; r++) {
            for (Cell c : Box.of(at.offset(-r, -r - 2, -r), at.offset(r, 0, r))) {
                if (ReachRules.measured().standable(world, c) && sim.occupant(c).isEmpty()) return c;
            }
        }
        throw new AssertionError("nowhere to stand near " + at);
    }

    private void begin() {
        for (Cell cell : AREA) if (!targets.containsKey(cell)) before.put(cell, world.state(cell));
        List<Cell> at = new ArrayList<>();
        for (int i = 0; i < crew.size(); i++) at.add(HOME.offset(0, 0, 2 * i));
        start(null, at);
    }

    private void restart() {
        Map<String, Object> progress = throughAFile(job.saved().orElseThrow().progress());
        List<Cell> at = sim.bodies().stream().map(b -> b.pose().cell()).toList();
        world.removeListener(changes);
        restarts++;
        start(progress, at);
    }

    private void until(BooleanSupplier there, int ticks) {
        sim.runUntil(s -> there.getAsBoolean() || job.status().terminal(), ticks);
    }

    private void built() {
        assertEquals(JobStatus.DONE, job.status(), () -> restarts + " " + job.snapshot());
        targets.forEach((cell, state) -> assertTrue(BlockMatch.matches(state, world.state(cell)),
                () -> cell + " wants " + state + " has " + world.state(cell)));
        before.forEach((cell, state) -> assertEquals(state, world.state(cell), cell::toString));
    }

    /** The server goes down every {@code every} ticks until the build is done. */
    private void interrupted(int every) {
        begin();
        for (int i = 0; i < 400 && !job.status().terminal(); i++) {
            int[] left = {every};
            until(() -> left[0]-- <= 0, every + 1);
            if (!job.status().terminal()) restart();
        }
        built();
        assertTrue(restarts > 0);
    }

    private void closedRoom() {
        want(Box.of(new Cell(0, 1, 0), new Cell(6, 5, 6)), STONE);
        want(Box.of(new Cell(1, 1, 1), new Cell(5, 4, 5)), AIR);
        targets.put(new Cell(3, 4, 3), "minecraft:lantern[hanging=true]");
        targets.put(new Cell(1, 1, 1), "minecraft:torch");
    }

    @Test
    void aRoomCutShortAgainAndAgainIsFinished() {
        closedRoom();
        interrupted(70);
        assertEquals(HOME, sim.bodies().get(0).pose().cell(), "back where the first body started");
    }

    @Test
    void severalBodiesGoOnToo() {
        crew = List.of("Ada", "Bo", "Cy");
        closedRoom();
        interrupted(90);
    }

    /** The bridge to a block in the air is outside the plan: nothing but the record says it has to go. */
    @Test
    void aTemporaryBridgeLeftByTheOldJobIsTakenDown() {
        targets.put(new Cell(3, 6, 3), STONE);
        begin();
        until(() -> before.keySet().stream().anyMatch(c -> c.y() > 0 && !AIR.equals(world.state(c))), 400);
        assertTrue(!job.status().terminal());
        restart();
        until(() -> false, 600);
        built();
    }

    /** A block sealed in a hill outside the plan is dug to; the hill is whole again afterwards. */
    @Test
    void groundTheOldJobDugOutIsPutBack() {
        world.fill(Box.of(new Cell(-16, -9, -16), new Cell(24, -1, 24)), DIRT); // no way round underneath
        world.fill(Box.of(new Cell(0, 1, 0), new Cell(8, 7, 8)), DIRT);
        targets.put(new Cell(4, 3, 4), GLASS);
        begin();
        until(() -> before.entrySet().stream().anyMatch(e -> !e.getValue().equals(world.state(e.getKey()))), 600);
        assertTrue(!job.status().terminal());
        restart();
        until(() -> false, 1500);
        built();
    }

    /** Several have dug at once: what each still had to put back is in the record, whoever comes back for it. */
    @Test
    void whatEachOfACrewDugOutIsPutBack() {
        crew = List.of("Ada", "Bo", "Cy");
        world.fill(Box.of(new Cell(-16, -9, -16), new Cell(24, -1, 24)), DIRT); // no way round underneath
        world.fill(Box.of(new Cell(0, 1, 0), new Cell(20, 7, 20)), DIRT);
        for (Cell cell : List.of(new Cell(3, 3, 3), new Cell(17, 3, 3), new Cell(3, 3, 17), new Cell(17, 3, 17))) {
            targets.put(cell, GLASS);
        }
        interrupted(150);
    }

    /** Which books a shelf holds is not seen from outside: the record says it was filled. */
    @Test
    void aFilledBookshelfIsNotFilledAgain() {
        Cell shelf = new Cell(2, 1, 0);
        List<SlotItem> slots = List.of(new SlotItem(1, "minecraft:book", 1), new SlotItem(4, "minecraft:book", 1));
        targets.put(shelf, "minecraft:chiseled_bookshelf[facing=north,slot_0_occupied=false,slot_1_occupied=true,slot_2_occupied=false,"
                + "slot_3_occupied=false,slot_4_occupied=true,slot_5_occupied=false]");
        data.put(shelf, new CellData(slots, null, null));
        want(Box.of(new Cell(0, 1, 4), new Cell(5, 5, 4)), STONE);
        begin();
        until(() -> !filled().isEmpty(), 800);
        assertTrue(!job.status().terminal());
        restart();
        assertEquals(List.of(2, 1, 0), filled());
        until(() -> false, 900);
        built();
        assertEquals(slots, world.inside(shelf));
    }

    private List<?> filled() {
        return (List<?>) ((Map<?, ?>) job.saved().orElseThrow().progress().get("contents")).get("done");
    }

    /** A chest somebody has taken from since and a cart that has rolled away were done: neither is seen to again. */
    @Test
    void whatWasFilledAndPutUpOnceIsDoneForGood() {
        Cell chest = new Cell(0, 1, 0), rail = new Cell(2, 1, 0);
        SlotItem coal = new SlotItem(3, "minecraft:coal", 5);
        Fixture cart = new Fixture("minecraft:chest_minecart", rail, null, null, 0, null, 0, Map.of(), List.of(coal));
        targets.put(chest, "minecraft:barrel[facing=up,open=false]");
        targets.put(rail, "minecraft:rail[shape=north_south,waterlogged=false]");
        data.put(chest, new CellData(List.of(coal), null, null));
        data.put(rail, new CellData(List.of(), null, null, List.of(cart)));
        want(Box.of(new Cell(0, 1, 6), new Cell(9, 6, 6)), STONE);
        begin();
        until(() -> !filled().isEmpty() && !((List<?>) ((Map<?, ?>) job.saved().orElseThrow().progress().get("contents")).get("carts")).isEmpty(), 800);
        assertTrue(!job.status().terminal());
        restart();
        world.hung(cart, null);
        until(() -> false, 1500);
        built();
        assertEquals(List.of(coal), world.inside(chest));
        assertEquals(List.of(), world.hung(rail));
    }

    @Test
    void theCountsGoOn() {
        want(Box.of(new Cell(0, 1, 0), new Cell(5, 4, 0)), STONE);
        begin();
        until(() -> (Integer) job.snapshot().get("placed") >= 10, 400);
        long ticks = (Long) job.snapshot().get("elapsed_ticks");
        restart();
        assertEquals(ticks, job.snapshot().get("elapsed_ticks"));
        until(() -> false, 400);
        built();
        int placed = (Integer) job.snapshot().get("placed");
        assertTrue(placed >= 23 && placed <= 24, "all but one that was going in when it stopped: " + placed);
    }

    @Test
    void theRecordNamesNoBodyAndKeepsTheHomeOfOneThatIsNotBackYet() {
        crew = List.of("Ada", "Bo");
        want(Box.of(new Cell(0, 1, 0), new Cell(5, 4, 0)), STONE);
        begin();
        until(() -> (Integer) job.snapshot().get("placed") >= 5, 400);
        assertTrue(!new Gson().toJson(job.saved().orElseThrow().progress()).contains("Ada"));
        assertEquals(Box.around(targets.keySet()), job.saved().orElseThrow().site());
        Object homes = throughAFile(job.saved().orElseThrow().progress()).get("homes");
        crew = List.of("Ada");
        restart();
        assertEquals(homes, throughAFile(job.saved().orElseThrow().progress()).get("homes"));
    }

    @Test
    void aBrokenRecordIsRefusedByName() {
        targets.put(new Cell(0, 1, 0), STONE);
        job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets, data, world.entities());
        for (Map<String, Object> wrong : List.<Map<String, Object>>of(Map.of("version", 9), Map.of("version", 1, "restore", 4))) {
            assertTrue(assertThrows(IllegalArgumentException.class, () -> job.goOn(wrong)).getMessage().startsWith("bad_saved: "));
        }
    }

    /** Both fires stand on stone and go out by themselves: the one that was lit before the restart is not lit again after it. */
    @Test
    void aFireThatWasLitAndWentOutIsNotLitAgain() {
        List<Cell> fires = List.of(new Cell(0, 2, 0), new Cell(4, 2, 0));
        for (Cell cell : fires) {
            targets.put(cell.offset(0, -1, 0), STONE);
            targets.put(cell, "minecraft:fire[age=0]");
        }
        Map<Cell, Integer> lit = new LinkedHashMap<>();
        world.listen((cell, was, now) -> {
            if (now.startsWith("minecraft:fire")) lit.merge(cell, 1, Integer::sum);
        });
        begin();
        for (int i = 0; i < 2; i++) {
            until(() -> fires.stream().anyMatch(cell -> world.state(cell).startsWith("minecraft:fire")), 400);
            for (Cell cell : fires) if (world.state(cell).startsWith("minecraft:fire")) world.set(cell, AIR);
            until(() -> false, 3);
            restart();
        }
        until(() -> false, 400);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(Map.of(fires.get(0), 1, fires.get(1), 1), lit);
    }
}
