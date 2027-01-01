package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A builder that has shut itself in gets out: a door, a drop, a scaffold column, and last of all one of the
 * blocks its own job placed, which goes back once it is out. Never a door, a container, a protected cell, a cell
 * the job did not place or one another job owns.
 */
class BreakOutTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String BEDROCK = "minecraft:bedrock";
    private static final String STONE = "minecraft:stone";
    private static final String PICKAXE = "minecraft:wooden_pickaxe";
    /** Out of reach of every cell of the room: work only a body that is out can do. */
    private static final Cell OUTSIDE = new Cell(-8, 65, 3);
    /** The cell of the ring's top layer the forbidden exits are in. */
    private static final Cell TOP = new Cell(0, 66, 3);

    /** Walls round (0..6, 0..6), {@code height} high, of {@code block}. */
    private static Map<Cell, String> ring(String block, int height) {
        return ring(block, height, 6);
    }

    /** Walls round (0..far, 0..far). */
    private static Map<Cell, String> ring(String block, int height, int far) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int y = 65; y < 65 + height; y++) {
            for (int x = 0; x <= far; x++) {
                for (int z = 0; z <= far; z++) {
                    if (x == 0 || x == far || z == 0 || z == far) cells.put(new Cell(x, y, z), block);
                }
            }
        }
        return cells;
    }

    /** A long room of bedrock whose one block that may be broken is out of reach from where the body starts. */
    private static Room longRoom() {
        Map<Cell, String> walls = ring(BEDROCK, 2, 14);
        walls.put(TOP, PLANKS);
        Room room = new Room(walls, Set.of());
        room.begin = new Cell(12, 65, 3);
        return room;
    }

    /** A room the job has built round a body at its middle, with work left outside. */
    private static final class Room {
        final SimWorld world = ScaffoldingTest.ground();
        final Map<Cell, String> walls;
        final Map<Cell, String> template = new LinkedHashMap<>();
        /** Every block that was taken out of a cell of the walls. */
        final List<Cell> broken = new ArrayList<>();
        /** Walls somebody else put there: standing before the job began. */
        final Set<Cell> theirs;
        BuildOptions options = BuildOptions.defaults();
        /** Where the body that is walled in starts. */
        Cell begin = new Cell(3, 65, 3);
        SimBuild build;

        Room(Map<Cell, String> walls, Set<Cell> theirs) {
            this.walls = walls;
            this.theirs = theirs;
            template.putAll(walls);
            template.put(OUTSIDE, PLANKS);
        }

        Room start(Map<String, Integer> carried) {
            theirs.forEach(c -> world.set(c, walls.get(c)));
            build = new SimBuild(world, BuildRig.template(template), options, List.of());
            Crew crew = build.job.crew();
            walls.forEach((c, state) -> {
                if (theirs.contains(c)) return;
                crew.board.expect(c, state, "b0", 0);
                world.set(c, state);
            });
            world.listen((c, was, is) -> {
                if (walls.containsKey(c) && is.equals("minecraft:air")) broken.add(c);
            });
            build.add("b0", begin, carried);
            build.start();
            return this;
        }

        List<JobEvent> events(String type) {
            return build.sim.hub().events(0).stream().filter(e -> e.type().equals(type)).toList();
        }

        /** Bedrock over the room and its walls: no column leads out of it, whatever the body carries. */
        Room roofed() {
            return roofed(6);
        }

        Room roofed(int far) {
            for (int x = 0; x <= far; x++) for (int z = 0; z <= far; z++) world.set(new Cell(x, 68, z), BEDROCK);
            return this;
        }

        void assertFinished() {
            assertEquals(JobStatus.DONE, build.job.status(), String.valueOf(build.job.snapshot()));
            assertBuilt();
        }

        /** Every cell of the template holds its block. */
        void assertBuilt() {
            template.forEach((c, state) -> assertEquals(com.vulpine.mcb.core.world.BlockState.name(state),
                com.vulpine.mcb.core.world.BlockState.name(world.state(c)), "at " + c.text()));
        }
    }

    @Test
    void aBodyInAFinishedRoomWithADoorWalksOutThroughIt() {
        Map<Cell, String> walls = ring(PLANKS, 3);
        walls.put(new Cell(3, 65, 0), "minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]");
        walls.put(new Cell(3, 66, 0), "minecraft:oak_door[facing=north,half=upper,hinge=left,open=false,powered=false]");
        Room room = new Room(walls, Set.of()).start(Map.of(PLANKS, 1));
        room.build.run(3000);
        room.assertFinished();
        assertEquals(List.of(), room.broken, "a door is walked through: nothing is broken");
    }

    @Test
    void aBodyWithNoOtherWayOutBreaksOneOfItsOwnBlocksAndPutsItBack() {
        Room room = new Room(ring(PLANKS, 2), Set.of()).start(Map.of(PLANKS, 1));
        room.build.run(3000);
        room.assertFinished();
        assertEquals(1, room.broken.size(), "one block, once: " + room.broken);
        assertEquals(66, room.broken.getFirst().y(), "the top one is enough to step out over");
        assertEquals(1, room.events("job_break_out").size());
    }

    @Test
    void aWallThatTakesTwoBlocksToPassTakesTwoAndNoMore() {
        Room room = new Room(ring(PLANKS, 3), Set.of()).start(Map.of(PLANKS, 1));
        room.build.run(4000);
        room.assertFinished();
        assertEquals(2, room.broken.size(), room.broken.toString());
    }

    @Test
    void ofEqualWaysTheBlockThatComesBackAsItselfIsBroken() {
        Map<Cell, String> walls = ring(STONE, 2);
        walls.put(TOP, PLANKS);
        // stone comes back as cobblestone: it would take the spare the body carries
        Room room = new Room(walls, Set.of()).roofed().start(Map.of(PLANKS, 1, STONE, 2, PICKAXE, 1));
        room.build.run(3000);
        room.assertFinished();
        assertEquals(List.of(TOP), room.broken);
    }

    @Test
    void aBlockThatDoesNotComeBackIsBrokenOnlyWithASpareToPutBack() {
        Room room = new Room(ring(STONE, 2), Set.of()).roofed().start(Map.of(PLANKS, 1, STONE, 1, PICKAXE, 1));
        room.build.run(3000);
        room.assertFinished();
        assertEquals(1, room.broken.size(), room.broken.toString());
    }

    @Test
    void aColumnIsRaisedBeforeAnyBlockOfTheJobsIsBroken() {
        Room room = new Room(ring(PLANKS, 3), Set.of()).start(Map.of(PLANKS, 1, ScaffoldingTest.SCAFFOLDING, 8));
        room.build.run(4000);
        room.assertFinished();
        assertEquals(List.of(), room.broken);
        assertEquals(List.of(), room.events("job_break_out"));
    }

    @Test
    void groundNobodyOwnsIsCutBeforeAnyBlockOfTheJobsIsBroken() {
        Map<Cell, String> walls = ring(PLANKS, 2);
        walls.remove(new Cell(0, 65, 3));
        walls.remove(TOP);
        Room room = new Room(walls, Set.of()).roofed();
        room.world.set(new Cell(0, 65, 3), "minecraft:dirt");
        room.world.set(TOP, "minecraft:dirt");
        room.start(Map.of(PLANKS, 1));
        room.build.run(3000);
        room.assertFinished();
        assertEquals(List.of(), room.broken);
        assertEquals(List.of(), room.events("job_break_out"));
    }

    @Test
    void groundTheDrawingTakesInIsDugOutAndPutBack() {
        // the giant base's drawing holds the grass its machines stand on: no worker placed it, and two bots shut in
        // between the chests of one stood on it for good, a room with a way out one block under them
        Map<Cell, String> walls = ring(BEDROCK, 2);
        Cell low = new Cell(0, 65, 3);
        walls.put(low, "minecraft:dirt");
        walls.put(TOP, "minecraft:grass_block[snowy=false]");
        Room room = new Room(walls, Set.of(low, TOP)).roofed().start(Map.of(PLANKS, 1, "minecraft:grass_block", 1));
        room.build.run(3000);
        room.assertFinished();
        assertEquals(List.of(TOP), room.broken, "the top one is enough to step out over");
    }

    /** What it reaches from half a block up it does not see from the ground of the same cell: it stood on for good (giant base, December 31). */
    @Test
    void aBodyOnASlabBreaksWhatItReachesFromThere() {
        Cell here = new Cell(1, 65, 1);
        Map<Cell, String> walls = ring(BEDROCK, 4, 2);
        List<Cell> door = List.of(new Cell(0, 66, 1), new Cell(0, 67, 1));
        door.forEach(c -> walls.put(c, PLANKS));
        Room room = new Room(walls, Set.of());
        room.begin = here;
        String slab = "minecraft:stone_brick_slab[type=bottom,waterlogged=false]";
        room.template.put(here, slab);
        room.start(Map.of(PLANKS, 1));
        room.world.set(here, slab);
        room.build.sim.body("b0").setPose(1.5, 65.5, 1.5);
        room.build.run(3000);
        assertEquals(Set.copyOf(door), Set.copyOf(room.broken));
        room.assertFinished();
    }

    /** A block with a carpet on it is a hair too high to step up on: a bot of the tower stood between the seats of a sofa for good (live, December 31). */
    @Test
    void aBodyAmongCarpetedBlocksTakesACarpetOff() {
        String carpet = "minecraft:green_carpet";
        Map<Cell, String> walls = ring("minecraft:green_wool", 1, 2);
        ring(carpet, 1, 2).keySet().forEach(c -> walls.put(c.offset(0, 1, 0), carpet));
        Room room = new Room(walls, Set.of());
        room.begin = new Cell(1, 65, 1);
        room.start(Map.of(PLANKS, 1));
        room.build.run(3000);
        room.assertFinished();
        assertEquals(1, room.broken.size(), room.broken.toString());
        assertEquals(66, room.broken.getFirst().y());
    }

    @Test
    void aSecondBodyBehindTheSameWallFollowsTheFirstOut() {
        Room room = new Room(ring(PLANKS, 2), Set.of()).roofed();
        for (int z = 0; z <= 6; z++) room.template.put(new Cell(-8, 65, z), PLANKS);
        room.start(Map.of(PLANKS, 4));
        room.build.sim.hub().join(BuildRig.JOB, room.build.add("b1", new Cell(2, 65, 2), Map.of(PLANKS, 4)));
        room.build.run(4000);
        room.assertFinished();
        assertEquals(1, room.broken.size(), "one way out serves both: " + room.broken);
        assertEquals(1, room.events("job_break_out").size());
    }

    /**
     * Two bodies fill the hole they are shut in, and only its floor comes out: each stood on a block of it, and a block somebody stands on was left
     * alone. Three bots of the tower stood like that for hours (live, December 31). A step down hurts nobody, and it is the way out for both.
     */
    @Test
    void bodiesThatFillTheirHoleTakeTheFloorOut() {
        Map<Cell, String> walls = new LinkedHashMap<>();
        for (int x = 2; x <= 5; x++) for (int z = 2; z <= 4; z++) for (int y = 67; y <= 70; y++) {
            boolean hole = z == 3 && (x == 3 || x == 4);
            if (!hole || y == 70) walls.put(new Cell(x, y, z), BEDROCK);
            else if (y == 67) walls.put(new Cell(x, y, z), PLANKS);
        }
        Room room = new Room(walls, Set.of());
        room.begin = new Cell(3, 68, 3);
        room.start(Map.of(PLANKS, 4));
        room.build.sim.hub().join(BuildRig.JOB, room.build.add("b1", new Cell(4, 68, 3), Map.of(PLANKS, 4)));
        room.build.run(4000);
        room.assertFinished();
    }

    @Test
    void theBlocksOfABodyThatLeftTheJobArePutBackByAnother() {
        Room room = new Room(ring(PLANKS, 2), Set.of()).roofed();
        for (int z = -10; z <= 16; z++) room.template.put(new Cell(-10, 65, z), PLANKS);
        room.start(Map.of());
        Body outside = room.build.add("b1", new Cell(-12, 65, -12), Map.of(PLANKS, 40));
        room.build.sim.hub().join(BuildRig.JOB, outside);
        room.build.run(job -> !room.broken.isEmpty(), 1000);
        assertEquals(1, room.broken.size(), String.valueOf(room.build.job.snapshot()));
        room.build.sim.hub().leave(BuildRig.JOB, "b0");
        assertEquals(JobStatus.RUNNING, room.build.job.status());
        room.build.run(3000);
        room.assertFinished();
    }

    /** Work outside that takes a body of its own a long while: the job is never idle meanwhile. */
    private static void workOutside(Room room) {
        room.world.fill(Box.of(new Cell(-24, 64, -24), new Cell(30, 64, 30)), STONE); // ground past the bigger site
        for (int z = -10; z <= 16; z++) for (int y = 65; y <= 66; y++) room.template.put(new Cell(-10, y, z), PLANKS);
    }

    private static Body outsider(Room room) {
        Body outside = room.build.add("b2", new Cell(-12, 65, -12), Map.of(PLANKS, 60));
        room.build.sim.hub().join(BuildRig.JOB, outside);
        return outside;
    }

    private static boolean workLeft(Room room) {
        return room.template.entrySet().stream()
            .anyMatch(e -> e.getKey().x() == -10 && !room.world.state(e.getKey()).equals(e.getValue()));
    }

    @Test
    void whenTheBreakerLeavesTheOneBehindTheBlocksGoesOnWithItsBreakOut() {
        Room room = longRoom().roofed(14);
        workOutside(room);
        room.start(Map.of());
        outsider(room);
        room.build.run(job -> !room.events("job_break_out").isEmpty(), 1000);
        assertEquals(1, room.events("job_break_out").size(), String.valueOf(room.build.job.snapshot()));
        room.build.sim.hub().join(BuildRig.JOB, room.build.add("b1", new Cell(4, 65, 3), Map.of()));
        room.build.sim.hub().leave(BuildRig.JOB, "b0");
        assertEquals(List.of(), room.broken, "it left before the block was out");
        room.build.run(job -> !room.broken.isEmpty() || !workLeft(room), 3000);
        assertEquals(List.of(TOP), room.broken, "not once all else was done: " + room.build.job.snapshot());
        assertTrue(workLeft(room));
        assertEquals(1, room.events("job_break_out").size(), "the same break-out");
        room.build.run(4000);
        room.assertFinished();
    }

    @Test
    void whenTheBreakerLeavesOneThatCannotBreakItsBlocksFindsItsOwnWay() {
        Cell far = new Cell(0, 66, 1);
        Map<Cell, String> walls = ring(BEDROCK, 2, 14);
        walls.put(new Cell(14, 66, 3), STONE); // near the breaker, and it takes a pickaxe
        walls.put(far, "minecraft:grass_block"); // like the stone it takes a spare to put back
        Room room = new Room(walls, Set.of()).roofed(14);
        room.begin = new Cell(9, 65, 3);
        workOutside(room);
        room.start(Map.of(PICKAXE, 1, STONE, 1, "minecraft:grass_block", 1));
        outsider(room);
        room.build.run(job -> !room.events("job_break_out").isEmpty(), 1000);
        assertEquals(1, room.events("job_break_out").size(), String.valueOf(room.build.job.snapshot()));
        room.build.sim.hub().join(BuildRig.JOB, room.build.add("b1", new Cell(3, 65, 3), Map.of(STONE, 1, "minecraft:grass_block", 1)));
        room.build.sim.hub().leave(BuildRig.JOB, "b0");
        room.build.run(job -> !room.broken.isEmpty() || !workLeft(room), 3000);
        assertEquals(List.of(far), room.broken, String.valueOf(room.build.job.snapshot()));
        assertTrue(workLeft(room));
        assertEquals(2, room.events("job_break_out").size());
    }

    @Test
    void aDropWhoseWalkOnceFailedIsTriedAgainRatherThanEndingTheJob() {
        Scripted s = Scripted.ledge(BEDROCK);
        int[] tries = s.failsOffTheLedge(2); // the fall, and then the same way by its own planner
        s.run(3000);
        assertEquals(JobStatus.DONE, s.job.status(), String.valueOf(s.job.snapshot()));
        assertTrue(tries[0] >= 1);
    }

    @Test
    void aPlannerWalkOutThatOnceFailedIsTriedAgainRatherThanEndingTheJob() {
        Scripted s = Scripted.closedRing();
        int[] tries = s.failsOutOfTheRing(1);
        s.run(3000);
        assertEquals(JobStatus.DONE, s.job.status(), String.valueOf(s.job.snapshot()));
        assertEquals(List.of(), s.events("job_break_out"));
        assertTrue(tries[0] >= 1);
    }

    @Test
    void aWalkOutThatAlwaysFailsEndsTheJobOnceItHasBeenTriedAgain() {
        Scripted s = Scripted.closedRing();
        int[] tries = s.failsOutOfTheRing(Integer.MAX_VALUE);
        s.run(5000);
        assertEquals(JobStatus.FAILED, s.job.status(), String.valueOf(s.job.snapshot()));
        assertEquals(2, tries[0], "once, and once more when the job would have ended");
        assertEquals(1, s.events("job_shut_in").size(), "told once");
    }

    /** What may stand in the one place the room could be left by. */
    enum Forbidden { IRON_DOOR, CHEST, PROTECTED, ANOTHER_JOBS, NOT_PLACED_BY_THE_JOB, NO_SPARE_TO_PUT_BACK }

    @ParameterizedTest
    @EnumSource(Forbidden.class)
    void whenOnlyWhatMustNotBeBrokenLeadsOutItSaysSoAndBreaksNothing(Forbidden what) {
        Map<Cell, String> walls = ring(BEDROCK, 2);
        walls.put(TOP, PLANKS);
        Set<Cell> theirs = Set.of();
        switch (what) {
            case IRON_DOOR -> {
                walls.put(new Cell(0, 65, 3), "minecraft:iron_door[facing=west,half=lower,hinge=left,open=false,powered=false]");
                walls.put(TOP, "minecraft:iron_door[facing=west,half=upper,hinge=left,open=false,powered=false]");
            }
            case CHEST -> walls.put(TOP, "minecraft:chest[facing=west,type=single,waterlogged=false]");
            case NOT_PLACED_BY_THE_JOB -> theirs = Set.of(TOP);
            case NO_SPARE_TO_PUT_BACK -> walls.put(TOP, "minecraft:glass");
            default -> { }
        }
        Room room = new Room(walls, theirs);
        if (what == Forbidden.PROTECTED) room.options = BuildOptions.defaults().withProtected(Set.of(TOP));
        room.start(Map.of(PLANKS, 1));
        if (what == Forbidden.ANOTHER_JOBS) room.build.sim.hub().start(new Owner(Set.of(TOP)), BuildRig.DIMENSION, List.of());
        room.build.run(3000);
        assertEquals(List.of(), room.broken);
        assertEquals(JobStatus.FAILED, room.build.job.status(), String.valueOf(room.build.job.snapshot()));
        assertEquals("blocked", room.build.job.snapshot().get("stop"));
        List<JobEvent> told = room.events("job_shut_in");
        assertEquals(1, told.size(), "told once: " + told);
        assertEquals("b0", told.getFirst().data().get("body"));
        assertEquals(new Cell(3, 65, 3).text(), told.getFirst().data().get("cell"));
    }

    @Test
    void aBodyThatCannotBeGotOutDoesNotEndTheJobWhileAnotherWorks() {
        Room room = new Room(ring(BEDROCK, 3), Set.of());
        for (int z = 0; z <= 6; z++) room.template.put(new Cell(-8, 65, z), PLANKS);
        room.start(Map.of());
        room.build.sim.hub().join(BuildRig.JOB, room.build.add("b1", new Cell(-10, 65, 3), Map.of(PLANKS, 7)));
        room.build.run(3000);
        room.assertBuilt();
        assertEquals(List.of(), room.broken);
        // all there is to build stands, and the job says what is left: a body in there
        assertShutInFor(room.build.job, room.events("job_shut_in"), "b0");
    }

    @Test
    void aJobWithNothingElseLeftGetsItsShutInBodyOutBeforeItIsDone() {
        Room room = new Room(ring(PLANKS, 2), Set.of());
        room.template.remove(OUTSIDE);
        room.start(Map.of()); // nothing to stand on: with a block to spare its planner would climb out
        room.build.run(3000);
        room.assertFinished();
        assertEquals(1, room.broken.size(), "one block, once: " + room.broken);
        assertOutside(room, "b0");
    }

    @Test
    void aJobThatEndsWithTheStructureGetsItsShutInBodyOutFirst() {
        Room room = new Room(ring(PLANKS, 2), Set.of());
        room.template.remove(OUTSIDE);
        room.options = BuildOptions.defaults().withUntil(BuildOptions.UNTIL_STRUCTURE);
        room.start(Map.of());
        room.build.run(3000);
        room.assertFinished();
        assertEquals("until_structure", room.build.job.snapshot().get("stop"));
        assertEquals(1, room.broken.size(), "one block, once: " + room.broken);
        assertOutside(room, "b0");
    }

    @Test
    void aJobThatEndsWithTheSiteIsNotDoneWithABodyInAPit() {
        SimWorld world = ScaffoldingTest.ground();
        ring(BEDROCK, 3).forEach(world::set);
        SimBuild b = new SimBuild(world, BuildRig.template(Map.of(OUTSIDE, PLANKS)),
            BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("b0", new Cell(3, 65, 3), Map.of());
        b.start();
        b.run(3000);
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertShutInFor(b.job, b.sim.hub().events(0).stream().filter(e -> e.type().equals("job_shut_in")).toList(), "b0");
    }

    /** An island: no walk leaves the site because there is nowhere to leave it to, which shuts nobody in. */
    @Test
    void aBodyOnGroundThatEndsAtTheSiteIsNotShutIn() {
        SimWorld world = new SimWorld();
        world.fill(Box.of(new Cell(-4, 63, -4), new Cell(4, 64, 4)), STONE);
        Cell work = new Cell(0, 65, 0);
        SimBuild b = new SimBuild(world, BuildRig.template(Map.of(work, PLANKS)), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(3, 65, 3), Map.of(PLANKS, 1));
        b.start();
        b.run(1000);

        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(PLANKS, world.state(work));
        assertEquals(List.of(), b.sim.hub().events(0).stream().filter(e -> e.type().equals("job_shut_in")).toList());
    }

    private static void assertShutInFor(BuildJob job, List<JobEvent> told, String body) {
        assertEquals(JobStatus.FAILED, job.status(), String.valueOf(job.snapshot()));
        assertEquals("shut_in", job.snapshot().get("stop"), String.valueOf(job.snapshot()));
        assertEquals(1, told.size(), "told once: " + told);
        assertEquals(body, told.getFirst().data().get("body"));
    }

    private static void assertOutside(Room room, String body) {
        Cell at = room.build.sim.bodies().stream().filter(b -> b.id().equals(body)).findFirst().orElseThrow().feet();
        assertTrue(at.x() < 0 || at.x() > 6 || at.z() < 0 || at.z() > 6, body + " is still at " + at.text());
    }

    @Test
    void aWayThatFailedIsTriedAgainOnceTheGroundChangesRatherThanEndingTheJob() {
        Room room = longRoom().roofed(14).start(Map.of(PLANKS, 1));
        room.build.run(job -> !room.broken.isEmpty(), 1000);
        // something comes down outside the gap before the body is through it, and the one way out is gone
        for (int y = 65; y <= 67; y++) room.world.set(new Cell(-1, y, 3), BEDROCK);
        room.build.run(job -> !room.events("job_shut_in").isEmpty(), 1000);
        assertEquals(1, room.events("job_shut_in").size(), String.valueOf(room.build.job.snapshot()));
        // away from the pocket: nothing the body is shut in with changes
        for (int y = 65; y <= 67; y++) room.world.set(new Cell(-1, y, 3), "minecraft:air");
        room.build.run(3000);
        room.assertFinished();
        assertEquals(2, room.events("job_break_out").size(), String.valueOf(room.broken));
    }

    @Test
    void aWayWhoseWalkOnceFailedIsTriedAgainRatherThanEndingTheJob() {
        Scripted s = Scripted.ring();
        s.gapClosesOnTheWayOut(1);
        s.run(2000);
        assertEquals(JobStatus.DONE, s.job.status(), String.valueOf(s.job.snapshot()));
        assertEquals(2, s.events("job_break_out").size());
        assertEquals(PLANKS, s.world.state(TOP));
    }

    @Test
    void aWayWhoseWalkAlwaysFailsEndsTheJobOnceItHasBeenTriedAgain() {
        Scripted s = Scripted.ring();
        s.gapClosesOnTheWayOut(Integer.MAX_VALUE);
        s.run(3000);
        assertEquals(JobStatus.FAILED, s.job.status(), String.valueOf(s.job.snapshot()));
        assertEquals("blocked", s.job.snapshot().get("stop"));
        assertEquals(2, s.events("job_break_out").size(), "once, and once more when the job would have ended");
        assertEquals(1, s.events("job_shut_in").size(), "told once");
    }

    @Test
    void aBodyOnTheOnlySpotTheBlockCanBeBrokenFromBreaksItItself() {
        Cell spot = TOP.offset(1, -1, 0);
        Scripted s = Scripted.twoInATightPocket(ring(BEDROCK, 2), PLANKS, spot,
            Puppet.items(PLANKS, 8), Puppet.items(PLANKS, 8));
        s.run(3000);
        assertEquals(JobStatus.DONE, s.job.status(), String.valueOf(s.job.snapshot()));
        assertEquals(List.of("b1"), s.brokeTop(), "the one standing there");
        assertEquals(PLANKS, s.world.state(TOP));
    }

    @Test
    void aBodyOnTheOnlySpotThatCannotBreakTheBlockMakesRoom() {
        Cell spot = TOP.offset(1, -1, 0);
        // stone takes a pickaxe, and the body on the spot has none
        Scripted s = Scripted.twoInATightPocket(ring(BEDROCK, 2), STONE, spot,
            Puppet.items(PLANKS, 8, STONE, 2, PICKAXE, 1), Puppet.items(PLANKS, 8));
        s.run(3000);
        assertEquals(JobStatus.DONE, s.job.status(), String.valueOf(s.job.snapshot()));
        assertEquals(List.of("b0"), s.brokeTop(), "the one whose break-out it is");
        assertEquals(STONE, s.world.state(TOP));
    }

    @Test
    void aFollowerWithNothingToDoWalksOutThroughTheOpenGap() {
        Cell spot = TOP.offset(1, -1, 0);
        Scripted s = Scripted.twoInATightPocket(ring(BEDROCK, 2), STONE, spot,
            Puppet.items(PLANKS, 8, STONE, 2, PICKAXE, 1), Puppet.items());
        s.run(3000);
        assertEquals(JobStatus.DONE, s.job.status(), String.valueOf(s.job.snapshot()));
        assertTrue(!Scripted.inRing(s.bodies.get(1).pose().cell()), "still in: " + s.bodies.get(1).pose().cell());
        assertEquals(STONE, s.world.state(TOP));
    }

    /** The one it followed is out and the way has closed behind him: it waited for him for good (live tower, December 31). */
    @Test
    void aFollowerThatCannotGoAfterTheOtherLooksForItsOwnWay() {
        Cell spot = TOP.offset(1, -1, 0);
        Scripted s = Scripted.twoInATightPocket(ring(BEDROCK, 2), STONE, spot,
            Puppet.items(PLANKS, 8, STONE, 2, PICKAXE, 1), Puppet.items(STONE, 2, PICKAXE, 1));
        var closed = s.fails;
        ScriptedBody[] follower = {null};
        s.fails = (body, walk) -> {
            if (closed.test(body, walk)) return true;
            List<JobEvent> out = s.events("job_break_out");
            if (follower[0] != null || out.isEmpty() || body.id().equals(out.getFirst().data().get("body")) || !s.follows(body.id())) return false;
            follower[0] = body;
            s.job.crew().board.expect(TOP, STONE, "b0", s.tick);
            s.world.set(TOP, STONE);
            return true;
        };
        for (int i = 0; i < 1000 && follower[0] == null; i++) s.run(1);
        assertNotNull(follower[0], "one goes after the other");
        int waited = 0;
        while (waited < 1000 && Scripted.inRing(follower[0].pose().cell())) {
            s.run(1);
            waited++;
        }
        assertTrue(waited < 100, "it sat there for " + waited + " ticks");
        s.run(3000);
        assertEquals(JobStatus.DONE, s.job.status(), String.valueOf(s.job.snapshot()));
        assertEquals(STONE, s.world.state(TOP));
    }

    @Test
    void aWayPassesTheCellsItWalksAndFallsThrough() {
        List<Cell> way = List.of(new Cell(0, 70, 0), new Cell(1, 66, 0), new Cell(2, 66, 0));
        assertTrue(BreakOut.passes(way, new Cell(1, 68, 0)), "fallen through");
        assertTrue(BreakOut.passes(way, new Cell(1, 71, 0)), "the head as the fall begins");
        assertTrue(BreakOut.passes(way, new Cell(2, 67, 0)), "the head along the floor");
        assertTrue(!BreakOut.passes(way, new Cell(1, 72, 0)), "over the head");
        assertTrue(!BreakOut.passes(way, new Cell(2, 65, 0)), "under the feet");
        assertTrue(!BreakOut.passes(way, new Cell(1, 68, 1)), "beside the way");
    }

    @Test
    void aDropWhoseWalkFailsFallsThroughToABlockBeingBroken() {
        Scripted s = Scripted.ledge(PLANKS);
        s.fails = (body, walk) -> !Scripted.onTheLedge(walk) && s.events("job_break_out").isEmpty();
        s.run(2000);
        assertEquals(JobStatus.DONE, s.job.status(), String.valueOf(s.job.snapshot()));
        assertEquals(1, s.events("job_break_out").size());
        assertEquals(List.of(), s.events("job_shut_in"));
    }

    /**
     * A job whose bodies the test plays: every action succeeds as {@link Puppet} plays it, unless it is a walk
     * {@link #fails} says fails.
     */
    private static final class Scripted {
        final MemoryWorld world = new MemoryWorld();
        final JobHub hub = new JobHub();
        final List<ScriptedBody> bodies = new ArrayList<>();
        final List<String> top = new ArrayList<>();
        /** Which walks fail. */
        BiPredicate<ScriptedBody, ScriptedBody.Call> fails = (body, walk) -> false;
        BuildJob job;
        private long tick;

        Scripted() {
            world.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), STONE);
        }

        /** In and out of the low ring leads through TOP only: no walk crosses while a block is in it. */
        private boolean crosses(ScriptedBody body, ScriptedBody.Call walk) {
            return inRing(body.pose().cell()) != inRing(goal(walk));
        }

        private boolean gapOpen() {
            return com.vulpine.mcb.core.world.BlockState.AIR.equals(world.state(TOP));
        }

        /** The first {@code times} walks through the gap fail, and by then the block is back in it. */
        void gapClosesOnTheWayOut(int times) {
            int[] left = {times};
            fails = (body, walk) -> {
                if (!crosses(body, walk)) return false;
                if (!gapOpen()) return true;
                if (left[0] == 0) return false;
                left[0]--;
                job.crew().board.expect(TOP, PLANKS, body.id(), tick);
                world.set(TOP, PLANKS);
                return true;
            };
        }

        /** The first {@code times} walks out of the ring fail; returns how many have. */
        int[] failsOutOfTheRing(int times) {
            int[] failed = {0};
            fails = (body, walk) -> inRing(body.pose().cell()) && !inRing(goal(walk)) && failed[0] < times && ++failed[0] > 0;
            return failed;
        }

        /** The first {@code times} walks down from the ledge fail; returns how many have. */
        int[] failsOffTheLedge(int times) {
            int[] failed = {0};
            fails = (body, walk) -> !onTheLedge(walk) && failed[0] < times && ++failed[0] > 0;
            return failed;
        }

        /** One body in a ring of bedrock: only its own planner may know a way out. */
        static Scripted closedRing() {
            Scripted s = new Scripted();
            s.body("b0", new Cell(3, 65, 3), Puppet.items(PLANKS, 8));
            s.start(BreakOutTest.ring(BEDROCK, 3), Map.of(), r -> r);
            return s;
        }

        ScriptedBody body(String id, Cell feet, Inventory items) {
            ScriptedBody b = new ScriptedBody(id).pose(Puppet.at(feet)).inventory(items);
            bodies.add(b);
            return b;
        }

        /**
         * {@code walls} are the job's own, put up before it began; {@code theirs} stood before them and are part of the
         * build; OUTSIDE is the one thing left to build.
         */
        void start(Map<Cell, String> walls, Map<Cell, String> theirs, UnaryOperator<WorkReach> reach) {
            theirs.forEach(world::set);
            Map<Cell, String> template = new LinkedHashMap<>(theirs);
            template.putAll(walls);
            template.put(OUTSIDE, PLANKS);
            BuildRig rig = new BuildRig(world, hub);
            BuildContext live = BuildContext.live(world, BuildRig.NO_DROPS, Facts.vanilla(), hub, rig.ledger, ShapeTable.vanilla(),
                ReachFixtures.blocks(), BuildRig.DIMENSION, BuildRig.NOWHERE);
            job = BuildJob.create(BuildRig.JOB, BuildRig.template(template), BuildOptions.defaults(),
                new BuildContext(world, BuildRig.NO_DROPS, live.facts(), hub, rig.ledger, reach.apply(live.reach()), c -> false, BuildRig.DIMENSION, BuildRig.NOWHERE));
            world.listen(job.changes());
            walls.forEach((c, state) -> {
                job.crew().board.expect(c, state, "b0", 0);
                world.set(c, state);
            });
            hub.start(job, BuildRig.DIMENSION, List.copyOf(bodies));
        }

        /** One body in a low bedrock ring whose one plank is TOP. */
        static Scripted ring() {
            Scripted s = new Scripted();
            Map<Cell, String> walls = BreakOutTest.ring(BEDROCK, 2);
            walls.put(TOP, PLANKS);
            s.body("b0", new Cell(3, 65, 3), Puppet.items(PLANKS, 8));
            s.start(walls, Map.of(), r -> r);
            s.gapClosesOnTheWayOut(0);
            return s;
        }

        /** Two bodies in a ring whose block TOP can be broken from {@code spot} only; the second stands there. */
        static Scripted twoInATightPocket(Map<Cell, String> walls, String block, Cell spot, Inventory first, Inventory second) {
            Scripted s = new Scripted();
            walls.put(TOP, block);
            s.body("b0", new Cell(3, 65, 3), first);
            s.body("b1", spot, second);
            s.start(walls, Map.of(), r -> new OnlyFrom(r, TOP, spot));
            s.gapClosesOnTheWayOut(0);
            return s;
        }

        /**
         * A room five blocks over the ground: open on one side, where a fall leads down, and on the other a wall of
         * the job's planks with steps behind it.
         */
        static Scripted ledge(String wall) {
            Scripted s = new Scripted();
            Map<Cell, String> walls = new LinkedHashMap<>();
            Map<Cell, String> ground = new LinkedHashMap<>();
            for (int x = 0; x <= 4; x++) {
                for (int z = 1; z <= 4; z++) {
                    ground.put(new Cell(x, 69, z), STONE);
                    if (x == 0 || x == 4 || z == 4) {
                        for (int y = 70; y <= 71; y++) walls.put(new Cell(x, y, z), x == 4 && z < 4 ? wall : BEDROCK);
                    }
                }
            }
            for (int step = 0; step < 5; step++) {
                for (int y = 65; y <= 69 - step; y++) ground.put(new Cell(5 + step, y, 2), STONE);
            }
            s.body("b0", new Cell(2, 70, 2), Puppet.items(PLANKS, 8));
            s.start(walls, ground, r -> r);
            return s;
        }

        private static boolean inRing(Cell c) {
            return c.x() > 0 && c.x() < 6 && c.z() > 0 && c.z() < 6;
        }

        /** The walk ends in the room on the ledge. */
        static boolean onTheLedge(ScriptedBody.Call walk) {
            Cell to = goal(walk);
            return to.y() == 70 && to.x() > 0 && to.x() < 4 && to.z() > 0 && to.z() < 4;
        }

        private static Cell goal(ScriptedBody.Call walk) {
            return ((Goal.StandOn) walk.args().getFirst()).cells().first();
        }

        /** The body is on the walk that goes after the one who broke out. */
        boolean follows(String id) {
            String task = String.valueOf(((Map<?, ?>) ((Map<?, ?>) job.snapshot().get("bodies")).get(id)).get("task"));
            return task.startsWith("walk ") && task.endsWith(" out");
        }

        List<JobEvent> events(String type) {
            return hub.events(0).stream().filter(e -> e.type().equals(type)).toList();
        }

        /** Who broke TOP, in order. */
        List<String> brokeTop() {
            return top;
        }

        void run(int ticks) {
            for (int i = 0; i < ticks && !job.status().terminal(); i++) {
                for (ScriptedBody b : bodies) settle(b);
                hub.tick(++tick);
            }
        }

        private void settle(ScriptedBody b) {
            if (b.calls().isEmpty() || b.last().status() != Action.Status.RUNNING) return;
            ScriptedBody.Call call = b.calls().getLast();
            if (call.op().equals("goTo") && fails.test(b, call)) {
                ((ActionHandle) b.last()).fail("unreachable", "");
                return;
            }
            if (call.op().equals("breakBlock") && call.args().getFirst().equals(TOP)) top.add(b.id());
            Puppet.play(b, world);
        }
    }

    /** The production reach, but for one block that can be broken from one cell only. */
    private record OnlyFrom(WorkReach real, Cell block, Cell from) implements WorkReach {
        private boolean breaks(BuildTask t) {
            return t.kind() == BuildTask.Kind.BREAK && t.cell().equals(block);
        }

        @Override
        public String check(Cell feet, BuildTask task) {
            if (breaks(task) && !feet.equals(from)) return "out_of_reach";
            return real.check(feet, task);
        }

        @Override
        public String check(Pose body, BuildTask task) {
            if (breaks(task) && !body.cell().equals(from)) return "out_of_reach";
            return real.check(body, task);
        }

        @Override
        public Spots spots(Cell start, Collection<BuildTask> tasks, Set<Cell> taken) {
            List<BuildTask> rest = tasks.stream().filter(t -> !breaks(t)).toList();
            Spots others = real.spots(start, rest, taken);
            List<Spot> out = new ArrayList<>(others.spots());
            for (BuildTask t : tasks) {
                if (!breaks(t) || taken.contains(from) || real.check(from, t) != null) continue;
                List<Cell> way = real.wayOut(start, Set.of(), from::equals);
                if (way != null) out.add(new Spot(from, way.size() - 1, List.of(t)));
            }
            return new Spots(out, others.complete());
        }

        @Override
        public List<Cell> wayOut(Cell start, Map<Cell, String> placed, Predicate<Cell> out) {
            return real.wayOut(start, placed, out);
        }

        @Override
        public List<Cell> wayOut(Cell start, Map<Cell, String> placed, Predicate<Cell> out, int limit, ToIntFunction<Cell> left, Set<Cell> dead) {
            return real.wayOut(start, placed, out, limit, left, dead);
        }

        @Override
        public Cell beyond(Collection<Cell> starts, Map<Cell, String> placed, Set<Cell> known, int limit, Predicate<Cell> out) {
            return real.beyond(starts, placed, known, limit, out);
        }

        @Override
        public List<Cell> dropOut(Cell start, Map<Cell, String> placed, Predicate<Cell> out, double health) {
            return real.dropOut(start, placed, out, health);
        }

        @Override
        public boolean harvests(String state, Set<String> carried) {
            return real.harvests(state, carried);
        }

        @Override
        public WorkReach with(Map<Cell, String> placed) {
            return new OnlyFrom(real.with(placed), block, from);
        }

        @Override
        public com.vulpine.mcb.core.reach.Effort effort() {
            return real.effort();
        }

        @Override
        public com.vulpine.mcb.core.reach.ReachWorld world() {
            return real.world();
        }

        @Override
        public Ways ways(Cell start) {
            return real.ways(start);
        }
    }

    @Test
    void aBlockOutOfReachIsWalkedToAndThenBroken() {
        Room room = longRoom().start(Map.of(PLANKS, 1));
        room.build.run(3000);
        room.assertFinished();
        assertEquals(List.of(TOP), room.broken);
        assertEquals(1, room.events("job_break_out").size());
    }

    @Test
    void aBodyStandingOnTheBlockToBeBrokenGetsOffIt() {
        Room room = longRoom().start(Map.of(PLANKS, 1));
        room.build.run(job -> !room.events("job_break_out").isEmpty(), 1000);
        Body onIt = room.build.add("b1", TOP.offset(0, 1, 0), Map.of());
        List<Cell> under = new ArrayList<>();
        room.world.listen((c, was, is) -> {
            if (c.equals(TOP) && is.equals("minecraft:air")) under.add(onIt.pose().cell());
        });
        room.build.sim.hub().join(BuildRig.JOB, onIt);
        room.build.run(3000);
        room.assertFinished();
        assertEquals(List.of(TOP), room.broken);
        assertTrue(!under.contains(TOP.offset(0, 1, 0)), "not from under its feet: " + under);
    }

    @Test
    void whenTheSecondBlockOfAWayCannotBeTakenAnotherWayIsBroken() {
        Room room = new Room(ring(PLANKS, 3), Set.of()).start(Map.of(PLANKS, 1));
        room.build.run(job -> !room.broken.isEmpty(), 1000);
        List<?> chosen = (List<?>) room.events("job_break_out").getFirst().data().get("cells");
        assertEquals(2, chosen.size(), chosen.toString());
        Cell taken = room.walls.keySet().stream()
            .filter(c -> chosen.contains(c.text()) && !room.broken.contains(c)).findFirst().orElseThrow();
        room.build.sim.hub().start(new Owner(Set.of(taken)), BuildRig.DIMENSION, List.of());
        room.build.run(4000);
        room.assertFinished();
        assertTrue(!room.broken.contains(taken), "another job's by then: " + room.broken);
        assertEquals(2, room.events("job_break_out").size());
    }

    @Test
    void aWayThatTurnsOutToLeadNowhereIsFilledAndAnotherBroken() {
        Room room = new Room(ring(PLANKS, 2), Set.of()).roofed().start(Map.of(PLANKS, 1));
        room.build.run(job -> !room.broken.isEmpty(), 1000);
        Cell gap = room.broken.getFirst();
        int dx = gap.x() == 0 ? -1 : gap.x() == 6 ? 1 : 0;
        int dz = gap.z() == 0 ? -1 : gap.z() == 6 ? 1 : 0;
        // something comes down outside the gap before the body is through it
        room.world.set(gap.offset(dx, 0, dz), BEDROCK);
        room.world.set(gap.offset(dx, 1, dz), BEDROCK);
        room.build.run(4000);
        room.assertFinished();
        assertEquals(2, room.events("job_break_out").size(), String.valueOf(room.broken));
    }

    @Test
    void aBodyOnAHighPlaceDropsDownWhenItSurvivesTheFall() {
        SimWorld world = ScaffoldingTest.ground();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) world.set(new Cell(x, 69, z), STONE);
        Cell work = new Cell(-3, 65, 1);
        SimBuild b = new SimBuild(world, BuildRig.template(Map.of(work, PLANKS)), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(1, 70, 1), Map.of(PLANKS, 1));
        b.start();
        b.run(2000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
    }

    @Test
    void aBodyThatCanDropDownBuildsNoColumnToClimbOut() {
        SimWorld world = ScaffoldingTest.ground();
        Map<Cell, String> template = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) template.put(new Cell(x, 69, z), STONE);
        // stairs down to the ground that begin two above the top: a column would reach them
        for (int step = 0; step < 7; step++) template.put(new Cell(3 + step, 71 - step, 1), STONE);
        template.forEach(world::set);
        template.put(new Cell(-3, 65, 1), PLANKS);
        List<Cell> columns = new ArrayList<>();
        world.listen((c, was, is) -> {
            if (is.startsWith(ScaffoldingTest.SCAFFOLDING)) columns.add(c);
        });
        SimBuild b = new SimBuild(world, BuildRig.template(template), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(1, 70, 1), Map.of(PLANKS, 1, ScaffoldingTest.SCAFFOLDING, 8));
        b.start();
        b.run(2000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(), columns);
    }

    /** A drop leaves the place for good, so it waits for what can only be done from up there. */
    @Test
    void aBodyOnAHighPlaceDoesTheWorkThereBeforeItDropsDown() {
        SimWorld world = ScaffoldingTest.ground();
        Map<Cell, String> template = new LinkedHashMap<>();
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 2; z++) {
                world.set(new Cell(x, 69, z), STONE);
                template.put(new Cell(x, 69, z), STONE); // the top is part of the build: it stays
            }
        }
        template.put(new Cell(-3, 65, 1), PLANKS);
        template.put(new Cell(0, 70, 0), PLANKS);
        template.put(new Cell(8, 70, 2), PLANKS); // out of reach from where it starts: a walk along the top
        SimBuild b = new SimBuild(world, BuildRig.template(template), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(1, 70, 1), Map.of(PLANKS, 3));
        b.start();
        b.run(2000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
    }

    /** A job that does nothing but own some cells. */
    private record Owner(Set<Cell> cells) implements Job {
        @Override public String id() { return "other"; }
        @Override public String kind() { return "owner"; }
        @Override public void tick(long tick) { }
        @Override public JobStatus status() { return JobStatus.RUNNING; }
        @Override public Map<String, Object> snapshot() { return Map.of(); }
        @Override public void join(Body body) { }
        @Override public void leave(String bodyId) { }
        @Override public void cancel(String why) { }
        @Override public boolean owns(Cell cell) { return cells.contains(cell); }
    }
}
