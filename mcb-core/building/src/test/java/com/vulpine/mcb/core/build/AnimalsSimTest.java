package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.Pen;
import com.vulpine.mcb.core.sim.SimAnimal;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A survival crew brings the animals of a build, breeds them and builds its golems, once their pens stand. */
class AnimalsSimTest {
    private static final String STONE = "minecraft:stone", AIR = "minecraft:air", PLANKS = "minecraft:oak_planks", COW = "minecraft:cow",
        SHEEP = "minecraft:sheep", GATE = "minecraft:oak_fence_gate[facing=north,open=false,powered=false]";
    private static final Cell STORE = new Cell(-4, 65, -4);

    private final SimWorld world = new SimWorld();
    private final Map<Cell, String> cells = new LinkedHashMap<>();
    private final Map<Cell, CellData> data = new HashMap<>();
    private final Map<String, Integer> store = new HashMap<>(Map.of(PLANKS, 64, "minecraft:oak_fence_gate", 1, "minecraft:scaffolding", 8));
    private SimBuild built;

    /** A pen of 7 by 7 with planks two high round it and a gate in the north. */
    AnimalsSimTest() {
        world.fill(Box.of(new Cell(-30, 64, -30), new Cell(36, 64, 36)), STONE);
        for (int x = 0; x < 7; x++) {
            for (int z = 0; z < 7; z++) {
                boolean edge = x == 0 || x == 6 || z == 0 || z == 6;
                for (int y = 65; y < 68; y++) cells.put(new Cell(x, y, z), edge && y < 67 ? PLANKS : AIR);
            }
        }
        cells.put(new Cell(3, 65, 0), GATE);
        cells.put(new Cell(3, 66, 0), AIR);
    }

    private void wants(String type, int x, int z, String item) {
        Cell c = new Cell(x, 65, z);
        data.put(c, CellData.with(data.get(c), new Animal(type, c, item)));
    }

    private SimBuild build(int bodies) {
        world.putContainer(STORE, "minecraft:chest", store);
        built = new SimBuild(world, BuildRig.template(cells, data), BuildOptions.defaults(), List.of(STORE));
        for (int i = 0; i < bodies; i++) built.add("b" + i, new Cell(-6 + i, 65, -2), Map.of());
        return built;
    }

    private void run() {
        built.start();
        built.run(16000);
        assertEquals(JobStatus.DONE, built.job.status(), String.valueOf(built.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, world.state(c), c.text()));
    }

    private List<String> penned() {
        Pen pen = Pen.of(built.sim.reachWorld(), new Animal(COW, new Cell(3, 65, 3), null), 24);
        return built.sim.animals().stream().filter(a -> pen.holds(a.feet())).map(SimAnimal::type).sorted().toList();
    }

    @Test
    void aCowIsLedInAndTheGateShutBehindIt() {
        wants(COW, 3, 3, null);
        store.put(Animal.LEAD, 1);
        build(1).sim.addAnimal("cow", COW, new Cell(14, 65, 10), 3);
        run();
        assertEquals(List.of(COW), penned());
        assertEquals(1, built.job.snapshot().get("animals"));
        assertEquals(List.of(), built.job.snapshot().get("animals_left"));
    }

    /**
     * The short way home leads in at one gate of a neighbour's pen and out at the other. A player leads nothing through there: a hen that followed him stayed
     * behind among the horses, where nobody went for it any more (farm in the simulator, January 1).
     */
    @Test
    void nothingIsLedThroughAnotherPen() {
        for (int x = -1; x <= 15; x++) for (int z = -9; z <= -3; z++) {
            boolean edge = x == -1 || x == 15 || z == -9 || z == -3;
            for (int y = 65; y < 68; y++) cells.put(new Cell(x, y, z), edge && y < 67 ? PLANKS : AIR);
        }
        for (int z : new int[] {-9, -3}) {
            cells.put(new Cell(3, 65, z), GATE);
            cells.put(new Cell(3, 66, z), AIR);
        }
        wants(COW, 3, 3, null);
        wants("minecraft:pig", 0, -6, null); // there is none
        store.put(PLANKS, 256);
        store.put("minecraft:oak_fence_gate", 3);
        store.put(Animal.LEAD, 1);
        build(1).sim.addAnimal("cow", COW, new Cell(3, 65, -13), 3);
        built.start();
        boolean[] through = {false}, walled = {false};
        built.sim.runUntil(s -> {
            if (!walled[0] && built.job.crew().phase() == Phase.ANIMALS) { // the way round is a long one
                for (int x = -22; x < 36; x++) for (int y = 65; y < 68; y++) if (x < -1 || x > 15) world.set(new Cell(x, y, -9), STONE);
                walled[0] = true;
            }
            through[0] |= cells.entrySet().stream().allMatch(e -> e.getKey().y() > 66 || !e.getValue().equals(PLANKS) || PLANKS.equals(world.state(e.getKey())))
                && s.animals().stream().anyMatch(a -> a.feet().x() >= 0 && a.feet().x() <= 14 && a.feet().z() >= -8 && a.feet().z() <= -4);
            return built.job.status().terminal();
        }, 16000);
        assertEquals(JobStatus.DONE, built.job.status(), String.valueOf(built.job.snapshot()));
        assertFalse(through[0], "the cow was in the other pen");
        assertEquals(List.of(COW), penned(), String.valueOf(built.job.snapshot().get("animals_left")));
    }

