package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.BlockTable;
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

/** Creative bodies fill containers, write signs and put up frames, paintings, stands and carts. */
class FittedBuildTest {
    private static final String STONE = "minecraft:stone", AIR = "minecraft:air", COAL = "minecraft:coal", CLOCK = "minecraft:clock";
    private static final String CHEST = "minecraft:chest[facing=%s,type=%s,waterlogged=false]";
    private static final SignText.Side HELLO = new SignText.Side(List.of("Hello", "Marc"), "red", true);
    private static final SignText.Side BYE = new SignText.Side(List.of("Bye"), "black", false);

    private final SimWorld world = SimWorld.sparse().rest(cell -> AIR);
    private final Simulation sim = new Simulation(world);
    private final Map<Cell, String> targets = new LinkedHashMap<>();
    private final Map<Cell, CellData> data = new LinkedHashMap<>();
    private CreativeBuildJob job;

    @BeforeEach
    void ground() {
        world.fill(Box.of(new Cell(-16, 0, -16), new Cell(24, 0, 24)), "minecraft:dirt");
        sim.hub().onError((failed, where, error) -> {
            throw new AssertionError(where, error);
        });
    }

    private static List<SlotItem> coal(int... slots) {
        List<SlotItem> out = new ArrayList<>();
        for (int slot : slots) out.add(new SlotItem(slot, COAL, slot + 1));
        return out;
    }

    private void holds(Cell cell, String state, List<SlotItem> slots) {
        targets.put(cell, state);
        data.put(cell, new CellData(slots, null, null));
    }

    private void says(Cell cell, String state, SignText text) {
        targets.put(cell, state);
        data.put(cell, new CellData(List.of(), null, text));
    }

    private void put(Fixture f) {
        targets.putIfAbsent(f.cell(), AIR);
        List<Fixture> all = new ArrayList<>(data.containsKey(f.cell()) ? data.get(f.cell()).fixtures() : List.of());
        all.add(f);
        data.put(f.cell(), new CellData(List.of(), null, null, all));
    }

    private void room() {
        for (Cell cell : Box.of(new Cell(0, 1, 0), new Cell(8, 6, 8))) {
            boolean inside = cell.x() > 0 && cell.x() < 8 && cell.y() > 1 && cell.y() < 6 && cell.z() > 0 && cell.z() < 8;
            targets.put(cell, inside ? AIR : STONE);
        }
    }

