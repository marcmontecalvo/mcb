package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.job.CellLists;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.Pen;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.SimAnimal;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Creative bodies hatch the animals and golems of a build, once their pens are shut. */
class AnimalBuildTest {
    private static final String AIR = "minecraft:air", COW = "minecraft:cow", SHEEP = "minecraft:sheep";
    private static final String FENCE = "minecraft:oak_fence[east=false,north=false,south=false,waterlogged=false,west=false]";

    private final SimWorld world = SimWorld.sparse().rest(cell -> AIR);
    private final Simulation sim = new Simulation(world);
    private final Map<Cell, String> targets = new LinkedHashMap<>();
    private final Map<Cell, CellData> data = new LinkedHashMap<>();
    private CreativeBuildJob job;

    @BeforeEach
    void ground() {
        world.fill(Box.of(new Cell(-24, -4, -24), new Cell(32, 0, 32)), "minecraft:dirt");
        sim.hub().onError((failed, where, error) -> {
            throw new AssertionError(where, error);
        });
        for (Cell cell : Box.of(new Cell(0, 1, 0), new Cell(8, 2, 8))) {
            boolean edge = cell.x() == 0 || cell.x() == 8 || cell.z() == 0 || cell.z() == 8;
            targets.put(cell, edge && cell.y() == 1 ? FENCE : AIR);
        }
    }

    private void animal(String type, Cell cell, String item) {
        targets.putIfAbsent(cell, AIR);
        data.put(cell, CellData.with(data.get(cell), new Animal(type, cell, item)));
    }

