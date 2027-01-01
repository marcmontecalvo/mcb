package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Builds with frames, paintings, armor stands and minecarts, by simulated bodies. */
class FurnishSimTest {
    private static final String STONE = "minecraft:stone", AIR = "minecraft:air", FRAME = "minecraft:item_frame", CLOCK = "minecraft:clock";
    private static final String CART = "minecraft:hopper_minecart", COAL = "minecraft:coal", RAIL = "minecraft:rail[shape=north_south,waterlogged=false]";
    private static final String HELMET = "minecraft:iron_helmet", BOOTS = "minecraft:iron_boots", SCAFFOLDING = "minecraft:scaffolding";
    private static final Cell STORE = new Cell(-4, 65, -4);

    private final SimWorld world = new SimWorld();
    private final Map<Cell, String> cells = new LinkedHashMap<>();
    private final Map<Cell, CellData> data = new HashMap<>();
    private final List<Fixture> all = new ArrayList<>();

    FurnishSimTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), STONE);
        for (int x = 0; x < 6; x++) for (int y = 65; y < 68; y++) cells.put(new Cell(x, y, 3), STONE); // a wall to hang things on
    }

    private void put(Fixture f) {
        cells.putIfAbsent(f.cell(), AIR);
        List<Fixture> there = new ArrayList<>(data.containsKey(f.cell()) ? data.get(f.cell()).fixtures() : List.of());
        there.add(f);
        data.put(f.cell(), new CellData(List.of(), null, null, there));
        all.add(f);
    }

    private static Fixture frame(int x, int y, int z, String facing, String item, int turns) {
        return new Fixture(FRAME, new Cell(x, y, z), facing, item, turns, null, 0, Map.of(), List.of());
    }

    private static Fixture stand(Cell c, int yaw, Map<String, String> worn) {
        return new Fixture(Fixture.STAND, c, null, null, 0, null, yaw, worn, List.of());
    }

    private void room() {
        put(frame(0, 66, 2, "north", CLOCK, 3));
        put(frame(1, 67, 2, "north", null, 0));
        put(frame(1, 65, 4, "south", COAL, 0));
        put(frame(5, 65, 2, "up", CLOCK, 1));
        put(new Fixture(Fixture.PAINTING, new Cell(3, 66, 2), "north", null, 0, "minecraft:kebab", 0, Map.of(), List.of()));
        put(stand(new Cell(3, 65, 0), 90, Map.of("head", HELMET, "feet", BOOTS)));
        cells.put(new Cell(5, 65, 0), "minecraft:smooth_stone_slab[type=bottom,waterlogged=false]");
        put(stand(new Cell(5, 65, 0), 0, Map.of()));
        cells.put(new Cell(1, 65, 0), RAIL);
        put(new Fixture(CART, new Cell(1, 65, 0), null, null, 0, null, 0, Map.of(), List.of(new SlotItem(0, COAL, 5), new SlotItem(3, CLOCK, 1))));
    }

    private static Map<String, Integer> supplies() {
        Map<String, Integer> out = new HashMap<>(Map.of(STONE, 18, FRAME, 4, CLOCK, 3, COAL, 6, Fixture.PAINTING, 1, Fixture.STAND, 2,
            HELMET, 1, BOOTS, 1, CART, 1, "minecraft:rail", 1));
        out.put("minecraft:smooth_stone_slab", 1);
        out.put(SCAFFOLDING, 8);
        return out;
    }

    private SimBuild build(int bodies, Map<String, Integer> store) {
        world.putContainer(STORE, "minecraft:chest", store);
        return over(bodies);
    }

    private SimBuild over(int bodies) {
        SimBuild b = new SimBuild(world, BuildRig.template(cells, data), BuildOptions.defaults(), List.of(STORE));
        for (int i = 0; i < bodies; i++) b.add("b" + i, new Cell(-6 + i, 65, -2), Map.of());
        b.start();
        b.run(6000);
        return b;
    }

    private void done(SimBuild b) {
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (Fixture f : all) assertEquals(List.of(f), world.hung(f.cell()), f.cell().text());
    }

    /** The tower had three blocks left that nobody got to, and its last 31 items stayed in their boxes for them (live, January 1). */
    @Test
    void onAWideSiteFramesDoNotWaitForABlockFarOff() {
        world.fill(Box.of(new Cell(-50, 64, -12), new Cell(50, 64, 18)), STONE);
        cells.put(new Cell(-45, 65, 0), STONE);
        for (int x = 41; x <= 45; x++) for (int y = 65; y <= 69; y++) for (int z = 0; z <= 4; z++) cells.put(new Cell(x, y, z), "minecraft:obsidian");
        cells.forEach(world::set);
        cells.put(new Cell(43, 67, 2), STONE); // nobody has a pickaxe that gets him there
        world.set(new Cell(43, 67, 2), AIR);
        put(frame(0, 66, 2, "north", CLOCK, 3));
        put(stand(new Cell(3, 65, 0), 90, Map.of("head", HELMET, "feet", BOOTS)));
        SimBuild b = new SimBuild(world, BuildRig.template(cells, data), BuildOptions.defaults(), List.of());
        List<Cell> ropes = new ArrayList<>();
        for (int x = -40; x <= 40; x += 4) for (int y = 65; y <= 67; y++) ropes.add(new Cell(x, y, 12));
        for (Cell c : ropes) {
            world.set(c, ReachWork.SCAFFOLD);
            b.job.crew().board.restoreScaffold(c, ReachWork.SCAFFOLD, "b0");
        }
        b.add("b0", new Cell(-6, 65, -2), Map.of(FRAME, 1, CLOCK, 1, Fixture.STAND, 1, HELMET, 1, BOOTS, 1, STONE, 1));
        b.start();
        b.run(j -> ropes.stream().noneMatch(c -> world.state(c).contains("scaffolding")), 4000);
        for (Fixture f : all) assertEquals(List.of(f), world.hung(f.cell()), f.cell().text());
    }

    @Test
    void everythingHangsAndStandsWithWhatBelongsInIt() {
        room();
        done(build(1, supplies()));
        assertEquals(Map.of(), world.container(STORE).orElseThrow().contents(), "everything found its place");
    }

    @Test
    void twoBodiesShareTheWork() {
        room();
        done(build(2, supplies()));
    }

    @Test
    void whatNeverGoesUpIsNotTriedForEverWhileALidOpensBesideIt() {
        String barrel = "minecraft:barrel[facing=up,open=";
        Cell box = new Cell(2, 65, 0), beside = new Cell(3, 65, 0);
        cells.clear();
        cells.put(box, barrel + "false]");
        cells.put(beside, "minecraft:smooth_stone_slab[type=bottom,waterlogged=false]");
        put(new Fixture(CART, beside, null, null, 0, null, 0, Map.of(), List.of())); // no rail: it never goes up
        world.putContainer(STORE, "minecraft:chest", Map.of("minecraft:barrel", 1, "minecraft:smooth_stone_slab", 1, CART, 1));
        SimBuild b = new SimBuild(world, BuildRig.template(cells, data), BuildOptions.defaults(), List.of(STORE));
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        com.vulpine.mcb.core.sim.SimResult r = b.run(10);
        for (int i = 0; i < 300 && !b.job.status().terminal(); i++) {
            r = b.run(10);
            if (world.state(box).startsWith("minecraft:barrel")) world.set(box, barrel + (i % 2 == 0) + "]");
        }
        int tries = r.failures().values().stream().mapToInt(Integer::intValue).sum();
        assertTrue(tries > 0 && tries <= 10, tries + " tries: " + b.job.snapshot());
    }

    @Test
    void aSecondJobPutsUpNothingAgain() {
        room();
        done(build(1, supplies()));
        SimBuild again = over(1);
        assertEquals(JobStatus.DONE, again.job.status(), String.valueOf(again.job.snapshot()));
        for (Fixture f : all) assertEquals(1, world.hung(f.cell()).size(), f.cell().text());
    }

    @Test
    void whatWasKnockedDownGoesUpAgain() {
        room();
        done(build(1, supplies()));
        world.hung(all.getFirst(), null);
        world.putContainer(STORE, "minecraft:chest", Map.of(FRAME, 1, CLOCK, 1));
        done(over(1));
    }

    @Test
    void aPaintingWithAnotherPictureStaysAndIsNamed() {
        Cell at = new Cell(3, 66, 2);
        put(new Fixture(Fixture.PAINTING, at, "north", null, 0, "minecraft:orb", 0, Map.of(), List.of()));
        world.picture("minecraft:pool");
        SimBuild b = build(1, Map.of(STONE, 18, Fixture.PAINTING, 5, SCAFFOLDING, 8));
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(Map.of("cell", at.text(), "wanted", "minecraft:orb", "hangs", "minecraft:pool")), b.job.snapshot().get("other_pictures"));
        assertEquals(4, world.container(STORE).orElseThrow().contents().get(Fixture.PAINTING), "hung once");
    }

    @Test
    void theJobNamesWhatItLacksAndPutsUpTheRest() {
        room();
        Map<String, Integer> store = supplies();
        store.remove(BOOTS);
        SimBuild b = build(1, store);
        assertNotEquals(JobStatus.DONE, b.job.status());
        assertEquals(Map.of(BOOTS, 1), b.job.shortfall(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(stand(new Cell(3, 65, 0), 90, Map.of("head", HELMET))), world.hung(new Cell(3, 65, 0)));
    }

    /** A frame hangs empty and a stand stands without its helmet when those are special and nobody has them. */
    @Test
    void whatIsSpecialIsLeftOutAndTheRestGoesUp() {
        String relic = "minecraft:stone{\"minecraft:custom_name\":\"Relic\"}", crown = HELMET + "{\"minecraft:enchantments\":{\"minecraft:protection\":4}}";
        Fixture hung = frame(0, 66, 2, "north", relic, 3), stand = stand(new Cell(3, 65, 0), 90, Map.of("head", crown, "feet", BOOTS));
        put(hung);
        put(stand);
        SimBuild b = build(1, Map.of(STONE, 18, FRAME, 1, Fixture.STAND, 1, BOOTS, 1, SCAFFOLDING, 8));
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(hung.bare()), world.hung(hung.cell()));
        assertEquals(List.of(stand(stand.cell(), 90, Map.of("feet", BOOTS))), world.hung(stand.cell()));
        assertEquals(List.of(Map.of("cell", hung.cell().text(), "item", relic, "count", 1),
            Map.of("cell", stand.cell().text(), "item", crown, "count", 1)), b.job.snapshot().get("special_left"));
    }
}
