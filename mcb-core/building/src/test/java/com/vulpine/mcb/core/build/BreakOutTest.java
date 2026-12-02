package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
            for (int x = 0; x <= 6; x++) for (int z = 0; z <= 6; z++) world.set(new Cell(x, 68, z), BEDROCK);
            return this;
        }

        void assertFinished() {
            assertEquals(JobStatus.DONE, build.job.status(), String.valueOf(build.job.snapshot()));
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
        room.assertFinished();
        assertEquals(List.of(), room.broken);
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
