package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.tend.TurningRails;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Rails come to lie as they are drawn, with no more of them than are drawn. */
class RailSimTest {
    private static final String STONE = "minecraft:stone_bricks", AIR = "minecraft:air";
    private static final Cell CHEST = new Cell(-4, 65, -4), BARE = new Cell(3, 67, 2), DRAWN_CHEST = new Cell(0, 67, 8);
    private final Map<Cell, String> cells = new LinkedHashMap<>();
    private final SimWorld w = new SimWorld();

    @BeforeEach
    void ground() {
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        w.listen(new TurningRails(w, w::set));
    }

    private void rail(int x, int z, String kind, String shape) {
        cells.put(new Cell(x, 66, z), "minecraft:" + kind + "[shape=" + shape + ",waterlogged=false]");
    }

    /** Two tracks side by side; one ends in a slope against a chest, and beside them a slope against nothing. */
    private void tracks() {
        for (int x = 0; x <= 3; x++) for (int z = 0; z <= 8; z++) cells.put(new Cell(x, 65, z), STONE);
        for (int z = 0; z <= 6; z++) rail(0, z, "rail", "north_south");
        rail(0, 7, "detector_rail", "ascending_south");
        cells.put(new Cell(0, 66, 8), STONE);
        cells.put(DRAWN_CHEST, "minecraft:chest[facing=north,type=single,waterlogged=false]");
        for (int z = 1; z <= 5; z++) rail(1, z, "powered_rail", "north_south");
        rail(2, 2, "powered_rail", "ascending_east");
        cells.put(new Cell(3, 66, 2), STONE);
        w.putContainer(CHEST, "minecraft:chest", Map.of(STONE, 48, "minecraft:rail", 7, "minecraft:detector_rail", 1, "minecraft:powered_rail", 6,
            "minecraft:chest", 1, "minecraft:scaffolding", 16));
    }

    private SimBuild build(int bodies) {
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        for (int i = 0; i < bodies; i++) b.add("b" + i, new Cell(-6, 65, -2 + 2 * i), Map.of());
        b.start();
        b.run(12000);
        return b;
    }

    private void assertLaid(SimBuild b) {
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(BlockState.property(state, "shape"), BlockState.property(w.state(c), "shape"), c.text()));
        assertEquals(AIR, w.state(BARE), "the rail that helped is gone");
        assertEquals(List.of(), b.job.snapshot().get("bent_rails"));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void railsLieAsTheyAreDrawn(int bodies) {
        tracks();
        assertLaid(build(bodies));
    }

