package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Candles, crops, vines, fires and portals in a survival build, end to end in the simulator. */
class TendSimTest {
    private static final Cell CHEST = new Cell(-4, 65, -4);
    private static final String STONE = "minecraft:stone", OBSIDIAN = "minecraft:obsidian", PORTAL = "minecraft:nether_portal[axis=z]";
    private static final String FLINT = "minecraft:flint_and_steel", MEAL = "minecraft:bone_meal";

    private final Map<Cell, String> cells = new LinkedHashMap<>();
    private final Map<String, Integer> more = new LinkedHashMap<>(Map.of("minecraft:scaffolding", 32));

    private void want(int x, int y, int z, String state) {
        cells.put(new Cell(x, 64 + y, z), "minecraft:" + state);
    }

    private SimBuild start(int bodies) {
        Map<String, Integer> chest = new LinkedHashMap<>(more);
        cells.values().forEach(state -> Materials.cost(state, BlockFacts.vanilla()).forEach((item, n) -> chest.merge(item, n, Integer::sum)));
        chest.computeIfPresent("minecraft:water_bucket", (item, n) -> 4);
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 60, -12), new Cell(20, 63, 20)), "minecraft:dirt");
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(20, 64, 20)), "minecraft:grass_block[snowy=false]");
        w.putContainer(CHEST, "minecraft:chest", chest);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        for (int i = 0; i < bodies; i++) b.add("b" + i, new Cell(-6 + i, 65, -2), Map.of());
        b.start();
        return b;
    }

    private void build(int bodies) {
        SimBuild b = start(bodies);
        b.run(6000);
        List<String> open = cells.entrySet().stream().filter(e -> States.classify(e.getValue(), b.sim.world().state(e.getKey()), false) != Verdict.OK)
            .map(e -> e.getKey().text() + " wants " + e.getValue() + " has " + b.sim.world().state(e.getKey())).toList();
        assertEquals(List.of(), open, () -> String.valueOf(b.job.snapshot()));
        assertEquals(JobStatus.DONE, b.job.status(), () -> String.valueOf(b.job.snapshot()));
    }

    @Test
    void candlesAreStackedAndLit() {
        want(0, 1, 0, "red_candle[candles=4,lit=true,waterlogged=false]");
        want(2, 1, 0, "blue_candle[candles=2,lit=false,waterlogged=false]");
        want(4, 1, 0, "candle_cake[lit=true]");
        want(6, 1, 0, "campfire[facing=east,lit=false,signal_fire=false,waterlogged=false]");
        want(8, 1, 0, "sea_pickle[pickles=3,waterlogged=false]");
        want(10, 1, 0, "snow[layers=4]");
        more.put(FLINT, 1);
        more.put("minecraft:wooden_shovel", 1);
        build(2);
    }

    @Test
    void cropsGrowWithBoneMeal() {
        for (int x = 0; x < 5; x++) {
            want(x, 0, 0, "farmland[moisture=7]");
            want(x, 1, 0, "wheat[age=" + (x + 3) + "]");
            want(x, 0, 1, "farmland[moisture=7]");
            want(x, 1, 1, "beetroots[age=3]");
        }
        want(0, 1, 3, "sweet_berry_bush[age=3]");
        want(3, 1, 3, "tall_grass[half=lower]");
        want(3, 2, 3, "tall_grass[half=upper]");
        more.put("minecraft:wooden_hoe", 1);
        more.put(MEAL, 8);
        build(2);
    }

    @Test
    void columnsGrowPieceByPiece() {
        for (int y = 1; y <= 3; y++) want(2, y, 0, y == 3 ? "twisting_vines[age=25]" : "twisting_vines_plant");
        for (int y = 1; y <= 3; y++) want(4, y, 0, "bamboo[age=1,leaves=large,stage=1]");
        for (int y = 1; y <= 4; y++) want(8, y, 0, "stone");
        want(9, 4, 0, "stone");
        want(9, 3, 0, "cave_vines_plant[berries=true]");
        want(9, 2, 0, "cave_vines[age=3,berries=false]");
        want(8, 2, 1, "vine[east=false,north=true,south=false,up=false,west=false]");
        build(1);
    }

    /** A pond three deep at one end: what grows on its bottom is planted by a body that wades in while it fills. */
    @Test
    void whatGrowsInAPondIsPlantedBeforeItIsDeep() {
        for (int x = 0; x <= 6; x++) for (int z = 0; z <= 4; z++) for (int y = 1; y <= 4; y++) {
            boolean inside = x > 0 && z > 0 && x < 6 && z < 4 && y > Math.max(1, 4 - x);
            want(x, y, z, !inside ? "stone" : x == 4 && z == 2 ? y == 4 ? "kelp[age=20]" : "kelp_plant" : "water[level=0]");
        }
        want(5, 2, 1, "tall_seagrass[half=lower]");
        want(5, 3, 1, "tall_seagrass[half=upper]");
        build(1);
    }

    /** From the rim of a pool a body sees its floor; on the floor it would be shut in. */
    @Test
    void aSteepPoolIsFilledFromItsRim() {
        for (int x = 0; x <= 4; x++) for (int z = 0; z <= 4; z++) for (int y = 1; y <= 4; y++) {
            want(x, y, z, x > 0 && z > 0 && x < 4 && z < 4 && y > 1 ? "water[level=0]" : "stone");
        }
        build(1);
    }

    @Test
    void thePortalIsLitLastAndBySomebodyOutsideIt() {
        for (int z = -1; z <= 2; z++) for (int y = 1; y <= 5; y++) {
            cells.put(new Cell(3, 64 + y, z), z < 0 || z == 2 || y == 1 || y == 5 ? OBSIDIAN : PORTAL);
        }
        for (int y = 1; y <= 3; y++) want(7, y, 0, "stone");
        want(9, 1, 0, "netherrack");
        want(9, 2, 0, "fire[age=0]");
        more.put(FLINT, 1);
        SimBuild b = start(2);
        List<String> order = new ArrayList<>();
        b.sim.world().listen((c, before, after) -> order.add(after));
        b.run(8000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(PORTAL, b.sim.world().state(new Cell(3, 66, 0)));
        assertTrue(order.lastIndexOf(STONE) < order.indexOf(PORTAL), "the portal is lit last");
    }

    @Test
    void withNoFlintTheJobSaysWhatItLacks() {
        want(0, 1, 0, "netherrack");
        want(0, 2, 0, "fire[age=0]");
        SimBuild b = start(1);
        b.run(4000);
        assertNotEquals(JobStatus.DONE, b.job.status());
        assertEquals(1, b.job.shortfall().get(FLINT), String.valueOf(b.job.snapshot()));
    }

    @Test
    void aPortalWithoutAFrameIsNamed() {
        want(0, 1, 0, "stone");
        want(2, 1, 0, "nether_portal[axis=x]");
        more.put(FLINT, 1);
        SimBuild b = start(1);
        b.run(4000);
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(Map.of("cell", new Cell(2, 65, 0).text(), "reason", "no_frame")), b.job.snapshot().get("not_tended"));
    }

    /** A fire on stone burns out: it was lit, and that is all there is to do. */
    @Test
    void aFireThatGoesOutIsNotLitAgain() {
        want(0, 1, 0, "stone");
        want(0, 2, 0, "fire[age=0]");
        more.put(FLINT, 1);
        SimBuild b = start(1);
        Cell fire = new Cell(0, 66, 0);
        int[] lit = {0};
        b.run(job -> {
            if (String.valueOf(b.sim.world().state(fire)).startsWith("minecraft:fire")) {
                lit[0]++;
                b.sim.world().set(fire, "minecraft:air");
            }
            return job.status().terminal();
        }, 4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(1, lit[0]);
    }

    /** Nothing grows where a block is in the way: the bone meal is not wasted for ever. */
    @Test
    void aPlantThatNothingHelpsIsNamed() {
        want(0, 1, 0, "oak_sapling[grown=true]");
        want(0, 3, 0, "stone");
        want(1, 1, 0, "stone");
        want(1, 2, 0, "stone");
        want(1, 3, 0, "stone");
        more.put(MEAL, 128);
        SimBuild b = start(1);
        b.run(8000);
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("barren", ((Map<?, ?>) ((List<?>) b.job.snapshot().get("not_tended")).getFirst()).get("reason"));
    }

    @Test
    void aSaplingIsGrownIntoATree() {
        want(0, 1, 0, "oak_sapling[grown=true]");
        want(6, 1, 0, "stone");
        more.put(MEAL, 20);
        build(1);
    }

    /** A tree as a schematic lists it: another crown grows than the one that is drawn, and the shed beside it stands. */
    @Test
    void aDrawnTreeIsGrownAndItsCrownLeftAlone() {
        String[] palette = {"minecraft:air", "minecraft:oak_log[axis=y]", "minecraft:oak_leaves[persistent=false]", "minecraft:stone"};
        int side = 9, high = 8;
        byte[] raw = new byte[2 * side * side * high];
        List<Integer> rest = new ArrayList<>();
        for (int y = 0; y < high; y++) for (int z = 0; z < side; z++) for (int x = 0; x < side; x++) {
            int ring = Math.max(Math.abs(x - 3), Math.abs(z - 3)), i = (y * side + z) * side + x;
            int state = ring == 0 && y < 6 ? 1 : y >= 3 && y <= 6 && ring <= (y < 5 ? 2 : 1) ? 2 : x == 8 && y < 3 ? 3 : 0;
            raw[2 * i] = (byte) state;
            if (state == 1 && y > 0 || state == 2) rest.add(i);
        }
        String json = "{\"schema\":1,\"name\":\"grove\",\"size\":[9,8,9],\"palette\":[\"" + String.join("\",\"", palette) + "\"],\"blocks\":\""
            + Base64.getEncoder().encodeToString(raw) + "\",\"trees\":[{\"cell\":" + (3 * side + 3) + ",\"kind\":\"oak\",\"cells\":" + rest + "}]}";
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 60, -12), new Cell(20, 63, 20)), "minecraft:dirt");
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(20, 64, 20)), "minecraft:grass_block[snowy=false]");
        w.putContainer(CHEST, "minecraft:chest", Map.of("minecraft:oak_sapling", 1, MEAL, 20, STONE, 27, "minecraft:scaffolding", 32));
        Cell origin = new Cell(0, 65, 0);
        SimBuild b = new SimBuild(w, Template.parse(json.getBytes(StandardCharsets.UTF_8), origin), BuildOptions.defaults(), List.of(CHEST));
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (int y = 0; y < 4; y++) assertTrue(w.state(origin.offset(3, y, 3)).startsWith("minecraft:oak_log"), "a trunk at " + y);
        assertTrue(w.state(origin.offset(4, 3, 3)).startsWith("minecraft:oak_leaves"), "its crown was not cut");
        assertEquals(STONE, w.state(origin.offset(8, 2, 8)));
    }
}