    private void start(int bodies) {
        for (int i = 0; i < bodies; i++) sim.addBody("b" + i, new Cell(-4, 1, 2 * i), Map.of()).creative(true);
        job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets, data, world.entities());
        world.listen(job.changes());
        sim.start(job);
    }

    private void build(int bodies, int ticks) {
        start(bodies);
        sim.runUntil(s -> job.status().terminal(), ticks);
        built();
    }

    private void built() {
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        targets.forEach((cell, state) -> assertTrue(BlockMatch.matches(state, world.state(cell)),
                () -> cell + " wants " + state + " has " + world.state(cell)));
        data.forEach((cell, all) -> {
            if (!all.slots().isEmpty()) assertEquals(all.slots(), world.inside(cell), () -> "in " + cell);
            if (all.sign() != null) assertTrue(all.sign().in(world.sign(cell)), () -> cell + " says " + world.sign(cell));
            assertEquals(all.fixtures(), world.hung(cell), () -> "hung in " + cell);
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void aClosedRoomIsFittedOut(int bodies) {
        room();
        holds(new Cell(1, 2, 1), CHEST.formatted("east", "single"), coal(0, 5, 26));
        holds(new Cell(1, 2, 3), "minecraft:furnace[facing=east,lit=true]", coal(1));
        holds(new Cell(1, 2, 4), "minecraft:barrel[facing=east,open=false]", coal(3));
        says(new Cell(4, 3, 1), "minecraft:oak_wall_sign[facing=south,waterlogged=false]", new SignText(HELLO, null, true));
        says(new Cell(4, 2, 4), "minecraft:oak_sign[rotation=3,waterlogged=false]", new SignText(HELLO, BYE, false));
        put(new Fixture("minecraft:item_frame", new Cell(7, 3, 3), "west", CLOCK, 3, null, 0, Map.of(), List.of()));
        put(new Fixture("minecraft:glow_item_frame", new Cell(4, 5, 4), "down", null, 0, null, 0, Map.of(), List.of()));
        put(new Fixture(Fixture.PAINTING, new Cell(7, 4, 6), "west", null, 0, "minecraft:kebab", 0, Map.of(), List.of()));
        put(new Fixture(Fixture.STAND, new Cell(6, 2, 2), null, null, 0, null, 90, Map.of("head", "minecraft:iron_helmet"), List.of()));
        targets.put(new Cell(3, 2, 6), "minecraft:rail[shape=north_south,waterlogged=false]");
        put(new Fixture("minecraft:chest_minecart", new Cell(3, 2, 6), null, null, 0, null, 0, Map.of(), coal(2, 4)));
        build(bodies, 4000);
    }

    /** The carpet maker of the giant base: it runs until its hopper is full, and so it ran while it was built. */
    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void aMachineGetsItsPowerWhenTheHopperThatStopsItIsFull(int bodies) {
        Cell hopper = new Cell(4, 1, 4), torch = new Cell(4, 1, 1), sorter = new Cell(9, 2, 4);
        holds(hopper, "minecraft:hopper[enabled=true,facing=east]", coal(2));
        targets.put(new Cell(5, 1, 4), "minecraft:furnace[facing=east,lit=false]");
        targets.put(new Cell(4, 1, 3), STONE);
        targets.put(new Cell(4, 1, 2), "minecraft:comparator[facing=south,mode=compare,powered=true]");
        targets.put(torch, "minecraft:redstone_torch[lit=true]");
        // what a hopper takes out from below runs through as before, and is filled last
        holds(sorter, "minecraft:hopper[enabled=true,facing=east]", coal(1));
        targets.put(new Cell(9, 1, 4), "minecraft:hopper[enabled=true,facing=down]");
        start(bodies);
        List<String> order = new ArrayList<>();
        world.listen((cell, before, after) -> {
            if (cell.equals(torch)) order.add(world.inside(hopper).isEmpty() ? "empty" : "full");
            if (cell.equals(torch)) order.add(world.inside(sorter).isEmpty() ? "last" : "early");
        });
        sim.runUntil(s -> job.status().terminal(), 4000);
        built();
        assertEquals(List.of("full", "last"), order);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void aChestIsFilledBeforeItsLidIsBuiltOver(int bodies) {
        targets.putAll(Map.of(new Cell(0, 2, 0), STONE, new Cell(1, 2, 0), STONE));
        holds(new Cell(0, 1, 0), CHEST.formatted("north", "right"), coal(1));
        holds(new Cell(1, 1, 0), CHEST.formatted("north", "left"), coal(2));
        start(bodies);
        List<String> early = new ArrayList<>();
        world.listen((cell, before, after) -> {
            boolean full = world.inside(new Cell(0, 1, 0)).size() + world.inside(new Cell(1, 1, 0)).size() == 2;
            if (cell.y() == 2 && after.equals(STONE) && !full) early.add(cell.text());
        });
        sim.runUntil(s -> job.status().terminal(), 1000);
        built();
        assertEquals(List.of(), early);
    }

    /** Seen live: the frames of a build that was begun before came in after the job had read their cells, and the question broke it. */
    @Test
    void itCanAlwaysBeAskedWhatIsWaitedFor() {
        Cell wall = new Cell(4, 3, 4);
        world.set(wall, STONE);
        targets.put(wall, STONE);
        Fixture frame = new Fixture("minecraft:item_frame", new Cell(3, 3, 4), "west", CLOCK, 3, null, 0, Map.of(), List.of());
        put(frame);
        // so much to read that the frame's cell waits for its turn
        for (Cell cell : Box.of(new Cell(-100, 70, -100), new Cell(100, 75, 100))) targets.put(cell, AIR);
        start(1);
        sim.step();
        world.hung(null, frame);
        sim.runUntil(s -> job.waits().isEmpty() && job.status().terminal(), 4000);
        built();
    }

    @Test
    void aHopperIsFilledWhenAllElseIsDone() {
        targets.put(new Cell(0, 1, 0), STONE);
        holds(new Cell(0, 2, 0), "minecraft:hopper[enabled=true,facing=down]", coal(0));
        holds(new Cell(0, 3, 0), "minecraft:barrel[facing=up,open=false]", coal(1));
        for (int y = 1; y < 8; y++) targets.put(new Cell(3, y, 0), STONE);
        start(1);
        Cell top = new Cell(3, 7, 0);
        sim.runUntil(s -> !world.inside(new Cell(0, 2, 0)).isEmpty() || job.status().terminal(), 1000);
        assertEquals(STONE, world.state(top));
        sim.runUntil(s -> job.status().terminal(), 1000);
        built();
    }

    /** Seen live, on the base: one cell that never had its turn, and a thousand hoppers and levers were given up with it. */
    @Test
    void whatCannotBeDoneDoesNotCostTheLastOnesTheirTurn() {
        Cell hopper = new Cell(0, 2, 0), lever = new Cell(3, 2, 0), moving = new Cell(8, 1, 0), fire = new Cell(12, 2, 0);
        targets.put(new Cell(0, 1, 0), STONE);
        holds(hopper, "minecraft:hopper[enabled=true,facing=down]", coal(0));
        targets.put(new Cell(3, 1, 0), STONE);
        targets.put(lever, "minecraft:lever[face=floor,facing=north,powered=true]");
        targets.put(new Cell(12, 1, 0), "minecraft:netherrack");
        targets.put(fire, "minecraft:fire");
        targets.put(moving, STONE);
        world.set(moving, "minecraft:moving_piston[facing=up,type=normal]"); // for good
        start(2);
        sim.runUntil(s -> job.status().terminal(), 3000);
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals(java.util.Set.of(moving.x() + "," + moving.y() + "," + moving.z()),
                ((Map<?, ?>) job.snapshot().get("failed")).keySet(), () -> job.snapshot().toString());
        assertEquals(coal(0), world.inside(hopper));
        assertEquals("true", com.vulpine.mcb.core.world.BlockState.property(world.state(lever), "powered"));
    }

    /**
     * Seen live, on the base: one look over all of it took longer than the crew may think in a tick, so every body began the same
     * look again in the next, and none ever came to the work.
     */
    @Test
    void aCrewComesToTheWorkHoweverLittleTimeATickLeavesIt() {
        world.fill(Box.of(new Cell(25, 0, -16), new Cell(90, 0, 24)), "minecraft:dirt");
        for (int x = 0; x < 88; x += 4) {
            for (int z = 0; z < 16; z += 8) holds(new Cell(x, 1, z), "minecraft:hopper[enabled=true,facing=down]", coal(0));
        }
        for (Cell cell : Box.of(new Cell(40, 1, 4), new Cell(42, 3, 6))) targets.put(cell, STONE);
        for (int i = 0; i < 3; i++) sim.addBody("b" + i, new Cell(-4, 1, 2 * i), Map.of()).creative(true);
        long[] time = {0};
        job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets, data, world.entities())
                .within(1, () -> time[0]++); // whoever looks at the clock a second time in a tick is late
        world.listen(job.changes());
        sim.start(job);
        sim.runUntil(s -> job.status().terminal(), 6000);
        built();
    }

    @Test
    void whatStandsAlreadyIsKept() {
        room();
        put(new Fixture("minecraft:item_frame", new Cell(7, 3, 3), "west", CLOCK, 3, null, 0, Map.of(), List.of()));
        says(new Cell(4, 3, 1), "minecraft:oak_wall_sign[facing=south,waterlogged=false]", new SignText(HELLO, null, false));
        build(1, 3000);
        world.removeListener(job.changes());
        CreativeBuildJob again = new CreativeBuildJob("again", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets, data, world.entities());
        world.listen(again.changes());
        sim.start(again);
        sim.runUntil(s -> again.status().terminal(), 3000);
        assertEquals(JobStatus.DONE, again.status(), () -> again.snapshot().toString());
        built();
    }

    /** It comes down onto a closed trapdoor over nothing, and stands on the floor beside the leaf of an open one. */
    @Test
    void standsAreTrapdoorsCompany() {
        String shut = "minecraft:spruce_trapdoor[facing=west,half=bottom,open=false,powered=false,waterlogged=false]";
        String open = "minecraft:bamboo_trapdoor[facing=east,half=bottom,open=true,powered=false,waterlogged=false]";
        for (int y = 1; y <= 4; y++) targets.put(new Cell(3, y, 2), STONE);
        targets.put(new Cell(2, 4, 2), shut);
        put(new Fixture(Fixture.STAND, new Cell(2, 4, 2), null, null, 0, null, 180, Map.of(), List.of()));
        targets.put(new Cell(7, 1, 2), open);
        targets.put(new Cell(7, 2, 2), open);
        put(new Fixture(Fixture.STAND, new Cell(7, 1, 2), null, null, 0, null, 270, Map.of(), List.of()));
        build(1, 2000);
    }

    /** A wardrobe: the trapdoor lies across the stand. It is open while the stand goes up, and shut after that. */
    @Test
    void aTrapdoorIsShutOverAStand() {
        String lid = "minecraft:spruce_trapdoor[facing=south,half=top,open=false,powered=false,waterlogged=false]";
        targets.put(new Cell(2, 1, 1), STONE);
        targets.put(new Cell(2, 1, 2), lid);
        put(new Fixture(Fixture.STAND, new Cell(2, 1, 2), null, null, 0, null, 90, Map.of("chest", "minecraft:leather_chestplate"), List.of()));
        build(1, 2000);
        assertEquals(lid, world.state(new Cell(2, 1, 2)));
    }

    /** It stands on one trapdoor and has two more across it: those are open while it comes down. */
    @Test
    void trapdoorsOverAStandAreShutAfterIt() {
        String lid = "minecraft:spruce_trapdoor[facing=west,half=%s,open=false,powered=false,waterlogged=false]";
        for (int y = 1; y <= 6; y++) targets.put(new Cell(3, y, 2), STONE);
        targets.put(new Cell(2, 3, 2), lid.formatted("bottom"));
        targets.put(new Cell(2, 4, 2), lid.formatted("bottom"));
        targets.put(new Cell(2, 5, 2), lid.formatted("top"));
        put(new Fixture(Fixture.STAND, new Cell(2, 3, 2), null, null, 0, null, 180, Map.of(), List.of()));
        build(1, 2000);
        assertEquals(lid.formatted("bottom"), world.state(new Cell(2, 4, 2)));
        assertEquals(lid.formatted("top"), world.state(new Cell(2, 5, 2)));
    }

    @Test
    void whatIsKnockedDownGoesUpAgain() {
        Fixture stand = new Fixture(Fixture.STAND, new Cell(0, 1, 0), null, null, 0, null, 0, Map.of(), List.of());
        put(stand);
        for (int y = 1; y < 12; y++) targets.put(new Cell(5, y, 5), STONE);
        start(1);
        sim.runUntil(s -> !world.hung(stand.cell()).isEmpty(), 500);
        world.hung(stand, null);
        sim.runUntil(s -> job.status().terminal(), 1000);
        built();
    }

    @Test
    void aSignWaxedWithOtherWordsIsPutUpAnew() {
        Cell at = new Cell(2, 1, 2);
        says(at, "minecraft:oak_sign[rotation=0,waterlogged=false]", new SignText(HELLO, null, true));
        world.set(at, "minecraft:oak_sign[rotation=0,waterlogged=false]");
        world.sign(at, new SignText(BYE, null, true));
        build(1, 1000);
    }

    @Test
    void whatCannotGoUpIsNamedAndTheRestIsBuilt() {
        put(new Fixture("minecraft:minecart", new Cell(0, 1, 0), null, null, 0, null, 0, Map.of(), List.of())); // no rail
        targets.put(new Cell(3, 1, 0), STONE);
        start(1);
        sim.runUntil(s -> job.status().terminal(), 1000);
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals(STONE, world.state(new Cell(3, 1, 0)));
        assertEquals(java.util.Set.of("0,1,0"), ((Map<?, ?>) job.snapshot().get("failed")).keySet());
    }

    /** A present under a tree: two signs stand inside it, between wool, open trapdoors and the carpet on top, and one is written on its back. */
    private void present() {
        String door = "minecraft:dark_oak_trapdoor[facing=%s,half=bottom,open=true,powered=false,waterlogged=false]";
        for (int z = 2; z <= 5; z++) {
            targets.put(new Cell(1, 1, z), door.formatted("west"));
            targets.put(new Cell(4, 1, z), door.formatted("east"));
            targets.put(new Cell(2, 1, z), "minecraft:green_wool");
            targets.put(new Cell(3, 1, z), "minecraft:green_wool");
        }
        for (int x = 2; x <= 3; x++) {
            targets.put(new Cell(x, 1, 1), door.formatted("north"));
            targets.put(new Cell(x, 1, 6), door.formatted("south"));
            targets.put(new Cell(x, 1, 2), "minecraft:oak_sign[rotation=0,waterlogged=false]");
            for (int z = 2; z <= 5; z++) targets.put(new Cell(x, 2, z), "minecraft:green_carpet");
        }
        says(new Cell(3, 1, 4), "minecraft:oak_sign[rotation=4,waterlogged=false]", new SignText(null, BYE, false));
        says(new Cell(3, 1, 5), "minecraft:mangrove_sign[rotation=4,waterlogged=false]", new SignText(BYE, null, false));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 10})
    void signsInAPresentAreWritten(int bodies) {
        present();
        build(bodies, 3000);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 10})
    void signsInAPresentThatIsShutAreWritten(int bodies) {
        present();
        targets.forEach(world::set);
        build(bodies, 3000);
    }
}