    /**
     * The two cart stops of the giant base ({@code scripts/cut-build.py} cuts them out at 94 2 90 to 99 6 97 and at 94 2 119 to 99 6 126). Their rails lie on
     * glass, which goes in after what is behind it, so the glass must not wait for rails that wait for the ones on it. One rail of the first is drawn as no
     * rail can lie.
     */
    @ParameterizedTest
    @CsvSource({"cart_stop_a, '4,66,4'", "cart_stop_b, ''"})
    void theCartStopsOfTheGiantBaseStand(String name, String never) throws IOException {
        Template stop = Template.parse(Files.readAllBytes(Path.of("src/test/resources/" + name + ".build.json")), new Cell(0, 65, 0));
        TreeMap<String, Integer> items = new TreeMap<>();
        stop.cells().forEach((c, state) -> Materials.cost(state, stop.data().get(c), Facts.vanilla()).forEach((item, n) -> items.merge(item, n, Integer::sum)));
        items.replaceAll((item, n) -> item.endsWith("rail") ? n : Math.min(64, n + 3));
        items.putAll(Map.of("minecraft:hopper_minecart", 2, "minecraft:dirt", 128, "minecraft:white_carpet", 9, "minecraft:glow_ink_sac", 4, "minecraft:white_dye", 4));
        List<Cell> chests = new ArrayList<>();
        Map<String, Integer> in = new LinkedHashMap<>();
        for (String item : items.keySet()) {
            in.put(item, items.get(item));
            if (in.size() < 5 && !item.equals(items.lastKey())) continue;
            chests.add(new Cell(-5, 65, 2 * chests.size() - 8));
            w.putContainer(chests.getLast(), "minecraft:chest", in);
            in = new LinkedHashMap<>();
        }
        chests.add(new Cell(-7, 65, 0));
        w.putContainer(chests.getLast(), "minecraft:chest", Map.of("minecraft:white_stained_glass", 128));
        List<Cell> out = new ArrayList<>(); // what comes out over a hopper falls into it
        w.listen((c, was, now) -> { if (was.contains("rail[") && now.equals(AIR) && stop.cells().getOrDefault(c, AIR).contains("rail[")) out.add(c); });
        SimBuild b = new SimBuild(w, stop, BuildOptions.defaults(), chests);
        for (int i = 0; i < 3; i++) {
            b.add("b" + i, new Cell(-3, 65, 2 * i), Map.of("minecraft:iron_pickaxe", 1, "minecraft:iron_axe", 1, "minecraft:iron_shovel", 1, "minecraft:scaffolding", 40));
        }
        b.start();
        b.run(8000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(never == null || never.isEmpty() ? List.of() : List.of(never), b.job.snapshot().get("bent_rails"));
        assertEquals(List.of(), out, "each went in once");
    }

    @Test
    void aWallOverASlopeWaitsForIt() {
        tracks();
        cells.put(DRAWN_CHEST, STONE);
        assertLaid(build(2));
        assertEquals(STONE, w.state(DRAWN_CHEST));
    }

    /** What a cart stands on cannot be taken out: rails that lie wrong are laid again before any cart comes. */
    @Test
    void railsAreRightBeforeACartStandsOnThem() {
        tracks();
        for (Cell c : List.of(new Cell(0, 65, 5), new Cell(1, 65, 5))) w.set(c, STONE);
        w.set(new Cell(0, 66, 5), "minecraft:rail[shape=east_west,waterlogged=false]");
        w.set(new Cell(1, 66, 5), "minecraft:powered_rail[shape=east_west,waterlogged=false]");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        List<String> put = new ArrayList<>();
        w.listen((c, was, now) -> { if (c.equals(new Cell(0, 66, 5))) put.add(b.job.crew().phase() + " " + BlockState.name(now)); });
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(12000);
        assertLaid(b);
        assertTrue(put.stream().noneMatch(p -> p.startsWith("DONE") || p.startsWith("CLEANUP")), put.toString());
    }

    /**
     * The cart stop of the giant base: a hopper leads into the chest over the slope. It is built with the walls, before any rail, and
     * the chest has to wait for the slope, so the hopper gets a block to click there that is out of the way again when the rail comes.
     */
    @Test
    void aHopperIntoTheChestOverASlopeWaitsForNeither() {
        tracks();
        cells.put(new Cell(-1, 67, 8), "minecraft:hopper[enabled=true,facing=east]");
        w.putContainer(new Cell(-4, 65, -6), "minecraft:chest", Map.of("minecraft:hopper", 1));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST, new Cell(-4, 65, -6)));
        List<String> over = new ArrayList<>();
        w.listen((c, was, now) -> { if (c.equals(DRAWN_CHEST)) over.add(BlockState.name(now)); });
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(12000);
        assertLaid(b);
        assertEquals(1, over.stream().filter("minecraft:chest"::equals).count(), over.toString());
    }

    @Test
    void railsThatLieWrongAreLaidAgain() {
        tracks();
        for (Cell c : List.of(new Cell(0, 65, 5), new Cell(1, 65, 5))) w.set(c, STONE);
        w.set(new Cell(0, 66, 5), "minecraft:rail[shape=east_west,waterlogged=false]");
        w.set(new Cell(1, 66, 5), "minecraft:powered_rail[shape=east_west,waterlogged=false]");
        assertLaid(build(1));
    }

    @Test
    void aRailThatNobodyCanLayIsNamed() {
        cells.put(new Cell(0, 65, 0), STONE);
        rail(0, 0, "rail", "south_east");
        w.putContainer(CHEST, "minecraft:chest", Map.of(STONE, 8, "minecraft:rail", 2, "minecraft:scaffolding", 16));
        SimBuild b = build(1);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of("0,66,0"), b.job.snapshot().get("bent_rails"));
    }

    /** With no second rail there is nothing for it to climb towards: it is laid all the same, and the build says so. */
    @Test
    void aSlopeWithoutARailToHelpIsNamed() {
        cells.put(new Cell(2, 65, 2), STONE);
        cells.put(new Cell(3, 65, 2), STONE);
        rail(2, 2, "powered_rail", "ascending_east");
        cells.put(new Cell(3, 66, 2), STONE);
        w.putContainer(CHEST, "minecraft:chest", Map.of(STONE, 8, "minecraft:powered_rail", 1, "minecraft:scaffolding", 16));
        SimBuild b = build(1);
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("rails_lie_wrong", b.job.snapshot().get("stop"));
        assertEquals(List.of("2,66,2"), b.job.snapshot().get("bent_rails"));
        assertFalse(w.state(new Cell(2, 66, 2)).equals(AIR));
    }
}
