package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.tend.TurningRails;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldChanges;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** One creative body building small structures from start to finish. */
class CreativeBuildJobTest {
    private static final String STONE = "minecraft:stone";
    private static final String AIR = "minecraft:air";
    private static final Cell HOME = new Cell(-4, 1, 0);

    private final SimWorld world = SimWorld.sparse().rest(cell -> AIR);
    private final Simulation sim = new Simulation(world);
    private final Map<Cell, String> targets = new LinkedHashMap<>();
    private final Map<Cell, CellData> data = new LinkedHashMap<>();
    private CreativeBuildJob job;
    private WorldChanges changes;

    @BeforeEach
    void ground() {
        world.fill(Box.of(new Cell(-16, 0, -16), new Cell(24, 0, 24)), "minecraft:dirt");
        sim.hub().onError((failed, where, error) -> {
            throw new AssertionError(where, error);
        });
    }

    private void want(int x, int y, int z, String state) {
        targets.put(new Cell(x, y, z), state);
    }

    private void want(Box box, String state) {
        for (Cell cell : box) targets.put(cell, state);
    }

    private SimBody body(String id, Cell at) {
        return sim.addBody(id, at, Map.of()).creative(true);
    }

    private void start() {
        job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets, data, world.entities());
        changes = job.changes();
        world.listen(changes);
        sim.start(job);
    }

    private void run(int ticks) {
        sim.runUntil(s -> job.status().terminal(), ticks);
    }

    private void build(int ticks) {
        body("Ada", HOME);
        start();
        run(ticks);
        assertBuilt();
    }

    private void assertBuilt() {
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        targets.forEach((cell, state) -> assertTrue(BlockMatch.matches(state, world.state(cell)),
                () -> cell + " wants " + state + " has " + world.state(cell)));
        data.forEach((cell, all) -> assertEquals(all.slots(), world.inside(cell), () -> "in " + cell));
    }

    private static final String BOOK = "minecraft:book";
    private static final Cell SHELF = new Cell(3, 2, 3);

    /** A chiseled bookshelf with books in these slots. */
    private void shelf(Cell at, String facing, int... slots) {
        StringBuilder state = new StringBuilder("minecraft:chiseled_bookshelf[facing=" + facing);
        List<Integer> full = Arrays.stream(slots).boxed().toList();
        for (int i = 0; i < 6; i++) state.append(",slot_").append(i).append("_occupied=").append(full.contains(i));
        targets.put(at, state + "]");
        data.put(at, new CellData(full.stream().map(i -> new SlotItem(i, BOOK, 1)).toList(), null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"north", "south", "east", "west"})
    void theBooksGoOnAShelfFacingAnyWay(String facing) {
        want(3, 1, 3, STONE);
        shelf(SHELF, facing, 0, 2, 3, 4);
        build(600);
    }

    /** Its front looks into the room, and the room is closed when all is built. */
    @Test
    void aShelfInTheWallOfAClosedRoomGetsItsBooks() {
        want(Box.of(new Cell(0, 1, 0), new Cell(6, 5, 6)), STONE);
        want(Box.of(new Cell(1, 1, 1), new Cell(5, 4, 5)), AIR);
        shelf(new Cell(3, 2, 0), "south", 0, 1, 2, 3, 4, 5);
        shelf(new Cell(0, 1, 3), "east", 5);
        build(2500);
    }

    /** Everything round them stands already: a way is dug to the front and closed again. */
    @Test
    void anEmptyShelfInAFinishedHouseIsFilled() {
        want(Box.of(new Cell(0, 1, 0), new Cell(6, 5, 6)), STONE);
        want(Box.of(new Cell(1, 1, 1), new Cell(5, 4, 5)), AIR);
        targets.forEach(world::set);
        shelf(new Cell(3, 2, 0), "south", 1, 4);
        world.set(new Cell(3, 2, 0), "minecraft:chiseled_bookshelf[facing=south]");
        build(2500);
    }

    @Test
    void aBookTakenOutDuringTheBuildIsPutBack() {
        want(Box.of(new Cell(0, 1, 6), new Cell(5, 6, 6)), STONE);
        shelf(new Cell(3, 1, 3), "north", 0, 5);
        body("Ada", HOME);
        start();
        sim.runUntil(s -> world.inside(new Cell(3, 1, 3)).size() == 2, 600);
        world.set(new Cell(3, 1, 3), AIR);
        run(800);
        assertBuilt();
    }

    /** Every side it can point to, into a chest and into a hopper, in a line, in a stack and two and two face to face. */
    @Test
    void hoppersPointWhereThePlanHasThem() {
        Hoppers.all().forEach(targets::put);
        build(4000);
        Hoppers.all().forEach((cell, state) -> assertEquals(state, world.state(cell), cell::toString));
    }

    @Test
    void aWallAndTheBodyComesBack() {
        want(Box.of(new Cell(0, 1, 0), new Cell(5, 4, 0)), STONE);
        build(400);
        assertEquals(HOME, sim.body("Ada").pose().cell());
        assertEquals(24, job.snapshot().get("placed"));
    }

    @Test
    void aBodyFarAwayComesToTheHouse() {
        want(Box.of(new Cell(0, 1, 0), new Cell(5, 4, 0)), STONE);
        Cell far = new Cell(-60, 20, 40);
        world.fill(Box.of(far.offset(0, -1, 0), far.offset(0, -1, 0)), STONE);
        body("Ada", far);
        start();
        run(600);
        assertBuilt();
    }

    @Test
    void wrongBlocksAreClearedFirst() {
        world.fill(Box.of(new Cell(0, 1, 0), new Cell(3, 3, 3)), "minecraft:oak_log[axis=y]");
        want(Box.of(new Cell(0, 1, 0), new Cell(3, 3, 3)), AIR);
        want(1, 1, 1, STONE);
        build(600);
    }

    @Test
    void doorsBedsPotsSlabsAndTrapdoors() {
        want(0, 1, 0, "minecraft:oak_door[facing=east,half=lower,hinge=left,open=true]");
        want(0, 2, 0, "minecraft:oak_door[facing=east,half=upper,hinge=left,open=true]");
        want(3, 1, 0, "minecraft:red_bed[facing=east,part=foot]");
        want(4, 1, 0, "minecraft:red_bed[facing=east,part=head]");
        want(2, 1, 3, "minecraft:potted_poppy");
        want(4, 1, 3, "minecraft:oak_slab[type=double]");
        want(6, 1, 3, "minecraft:oak_trapdoor[facing=east,half=bottom,open=true]");
        build(400);
    }

    /** With only the wall on one side up, the game puts the hinge there whatever is clicked. */
    @Test
    void aDoorWaitsForTheWallsThatDecideItsHinge() {
        world.fill(Box.of(new Cell(4, 1, 0), new Cell(4, 2, 0)), STONE);
        want(3, 1, 0, "minecraft:birch_door[facing=south,half=lower,hinge=right,open=false,powered=false]");
        want(3, 2, 0, "minecraft:birch_door[facing=south,half=upper,hinge=right,open=false,powered=false]");
        want(Box.of(new Cell(2, 1, 0), new Cell(2, 3, 0)), STONE);
        build(400);
    }

    @Test
    void aDoorWhoseHingeTheWallsForbidIsNamed() {
        world.fill(Box.of(new Cell(4, 1, 0), new Cell(4, 2, 0)), STONE);
        want(3, 1, 0, "minecraft:birch_door[facing=south,half=lower,hinge=right,open=false,powered=false]");
        body("Ada", HOME);
        start();
        run(400);
        assertEquals(Map.of("3,1,0", "hinge"), job.snapshot().get("failed"));
    }

    @Test
    void aLanternHangsUnderACeilingInAClosedRoom() {
        want(Box.of(new Cell(0, 1, 0), new Cell(6, 5, 6)), STONE);
        want(Box.of(new Cell(1, 1, 1), new Cell(5, 4, 5)), AIR);
        want(3, 4, 3, "minecraft:lantern[hanging=true]");
        want(1, 1, 1, "minecraft:torch");
        build(1500);
        assertTrue(new Spaces(new Air(sim.reachWorld()), Box.of(new Cell(0, 1, 0), new Cell(6, 5, 6)))
                .open(sim.body("Ada").pose().cell()), "the body is outside");
    }

    @Test
    void aFloatingBlockGetsATemporaryBridge() {
        want(3, 6, 3, STONE);
        build(600);
        assertEquals(AIR, world.state(new Cell(3, 5, 3)));
        assertEquals(AIR, world.state(new Cell(3, 1, 3)));
    }

    /** Each is only made by a click on the other, so one goes in against filler. */
    @Test
    void twoHoppersThatFaceEachOther() {
        want(Box.of(new Cell(3, 4, 3), new Cell(4, 4, 3)), STONE);
        want(3, 3, 3, "minecraft:hopper[enabled=true,facing=east]");
        want(4, 3, 3, "minecraft:hopper[enabled=true,facing=west]");
        build(600);
    }

    /** The filler comes out by the way that was dug to them, before that is closed. */
    @Test
    void twoHoppersThatFaceEachOtherInAClosedRoom() {
        want(Box.of(new Cell(0, 1, 0), new Cell(7, 5, 6)), STONE);
        want(Box.of(new Cell(1, 1, 1), new Cell(6, 4, 5)), AIR);
        want(3, 4, 3, "minecraft:hopper[enabled=true,facing=east]");
        want(4, 4, 3, "minecraft:hopper[enabled=true,facing=west]");
        build(1500);
    }

    /** Beside a top slab only the top half goes in first; the lantern waits for the whole slab. */
    @Test
    void aDoubleSlabBesideTopSlabsWithALanternUnderIt() {
        world.fill(Box.of(new Cell(3, 1, 3), new Cell(3, 4, 3)), STONE);
        want(4, 4, 3, "minecraft:birch_slab[type=top,waterlogged=false]");
        want(5, 4, 3, "minecraft:birch_slab[type=double,waterlogged=false]");
        want(5, 3, 3, "minecraft:lantern[hanging=true,waterlogged=false]");
        build(600);
    }

    @Test
    void aMissingBlockSealedInsideFinishedWallsIsReached() {
        world.fill(Box.of(new Cell(0, 1, 0), new Cell(6, 7, 6)), STONE);
        world.set(new Cell(3, 4, 3), AIR);
        want(Box.of(new Cell(0, 1, 0), new Cell(6, 7, 6)), STONE);
        build(1500);
    }

    @Test
    void aBodyClosedInDigsItsWayOutAndRepairsTheWall() {
        Box room = Box.of(new Cell(0, 1, 0), new Cell(6, 5, 6));
        want(room, STONE);
        want(Box.of(new Cell(1, 1, 1), new Cell(5, 4, 5)), AIR);
        targets.forEach(world::set);
        want(12, 1, 3, STONE);
        body("Ada", new Cell(3, 1, 3));
        start();
        run(1500);
        assertBuilt();
    }

    @Test
    void whatCannotBeBuiltIsNamedAndTheRestIsFinished() {
        want(0, 1, 0, STONE);
        want(2, 1, 0, "minecraft:air");
        want(2, 2, 0, "minecraft:lily_pad");
        body("Ada", HOME);
        start();
        run(400);
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals(STONE, world.state(new Cell(0, 1, 0)));
        assertEquals(Map.of("2,2,0", "no_support"), job.snapshot().get("failed"));
    }

    @Test
    void aBlockKnockedOutDuringTheBuildIsPutBack() {
        want(Box.of(new Cell(0, 1, 0), new Cell(5, 4, 0)), STONE);
        body("Ada", HOME);
        start();
        sim.runUntil(s -> STONE.equals(world.state(new Cell(2, 3, 0))), 400);
        world.set(new Cell(2, 1, 0), AIR);
        run(400);
        assertBuilt();
    }

    @Test
    void anotherBodyTakesOverWhenTheBuilderLeaves() {
        want(Box.of(new Cell(0, 1, 0), new Cell(5, 4, 0)), STONE);
        body("Ada", HOME);
        body("Bob", new Cell(-4, 1, 4));
        start();
        sim.runUntil(s -> STONE.equals(world.state(new Cell(2, 1, 0))), 400);
        job.leave("Ada");
        // Hovering where the wall is to be, she would be in the way of it for good.
        sim.body("Ada").cancel();
        sim.body("Ada").goTo(Goal.standOn(HOME), WalkRules.OPEN);
        run(400);
        assertBuilt();
    }

    @Test
    void aSuspendedBuilderCarriesOnWhenResumed() {
        want(Box.of(new Cell(0, 1, 0), new Cell(5, 4, 0)), STONE);
        body("Ada", HOME);
        start();
        sim.runUntil(s -> STONE.equals(world.state(new Cell(2, 1, 0))), 400);
        job.suspend("Ada", "test");
        int placed = (int) job.snapshot().get("placed");
        for (int i = 0; i < 40; i++) sim.step();
        assertEquals(placed, job.snapshot().get("placed"));
        job.resume("Ada");
        run(400);
        assertBuilt();
    }

    /** What the build script and the dashboard read. */
    @Test
    void theSnapshotTellsHowFarTheBuildIs() {
        want(Box.of(new Cell(0, 1, 0), new Cell(5, 4, 0)), STONE);
        want(0, 5, 0, AIR);
        world.set(new Cell(0, 5, 0), STONE);
        world.set(new Cell(0, 1, 0), STONE);
        body("Ada", HOME);
        body("Bob", new Cell(-4, 1, 4));
        start();
        assertEquals(0, job.snapshot().get("done"));
        assertEquals(24, job.snapshot().get("total"));
        assertEquals("building", job.snapshot().get("phase"));
        sim.step();
        assertEquals(Map.of("correct", 1, "wrong", 1, "missing", 23, "unknown", 0), job.snapshot().get("counts"));
        assertTrue(job.owns(new Cell(0, 5, 0)));
        run(400);
        assertBuilt();
        Map<String, Object> end = job.snapshot();
        assertEquals("done", end.get("stop"));
        assertEquals("done", end.get("phase"));
        assertEquals(24, end.get("done"));
        assertEquals(Map.of("correct", 25, "wrong", 0, "missing", 0, "unknown", 0), end.get("counts"));
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> bodies = (Map<String, Map<String, Object>>) end.get("bodies");
        assertEquals(Set.of("Ada", "Bob"), bodies.keySet());
        bodies.values().forEach(b -> assertEquals("waiting", b.get("state")));
        assertEquals(23, bodies.values().stream().mapToInt(b -> (int) b.get("placed")).sum());
        assertEquals(1, bodies.values().stream().mapToInt(b -> (int) b.get("broken")).sum());
        bodies.values().forEach(b -> assertEquals(b.get("placed"), ((Map<?, ?>) b.get("ticks")).get("placing")));
        assertEquals(24, job.keeps().size());
        assertTrue(job.cellsVersion() >= 24);
        assertTrue(job.watchBox().contains(new Cell(-6, 1, 0)));
    }

    @Test
    void aSurvivalBodyIsRefused() {
        want(0, 1, 0, STONE);
        sim.addBody("Ada", HOME, Map.of());
        start();
        run(5);
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals("not_creative", job.snapshot().get("reason"));
    }

    @Test
    void cancellingStopsIt() {
        want(0, 1, 0, STONE);
        body("Ada", HOME);
        start();
        job.cancel("told_to");
        run(5);
        assertEquals(JobStatus.CANCELLED, job.status());
        assertEquals("told_to", job.snapshot().get("reason"));
    }

    @Test
    void cellsThatNeverLoadEndTheJobByName() {
        want(0, 1, 0, STONE);
        want(3, 1, 0, STONE);
        world.unload(new Cell(3, 1, 0));
        body("Ada", HOME);
        start();
        run(1000);
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals(Map.of("3,1,0", "unloaded"), job.snapshot().get("failed"));
    }

    /** Opened from its front, a gate turns round. */
    @ParameterizedTest
    @ValueSource(strings = {"north", "south", "east", "west"})
    void anOpenGateFacesAsDrawn(String facing) {
        want(4, 1, 4, "minecraft:oak_fence_gate[facing=" + facing + ",in_wall=true,open=true,powered=false]");
        build(300);
        assertEquals(facing, com.vulpine.mcb.core.world.BlockState.property(world.state(new Cell(4, 1, 4)), "facing"));
    }

    @Test
    void redstoneIsSetOnceItStands() {
        want(Box.of(new Cell(0, 1, 0), new Cell(6, 1, 0)), STONE);
        want(0, 2, 0, "minecraft:repeater[delay=3,facing=north,locked=true,powered=true]");
        want(1, 2, 0, "minecraft:comparator[facing=south,mode=subtract,powered=false]");
        want(2, 2, 0, "minecraft:note_block[instrument=basedrum,note=20,powered=false]");
        want(3, 2, 0, "minecraft:lever[face=floor,facing=north,powered=true]");
        want(4, 2, 0, "minecraft:composter[level=8]");
        want(5, 2, 0, "minecraft:sticky_piston[extended=true,facing=up]");
        want(5, 3, 0, "minecraft:piston_head[facing=up,short=false,type=sticky]");
        want(6, 2, 0, "minecraft:redstone_torch[lit=false]");
        build(800);
    }

    private static final Cell LATCH = new Cell(4, 2, 4), LOCK = new Cell(4, 2, 5);

    /** What the game makes of two repeaters that both get power: the lock comes on, and the latch keeps what it had by then. */
    private void power() {
        String latch = world.state(LATCH), lock = world.state(LOCK);
        boolean locked = "true".equals(com.vulpine.mcb.core.world.BlockState.property(lock, "powered"));
        if (latch.startsWith("minecraft:repeater")) {
            String on = locked ? com.vulpine.mcb.core.world.BlockState.property(latch, "powered") : "true";
            String now = "minecraft:repeater[delay=1,facing=east,locked=" + locked + ",powered=" + on + "]";
            if (!now.equals(latch)) world.set(LATCH, now);
        }
        if (lock.startsWith("minecraft:repeater") && !locked) world.set(LOCK, lock.replace("powered=false", "powered=true"));
    }

    private void latched(boolean on) {
        want(Box.of(new Cell(3, 1, 3), new Cell(6, 1, 6)), STONE);
        targets.put(LATCH, "minecraft:repeater[delay=1,facing=east,locked=true,powered=" + on + "]");
        targets.put(LOCK, "minecraft:repeater[delay=1,facing=south,locked=false,powered=true]");
        body("Ada", HOME);
        start();
        for (int i = 0; i < 800 && !job.status().terminal(); i++) {
            run(1);
            if (i % 2 == 0) power();
        }
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(String.valueOf(on), com.vulpine.mcb.core.world.BlockState.property(world.state(LATCH), "powered"));
        assertEquals("true", com.vulpine.mcb.core.world.BlockState.property(world.state(LATCH), "locked"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aLockedRepeaterRemembersWhatIsDrawn(boolean on) {
        latched(on);
        assertEquals(18, job.snapshot().get("placed"), "each went in once");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void oneThatRemembersTheWrongThingIsSetRight(boolean on) {
        world.set(LATCH, "minecraft:repeater[delay=1,facing=east,locked=true,powered=" + !on + "]");
        world.set(LOCK, "minecraft:repeater[delay=1,facing=south,locked=false,powered=true]");
        latched(on);
    }

    private void rails(Box box, String kind, String shape) {
        want(box, "minecraft:" + kind + "[shape=" + shape + ",waterlogged=false]");
    }

    /** Two tracks side by side, one with a slope against a chest and one with a slope against nothing. */
    private void tracks() {
        want(Box.of(new Cell(0, 1, 0), new Cell(3, 1, 8)), STONE);
        rails(Box.of(new Cell(0, 2, 0), new Cell(0, 2, 6)), "rail", "north_south");
        rails(Box.of(new Cell(0, 2, 7), new Cell(0, 2, 7)), "detector_rail", "ascending_south");
        want(0, 2, 8, STONE);
        want(0, 3, 8, "minecraft:chest[facing=north,type=single,waterlogged=false]");
        rails(Box.of(new Cell(1, 2, 1), new Cell(1, 2, 5)), "powered_rail", "north_south");
        rails(Box.of(new Cell(2, 2, 2), new Cell(2, 2, 2)), "powered_rail", "ascending_east");
        want(3, 2, 2, STONE);
        world.listen(new TurningRails(world, world::set));
    }

    private void assertLaid() {
        targets.forEach((cell, state) -> assertEquals(com.vulpine.mcb.core.world.BlockState.property(state, "shape"),
                com.vulpine.mcb.core.world.BlockState.property(world.state(cell), "shape"), cell.toString()));
        assertEquals(AIR, world.state(new Cell(3, 3, 2)), "the rail that helped is gone");
        assertEquals(List.of(), job.snapshot().get("bent_rails"));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void railsLieAsTheyAreDrawn(int bodies) {
        tracks();
        for (int i = 1; i < bodies; i++) body("Bob" + i, HOME.offset(0, 0, 3 * i));
        build(4000);
        assertLaid();
    }

    /** It leaves as soon as its rails let it: on half a track, or one without its power, it would stop for good. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aCartComesWhenAllElseIsDone(boolean tnt) {
        tracks();
        Cell slope = new Cell(0, 2, 7);
        targets.put(new Cell(3, 2, 6), "minecraft:redstone_torch[lit=true]");
        targets.put(new Cell(3, 2, 5), "minecraft:lever[face=floor,facing=north,powered=true]");
        if (tnt) {
            want(Box.of(new Cell(12, 1, 0), new Cell(12, 1, 0)), STONE);
            targets.put(new Cell(12, 2, 0), "minecraft:tnt[unstable=false]");
        }
        data.put(slope, new CellData(List.of(), null, null, List.of(new Fixture("minecraft:minecart", slope, null, null, 0, null, 0, Map.of(), List.of()))));
        body("Ada", HOME);
        body("Bob", HOME.offset(0, 0, 3));
        start();
        sim.runUntil(s -> job.status().terminal() || !world.hung(slope).isEmpty(), 6000);
        targets.forEach((cell, state) -> assertTrue(state.contains("tnt") || BlockMatch.matches(state, world.state(cell)), cell + " " + world.state(cell)));
        run(2000);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(1, world.hung(slope).size());
        assertBuilt();
    }

    @Test
    void railsThatLieWrongAreLaidAgain() {
        tracks();
        rails(Box.of(new Cell(0, 2, 0), new Cell(0, 2, 0)), "rail", "north_south");
        world.set(new Cell(0, 1, 7), STONE);
        world.set(new Cell(0, 1, 6), STONE);
        world.set(new Cell(1, 1, 6), STONE);
        world.set(new Cell(1, 2, 5), "minecraft:powered_rail[shape=east_west,waterlogged=false]");
        world.set(new Cell(0, 2, 5), "minecraft:rail[shape=east_west,waterlogged=false]");
        build(4000);
        assertLaid();
    }

    @Test
    void aSlopeUnderARockThatIsNotDrawnFailsTheBuild() {
        want(Box.of(new Cell(0, 1, 0), new Cell(1, 1, 0)), STONE);
        rails(Box.of(new Cell(0, 2, 0), new Cell(0, 2, 0)), "powered_rail", "ascending_east");
        want(1, 2, 0, STONE);
        world.set(new Cell(1, 3, 0), STONE);
        world.listen(new TurningRails(world, world::set));
        body("Ada", HOME);
        start();
        run(2000);
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals(Map.of("0,2,0", "rail_lies_wrong"), job.snapshot().get("failed"));
        assertEquals(STONE, world.state(new Cell(1, 3, 0)));
    }

    @Test
    void railsThatNobodyCanLayAreNamed() {
        want(0, 1, 0, STONE);
        rails(Box.of(new Cell(0, 2, 0), new Cell(0, 2, 0)), "rail", "south_east");
        world.listen(new TurningRails(world, world::set));
        build(800);
        assertEquals(JobStatus.DONE, job.status());
        assertEquals(List.of("0,2,0"), job.snapshot().get("bent_rails"));
    }

    @Test
    void powerComesAfterTheMachineAndTntAfterTheLever() {
        want(Box.of(new Cell(0, 1, 0), new Cell(6, 1, 0)), STONE);
        Cell torch = new Cell(0, 2, 0), piston = new Cell(2, 2, 0), pushed = new Cell(2, 4, 0), observer = new Cell(3, 2, 0), lever = new Cell(4, 2, 0), tnt = new Cell(6, 2, 0);
        targets.put(torch, "minecraft:redstone_torch[lit=true]");
        targets.put(new Cell(1, 2, 0), "minecraft:redstone_wire[east=side,north=none,power=15,south=none,west=side]");
        targets.put(piston, "minecraft:piston[extended=false,facing=up]");
        targets.put(new Cell(2, 3, 0), STONE);
        targets.put(pushed, STONE);
        targets.put(observer, "minecraft:observer[facing=west,powered=false]");
        targets.put(lever, "minecraft:lever[face=floor,facing=north,powered=true]");
        targets.put(tnt, "minecraft:tnt[unstable=false]");
        List<Cell> order = new java.util.ArrayList<>();
        world.listen((cell, before, after) -> { if (targets.containsKey(cell)) order.add(cell); });
        build(800);
        assertTrue(order.indexOf(torch) > order.indexOf(piston) && order.indexOf(torch) > order.indexOf(pushed), order.toString());
        assertTrue(order.indexOf(observer) > order.indexOf(torch), order.toString());
        assertTrue(order.indexOf(tnt) > order.lastIndexOf(lever), order.toString());
        assertEquals(tnt, order.getLast());
    }

    /** The observer is a wall of the pool it looks into, so it is there when the water comes: what hears it comes later. */
    @Test
    void whatHearsAnObserverComesAfterItsWater() {
        want(Box.of(new Cell(0, 1, 0), new Cell(2, 1, 3)), STONE);
        for (Cell wall : List.of(new Cell(0, 2, 1), new Cell(2, 2, 1), new Cell(1, 2, 0))) targets.put(wall, STONE);
        Cell water = new Cell(1, 2, 1), observer = new Cell(1, 2, 2), dust = new Cell(1, 2, 3);
        targets.put(water, "minecraft:water[level=0]");
        targets.put(observer, "minecraft:observer[facing=north,powered=false]");
        targets.put(dust, "minecraft:redstone_wire[east=none,north=side,power=0,south=side,west=none]");
        List<Cell> order = new java.util.ArrayList<>();
        world.listen((cell, before, after) -> { if (targets.containsKey(cell)) order.add(cell); });
        build(800);
        assertTrue(order.indexOf(observer) < order.indexOf(water), order.toString());
        assertEquals(dust, order.getLast(), order.toString());
    }

    /** Dust on sand on the block that powers it: the power waits for the dust, and the dust for what is under it. */
    @Test
    void powerThatHoldsUpItsMachineDoesNotWaitForEver() {
        want(Box.of(new Cell(0, 1, 0), new Cell(3, 1, 0)), STONE);
        targets.put(new Cell(0, 2, 0), "minecraft:redstone_block");
        targets.put(new Cell(0, 3, 0), "minecraft:sand");
        targets.put(new Cell(0, 4, 0), "minecraft:redstone_wire[east=side,north=side,power=0,south=side,west=side]");
        targets.put(new Cell(3, 2, 0), "minecraft:tnt[unstable=false]");
        build(800);
    }

    /** The carpet machine of the base got all its power at once, before what its pistons carry, and ran while it was built (December 30). */
    @Test
    void whatHasToBeLetInEarlyStillComesInItsTurn() {
        want(Box.of(new Cell(0, 1, 0), new Cell(3, 1, 0)), STONE);
        Cell power = new Cell(0, 2, 0), carried = new Cell(2, 3, 0);
        targets.put(power, "minecraft:redstone_block");
        targets.put(new Cell(0, 3, 0), "minecraft:sand");
        targets.put(new Cell(0, 4, 0), "minecraft:redstone_wire[east=side,north=side,power=0,south=side,west=side]");
        targets.put(new Cell(2, 2, 0), "minecraft:piston[extended=false,facing=up]");
        targets.put(carried, "minecraft:observer[facing=north,powered=false]");
        List<Cell> order = new java.util.ArrayList<>();
        world.listen((cell, before, after) -> { if (targets.containsKey(cell)) order.add(cell); });
        build(1_200);
        assertTrue(order.indexOf(carried) < order.indexOf(power), order.toString());
    }

    /** The sea of the giant base (December 30): the bots took the ice out again and again, through the glass beside it. */
    @Test
    void waterThatBlueIceFreezesIsLeftAlone() {
        String ice = "minecraft:brittle_ice[age=0]", water = "minecraft:water[level=0]";
        Cell frozen = new Cell(1, 1, 0);
        want(Box.of(new Cell(0, 0, -1), new Cell(3, 1, 1)), STONE);
        targets.put(new Cell(2, 1, 0), "minecraft:blue_ice");
        targets.put(frozen, water);
        world.listen((cell, before, after) -> {
            if (cell.equals(frozen) && String.valueOf(after).startsWith("minecraft:water") && "minecraft:blue_ice".equals(world.state(new Cell(2, 1, 0)))) world.set(frozen, ice);
        });
        body("Ada", HOME);
        start();
        run(600);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(ice, world.state(frozen));
    }

    /** A piston pulls its column in while the crew is still at work: put right, the machine would have a block too many. */
    @Test
    void whatAPistonHasMovedIsLeftAlone() {
        String slime = "minecraft:slime_block";
        want(Box.of(new Cell(0, 1, 0), new Cell(3, 1, 0)), STONE);
        List<String> drawn = List.of("minecraft:sticky_piston[extended=true,facing=up]", "minecraft:piston_head[facing=up,short=false,type=sticky]", slime, slime, "minecraft:gold_block");
        List<String> after = List.of("minecraft:sticky_piston[extended=false,facing=up]", slime, slime, "minecraft:gold_block", AIR);
        for (int i = 0; i < drawn.size(); i++) targets.put(new Cell(0, i + 2, 0), drawn.get(i));
        targets.put(new Cell(3, 2, 0), "minecraft:redstone_torch[lit=true]");
        body("Ada", HOME);
        start();
        sim.runUntil(s -> drawn.getLast().equals(world.state(new Cell(0, 6, 0))), 400);
        for (int i = 0; i < after.size(); i++) world.set(new Cell(0, i + 2, 0), after.get(i));
        run(800);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        for (int i = 0; i < after.size(); i++) assertEquals(after.get(i), world.state(new Cell(0, i + 2, 0)));
    }

    /** Put where it is drawn, over a gap, it would not go up and down with the rest. */
    @Test
    void whatIsMissingOfAColumnThatIsDownGoesOntoIt() {
        String slime = "minecraft:slime_block", gold = "minecraft:gold_block";
        want(Box.of(new Cell(0, 1, 0), new Cell(3, 1, 0)), STONE);
        List<String> drawn = List.of("minecraft:sticky_piston[extended=true,facing=up]", "minecraft:piston_head[facing=up,short=false,type=sticky]", slime, slime, gold);
        List<String> down = List.of("minecraft:sticky_piston[extended=false,facing=up]", slime, slime, gold, AIR);
        List<String> stands = List.of(down.get(0), slime, slime, AIR, gold);
        for (int i = 0; i < drawn.size(); i++) {
            targets.put(new Cell(0, i + 2, 0), drawn.get(i));
            world.set(new Cell(0, i + 2, 0), stands.get(i));
        }
        body("Ada", HOME);
        start();
        run(800);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        for (int i = 0; i < down.size(); i++) assertEquals(down.get(i), world.state(new Cell(0, i + 2, 0)));
    }

    @Test
    void tntIsNotPutWhereItWouldGoOff() {
        want(Box.of(new Cell(0, 1, 0), new Cell(3, 1, 0)), STONE);
        Cell power = new Cell(0, 2, 0), tnt = new Cell(1, 2, 0), safe = new Cell(3, 2, 0);
        targets.put(power, "minecraft:redstone_block");
        targets.put(tnt, "minecraft:tnt[unstable=false]");
        targets.put(safe, "minecraft:tnt[unstable=false]");
        body("Ada", HOME);
        start();
        run(800);
        assertEquals("minecraft:air", world.state(tnt));
        assertEquals("minecraft:tnt[unstable=false]", world.state(safe));
        assertTrue(job.snapshot().toString().contains("would_go_off"), job.snapshot().toString());
    }

    /** Two copper bulbs, one drawn lit; as in the game each turns with every pulse. */
    private void bulbs(Cell... stone) {
        String bulb = "minecraft:waxed_copper_bulb[lit=%s,powered=%s]";
        Cell lit = new Cell(4, 1, 4), dark = new Cell(8, 1, 4);
        targets.put(lit, bulb.formatted(true, false));
        targets.put(dark, bulb.formatted(false, false));
        for (Cell cell : stone) targets.put(cell, STONE);
        body("Ada", HOME);
        start();
        int[] pulses = {0};
        world.listen((cell, before, after) -> {
            boolean on = "minecraft:redstone_block".equals(after), off = "minecraft:redstone_block".equals(before);
            for (Cell c : List.of(lit, dark)) {
                if (!on && !off || c.distanceSquared(cell) != 1) continue;
                boolean was = "true".equals(com.vulpine.mcb.core.world.BlockState.property(world.state(c), "lit"));
                if (on) pulses[0]++;
                world.set(c, bulb.formatted(on != was, on));
            }
        });
        run(800);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(stone.length == 0 ? 1 : 0, pulses[0]);
        assertEquals(stone.length == 0, "true".equals(com.vulpine.mcb.core.world.BlockState.property(world.state(lit), "lit")));
        assertFalse("true".equals(com.vulpine.mcb.core.world.BlockState.property(world.state(dark), "lit")));
        for (Cell cell : Box.of(new Cell(2, 1, 2), new Cell(10, 4, 6))) assertFalse("minecraft:redstone_block".equals(world.state(cell)), cell.text());
    }

    @Test
    void aBulbThatIsDrawnLitGetsAPulse() {
        bulbs();
    }

    @Test
    void oneThatNothingFitsBesideStaysDark() {
        bulbs(new Cell(3, 1, 4), new Cell(5, 1, 4), new Cell(4, 1, 3), new Cell(4, 1, 5), new Cell(4, 2, 4));
    }

    /** A trough with a source at its west end. The water there runs one cell; on it goes only when something changes beside it. */
    private void trough(boolean runsOn) {
        Cell source = new Cell(3, 2, 4), one = new Cell(4, 2, 4), two = new Cell(5, 2, 4);
        String water = "minecraft:water[level=%d]";
        for (Cell cell : Box.of(new Cell(2, 1, 3), new Cell(6, 2, 5))) targets.put(cell, STONE);
        targets.put(source, water.formatted(0));
        targets.put(one, water.formatted(1));
        targets.put(two, water.formatted(2));
        body("Ada", HOME);
        start();
        int[] plugs = {0};
        world.listen((cell, before, after) -> {
            if (cell.equals(source) && after.equals(water.formatted(0))) world.set(one, water.formatted(1));
            if (!cell.equals(two)) return;
            if (Streams.PLUG.equals(after)) plugs[0]++;
            if (Streams.PLUG.equals(before) && runsOn) world.set(two, water.formatted(2));
        });
        run(1_200);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(1, plugs[0]);
        assertEquals(runsOn ? water.formatted(2) : AIR, world.state(two));
        assertEquals(runsOn ? List.of() : List.of("5,2,4"), job.snapshot().get("dry_streams"));
    }

    /** Somebody dug under the stream of the carpet machine, and beyond that place it stayed dry (December 30). */
    @Test
    void aStreamThatStoppedIsMadeToRunAgain() {
        trough(true);
    }

    @Test
    void oneThatDoesNotIsHelpedOnce() {
        trough(false);
    }

    private void troughOverWater(boolean runsOn) {
        Cell source = new Cell(3, 3, 4), one = new Cell(4, 3, 4), two = new Cell(5, 3, 4), pool = new Cell(4, 2, 4);
        String water = "minecraft:water[level=%d]";
        for (Cell cell : Box.of(new Cell(2, 1, 3), new Cell(6, 3, 5))) targets.put(cell, STONE);
        targets.put(source, water.formatted(0));
        targets.put(one, water.formatted(1));
        targets.put(two, water.formatted(2));
        targets.put(pool, water.formatted(0));
        body("Ada", HOME);
        start();
        int[] plugged = {-1, 0, 0};
        world.listen((cell, before, after) -> {
            if (cell.equals(source) && after.equals(water.formatted(0))) world.set(one, water.formatted(1));
            if (cell.equals(two) && Streams.PLUG.equals(after)) plugged[2]++;
            if (!cell.equals(pool) || !Streams.PLUG.equals(after)) return;
            plugged[0] = 0;
            plugged[1]++;
        });
        sim.runUntil(s -> {
            // water takes 5 ticks to see where it can go, and goes only while the floor is there
            if (plugged[0] >= 0 && Streams.PLUG.equals(world.state(pool)) && ++plugged[0] == 5 && runsOn) world.set(two, water.formatted(2));
            return job.status().terminal();
        }, 1_500);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(List.of(1, 0), List.of(plugged[1], plugged[2]), "once under it, and never where it would do nothing");
        assertEquals(water.formatted(0), world.state(pool));
        assertEquals(runsOn ? water.formatted(2) : AIR, world.state(two));
        assertEquals(runsOn ? List.of() : List.of("5,3,4"), job.snapshot().get("dry_streams"));
    }

    /** Both carpet machines of the giant base (December 30): over other water it does not run on by itself, and a block beside it changes nothing. */
    @Test
    void aStreamOverWaterGetsAFloorForAMoment() {
        troughOverWater(true);
    }

    @Test
    void theFloorComesOutAgainWhereItIsOfNoUse() {
        troughOverWater(false);
    }

    /** The carpet machine of the base: drawn with its pistons out, built with them in, it stood still until one had been out (December 25). */
    @Test
    void aPistonThatIsDrawnOutGetsHoldOfItsBlocks() {
        Cell piston = new Cell(4, 1, 4), head = new Cell(4, 2, 4), slime = new Cell(4, 3, 4), gold = new Cell(4, 4, 4);
        String sticky = "minecraft:sticky_piston[extended=%s,facing=up]", out = "minecraft:piston_head[facing=up,short=false,type=sticky]";
        targets.put(piston, sticky.formatted(true));
        targets.put(head, out);
        targets.put(slime, "minecraft:slime_block");
        targets.put(gold, "minecraft:gold_block");
        body("Ada", HOME);
        start();
        world.listen((cell, before, after) -> {
            if (cell.distanceSquared(piston) != 1) return;
            if ("minecraft:redstone_block".equals(after)) {
                world.set(piston, sticky.formatted(true));
                world.set(head, out);
            } else if ("minecraft:redstone_block".equals(before)) {
                world.set(piston, sticky.formatted(false));
                world.set(head, "minecraft:slime_block");
                world.set(slime, "minecraft:gold_block");
                world.set(gold, AIR);
            }
        });
        run(800);
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(List.of(sticky.formatted(false), "minecraft:slime_block", "minecraft:gold_block", AIR),
                List.of(world.state(piston), world.state(head), world.state(slime), world.state(gold)));
        for (Cell cell : Box.of(new Cell(2, 1, 2), new Cell(6, 6, 6))) assertFalse("minecraft:redstone_block".equals(world.state(cell)), cell.text());
    }

    /** With nothing to give the lock its power it is not waited for forever. */
    @Test
    void aLatchWhoseLockNeverComesOnIsBuiltAllTheSame() {
        want(Box.of(new Cell(3, 1, 3), new Cell(6, 1, 6)), STONE);
        targets.put(LATCH, "minecraft:repeater[delay=1,facing=east,locked=true,powered=false]");
        targets.put(LOCK, "minecraft:repeater[delay=1,facing=south,locked=false,powered=true]");
        build(800);
    }

    /** The game turns covered grass to dirt, whatever is done about it. */
    @Test
    void grassThatDiesUnderAFloorIsLeftAlone() {
        String grass = "minecraft:grass_block[snowy=false]";
        Box ground = Box.of(new Cell(0, 1, 0), new Cell(3, 1, 3));
        want(ground, grass);
        want(Box.of(new Cell(0, 2, 0), new Cell(3, 2, 3)), STONE);
        body("Ada", HOME);
        start();
        run(20);
        for (int i = 0; i < 40 && !job.status().terminal(); i++) {
            for (Cell cell : ground) {
                if (grass.equals(world.state(cell)) && STONE.equals(world.state(cell.offset(0, 1, 0)))) world.set(cell, "minecraft:dirt");
            }
            run(20);
        }
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertEquals(32, job.snapshot().get("placed"), "nothing was done twice");
    }

    /** A wide site is not all there when the job starts, and no block change tells of a chunk that comes in. */
    @Test
    void whatLoadsLaterIsBuiltToo() {
        want(0, 1, 0, STONE);
        want(3, 1, 0, STONE);
        want(20, 1, 0, STONE);
        List<Cell> away = List.of(new Cell(3, 1, 0), new Cell(20, 1, 0));
        away.forEach(world::unload);
        body("Ada", HOME);
        start();
        run(200);
        assertEquals(JobStatus.RUNNING, job.status());
        world.removeListener(changes);
        away.forEach(cell -> world.set(cell, AIR));
        world.listen(changes);
        run(400);
        assertBuilt();
    }
}