    private void start(int bodies) {
        for (int i = 0; i < bodies; i++) sim.addBody("b" + i, new Cell(-4, 1, 2 * i), Map.of()).creative(true);
        job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets, data, world.entities());
        world.listen(job.changes());
        sim.start(job);
    }

    private void build(int bodies) {
        start(bodies);
        sim.runUntil(s -> job.status().terminal(), 4000);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(Map.of(), job.snapshot().get("failed"));
        targets.forEach((cell, state) -> assertTrue(BlockMatch.matches(state, world.state(cell)),
                () -> cell + " wants " + state + " has " + world.state(cell)));
    }

    private List<String> penned() {
        Pen pen = Pen.of(sim.reachWorld(), new Animal(COW, new Cell(4, 1, 4), null), 24);
        return sim.animals().stream().filter(a -> pen.holds(a.feet())).map(SimAnimal::type).sorted().toList();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void theyAreHatchedOnceThePenIsShut(int bodies) {
        animal(COW, new Cell(3, 1, 3), null);
        animal(COW, new Cell(3, 1, 3), null);
        animal(SHEEP, new Cell(5, 1, 6), "minecraft:red_dye");
        build(bodies);
        assertEquals(List.of(COW, COW, SHEEP), penned());
        SimAnimal sheep = sim.animals().stream().filter(a -> a.type().equals(SHEEP)).findFirst().orElseThrow();
        assertTrue(world.entities().near(sheep.feet(), 2).stream().anyMatch(e -> e.has("minecraft:red_dye")));
    }

    /** Its mobs would be in everybody's way, so it gets its egg when all else is done; and a job that goes on after a restart knows that it has it. */
    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void aSpawnerGetsItsMobLastOfAll(int bodies) {
        Cell spawner = new Cell(4, 1, 4);
        targets.put(spawner, "minecraft:spawner");
        data.put(spawner, new CellData(List.of(), null, null, List.of(), List.of(), "minecraft:zombie"));
        animal(COW, new Cell(2, 1, 2), null);
        start(bodies);
        sim.runUntil(s -> !sim.animals().isEmpty(), 4000);
        assertTrue(job.waits().containsKey("spawners_last") || job.status().terminal(), job.waits().toString());
        assertEquals(List.of(), CellLists.list(((Map<?, ?>) job.saved().orElseThrow().progress().get("contents")).get("spawners"), "spawners"));
        sim.runUntil(s -> job.status().terminal(), 4000);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(CellLists.flat(List.of(spawner)), ((Map<?, ?>) job.saved().orElseThrow().progress().get("contents")).get("spawners"));
    }

    /** Seen live, on the base: hoppers that are filled last waited for the animals, and those for the hoppers, until the animals were given up. */
    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void whatIsFilledLastDoesNotWaitForTheAnimals(int bodies) {
        Cell hopper = new Cell(12, 1, 2), lever = new Cell(12, 1, 6);
        targets.put(hopper, "minecraft:hopper[enabled=true,facing=down]");
        data.put(hopper, new CellData(List.of(new SlotItem(0, "minecraft:coal", 3)), null, null));
        targets.put(lever, "minecraft:lever[face=floor,facing=north,powered=true]");
        animal(COW, new Cell(3, 1, 3), null);
        build(bodies);
        assertEquals(List.of(), job.snapshot().get("animals_left"));
        assertEquals(List.of(COW), penned());
        assertEquals(3, world.inside(hopper).getFirst().count());
    }

    @Test
    void whoIsInThePenAlreadyCountsAndWhoGrazesOutsideDoesNot() {
        targets.forEach(world::set);
        sim.addAnimal("in", COW, new Cell(6, 1, 6), 1);
        sim.addAnimal("out", COW, new Cell(12, 1, 4), 2);
        animal(COW, new Cell(2, 1, 2), null);
        animal(COW, new Cell(3, 1, 2), null);
        build(1);
        assertEquals(List.of(COW, COW), penned());
        assertEquals(3, sim.animals().size());
    }

    @Test
    void aBeeInTheAirAndASquidInThePoolAreHatchedOnTheFloorBelow() {
        for (Cell cell : Box.of(new Cell(3, -1, 3), new Cell(5, 0, 5))) targets.put(cell, "minecraft:water[level=0]");
        for (Cell cell : Box.of(new Cell(2, -2, 2), new Cell(6, 0, 6))) targets.putIfAbsent(cell, "minecraft:stone");
        animal("minecraft:squid", new Cell(4, 0, 4), null);
        animal("minecraft:bee", new Cell(6, 4, 1), null);
        build(1);
        assertEquals(List.of("minecraft:bee", "minecraft:squid"), sim.animals().stream().map(SimAnimal::type).sorted().toList());
        SimAnimal squid = sim.animals().stream().filter(a -> a.type().equals("minecraft:squid")).findFirst().orElseThrow();
        assertTrue(world.state(squid.feet()).startsWith("minecraft:water"));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void beesAreHatchedInAHouseThatIsShut(int bodies) {
        for (Cell cell : Box.of(new Cell(12, 1, 0), new Cell(16, 5, 5))) {
            boolean edge = cell.x() == 12 || cell.x() == 16 || cell.z() == 0 || cell.z() == 5 || cell.y() == 5;
            targets.put(cell, edge ? "minecraft:glass" : AIR);
        }
        targets.put(new Cell(12, 0, 0), "minecraft:grass_block[snowy=false]");
        targets.put(new Cell(13, 0, 2), "minecraft:grass_block[snowy=false]");
        targets.put(new Cell(13, 1, 2), "minecraft:dandelion");
        animal("minecraft:bee", new Cell(13, 3, 2), null);
        animal("minecraft:bee", new Cell(14, 2, 3), null);
        animal("minecraft:bee", new Cell(14, 2, 3), null);
        build(bodies);
        assertEquals(List.of(), job.snapshot().get("animals_left"));
        assertEquals(3, sim.animals().size());
    }

    /** The wool farm of the test yard: the sheep eats its one block of grass, which comes back from beside it (December 30). */
    @Test
    void theGrassASheepHasEatenIsLeftAlone() {
        String grass = "minecraft:grass_block[snowy=false]", dirt = "minecraft:dirt";
        Cell eaten = new Cell(4, 0, 4);
        for (Cell cell : Box.of(new Cell(0, 0, 0), new Cell(8, 0, 8))) {
            targets.put(cell, grass);
            world.set(cell, dirt); // bare ground is not grazed: that is put right
        }
        animal("minecraft:sheep", new Cell(4, 1, 4), null);
        for (int x = 1; x < 8; x++) animal(COW, new Cell(x, 1, 2), null);
        start(1);
        int[] bites = {0};
        sim.runUntil(s -> {
            if (sim.animals().stream().anyMatch(e -> e.type().equals("minecraft:sheep")) && grass.equals(world.state(eaten))) {
                world.set(eaten, dirt);
                bites[0]++;
            }
            return job.status().terminal();
        }, 4000);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(1, bites[0], "eaten once, and nobody put new grass there");
        assertEquals(grass, world.state(new Cell(6, 0, 6)));
    }

    @Test
    void theSnowAGolemWalksOverIsLeftAlone() {
        String grass = "minecraft:grass_block[snowy=false]";
        for (Cell cell : Box.of(new Cell(0, 0, 0), new Cell(8, 0, 8))) targets.put(cell, grass);
        animal(Animal.SNOW_GOLEM, new Cell(4, 1, 4), null);
        for (int x = 1; x < 8; x++) animal(COW, new Cell(x, 1, 2), null);
        start(1);
        int[] snowed = {0};
        sim.runUntil(s -> {
            // another one was there before and walks along, tick by tick, and the grass under the snow turns white
            if (!sim.animals().isEmpty() && snowed[0] < 35) {
                Cell at = new Cell(1 + snowed[0] % 7, 1, 3 + snowed[0]++ / 7);
                world.set(at, "minecraft:snow[layers=1]");
                world.set(at.offset(0, -1, 0), grass.replace("false", "true"));
            }
            return job.status().terminal();
        }, 4000);
        assertEquals(JobStatus.DONE, job.status());
        assertEquals("minecraft:snow[layers=1]", world.state(new Cell(5, 1, 5)));
        assertEquals(8, job.snapshot().get("animals"));
        assertEquals(Map.of(), job.snapshot().get("failed"));
        assertEquals(List.of(), job.snapshot().get("animals_left"));
    }

    @Test
    void anAnimalWithoutRoomIsNamedAndFailsNothing() {
        for (Cell cell : Box.of(new Cell(10, 1, 0), new Cell(12, 3, 2))) targets.put(cell, "minecraft:stone");
        animal(COW, new Cell(11, 2, 1), null);
        animal(COW, new Cell(3, 1, 3), null);
        build(2);
        assertEquals(List.of(COW), penned());
        assertEquals(1, job.snapshot().get("animals"));
        assertEquals(List.of(Map.of("type", COW, "cell", "11,2,1", "reason", "no_room")), job.snapshot().get("animals_left"));
    }

    @Test
    void aJobThatGoesOnDoesNotHatchThemAgain() {
        animal(COW, new Cell(3, 1, 3), null);
        build(1);
        Map<String, Object> saved = job.saved().orElseThrow().progress();
        CreativeBuildJob again = new CreativeBuildJob("again", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets, data, world.entities());
        again.goOn(saved);
        world.listen(again.changes());
        sim.start(again);
        sim.runUntil(s -> again.status().terminal(), 1000);
        assertEquals(JobStatus.DONE, again.status());
        assertEquals(1, sim.animals().size());
    }
}
