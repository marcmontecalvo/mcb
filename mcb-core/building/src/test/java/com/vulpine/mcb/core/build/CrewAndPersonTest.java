package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimHuman;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Several bodies and a person on one house (#78). Whatever the person does, the house ends as drawn, nobody stalls and nobody
 * is hurt: the job compares the world with the drawing and does not care who placed what.
 */
class CrewAndPersonTest {
    private static final String PLANKS = BuildSimTest.PLANKS, STONE = "minecraft:stone";
    /** The person goes home at this tick. */
    private static final int LEAVES = 700;
    private static final int SEEDS = 6;
    /** A walk may take the four blocks from the roof to the ground in one step, which costs half a heart. */
    private static final double OFF_THE_ROOF = 19.0;

    /** The hut with a roof on it. */
    private static Map<Cell, String> house() {
        Map<Cell, String> cells = new LinkedHashMap<>(BuildSimTest.hut());
        cells.keySet().removeIf(c -> c.y() == 68);
        for (int x = 0; x <= 6; x++) for (int z = 0; z <= 6; z++) cells.put(new Cell(x, 68, z), PLANKS);
        return cells;
    }

    private static void builds(int bodies, IntFunction<SimHuman> person) {
        assertAll(java.util.stream.IntStream.range(0, SEEDS).mapToObj(seed -> () -> {
            Map<Cell, String> house = house();
            SimWorld w = BuildSimTest.floor();
            w.putContainer(BuildSimTest.CHEST, "minecraft:chest", Map.of(PLANKS, 640, "minecraft:oak_log", 64, "minecraft:scaffolding", 128,
                "minecraft:iron_pickaxe", 4));
            SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults(), List.of(BuildSimTest.CHEST));
            for (int i = 0; i < bodies; i++) b.add("b" + i, new Cell(-6 + i, 65, -2), Map.of("minecraft:iron_axe", 1));
            SimHuman human = person.apply(seed);
            b.sim.addHuman(human);
            b.start();
            b.run(6000);
            String how = "seed " + seed + ": " + b.job.snapshot() + " person: " + human.log();
            assertEquals(JobStatus.DONE, b.job.status(), how);
            house.forEach((c, s) -> assertEquals(BlockState.canonical(s), w.state(c), c.text() + " " + how));
            assertTrue(b.job.board().scaffolds().isEmpty(), how);
            // a walk whose way five others keep building over may run out of time once; the body goes on with something else
            b.job.stats().forEach((id, st) -> assertTrue(st.stalls <= 1, id + " " + how));
            for (SimBody body : b.sim.bodies()) assertTrue(body.vitals().health() >= OFF_THE_ROOF, body.id() + " " + how);
        }));
    }

    /** Walks about the site: into the doorway, through the room, along the walls. */
    private static SimHuman wanders(SimHuman human, int seed) {
        Random random = new Random(seed);
        List<Cell> spots = List.of(new Cell(3, 65, 0), new Cell(3, 65, 3), new Cell(1, 65, 1), new Cell(5, 65, 5), new Cell(3, 65, -1), new Cell(-1, 65, 3),
            new Cell(7, 65, 6), new Cell(-3, 65, -3));
        for (int at = 20; at < LEAVES; at += 45) human.at(at).moveTo(spots.get(random.nextInt(spots.size())));
        return human.at(LEAVES).logout();
    }

    @ParameterizedTest
    @CsvSource({"1", "3", "4"})
    void aPersonWhoHelps(int bodies) {
        builds(bodies, seed -> wanders(SimHuman.helpful("helper", new Cell(3, 65, 3), seed, house(), 15), seed));
    }

    @ParameterizedTest
    @CsvSource({"1", "3", "4"})
    void aPersonWhoGetsItWrongAndBreaksThings(int bodies) {
        builds(bodies, seed -> wanders(SimHuman.clumsy("clumsy", new Cell(3, 65, 3), seed, house(), List.of(STONE, PLANKS, "minecraft:air"), 25), seed));
    }

    @ParameterizedTest
    @CsvSource({"3", "4"})
    void aPersonWhoStandsInTheWay(int bodies) {
        builds(bodies, seed -> wanders(SimHuman.scripted("guest", new Cell(3, 65, 0)), seed));
    }

    /** The person needs planks too: takes most of the chest, and brings them back later. */
    @ParameterizedTest
    @CsvSource({"1", "3"})
    void aPersonWhoBorrowsFromTheChest(int bodies) {
        builds(bodies, seed -> wanders(SimHuman.scripted("borrower", new Cell(-3, 65, -3)), seed)
            .at(30 + 20 * seed).take(BuildSimTest.CHEST, Map.of(PLANKS, 640)).at(400 + 20 * seed).put(BuildSimTest.CHEST, Map.of(PLANKS, 640)));
    }

    /** A creeper in all but name: a corner of the house is gone at once, twice, whatever stood there. */
    @ParameterizedTest
    @CsvSource({"1", "3"})
    void aHoleBlownIntoTheHouse(int bodies) {
        builds(bodies, seed -> {
            SimHuman blast = SimHuman.scripted("creeper", new Cell(-9, 65, -9));
            for (int at : new int[] {150 + 30 * seed, 420}) {
                int x0 = seed % 2 * 4, z0 = seed / 2 % 2 * 4;
                blast.at(at);
                for (int x = x0; x < x0 + 3; x++) for (int y = 65; y <= 68; y++) for (int z = z0; z < z0 + 3; z++) blast.breakBlock(new Cell(x, y, z));
            }
            return blast;
        });
    }

    /** Nobody can take obsidian out without a diamond pickaxe: the house is not called done with it in the wall. */
    @Test
    void aWrongBlockNobodyHasTheToolForIsNamed() {
        Map<Cell, String> house = house();
        SimWorld w = BuildSimTest.floor();
        w.putContainer(BuildSimTest.CHEST, "minecraft:chest", Map.of(PLANKS, 128, "minecraft:oak_log", 16, "minecraft:scaffolding", 64));
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults(), List.of(BuildSimTest.CHEST));
        for (int i = 0; i < 3; i++) b.add("b" + i, new Cell(-6 + i, 65, -2), Map.of());
        Cell wrong = new Cell(0, 66, 3);
        b.sim.addHuman(SimHuman.scripted("prankster", new Cell(-3, 65, 5)).at(5).place(wrong, "minecraft:obsidian"));
        b.start();
        b.run(6000);
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(wrong.text() + ": needs minecraft:diamond_pickaxe", b.job.snapshot().get("stall_reason"), String.valueOf(b.job.snapshot()));
        house.forEach((c, s) -> { if (!c.equals(wrong)) assertEquals(BlockState.canonical(s), w.state(c), c.text()); });
    }
}
