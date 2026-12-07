package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.sim.SimReasons;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Burrow: dig down three and seal the hole above. */
class BurrowTest {
    private static final String M = "minecraft:";
    private static final Cell FEET = new Cell(0, 64, 0);
    private static final String AIR = M + "air";
    private static final String WATER = M + "water[level=0]";

    /** Solid {@code block} from {@code bottom} to {@code top}, air above, round the origin. */
    private static Map<Cell, String> ground(int top, int bottom, String block, int radius) {
        Map<Cell, String> cells = new HashMap<>();
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                for (int y = bottom; y < 70; y++) cells.put(new Cell(x, y, z), y <= top ? M + block : AIR);
            }
        }
        return cells;
    }

    private static Map<Cell, String> ground() {
        return ground(63, 56, "dirt", 2);
    }

    private static Burrow.Outcome plan(Map<Cell, String> cells, Map<String, Integer> held) {
        WorldView world = cells::get;
        return Burrow.plan(world, FEET, new Inventory(held, 20));
    }

    private static Burrow.Plan planned(Map<Cell, String> cells, Map<String, Integer> held) {
        Burrow.Outcome out = plan(cells, held);
        assertTrue(out.ok(), out::refusal);
        return out.plan();
    }

    private static Cell at(int x, int y, int z) {
        return new Cell(x, y, z);
    }

    @Test
    void plansThreeDigsAndASealAboveTheHead() {
        Burrow.Plan p = planned(ground(), Map.of(M + "cobblestone", 3));
        assertEquals(List.of(at(0, 63, 0), at(0, 62, 0), at(0, 61, 0)), p.digs());
        assertEquals(at(0, 63, 0), p.seal());
        assertEquals(M + "cobblestone", p.item());
        assertEquals(at(0, 61, 0), p.feet());
        assertEquals(Burrow.DEPTH, p.digs().size());
    }

    @Test
    void theDugDirtIsTheSealWhenNoBlockIsHeld() {
        assertEquals(M + "dirt", planned(ground(), Map.of()).item());
    }

    @Test
    void grassGivesDirt() {
        Map<Cell, String> cells = ground();
        cells.put(at(0, 63, 0), M + "grass_block");
        assertEquals(M + "dirt", planned(cells, Map.of()).item());
    }

    @Test
    void aSealHeldComesFirstInThePlayersOrder() {
        Burrow.Plan p = planned(ground(), Map.of(M + "netherrack", 1, M + "cobblestone", 1, M + "dirt", 1));
        assertEquals(M + "dirt", p.item());
        assertEquals(M + "cobblestone", planned(ground(), Map.of(M + "netherrack", 1, M + "cobblestone", 1)).item());
    }

    @Test
    void anyOtherFullBlockHeldIsTheSealWhenNoPreferredOneIs() {
        assertEquals(M + "andesite", planned(ground(), Map.of(M + "stone", 1, M + "andesite", 1)).item());
    }

    @Test
    void aFallingBlockOrAStationIsNeverTheSeal() {
        Burrow.Plan p = planned(ground(), Map.of(M + "sand", 9, M + "crafting_table", 1, M + "dirt", 1));
        assertEquals(M + "dirt", p.item());
        for (String station : Burrow.NOT_SEALS) {
            assertEquals(M + "dirt", planned(ground(), Map.of(station, 1, M + "stick", 4)).item(), station);
        }
    }

    @Test
    void theConstantsAreThePythonOnes() {
        assertEquals(3, Burrow.DEPTH);
        assertEquals(List.of(M + "dirt", M + "cobblestone", M + "cobbled_deepslate", M + "netherrack"), Burrow.SEALS);
        assertTrue(Burrow.OPEN.containsAll(List.of(M + "air", M + "cave_air", M + "void_air")));
        assertEquals(3, Burrow.OPEN.size());
        assertEquals(10, Burrow.NOT_SEALS.size());
        assertEquals(7, Burrow.MATERIALS.size());
        assertEquals(12.0, Burrow.MATERIALS.get("golden").speed());
        assertEquals("wood", Burrow.MATERIALS.get("golden").tier());
        assertEquals("stone", Burrow.MATERIALS.get("copper").tier());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1,62,0:wall", "0,61,-1:wall", "0,60,0:floor"})
    void anOpenSideOrFloorIsNoShelter(String spec) {
        String[] parts = spec.split(":");
        int[] c = Arrays.stream(parts[0].split(",")).mapToInt(Integer::parseInt).toArray();
        Map<Cell, String> cells = ground();
        cells.put(at(c[0], c[1], c[2]), AIR);
        Burrow.Outcome out = plan(cells, Map.of());
        assertFalse(out.ok());
        assertTrue(out.refusal().contains(parts[1]), out.refusal());
    }

    @Test
    void waterBesideTheHoleIsNoShelter() {
        Map<Cell, String> cells = ground();
        cells.put(at(1, 61, 0), WATER);
        assertTrue(plan(cells, Map.of()).refusal().contains("wall"));
    }

    @Test
    void aWaterloggedWallHoldsWater() {
        Map<Cell, String> cells = ground();
        cells.put(at(1, 61, 0), M + "oak_slab[type=bottom,waterlogged=true]");
        assertTrue(plan(cells, Map.of()).refusal().contains("wall"));
    }

    @Test
    void unknownGroundIsNotDugBlind() {
        Map<Cell, String> cells = ground();
        cells.remove(at(0, 62, 0));
        assertTrue(plan(cells, Map.of()).refusal().contains("unknown"));
    }

    @Test
    void anUnloadedCellBesideTheHoleOrUnderItIsNotDugBlind() {
        for (Cell gap : List.of(at(0, 60, 0), at(1, 63, 0), at(0, 62, -1), at(0, 61, 1), at(FEET.x(), FEET.y(), FEET.z()))) {
            Map<Cell, String> cells = ground();
            cells.remove(gap);
            assertTrue(plan(cells, Map.of()).refusal().contains("unknown"), gap.text());
        }
    }

    @Test
    void aBlockTheTablesDoNotListIsRefusedNotGuessedAt() {
        Map<Cell, String> cells = ground();
        cells.put(at(0, 62, 0), M + "not_a_block");
        Burrow.Outcome out = plan(cells, Map.of());
        assertFalse(out.ok());
        assertTrue(out.refusal().contains("unknown block"), out.refusal());
        assertTrue(out.refusal().contains(M + "not_a_block"), out.refusal());
    }

    @Test
    void stoneNeedsAPickaxeToBeQuick() {
        Map<Cell, String> stone = ground(63, 56, "stone", 2);
        assertTrue(plan(stone, Map.of()).refusal().contains("slow"));
        Burrow.Plan p = planned(stone, Map.of(M + "stone_pickaxe", 1));
        assertEquals(M + "cobblestone", p.item());
        assertEquals(List.of(M + "stone_pickaxe", M + "stone_pickaxe", M + "stone_pickaxe"), p.tools());
        assertEquals(3 * 1.5 * 30 / 4.0, p.ticks(), 1e-9);
    }

    @Test
    void theFastestToolOfTheRightKindIsChosen() {
        Burrow.Plan p = planned(ground(63, 56, "stone", 2),
                Map.of(M + "wooden_pickaxe", 1, M + "iron_pickaxe", 1, M + "diamond_axe", 1, M + "stone_pickaxe", 1));
        assertEquals(M + "iron_pickaxe", p.tools().get(0));
    }

    @Test
    void aHandDigHasNoToolAndOnlyAHarvestingToolIsFastOnStone() {
        Burrow.Plan p = planned(ground(), Map.of(M + "stone_pickaxe", 1));
        assertEquals(Arrays.asList(null, null, null), p.tools());
        assertEquals(3 * 0.5 * 30, p.ticks(), 1e-9);
        assertNull(p.sealTool());
    }

    @Test
    void theSealIsBrokenWithTheToolThatCutsItBest() {
        Burrow.Plan p = planned(ground(), Map.of(M + "cobblestone", 1, M + "stone_pickaxe", 1));
        assertEquals(M + "stone_pickaxe", p.sealTool());
    }

    @Test
    void bedrockIsNeverDug() {
        Map<Cell, String> cells = ground();
        cells.put(at(0, 61, 0), M + "bedrock");
        assertTrue(plan(cells, Map.of()).refusal().contains("slow"));
    }

    @Test
    void noSealBlockAtAllIsNoShelter() {
        // sand would fall into the hole, and no other block is held
        Map<Cell, String> sand = ground(63, 56, "sand", 2);
        for (int y = 56; y < 61; y++) {
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) sand.put(at(x, y, z), M + "stone");
        }
        Burrow.Outcome out = plan(sand, Map.of(M + "stone_pickaxe", 1, M + "sand", 5));
        assertTrue(out.refusal().contains("seal"), out.refusal());
    }

    @ParameterizedTest
    @ValueSource(strings = {"snow", "short_grass", "white_carpet"})
    void whatFillsTheFeetCellIsClearedFirst(String block) {
        // live, Nov 23: standing in one layer of snow, every dig below failed no_line_of_sight
        Map<Cell, String> cells = ground();
        cells.put(FEET, M + block);
        Burrow.Plan p = planned(cells, Map.of());
        assertEquals(List.of(FEET), p.clear());
        assertEquals(List.of(at(0, 63, 0), at(0, 62, 0), at(0, 61, 0)), p.digs());
        assertEquals(3, p.tools().size());
        assertEquals(List.of(), planned(ground(), Map.of()).clear());
    }

    @Test
    void theClearedCellCountsInTheDiggingTimeButItsDropIsNoSeal() {
        Map<Cell, String> cells = ground(63, 56, "sand", 2);
        for (int y = 56; y < 61; y++) {
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) cells.put(at(x, y, z), M + "stone");
        }
        cells.put(FEET, M + "snow");
        // snow drops a snowball; it is no block, and sand falls: still no seal
        assertTrue(plan(cells, Map.of(M + "stone_pickaxe", 1)).refusal().contains("seal"));
        assertTrue(planned(cells, Map.of(M + "stone_pickaxe", 1, M + "dirt", 1)).ticks() > 0);
    }

    @Test
    void standingInWaterIsNoPlaceToBurrow() {
        Map<Cell, String> cells = ground();
        cells.put(FEET, WATER);
        assertTrue(plan(cells, Map.of()).refusal().contains("water"));
    }

    @Test
    void theSealNeedsASideToBePlacedAgainst() {
        Map<Cell, String> cells = ground();
        for (Cell side : List.of(at(1, 63, 0), at(-1, 63, 0), at(0, 63, 1), at(0, 63, -1))) cells.put(side, AIR);
        Burrow.Outcome out = plan(cells, Map.of(M + "dirt", 1));
        assertTrue(out.refusal().contains("seal"), out.refusal());
    }

    // --- running it -------------------------------------------------------------------------------------------

    /** A body whose digs fall it one block (after {@code fallAfter} polls of its pose) and whose place puts the seal. */
    private static final class Dug {
        final List<String> calls = new ArrayList<>();
        final Map<String, String> fail = new HashMap<>();
        final Body body;
        double y = FEET.y();
        int polls;
        boolean falls = true;
        int fallAfter;
        /** The action the next break returns when it is to stay running for some ticks. */
        int breakTicks;
        private ActionHandle pending;
        private int left;
        private Runnable onSettle;

        Dug() {
            body = (Body) Proxy.newProxyInstance(Body.class.getClassLoader(), new Class<?>[] {Body.class}, (proxy, m, args) -> {
                switch (m.getName()) {
                    case "pose" -> {
                        polls++;
                        return new Pose(0.5, y, 0.5, 0, 0, true);
                    }
                    case "breakBlock" -> {
                        Cell c = (Cell) args[0];
                        calls.add("break " + c.text() + " " + args[1]);
                        String why = fail.get("break " + c.text());
                        if (why != null) return ActionHandle.failed(why, "");
                        ActionHandle h = new ActionHandle();
                        Runnable settle = () -> {
                            if (falls) y = c.y();
                            h.done("");
                        };
                        if (breakTicks == 0) settle.run();
                        else {
                            pending = h;
                            left = breakTicks;
                            onSettle = settle;
                        }
                        return h;
                    }
                    case "placeBlock" -> {
                        Cell c = (Cell) args[0];
                        calls.add("place " + c.text() + " " + args[1]);
                        String why = fail.get("place " + c.text());
                        return why != null ? ActionHandle.failed(why, "") : done();
                    }
                    case "cancel" -> {
                        calls.add("cancel");
                        return null;
                    }
                    case "toString" -> {
                        return "Dug";
                    }
                    default -> throw new UnsupportedOperationException(m.getName());
                }
            });
        }

        private static ActionHandle done() {
            ActionHandle h = new ActionHandle();
            h.done("");
            return h;
        }

        /** Runs the task one tick at a time; returns the tick it ended on, or -1 after {@code max}. */
        Task.Status run(Task t, int max) {
            for (int tick = 0; tick < max; tick++) {
                if (pending != null && --left <= 0) {
                    onSettle.run();
                    pending = null;
                }
                Task.Status s = t.tick(tick);
                if (s != Task.Status.RUNNING) return s;
            }
            return Task.Status.RUNNING;
        }
    }

    private static Burrow.Plan stocked() {
        return planned(ground(), Map.of(M + "cobblestone", 2));
    }

    @Test
    void digAndSeal() {
        Dug d = new Dug();
        Task t = Burrow.digIn(d.body, stocked());
        assertEquals(Task.Status.DONE, d.run(t, 5));
        assertEquals(List.of("break 0,63,0 null", "break 0,62,0 null", "break 0,61,0 null",
                "place 0,63,0 minecraft:cobblestone"), d.calls);
    }

    @Test
    void nothingIsSentToTheBodyBeforeTheFirstTick() {
        Dug d = new Dug();
        Burrow.digIn(d.body, stocked());
        assertEquals(List.of(), d.calls);
    }

    @Test
    void theFeetCellIsClearedBeforeTheDigsWithoutADrop() {
        Map<Cell, String> cells = ground();
        cells.put(FEET, M + "snow");
        Dug d = new Dug();
        d.falls = false;
        // the clear breaks the snow without the body falling: the first drop is the first dig's
        Task t = Burrow.digIn(d.body, planned(cells, Map.of()));
        d.run(t, 1);
        assertEquals(List.of("break 0,64,0 null", "break 0,63,0 null"), d.calls.subList(0, 2));
    }

    @Test
    void aFailedDigStopsAndSaysWhy() {
        Dug d = new Dug();
        d.fail.put("break 0,62,0", "entity_in_way");
        Task t = Burrow.digIn(d.body, stocked());
        assertEquals(Task.Status.FAILED, d.run(t, 5));
        assertEquals("entity_in_way", t.reason());
        assertTrue(d.calls.stream().noneMatch(c -> c.startsWith("place")));
    }

    @Test
    void aFailedSealSaysWhy() {
        Dug d = new Dug();
        d.fail.put("place 0,63,0", "no_support_face");
        Task t = Burrow.digIn(d.body, stocked());
        assertEquals(Task.Status.FAILED, d.run(t, 5));
        assertEquals("no_support_face", t.reason());
    }

    @Test
    void aBodyThatDidNotDropIsNotSealedIn() {
        Dug d = new Dug();
        d.falls = false;
        Task t = Burrow.digIn(d.body, stocked());
        assertEquals(Task.Status.FAILED, d.run(t, 100));
        assertEquals("did_not_drop", t.reason());
        assertEquals(1, d.calls.size());
    }

    @Test
    void theBodyHasTwentyTicksToFallIntoTheCell() {
        // lands on the last tick it is looked at: the next dig is started, and that one never lands
        assertEquals(2, fallAt(Burrow.DROP_WAIT_TICKS - 1));
        // one tick later is too late
        assertEquals(1, fallAt(Burrow.DROP_WAIT_TICKS));
    }

    /** The calls made when the body lands in the first cell on the given tick and falls no more. */
    private static int fallAt(int landing) {
        Dug d = new Dug();
        d.falls = false;
        Task t = Burrow.digIn(d.body, stocked());
        Task.Status s = Task.Status.RUNNING;
        for (int tick = 0; tick < 100 && s == Task.Status.RUNNING; tick++) {
            if (tick == landing) d.y = 63;
            s = t.tick(tick);
        }
        assertEquals(Task.Status.FAILED, s);
        assertEquals("did_not_drop", t.reason());
        return d.calls.size();
    }

    @Test
    void aSlowDigIsWaitedFor() {
        Dug d = new Dug();
        d.breakTicks = 7;
        Task t = Burrow.digIn(d.body, stocked());
        assertEquals(Task.Status.RUNNING, d.run(t, 6));
        assertEquals(1, d.calls.size());
        assertEquals(Task.Status.DONE, d.run(t, 100));
        assertEquals(4, d.calls.size());
    }

    @Test
    void aCancelledDigEndsCancelled() {
        Dug d = new Dug();
        d.breakTicks = 50;
        Task t = Burrow.digIn(d.body, stocked());
        t.tick(0);
        t.cancel();
        assertEquals("cancelled", t.reason());
        assertEquals(Task.Status.FAILED, t.tick(1));
    }

    @Test
    void digOutBreaksTheSeal() {
        Dug d = new Dug();
        Task t = Burrow.digOut(d.body, stocked());
        assertEquals(Task.Status.DONE, d.run(t, 3));
        assertEquals(List.of("break 0,63,0 null"), d.calls);
    }

    @Test
    void digOutSaysWhyItFailed() {
        Dug d = new Dug();
        d.fail.put("break 0,63,0", "wrong_tool");
        Task t = Burrow.digOut(d.body, stocked());
        assertEquals(Task.Status.FAILED, d.run(t, 3));
        assertEquals("wrong_tool", t.reason());
    }

    /** The whole thing on the simulator: a body that digs down, falls, seals itself in and digs out again. */
    @Test
    void aSimulatedBodyBurrowsAndComesOut() {
        SimWorld world = new SimWorld();
        world.fill(new Box(at(-3, 50, -3), at(3, 63, 3)), M + "dirt");
        Simulation sim = new Simulation(world);
        var body = sim.addBody("a", FEET, Map.of(M + "cobblestone", 2, M + "stone_pickaxe", 1));
        Burrow.Outcome out = Burrow.plan(world, FEET, body.inventory());
        assertTrue(out.ok(), out::refusal);

        Task in = Burrow.digIn(body, out.plan());
        Task.Status s = Task.Status.RUNNING;
        for (int i = 0; i < 600 && s == Task.Status.RUNNING; i++) {
            sim.step();
            s = in.tick(sim.tick());
        }
        assertEquals(Task.Status.DONE, s, in.reason());
        assertEquals(M + "cobblestone", world.state(at(0, 63, 0)));
        assertEquals(at(0, 61, 0), body.feet());

        Task outTask = Burrow.digOut(body, out.plan());
        s = Task.Status.RUNNING;
        for (int i = 0; i < 600 && s == Task.Status.RUNNING; i++) {
            sim.step();
            s = outTask.tick(sim.tick());
        }
        assertEquals(Task.Status.DONE, s, outTask.reason());
        assertEquals(AIR, world.state(at(0, 63, 0)));
    }

    @Test
    void aSimulatedDigOfAnEmptiedCellFailsWithTheBodysReason() {
        SimWorld world = new SimWorld();
        world.fill(new Box(at(-3, 50, -3), at(3, 63, 3)), M + "dirt");
        Simulation sim = new Simulation(world);
        var body = sim.addBody("a", FEET, Map.of(M + "cobblestone", 2));
        Burrow.Outcome out = Burrow.plan(world, FEET, body.inventory());
        world.set(at(0, 62, 0), AIR);
        Task in = Burrow.digIn(body, out.plan());
        Task.Status s = Task.Status.RUNNING;
        for (int i = 0; i < 600 && s == Task.Status.RUNNING; i++) {
            sim.step();
            s = in.tick(sim.tick());
        }
        assertEquals(Task.Status.FAILED, s);
        assertEquals(SimReasons.NOTHING_TO_BREAK, in.reason());
        assertEquals(M + "dirt", world.state(at(0, 62, 1)));
    }
}
