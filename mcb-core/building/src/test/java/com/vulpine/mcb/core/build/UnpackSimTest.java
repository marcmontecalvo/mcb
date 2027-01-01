package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.item.BoxedItems;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The materials are handed out in shulker boxes: the crew sets them down beside the site and builds from them. */
class UnpackSimTest {
    private static final String WHITE = "minecraft:shulker_box", RED = "minecraft:red_shulker_box";

    private static String box(String kind, Map<String, Integer> items) {
        return BoxedItems.key(kind, items, ItemFacts.vanilla());
    }

    private static SimWorld ground(int size) {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-size, 64, -size), new Cell(6 + size, 64, 6 + size)), "minecraft:stone");
        return w;
    }

    private static Set<Cell> boxes(SimWorld w, int size) {
        Set<Cell> out = new HashSet<>();
        for (Cell c : new Box(new Cell(-size, 63, -size), new Cell(6 + size, 70, 6 + size))) {
            String s = w.state(c);
            if (s != null && BlockState.name(s).endsWith("shulker_box")) out.add(c);
        }
        return out;
    }

    private static void right(SimWorld w, Map<Cell, String> house) {
        house.forEach((c, s) -> assertEquals(BlockState.canonical(s), w.state(c), c.text()));
    }

    @Test
    void aCrewBuildsFromTheBoxesItWasHanded() {
        SimWorld w = ground(20);
        SimBuild b = new SimBuild(w, BuildRig.template(BuildSimTest.hut()), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-6, 65, -2), Map.of(box(WHITE, Map.of(BuildSimTest.PLANKS, 40)), 1, box(RED, Map.of(BuildSimTest.PLANKS, 40)), 1));
        b.add("b1", new Cell(-5, 65, -2), Map.of(box(WHITE, Map.of("minecraft:oak_log", 16, "minecraft:lantern", 2, "minecraft:scaffolding", 128)), 1));
        b.add("b2", new Cell(-4, 65, -2), Map.of());
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        right(w, BuildSimTest.hut());
        Set<Cell> boxes = boxes(w, 20);
        assertEquals(3, boxes.size());
        for (Cell c : boxes) {
            assertTrue(c.x() < -1 || c.x() > 7 || c.z() < -1 || c.z() > 7, "in the site: " + c.text());
            for (Cell o : boxes) assertTrue(o.equals(c) || Math.max(Math.abs(o.x() - c.x()), Math.abs(o.z() - c.z())) >= 2, "no way round " + c.text());
        }
        assertEquals(Map.of(), b.job.snapshot().get("shortfall"));
    }

    /** A drawing that begins ten blocks down: ten bots looked for a spot at the bottom of the hole, and kept their boxes (live dome, December 31). */
    @Test
    void theBoxesForADeepHoleStandOnTheGroundRoundIt() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-30, 40, -30), new Cell(36, 64, 36)), "minecraft:dirt");
        Map<Cell, String> cellar = new LinkedHashMap<>();
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) for (int y = 55; y <= 65; y++) cellar.put(new Cell(x, y, z), y == 55 ? BuildSimTest.PLANKS : "minecraft:air");
        SimBuild b = new SimBuild(w, BuildRig.template(cellar), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-6, 65, -2), Map.of(box(WHITE, Map.of(BuildSimTest.PLANKS, 9)), 1, "minecraft:iron_shovel", 1, "minecraft:scaffolding", 64));
        b.start();
        b.run(j -> !boxes(w, 20).isEmpty(), 300);
        for (Cell c : boxes(w, 20)) assertEquals(65, c.y(), c.text());
        assertEquals(1, boxes(w, 20).size());
    }

    /** Nine of ten bots gave up with two to five of their 24 boxes in the bag: the row that stood hid the ground behind it (live dome, December 31). */
    @Test
    void aBagFullOfBoxesIsSetDownToTheLast() {
        SimWorld w = ground(40);
        SimBuild b = new SimBuild(w, BuildRig.template(BuildSimTest.hut()), BuildOptions.defaults(), List.of());
        for (int k = 0; k < 3; k++) {
            Map<String, Integer> bag = new LinkedHashMap<>();
            for (int i = 0; i < 24; i++) bag.put(box(WHITE, Map.of("minecraft:diamond", 30 * k + i + 1)), 1);
            b.add("b" + k, new Cell(-6 + 2 * k, 65, -6), bag);
        }
        b.start();
        b.run(j -> boxes(w, 40).size() == 72, 3_000);
        assertEquals(72, boxes(w, 40).size());
    }

    @Test
    void anEmptyBoxStaysInTheBag() {
        SimWorld w = ground(20);
        w.putContainer(BuildSimTest.CHEST, "minecraft:chest", Map.of(BuildSimTest.PLANKS, 128, "minecraft:oak_log", 16, "minecraft:lantern", 2, "minecraft:scaffolding", 64));
        SimBuild b = new SimBuild(w, BuildRig.template(BuildSimTest.hut()), BuildOptions.defaults(), List.of(BuildSimTest.CHEST));
        b.add("b0", new Cell(-6, 65, -2), Map.of(WHITE, 1));
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(Set.of(), boxes(w, 20));
    }

    /** Not a free cell round the site: the body keeps its boxes, says so, and the build goes on from what there is. */
    @Test
    void withNowhereToPutThemItSaysSo() {
        SimWorld w = ground(34);
        for (Cell c : new Box(new Cell(-34, 65, -34), new Cell(40, 65, 40))) if (c.x() < -1 || c.x() > 7 || c.z() < -1 || c.z() > 7) w.set(c, "minecraft:short_grass");
        w.putContainer(new Cell(-3, 65, -3), "minecraft:chest", Map.of(BuildSimTest.PLANKS, 128, "minecraft:oak_log", 16, "minecraft:lantern", 2, "minecraft:scaffolding", 64));
        SimBuild b = new SimBuild(w, BuildRig.template(BuildSimTest.hut()), BuildOptions.defaults(), List.of(new Cell(-3, 65, -3)));
        b.add("b0", new Cell(-2, 65, -2), Map.of(box(WHITE, Map.of("minecraft:diamond", 3)), 1));
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        right(w, BuildSimTest.hut());
        assertTrue(String.valueOf(b.sim.hub().events(0)).contains("job_boxes_kept"));
    }

    /** Set down, then the server goes down: the next job of the request knows the boxes. */
    @Test
    void theBoxesAreRememberedOverARestart() {
        Map<Cell, String> house = new LinkedHashMap<>(BuildSimTest.hut());
        SimWorld w = ground(20);
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-6, 65, -2), Map.of(box(WHITE, Map.of(BuildSimTest.PLANKS, 80, "minecraft:oak_log", 16, "minecraft:lantern", 2, "minecraft:scaffolding", 128)), 1));
        b.start();
        b.run(j -> !boxes(w, 20).isEmpty(), 200);
        Set<Cell> boxes = boxes(w, 20);
        assertEquals(1, boxes.size());
        b.run(5);
        SimBuild then = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults(), List.of());
        then.job.goOn(b.job.saved().orElseThrow().progress());
        assertEquals(boxes, then.rig.ledger.containerCells());
        Cell box = boxes.iterator().next();
        assertEquals(b.rig.ledger.container(box).orElseThrow().contents(), then.rig.ledger.container(box).orElseThrow().contents());
        assertTrue(then.rig.ledger.container(box).orElseThrow().known(), "and what is in them");
    }
}
