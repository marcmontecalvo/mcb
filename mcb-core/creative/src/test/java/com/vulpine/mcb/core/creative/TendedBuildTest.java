package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A creative body lights, stacks and grows what cannot be put down as it is. */
class TendedBuildTest {
    private static final String STONE = "minecraft:stone", OBSIDIAN = "minecraft:obsidian", PORTAL = "minecraft:nether_portal[axis=z]";

    private final SimWorld world = SimWorld.sparse().rest(cell -> "minecraft:air");
    private final Simulation sim = new Simulation(world);
    private final Map<Cell, String> targets = new LinkedHashMap<>();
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

    private void start() {
        sim.addBody("Ada", new Cell(-4, 1, 0), Map.of()).creative(true);
        job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets, Map.of(), world.entities());
        world.listen(job.changes());
        sim.start(job);
    }

    private void build() {
        start();
        sim.runUntil(s -> job.status().terminal(), 2000);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        targets.forEach((cell, state) -> assertTrue(BlockMatch.matches(state, world.state(cell)),
                () -> cell + " wants " + state + " has " + world.state(cell)));
    }

    private void frame(int x, int width, int height) {
        for (int z = -1; z <= width; z++) {
            for (int y = 1; y <= height + 2; y++) {
                boolean edge = z < 0 || z == width || y == 1 || y == height + 2;
                targets.put(new Cell(x, y, z), edge ? OBSIDIAN : PORTAL);
            }
        }
    }

    @Test
    void candlesAreStackedAndLit() {
        want(0, 1, 0, "red_candle[candles=4,lit=true,waterlogged=false]");
        want(2, 1, 0, "blue_candle[candles=2,lit=false,waterlogged=false]");
        want(4, 1, 0, "white_candle_cake[lit=true]");
        want(6, 1, 0, "campfire[facing=east,lit=false,signal_fire=false,waterlogged=false]");
        want(8, 1, 0, "sea_pickle[pickles=3,waterlogged=false]");
        want(10, 1, 0, "snow[layers=4]");
        build();
    }

    @Test
    void thePortalOpensWhenItsFrameStandsAndAllElseIsDone() {
        frame(3, 4, 5);
        want(6, 3, 3, "stone");
        want(6, 2, 3, "stone");
        want(6, 1, 3, "stone");
        List<String> order = new ArrayList<>();
        world.listen((cell, before, after) -> order.add(after));
        build();
        assertTrue(order.lastIndexOf(STONE) < order.indexOf(PORTAL), "the portal is lit last");
    }

    @Test
    void aPortalWithoutAFrameIsNamed() {
        want(0, 1, 0, "nether_portal[axis=x]");
        want(3, 1, 0, "stone");
        start();
        sim.runUntil(s -> job.status().terminal(), 500);
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals(Map.of("0,1,0", "no_portal_frame"), job.snapshot().get("failed"));
        assertEquals(STONE, world.state(new Cell(3, 1, 0)));
    }

    @Test
    void aFireIsLitOnceThoughItGoesOut() {
        want(0, 1, 0, "netherrack");
        want(0, 2, 0, "fire[age=15]");
        want(3, 1, 0, "stone");
        want(3, 2, 0, "fire[age=0]");
        start();
        Cell stone = new Cell(3, 2, 0);
        int[] lit = {0};
        world.listen((cell, before, after) -> {
            if (cell.equals(stone) && after.startsWith("minecraft:fire")) lit[0]++;
        });
        sim.runUntil(s -> {
            if (String.valueOf(world.state(stone)).startsWith("minecraft:fire")) world.set(stone, "minecraft:air");
            return job.status().terminal();
        }, 600);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(1, lit[0]);
        assertTrue(world.state(new Cell(0, 2, 0)).startsWith("minecraft:fire"));
    }

    @Test
    void cropsGrowWithBoneMeal() {
        for (int x = 0; x < 6; x++) want(x, 1, 0, "wheat[age=" + (x + 2) + "]");
        want(0, 1, 2, "beetroots[age=3]");
        want(2, 1, 2, "sweet_berry_bush[age=3]");
        want(4, 1, 2, "nether_wart[age=3]");
        want(6, 1, 2, "attached_melon_stem[facing=east]");
        want(7, 1, 2, "melon");
        want(0, 1, 4, "pitcher_crop[age=4,half=lower]");
        want(0, 2, 4, "pitcher_crop[age=4,half=upper]");
        build();
    }

    @Test
    void columnsGoUpAndHangDownPieceByPiece() {
        for (int y = 1; y <= 4; y++) want(0, y, 0, "sugar_cane[age=" + y + "]");
        for (int y = 1; y <= 4; y++) want(2, y, 0, y == 4 ? "twisting_vines[age=25]" : "twisting_vines_plant");
        for (int y = 1; y <= 3; y++) want(4, y, 0, "bamboo[age=1,leaves=large,stage=1]");
        want(6, 1, 0, "bamboo_sapling");
        for (int y = 1; y <= 5; y++) want(8, y, 0, "stone");
        want(9, 5, 0, "stone");
        want(9, 4, 0, "cave_vines_plant[berries=true]");
        want(9, 3, 0, "cave_vines_plant[berries=false]");
        want(9, 2, 0, "cave_vines[age=3,berries=true]");
        want(8, 3, 1, "vine[east=false,north=true,south=false,up=false,west=false]");
        for (int y = 1; y <= 3; y++) want(11, y, 0, (y == 3 ? "big_dripleaf[facing=east,tilt=none" : "big_dripleaf_stem[facing=east") + ",waterlogged=false]");
        build();
    }

    @Test
    void plantsUnderWaterAndGrassCutInTwo() {
        world.fill(Box.of(new Cell(0, 1, 0), new Cell(4, 4, 0)), "minecraft:water[level=0]");
        for (int y = 1; y <= 3; y++) want(0, y, 0, y == 3 ? "kelp[age=24]" : "kelp_plant");
        want(2, 1, 0, "tall_seagrass[half=lower]");
        want(2, 2, 0, "tall_seagrass[half=upper]");
        want(0, 1, 5, "tall_grass[half=lower]");
        want(0, 2, 5, "tall_grass[half=upper]");
        want(2, 1, 5, "tall_grass[half=lower]");
        start();
        sim.runUntil(s -> job.status().terminal(), 800);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals("minecraft:tall_seagrass[half=upper]", world.state(new Cell(2, 2, 0)));
        assertEquals("minecraft:kelp_plant", world.state(new Cell(0, 2, 0)));
        assertEquals("minecraft:short_grass", world.state(new Cell(2, 1, 5)));
    }

    /** Carrots on dirt that was still to be tilled: nothing tills it under them. */
    @Test
    void theFieldIsTilledBeforeAnythingIsSown() {
        for (int x = 0; x < 6; x++) {
            for (int z = 0; z < 6; z++) {
                want(x, 1, z, "farmland[moisture=0]");
                want(x, 2, z, "carrots[age=4]");
            }
        }
        sim.addBody("Bob", new Cell(-4, 1, 4), Map.of()).creative(true);
        sim.addBody("Cid", new Cell(-4, 1, 8), Map.of()).creative(true);
        build();
    }

    @Test
    void aCrewDoesTheWholeGarden() {
        sim.addBody("Bob", new Cell(-4, 1, 4), Map.of()).creative(true);
        sim.addBody("Cid", new Cell(-4, 1, 8), Map.of()).creative(true);
        theWholeGarden();
    }

    /** The garden live fixture, its pond too; the oak is copied as it is drawn. */
    @Test
    void theWholeGarden() {
        Path dir = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(dir.resolve("tests/fixtures/schematics"))) dir = dir.getParent();
        targets.putAll(Template.load(dir.resolve("tests/fixtures/schematics/garden.build.json"), new Cell(0, 1, 0)).cells());
        start();
        sim.runUntil(s -> job.status().terminal(), 6000);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertTrue(world.state(new Cell(3, 5, 8)).startsWith("minecraft:oak_log"));
        assertEquals(PORTAL, world.state(new Cell(1, 4, 2)));
        targets.forEach((cell, state) -> {
            if (state.startsWith("minecraft:kelp")) assertTrue(world.state(cell).startsWith("minecraft:kelp"), cell::toString);
        });
    }

    /** A path over nothing, with a low way under it: the shovel does nothing to the underside. */
    @Test
    void aPathInTheAirIsDugFromAbove() {
        for (int x = 0; x < 5; x++) {
            want(x, 8, 2, "dirt_path");
            want(x, 8, 3, "stone");
        }
        build();
    }

    /** Seen live: hung on filler in the sign's place, the banner fell with the filler, for good. */
    @Test
    void aBannerOnTheSideOfASignStays() {
        want(3, 1, 3, "stone");
        want(3, 2, 3, "stone");
        want(3, 2, 2, "spruce_wall_sign[facing=north,waterlogged=false]");
        want(2, 2, 2, "purple_wall_banner[facing=west]");
        build();
    }

    /** A plan leaves out the ground it stands on; where that is a cave, what needs it gets a floor. */
    @Test
    void aTorchOverAHoleInTheGroundGetsAFloor() {
        world.set(new Cell(2, 0, 2), "minecraft:air");
        want(2, 1, 2, "torch");
        want(4, 1, 2, "stone");
        build();
        assertEquals("minecraft:dirt", world.state(new Cell(2, 0, 2)));
    }

    /** A column of water between four signs: a bucket is emptied against a sign like against a wall. */
    @Test
    void signsHoldWaterInAndAreClickedToPourIt() {
        String[] facing = {"east", "west", "north", "south"};
        for (int y = 1; y <= 4; y++) {
            for (int[] corner : new int[][] {{1, 1}, {1, 3}, {3, 1}, {3, 3}}) {
                want(corner[0], y, corner[1], "stone");
            }
            int[][] sides = {{2, 1}, {2, 3}, {1, 2}, {3, 2}};
            for (int i = 0; i < 4; i++) {
                want(sides[i][0], y, sides[i][1], "spruce_wall_sign[facing=" + facing[i] + ",waterlogged=false]");
            }
            want(2, y, 2, "water[level=0]");
        }
        build();
    }
}
