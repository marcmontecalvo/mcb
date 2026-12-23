package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.ShapeTable;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Creative bodies pour water and lava where the plan has them. */
class PouredBuildTest {
    private static final String STONE = "minecraft:stone", GLASS = "minecraft:glass", WATER = "minecraft:water[level=0]", LAVA = "minecraft:lava[level=0]";

    private final SimWorld world = SimWorld.sparse().rest(cell -> "minecraft:air");
    private final Simulation sim = new Simulation(world);
    private final Map<Cell, String> targets = new LinkedHashMap<>();
    private final List<String> order = new ArrayList<>();
    /** Poured with a wall beside it still missing. */
    private final List<Cell> leaks = new ArrayList<>();
    private CreativeBuildJob job;

    @BeforeEach
    void ground() {
        world.fill(Box.of(new Cell(-16, 0, -16), new Cell(24, 0, 24)), "minecraft:dirt");
        sim.hub().onError((failed, where, error) -> {
            throw new AssertionError(where, error);
        });
    }

    private void want(int x, int y, int z, String state) {
        targets.put(new Cell(x, y, z), "minecraft:" + state);
    }

    /** A tank with its floor at y 1, {@code wide} cells across and {@code deep} deep inside. */
    private void tank(int wide, int deep, String fluid) {
        for (Cell cell : Box.of(new Cell(0, 1, 0), new Cell(wide + 1, deep + 1, wide + 1))) {
            boolean inside = cell.y() > 1 && cell.x() > 0 && cell.x() <= wide && cell.z() > 0 && cell.z() <= wide;
            targets.put(cell, inside ? fluid : GLASS);
        }
    }

    private void build(int bodies, int ticks) {
        for (int i = 0; i < bodies; i++) sim.addBody("b" + i, new Cell(-4, 1, 2 * i), Map.of()).creative(true);
        job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets, Map.of(), world.entities());
        world.listen(job.changes());
        world.listen((cell, before, after) -> {
            order.add(after);
            for (Face face : Face.values()) {
                Cell beside = face.step(cell);
                if (after.equals(WATER) && GLASS.equals(targets.get(beside)) && !GLASS.equals(world.state(beside))) leaks.add(cell);
            }
        });
        sim.start(job);
        sim.runUntil(s -> job.status().terminal(), ticks);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        targets.forEach((cell, state) -> assertTrue(BlockMatch.matches(state, world.state(cell)),
                () -> cell + " wants " + state + " has " + world.state(cell)));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void aPoolIsPouredWhenItsWallsStand(int bodies) {
        tank(3, 1, WATER);
        build(bodies, 2000);
        assertEquals(List.of(), leaks);
    }

    /** The inside of the upper layers has nothing to pour against. */
    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void aDeepPoolFillsInTheMiddle(int bodies) {
        tank(5, 3, WATER);
        build(bodies, 4000);
        assertTrue(!order.contains("minecraft:dirt"), "no filler in the pool");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void aDeepPitOfLavaTakesABucketForEveryCell(int bodies) {
        tank(4, 2, LAVA);
        build(bodies, 4000);
    }

    @Test
    void aClosedTankIsFilled() {
        tank(2, 2, WATER);
        for (Cell cell : Box.of(new Cell(0, 4, 0), new Cell(3, 4, 3))) targets.put(cell, STONE);
        build(1, 3000);
    }

    @Test
    void whatDoesNotFillByItselfIsPoured() {
        tank(3, 1, WATER);
        targets.forEach(world::set);
        world.set(new Cell(2, 2, 2), "minecraft:air"); // and nothing stirs the water
        build(1, 1000);
    }

    @Test
    void waterGoesIntoBlocksThatHoldIt() {
        want(0, 1, 0, "oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=true]");
        want(2, 1, 0, "oak_trapdoor[facing=east,half=bottom,open=true,powered=false,waterlogged=true]");
        want(4, 1, 0, "oak_slab[type=top,waterlogged=true]");
        want(6, 1, 0, "oak_fence[east=false,north=false,south=false,waterlogged=true,west=false]");
        want(8, 1, 0, "red_candle[candles=3,lit=false,waterlogged=true]");
        build(1, 1000);
    }

    @Test
    void aFallComesFromItsSource() {
        for (int y = 1; y <= 4; y++) want(0, y, 0, "stone");
        want(1, 4, 0, "water[level=0]");
        for (int y = 1; y <= 3; y++) want(1, y, 0, "water[level=8]");
        build(1, 1000);
    }

    @Test
    void plantsGoIntoTheWaterThatIsPouredForThem() {
        tank(3, 3, WATER);
        for (int x = 1; x <= 3; x++) for (int z = 1; z <= 3; z++) want(x, 1, z, "dirt");
        want(1, 2, 1, "kelp_plant");
        want(1, 3, 1, "kelp[age=3]");
        want(2, 2, 2, "tall_seagrass[half=lower]");
        want(2, 3, 2, "tall_seagrass[half=upper]");
        want(3, 2, 3, "seagrass");
        want(3, 2, 1, "sea_pickle[pickles=3,waterlogged=true]");
        want(1, 2, 3, "tube_coral[waterlogged=true]");
        build(1, 4000);
    }

    @Test
    void caneWaitsForTheWaterBesideIt() {
        world.fill(Box.of(new Cell(-2, -1, -2), new Cell(3, -1, 2)), "minecraft:dirt");
        want(0, 0, 0, "water[level=0]");
        want(1, 0, 0, "sand");
        want(1, 1, 0, "sugar_cane[age=0]");
        want(1, 2, 0, "sugar_cane[age=0]");
        build(1, 1000);
        assertTrue(order.indexOf(WATER) < order.indexOf("minecraft:sugar_cane"), order.toString());
    }

    @Test
    void theLabsPool() {
        targets.putAll(Template.load(HouseTest.schematics().resolve("pool.build.json"), new Cell(0, 1, 0)).cells());
        build(2, 2000);
    }
}