    /** Two blocks off is near, but not with a wall between: the lead goes on from the side it can be seen from. */
    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5, 6})
    void aCowBehindAWallIsWalkedRoundTo(long seed) {
        wants(COW, 3, 3, null);
        store.put(Animal.LEAD, 1);
        for (int y = 65; y < 67; y++) {
            world.set(new Cell(12, y, 12), STONE);
            for (int z = 13; z < 17; z++) for (int x : new int[] {11, 13}) world.set(new Cell(x, y, z), STONE);
        }
        build(1).start();
        built.sim.runUntil(s -> {
            if (s.animals().isEmpty() && GATE.equals(world.state(new Cell(3, 65, 0)))) s.addAnimal("cow", COW, new Cell(12, 65, 13), seed);
            return built.job.status().terminal();
        }, 16000);
        assertEquals(JobStatus.DONE, built.job.status());
        assertEquals(List.of(COW), penned(), String.valueOf(built.job.snapshot().get("animals_left")));
    }

    /** The short way home is a gap one block wide: the body fits through, and the horse does not. */
    @Test
    void aHorseIsLedRoundAGapItDoesNotFitThrough() {
        cells.put(new Cell(2, 65, 0), GATE);
        cells.put(new Cell(2, 66, 0), AIR);
        store.put("minecraft:oak_fence_gate", 2);
        store.put(Animal.LEAD, 1);
        wants("minecraft:horse", 3, 3, null);
        for (int x = -12; x < 19; x++) for (int y = 65; y < 67; y++) if (x != 3) world.set(new Cell(x, y, -8), STONE);
        build(1).sim.addAnimal("horse", "minecraft:horse", new Cell(3, 65, -16), 3);
        run();
        assertEquals(List.of("minecraft:horse"), penned(), String.valueOf(built.job.snapshot().get("animals_left")));
    }

    @Test
    void withoutALeadItFollowsWheatAndTheThirdIsBred() {
        for (int x = 2; x < 5; x++) wants(COW, x, 3, null);
        store.put("minecraft:wheat", 8);
        build(2);
        built.sim.addAnimal("one", COW, new Cell(12, 65, 10), 3);
        built.sim.addAnimal("two", COW, new Cell(-10, 65, 12), 4);
        run();
        assertEquals(List.of(COW, COW, COW), penned());
        assertEquals(3, built.job.snapshot().get("animals"));
    }

    @Test
    void aSheepGetsItsColor() {
        wants(SHEEP, 3, 3, "minecraft:red_dye");
        store.putAll(Map.of(Animal.LEAD, 1, "minecraft:red_dye", 1));
        build(1).sim.addAnimal("sheep", SHEEP, new Cell(12, 65, -8), 3);
        run();
        assertEquals(List.of(SHEEP), penned());
        assertTrue(world.entities().near(new Cell(3, 65, 3), 6).stream().anyMatch(e -> e.has("minecraft:red_dye")));
    }

    @Test
    void golemsAreBuiltFromTheirBlocks() {
        wants(Animal.SNOW_GOLEM, 2, 2, null);
        wants(Animal.IRON_GOLEM, 3, 4, null);
        store.putAll(Map.of("minecraft:snow_block", 2, "minecraft:iron_block", 4, "minecraft:carved_pumpkin", 2));
        build(1);
        run();
        assertEquals(List.of(Animal.IRON_GOLEM, Animal.SNOW_GOLEM), penned());
        assertEquals(Map.of(), built.sim.bodies().getFirst().inventory().counts().entrySet().stream()
            .filter(e -> e.getKey().contains("snow") || e.getKey().contains("iron")).collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)));
    }

    @Test
    void theSnowAGolemLeavesIsNotSweptUpForEver() {
        wants(Animal.SNOW_GOLEM, 2, 2, null);
        store.putAll(Map.of("minecraft:snow_block", 2, "minecraft:carved_pumpkin", 1));
        build(1);
        built.start();
        built.sim.runUntil(s -> {
            if (!s.animals().isEmpty() && s.tick() % 5 == 0) world.set(new Cell(4, 65, 4), "minecraft:snow[layers=1]");
            return built.job.status().terminal();
        }, 4000);
        assertEquals(JobStatus.DONE, built.job.status());
        assertEquals("minecraft:snow[layers=1]", world.state(new Cell(4, 65, 4)));
    }

    @Test
    void whomNobodyCanBringIsNamedAndTheBuildIsDone() {
        wants(COW, 2, 2, null);
        wants("minecraft:pig", 4, 2, null);
        wants("minecraft:skeleton_horse", 4, 4, null);
        wants(Animal.SNOW_GOLEM, 2, 4, null);
        store.put("minecraft:wheat", 1);
        build(1);
        run();
        assertEquals(List.of(), penned());
        assertEquals(List.of("minecraft:cow none_near", "minecraft:snow_golem missing_blocks", "minecraft:pig no_lead", "minecraft:skeleton_horse yours_to_bring"),
            ((List<?>) built.job.snapshot().get("animals_left")).stream().map(o -> ((Map<?, ?>) o).get("type") + " " + ((Map<?, ?>) o).get("reason")).toList());
    }

    @Test
    void somebodysFencedInCowsAreLeftAlone() {
        wants(COW, 3, 3, null);
        store.put(Animal.LEAD, 1);
        for (Cell c : Box.of(new Cell(12, 65, 8), new Cell(16, 66, 12))) {
            if (c.x() == 12 || c.x() == 16 || c.z() == 8 || c.z() == 12) world.set(c, PLANKS);
        }
        build(1).sim.addAnimal("theirs", COW, new Cell(14, 65, 10), 3);
        run();
        assertEquals(List.of(), penned());
        assertEquals("none_near", ((Map<?, ?>) ((List<?>) built.job.snapshot().get("animals_left")).getFirst()).get("reason"));
    }
}
