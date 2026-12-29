package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.tend.TurningRails;
import com.vulpine.mcb.core.world.BlockState;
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

    /** The cart stop of the giant base: a hopper leads into the chest over the slope, and with nothing else to click it needs a block there. */
    @Test
    void noBlockIsPutWhereASlopeNeedsItsRail() {
        tracks();
        Cell hopper = new Cell(-1, 67, 8);
        cells.put(hopper, "minecraft:hopper[enabled=true,facing=east]");
        w.putContainer(new Cell(-4, 65, -6), "minecraft:chest", Map.of("minecraft:hopper", 1, "minecraft:dirt", 8));
        List<String> over = new ArrayList<>();
        w.listen((c, was, now) -> { if (c.equals(DRAWN_CHEST)) over.add(BlockState.name(now)); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST, new Cell(-4, 65, -6)));
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        assertTrue(b.job.crew().rails.needs(DRAWN_CHEST) && !b.job.crew().rails.needs(hopper));
        b.run(12000);
        assertLaid(b);
        assertFalse(b.job.crew().rails.needs(DRAWN_CHEST), "the slope is in");
        assertEquals("minecraft:powered_rail", over.getFirst(), over.toString());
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
