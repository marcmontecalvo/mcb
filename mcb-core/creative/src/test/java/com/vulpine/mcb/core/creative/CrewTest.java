package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Several creative bodies on one build: they share the work and never touch each other. */
class CrewTest {
    private static final String STONE = "minecraft:stone";
    private static final String AIR = "minecraft:air";

    private final SimWorld world = SimWorld.sparse().rest(cell -> AIR);
    private final Simulation sim = new Simulation(world);
    private final Map<Cell, String> targets = new LinkedHashMap<>();
    private final List<SimBody> crew = new ArrayList<>();
    private CreativeBuildJob job;

    @BeforeEach
    void ground() {
        world.fill(Box.of(new Cell(-16, 0, -16), new Cell(40, 0, 40)), "minecraft:dirt");
        sim.hub().onError((failed, where, error) -> {
            throw new AssertionError(where, error);
        });
    }

    private void want(Box box, String state) {
        for (Cell cell : box) targets.put(cell, state);
    }

    private void crew(int n) {
        for (int i = 0; i < n; i++) {
            crew.add(sim.addBody("bot" + i, new Cell(-4, 1, 2 * i), Map.of()).creative(true));
        }
    }

    private void start() {
        job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets, Map.of(), world.entities());
        world.listen(job.changes());
        sim.start(job);
    }

    /** Runs to the end; no two bodies are ever in one place. Returns the ticks it took. */
    private int run(int limit) {
        int[] ticks = {0};
        sim.runUntil(s -> {
            ticks[0]++;
            apart(crew);
            return job.status().terminal();
        }, limit);
        return ticks[0];
    }

    static void apart(List<SimBody> crew) {
        for (int i = 0; i < crew.size(); i++) {
            for (int j = 0; j < i; j++) {
                Pose a = crew.get(i).pose();
                Pose b = crew.get(j).pose();
                boolean touch = Math.abs(a.x() - b.x()) < .6 && Math.abs(a.z() - b.z()) < .6
                        && Math.abs(a.y() - b.y()) < 1.8;
                assertTrue(!touch, () -> "bodies touch: " + a + " " + b);
            }
        }
    }

    private void assertBuilt() {
        targets.forEach((cell, state) -> assertTrue(BlockMatch.matches(state, world.state(cell)),
                () -> cell + " wants " + state + " has " + world.state(cell) + "\n" + job.snapshot()));
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
    }

    @SuppressWarnings("unchecked")
    private int placedBy(String id) {
        return (int) ((Map<String, Map<String, Object>>) job.snapshot().get("bodies")).get(id).get("placed");
    }

    private int solidBlock(int bodies) {
        want(Box.of(new Cell(0, 1, 0), new Cell(19, 3, 19)), STONE);
        crew(bodies);
        start();
        int ticks = run(4_000);
        assertBuilt();
        return ticks;
    }

    /** Nothing but ground is near it: no flight comes past. */
    @Test
    void aRoomDeepInTheGroundIsFound() {
        world.fill(Box.of(new Cell(-16, 0, -16), new Cell(64, 40, 64)), STONE);
        want(Box.of(new Cell(20, 14, 20), new Cell(21, 15, 21)), "minecraft:air");
        targets.put(new Cell(63, 41, 20), STONE);
        for (int i = 0; i < 2; i++) crew.add(sim.addBody("bot" + i, new Cell(-4, 41, 2 * i), Map.of()).creative(true));
        start();
        run(4_000);
        assertBuilt();
        assertEquals(STONE, world.state(new Cell(20, 30, 20)));
    }

    /** One body to a plot left the others with nothing to do while it built the last one alone. */
    @Test
    void theLastPlotIsShared() {
        want(Box.of(new Cell(0, 1, 0), new Cell(12, 12, 12)), STONE);
        targets.put(new Cell(60, 1, 5), STONE);
        world.fill(Box.of(new Cell(41, 0, 0), new Cell(64, 0, 40)), "minecraft:dirt");
        crew(4);
        start();
        run(4_000);
        assertBuilt();
        for (int i = 0; i < 4; i++) {
            String id = "bot" + i;
            assertTrue(placedBy(id) > 250, () -> id + " placed " + placedBy(id));
        }
    }

    /** The way in is dug once: closing it after every block took a dig for each. */
    @Test
    void aBuriedRoomIsHollowedInOneVisit() {
        Box room = Box.of(new Cell(20, 2, 20), new Cell(24, 3, 23));
        world.fill(Box.of(new Cell(14, 1, 14), new Cell(30, 9, 30)), STONE);
        want(room, "minecraft:air");
        targets.put(new Cell(22, 2, 21), "minecraft:torch");
        targets.put(new Cell(60, 1, 20), STONE); // a wide site
        world.fill(Box.of(new Cell(41, 0, 0), new Cell(64, 0, 40)), "minecraft:dirt");
        crew(2);
        start();
        run(3_000);
        assertBuilt();
        assertEquals(STONE, world.state(new Cell(22, 5, 21)));
        @SuppressWarnings("unchecked")
        int broken = ((Map<String, Map<String, Object>>) job.snapshot().get("bodies")).values().stream()
                .mapToInt(b -> (int) b.get("broken")).sum();
        assertTrue(broken < 40 + 30, () -> "broke " + broken + " blocks for a room of 40");
    }

    @Test
    void oneBodyIsTheMeasure() {
        assertTrue(solidBlock(1) < 2_200);
    }

    @Test
    void twoBodiesShareTheWork() {
        assertTrue(solidBlock(2) < 1_300);
        assertTrue(placedBy("bot0") > 450 && placedBy("bot1") > 450, () -> job.snapshot().toString());
    }

    @Test
    void tenBodiesShareTheWork() {
        int took = solidBlock(10);
        assertTrue(took < 500, "took " + took);
        for (int i = 0; i < 10; i++) assertTrue(placedBy("bot" + i) > 60, () -> job.snapshot().toString());
    }

    @Test
    void theyAllGoHome() {
        want(Box.of(new Cell(0, 1, 0), new Cell(9, 3, 9)), STONE);
        crew(3);
        start();
        run(1_000);
        assertBuilt();
        for (int i = 0; i < 3; i++) assertEquals(new Cell(-4, 1, 2 * i), crew.get(i).feet());
    }

    @Test
    void theyClearTogetherToo() {
        world.fill(Box.of(new Cell(0, 1, 0), new Cell(11, 4, 11)), "minecraft:dirt");
        want(Box.of(new Cell(0, 1, 0), new Cell(11, 4, 11)), AIR);
        want(Box.of(new Cell(0, 1, 0), new Cell(11, 1, 11)), STONE);
        crew(4);
        start();
        run(2_000);
        assertBuilt();
    }

    /** The mansion's last blocks were never placed: one flew to a stand whose view another hovered in, over and over. */
    @Test
    void aStandBehindSomebodyWhoHoversIsNoStand() {
        world.fill(Box.of(new Cell(5, 1, 5), new Cell(5, 3, 5)), STONE);
        targets.put(new Cell(5, 2, 6), "minecraft:stone_button[face=wall,facing=south,powered=false]");
        crew.add(sim.addBody("bot0", new Cell(5, 1, 12), Map.of()).creative(true));
        crew.add(sim.addBody("bot1", new Cell(5, 1, 8), Map.of()).creative(true));
        start();
        job.suspend("bot1", "test");
        run(200);
        assertTrue(BlockMatch.matches(targets.get(new Cell(5, 2, 6)), world.state(new Cell(5, 2, 6))), () -> job.snapshot().toString());
    }

    /** One doorway is the only way in and out, and nobody is shut in. */
    @Test
    void aRoomWithOneDoorway() {
        want(Box.of(new Cell(0, 1, 0), new Cell(8, 5, 8)), STONE);
        want(Box.of(new Cell(1, 1, 1), new Cell(7, 4, 7)), AIR);
        want(Box.of(new Cell(0, 1, 4), new Cell(0, 2, 4)), AIR);
        for (int x = 1; x < 8; x += 2) want(Box.of(new Cell(x, 1, 7), new Cell(x, 1, 7)), "minecraft:torch");
        for (int x = 1; x < 8; x += 2) want(Box.of(new Cell(x, 4, 4), new Cell(x, 4, 4)), "minecraft:lantern[hanging=true]");
        crew(4);
        start();
        run(2_000);
        assertBuilt();
        Spaces exits = new Spaces(new Air(sim.reachWorld()), job.watchBox());
        crew.forEach(body -> assertTrue(exits.open(body.feet())));
    }

    /** What nothing else gets to is dug to and repaired, by one while the others go on. */
    @Test
    void sealedCellsAreReachedWithACrew() {
        world.fill(Box.of(new Cell(0, 1, 0), new Cell(16, 7, 6)), STONE);
        world.set(new Cell(3, 4, 3), AIR);
        world.set(new Cell(13, 4, 3), AIR);
        want(Box.of(new Cell(0, 1, 0), new Cell(16, 7, 6)), STONE);
        crew(3);
        start();
        run(2_000);
        assertBuilt();
    }

    @Test
    void floatingBlocksGetTheirBridgesAndLoseThemAgain() {
        for (int i = 0; i < 4; i++) want(Box.of(new Cell(6 * i, 6, 3), new Cell(6 * i, 6, 3)), STONE);
        crew(3);
        start();
        run(2_000);
        assertBuilt();
        for (int i = 0; i < 4; i++) {
            for (int y = 1; y < 6; y++) assertEquals(AIR, world.state(new Cell(6 * i, y, 3)));
        }
    }

    @Test
    void theOthersFinishWhenOneLeavesInTheMiddleOfARepair() {
        world.fill(Box.of(new Cell(0, 1, 0), new Cell(6, 7, 6)), STONE);
        world.set(new Cell(3, 4, 3), AIR);
        want(Box.of(new Cell(0, 1, 0), new Cell(6, 7, 6)), STONE);
        crew(2);
        start();
        String[] digger = {null};
        sim.runUntil(s -> {
            for (SimBody body : crew) if (body.breaking().isPresent()) digger[0] = body.id();
            return digger[0] != null && job.snapshot().get("focus") != null;
        }, 500);
        for (int i = 0; i < 3; i++) sim.step();
        job.leave(digger[0]);
        run(1_500);
        assertBuilt();
    }

    @Test
    void oneThatJoinsLateGetsAShare() {
        want(Box.of(new Cell(0, 1, 0), new Cell(19, 3, 19)), STONE);
        crew(1);
        start();
        for (int i = 0; i < 100; i++) sim.step();
        SimBody late = sim.addBody("late", new Cell(-4, 1, 10), Map.of()).creative(true);
        crew.add(late);
        job.join(late);
        run(3_000);
        assertBuilt();
        assertTrue(placedBy("late") > 300, () -> job.snapshot().toString());
    }

    @Test
    void aSurvivalBodyStandsAsideWhileTheOthersBuild() {
        want(Box.of(new Cell(0, 1, 0), new Cell(5, 3, 5)), STONE);
        crew(1);
        crew.add(sim.addBody("walker", new Cell(-4, 1, 6), Map.of()));
        start();
        run(1_000);
        assertBuilt();
        assertEquals(0, placedBy("walker"));
    }

    @SuppressWarnings("unchecked")
    private int ticksOf(String id, String what) {
        return ((Map<String, Map<String, Integer>>) (Map<?, ?>) ((Map<String, Map<String, Object>>) job.snapshot().get("bodies")).get(id))
                .get("ticks").get(what);
    }

    /** It placed two blocks and moved on, over and over, with a floor full of others in reach. */
    @Test
    void oneStopIsGoodForManyBlocks() {
        want(Box.of(new Cell(0, 1, 0), new Cell(19, 1, 19)), STONE);
        crew(1);
        start();
        int took = run(2_000);
        assertBuilt();
        assertTrue(ticksOf("bot0", "flights") < 50, () -> job.snapshot().toString());
        assertTrue(took < 400 + 170, "took " + took);
    }

    @Test
    void blocksArePlacedInFlight() {
        want(Box.of(new Cell(0, 1, 0), new Cell(30, 1, 1)), STONE);
        crew(1);
        start();
        int[] flying = {0};
        int[] before = {0};
        sim.runUntil(s -> {
            int placed = placedBy("bot0");
            flying[0] += placed > before[0] && crew.get(0).busy() ? 1 : 0;
            before[0] = placed;
            return job.status().terminal();
        }, 1_000);
        assertBuilt();
        assertTrue(flying[0] > 15, "placed in flight: " + flying[0]);
    }

    /** One click a tick is the most anybody asks for; slower ones still get every block right. */
    @Test
    void theClicksCanBeSlower() {
        want(Box.of(new Cell(0, 1, 0), new Cell(9, 1, 9)), STONE);
        crew(1);
        start();
        job.clickEvery(4);
        assertTrue(run(2_000) >= 400);
        assertBuilt();
    }

    /** Upside-down stairs under nothing: each holds the next, and each was placed by another body that came from far away. */
    @Test
    void aRowInWhichEachHoldsTheNextIsBuiltByOne() {
        world.fill(Box.of(new Cell(0, 1, 0), new Cell(0, 6, 0)), STONE);
        want(Box.of(new Cell(1, 6, 0), new Cell(16, 6, 0)), STONE);
        crew(4);
        start();
        int took = run(1_000);
        assertBuilt();
        long busy = crew.stream().filter(b -> placedBy(b.id()) > 0).count();
        assertTrue(busy <= 2, () -> job.snapshot().toString());
        assertTrue(took < 150, "took " + took);
    }

    /** On a wide site a hanging block took a flight across all of it at the end: the body that builds beside it does it then. */
    @Test
    void hangingBlocksAreDoneBeforeTheBodyLeaves() {
        world.fill(Box.of(new Cell(-16, 0, -16), new Cell(120, 0, 20)), "minecraft:dirt");
        for (int plot = 0; plot < 6; plot++) {
            want(Box.of(new Cell(16 * plot, 1, 0), new Cell(16 * plot + 9, 2, 9)), STONE);
            targets.put(new Cell(16 * plot + 4, 6, 4), "minecraft:oak_log[axis=y]");
        }
        crew(2);
        start();
        List<Integer> loose = new ArrayList<>();
        int[] ticks = {0};
        sim.runUntil(s -> {
            ticks[0]++;
            for (int plot = 0; plot < 6; plot++) {
                if (!loose.contains(plot) && !AIR.equals(world.state(new Cell(16 * plot + 4, 6, 4)))) loose.add(plot);
            }
            if (loose.size() == 2 && ticks[0] > 0) {
                // The first two are up while most of the site is still to come.
                assertTrue((int) job.snapshot().get("pending") > 400, () -> job.snapshot().toString());
                ticks[0] = Integer.MIN_VALUE;
            }
            return job.status().terminal();
        }, 4_000);
        assertBuilt();
    }

    /** Seen live: with a redstone clock beside it the world was never at rest, and what comes last never had its turn. */
    @Test
    void aClockThatNeverStopsDoesNotKeepTheCrewFromTheEnd() {
        Cell clock = new Cell(8, 1, 8);
        want(Box.of(new Cell(0, 1, 0), new Cell(4, 1, 4)), STONE);
        want(Box.of(new Cell(2, 6, 2), new Cell(4, 6, 2)), STONE); // hangs on nothing: filler has to lead up to it
        crew(3);
        start();
        int[] ticks = {0};
        boolean[] told = {false};
        sim.runUntil(s -> {
            world.set(clock, "minecraft:observer[facing=north,powered=" + (++ticks[0] % 4 < 2) + "]");
            told[0] |= Integer.valueOf(3).equals(((Map<?, ?>) job.snapshot().get("waits")).get("nothing_beside"));
            return job.status().terminal();
        }, 3000);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertTrue(told[0], "the job says what is left waits for");
    }

    /** Seen live: a piston took a block away and brought it back every few seconds, and the crew went after it for good. */
    @Test
    void whatAMachineTakesAwayAndBringsBackIsItsOwn() {
        Cell moved = new Cell(2, 2, 2);
        String block = "minecraft:redstone_block";
        want(Box.of(new Cell(0, 1, 0), new Cell(4, 1, 4)), STONE);
        targets.put(moved, block);
        want(Box.of(new Cell(8, 1, 0), new Cell(13, 12, 5)), STONE);
        crew(2);
        start();
        int[] ticks = {0, 0};
        boolean[] machine = {false};
        world.listen((cell, before, after) -> ticks[1] += cell.equals(moved) && !machine[0] ? 1 : 0);
        sim.runUntil(s -> {
            ticks[0] += ticks[0] > 0 || world.state(moved).equals(block) ? 1 : 0;
            machine[0] = true;
            if (ticks[0] == 10 || ticks[0] > 20 && ticks[0] % 60 == 0) world.set(moved, AIR); // away for a moment, then for longer
            if (ticks[0] == 12 || ticks[0] > 20 && ticks[0] % 60 == 50) world.set(moved, block);
            machine[0] = false;
            return job.status().terminal();
        }, 2000);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(1, ticks[1], "put there once, and never mended");
    }

    /** Seen live (December 30): behind a piston that had been at work already a block was missing, and three digs through it came to nothing. */
    @Test
    void whatAMachineMovesIsTakenOutForTheWayAllTheSame() {
        Cell moved = new Cell(2, 3, 2), behind = new Cell(2, 2, 2);
        want(Box.of(new Cell(1, 1, 1), new Cell(3, 3, 3)), "minecraft:bedrock");
        targets.put(moved, STONE);
        targets.put(behind, STONE);
        want(Box.of(new Cell(8, 1, 0), new Cell(13, 12, 5)), STONE);
        crew(2);
        start();
        int[] ticks = {0};
        sim.runUntil(s -> {
            ticks[0] += ticks[0] > 0 || world.state(moved).equals(STONE) ? 1 : 0;
            if (ticks[0] == 10) world.set(moved, AIR);
            if (ticks[0] == 12) world.set(moved, STONE);
            if (ticks[0] == 14) world.set(behind, AIR);
            return job.status().terminal();
        }, 2000);
        assertTrue(ticks[0] > 14, "the machine had its turn");
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(List.of(STONE, STONE), List.of(world.state(moved), world.state(behind)));
    }

    /** Seen live: the crew cut vines that had grown since, while they went on growing elsewhere. */
    @Test
    void vinesThatSpreadAreLeftAlone() {
        String vine = "minecraft:vine[east=false,north=true,south=false,up=false,west=false]";
        want(Box.of(new Cell(0, 1, 0), new Cell(9, 4, 0)), STONE);
        want(Box.of(new Cell(0, 1, 1), new Cell(9, 4, 1)), AIR);
        targets.put(new Cell(0, 4, 1), vine);
        want(Box.of(new Cell(20, 1, 20), new Cell(23, 12, 23)), STONE);
        crew(2);
        start();
        int[] ticks = {0};
        sim.runUntil(s -> {
            if (++ticks[0] % 10 == 0 && ticks[0] / 10 <= 40) {
                int n = ticks[0] / 10 - 1;
                if (world.state(new Cell(n % 10, 1 + n / 10, 1)).equals(AIR)) world.set(new Cell(n % 10, 1 + n / 10, 1), vine);
            }
            return job.status().terminal();
        }, 1700);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(vine, world.state(new Cell(1, 1, 1)));
    }

    /** Seen live, on the tower: rods of bare copper turned a shade darker one after another, and the crew swapped each for a new one. */
    @Test
    void copperThatAgesIsLeftAlone() {
        String rod = "minecraft:lightning_rod[facing=up,powered=false,waterlogged=false]";
        String older = "minecraft:exposed_lightning_rod[facing=up,powered=false,waterlogged=false]";
        want(Box.of(new Cell(0, 1, 0), new Cell(9, 1, 0)), STONE);
        for (int x = 0; x < 10; x++) targets.put(new Cell(x, 2, 0), rod);
        want(Box.of(new Cell(20, 1, 20), new Cell(23, 12, 23)), STONE);
        crew(2);
        start();
        int[] ticks = {0};
        sim.runUntil(s -> {
            Cell next = new Cell(++ticks[0] / 40 % 10, 2, 0);
            if (ticks[0] % 40 == 0 && world.state(next).equals(rod)) world.set(next, older);
            return job.status().terminal();
        }, 1700);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertTrue(java.util.stream.IntStream.range(0, 10).anyMatch(x -> world.state(new Cell(x, 2, 0)).equals(older)), "aged, and still there");
    }

    /** A click works at once, and moves both halves of a door: none of that is a machine. */
    @Test
    void whatTheCrewItselfTakesOutAndPutsBackIsNoMachine() {
        want(Box.of(new Cell(0, 1, 0), new Cell(6, 5, 6)), STONE);
        want(Box.of(new Cell(1, 2, 1), new Cell(5, 4, 5)), AIR);
        targets.put(new Cell(3, 2, 0), "minecraft:oak_door[facing=south,half=lower,hinge=left,open=false,powered=false]");
        targets.put(new Cell(3, 3, 0), "minecraft:oak_door[facing=south,half=upper,hinge=left,open=false,powered=false]");
        want(Box.of(new Cell(2, 3, 3), new Cell(4, 3, 3)), STONE); // inside, and on nothing
        crew(3);
        start();
        java.util.Set<Cell> taken = new java.util.HashSet<>();
        sim.runUntil(s -> {
            taken.addAll(job.movedByThemselves());
            return job.status().terminal();
        }, 3000);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(java.util.Set.of(), taken);
    }

    /** What is washed away was right once, too, and does not come back by itself. */
    @Test
    void whatIsLostIsPutBack() {
        Cell lost = new Cell(2, 2, 2);
        want(Box.of(new Cell(0, 1, 0), new Cell(4, 1, 4)), STONE);
        targets.put(lost, "minecraft:torch");
        targets.put(new Cell(20, 9, 20), STONE);
        crew(1);
        start();
        sim.runUntil(s -> world.state(lost).equals("minecraft:torch"), 1000);
        sim.step();
        world.set(lost, "minecraft:water[level=3]");
        world.set(lost, AIR);
        sim.runUntil(s -> job.status().terminal(), 1000);
        assertEquals("minecraft:torch", world.state(lost));
    }

    /** Seen live, on the base: a piston pushed an observer away each time it was put back, and each time a farm let its water out. */
    @Test
    void whatAPistonPushesAwayIsNotPutBackForGood() {
        Cell pushed = new Cell(2, 2, 2);
        want(Box.of(new Cell(0, 1, 0), new Cell(6, 1, 6)), STONE);
        targets.put(pushed, "minecraft:redstone_block");
        crew(2);
        start();
        int[] times = {0};
        world.listen((cell, before, after) -> {
            if (!cell.equals(pushed) || !after.equals("minecraft:redstone_block")) return;
            times[0]++;
            world.set(pushed, "minecraft:moving_piston[facing=up,type=sticky]");
            world.set(pushed, AIR);
            world.set(new Cell(5, 1, 5), AIR); // what the water takes with it
        });
        sim.runUntil(s -> job.status().terminal(), 3000);
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals("{2,2,2=piston_moves_it}", job.snapshot().get("failed").toString());
        assertEquals(STONE, world.state(new Cell(5, 1, 5)));
        assertTrue(times[0] <= 3, () -> times[0] + " times");
    }

    /** What was lost while the rest had its second try has one too. */
    @Test
    void whatIsLostInTheSecondTryIsTriedAgain() {
        Cell first = new Cell(2, 2, 2), second = new Cell(5, 2, 5);
        want(Box.of(new Cell(0, 1, 0), new Cell(6, 1, 6)), STONE);
        targets.put(first, STONE);
        targets.put(second, STONE);
        crew(2);
        start();
        Map<Cell, Integer> lost = new java.util.HashMap<>();
        world.listen((cell, before, after) -> {
            boolean late = lost.getOrDefault(first, 0) > 8;
            if (!after.equals(STONE) || !cell.equals(first) && !(cell.equals(second) && late)) return;
            if (lost.merge(cell, 1, Integer::sum) <= 8) world.set(cell, AIR);
            else if (cell.equals(first)) world.set(second, AIR);
        });
        sim.runUntil(s -> job.status().terminal(), 6000);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(9, lost.get(second));
    }
}
