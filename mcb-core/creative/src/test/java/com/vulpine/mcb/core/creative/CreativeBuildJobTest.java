package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** One creative body building small structures from start to finish. */
class CreativeBuildJobTest {
    private static final String STONE = "minecraft:stone";
    private static final String AIR = "minecraft:air";
    private static final Cell HOME = new Cell(-4, 1, 0);

    private final SimWorld world = SimWorld.sparse().rest(cell -> AIR);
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
        targets.put(new Cell(x, y, z), state);
    }

    private void want(Box box, String state) {
        for (Cell cell : box) targets.put(cell, state);
    }

    private SimBody body(String id, Cell at) {
        return sim.addBody(id, at, Map.of()).creative(true);
    }

    private void start() {
        job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets);
        world.listen(job.changes());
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
        assertTrue(new Exits(new Air(sim.reachWorld()), Box.of(new Cell(0, 1, 0), new Cell(6, 5, 6)))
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
        assertEquals(Map.of("Ada", Map.of("state", "waiting", "placed", 14, "broken", 1),
                "Bob", Map.of("state", "waiting", "placed", 9, "broken", 0)), end.get("bodies"));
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
        run(400);
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals(Map.of("3,1,0", "unloaded"), job.snapshot().get("failed"));
    }
}
