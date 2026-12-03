package com.vulpine.mcb.core.companion;

import static com.vulpine.mcb.core.companion.Scene.cell;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Walks past what another job builds: its cells are neither cut nor built in while it runs. */
class OwnedCellsSimTest {
    /**
     * Across the floor from its bottom up (no tunnel under it), but for the cells from z = 21 on either way: going round
     * it is a walk of some forty cells more, so with nobody building in it, cutting through it is the way (the control of
     * each test that cuts). Longer or taller and the planner's node budget runs out before it finds the way round.
     */
    private static final Box WALL = Box.of(cell(20, 60, -20), cell(20, 70, 20));
    /** The floor past the scene's own, which the wall stands on to its ends. */
    private static final Box FLOOR_AFTER = Box.of(cell(-10, 60, 11), cell(120, 63, 23)),
        FLOOR_BEFORE = Box.of(cell(-10, 60, -23), cell(120, 63, -11));
    /** Through the whole floor, too wide to jump. */
    private static final Box PIT = Box.of(cell(18, 60, -10), cell(22, 63, 10));

    private final Scene scene = new Scene(cell(5, 64, 0));
    private final SimBody bot = scene.bot("bot", 0, 0);

    private Scene wall() {
        return wall(scene);
    }

    private static Scene floor(Scene in) {
        in.world.fill(FLOOR_AFTER, Scene.STONE);
        in.world.fill(FLOOR_BEFORE, Scene.STONE);
        return in;
    }

    private static Scene wall(Scene in) {
        floor(in).world.fill(WALL, Scene.STONE);
        return in;
    }

    /** The control: the same wall with no job building in it, and a follower sent through it. */
    private static void controlFollowerCuts() {
        Scene free = wall(new Scene(cell(5, 64, 0)));
        free.bot("bot", 0, 0);
        free.steve.at(1).moveTo(cell(30, 64, -5));
        free.follow(3).ticks(400);
        assertFalse(editsIn(free, WALL).isEmpty(), "control, nobody builds: through the wall is the shortest way: " + free);
    }

    /** The control: the same wall with no job building in it, and a goto sent through it. */
    private static void controlGotoCuts() {
        Scene free = wall(new Scene(cell(5, 64, 0)));
        free.bot("bot", 0, 0);
        free.world.listen((c, was, now) -> free.edits.add(c));
        free.go(Map.of("pos", List.of(30, 64, -5)));
        for (int i = 0; i < 500 && free.status().equals("RUNNING"); i++) free.ticks(1);
        assertEquals("DONE", free.status(), free::toString);
        assertFalse(editsIn(free, WALL).isEmpty(), "control, nobody builds: " + free);
    }

    private void build(Box cells) {
        scene.sim.start(new OwningJob(cells), List.of());
    }

    private void buildEnds() {
        assertTrue(scene.sim.hub().cancel(OwningJob.ID, "done"));
    }

    private Set<Cell> editsIn(Box cells) {
        return editsIn(scene, cells);
    }

    private static Set<Cell> editsIn(Scene of, Box cells) {
        Set<Cell> in = new TreeSet<>(of.edits);
        in.removeIf(c -> !cells.contains(c));
        return in;
    }

    private void near() {
        assertTrue(scene.gap(bot) <= 4, scene::toString);
        assertEquals("RUNNING", scene.status(), scene::toString);
    }

    @Test
    void aFollowerGoesRoundARunningBuildAndThroughItOnceThatEnded() {
        controlFollowerCuts();
        wall();
        build(WALL);
        scene.steve.at(1).moveTo(cell(30, 64, -5));
        scene.follow(3).ticks(400);
        near();
        assertEquals(Set.of(), scene.edits, "there is a way round");

        buildEnds();
        scene.steve.at(scene.sim.tick() + 1).moveTo(cell(10, 64, -5));
        scene.ticks(400);
        near();
        assertFalse(editsIn(WALL).isEmpty(), "through the wall is the shortest way: " + scene);
    }

    @Test
    void aBuildThatStartsWhileTheWayLeadsThroughItsCellsIsGoneRound() {
        controlFollowerCuts();
        wall();
        scene.steve.at(1).moveTo(cell(30, 64, -5));
        scene.follow(3).ticks(30);
        assertTrue(bot.pose().x() > 3 && bot.pose().x() < 18, "on its way to the wall: " + scene);
        build(WALL);
        scene.ticks(400);
        near();
        assertEquals(Set.of(), scene.edits);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2, 4, 6, 8, 10, 12, 14, 16, 20, 24})
    void aBuildThatStartsInTheMiddleOfTheCutIsCutNoFurther(int later) {
        controlFollowerCuts();
        wall();
        scene.steve.at(1).moveTo(cell(30, 64, -5));
        scene.follow(3);
        for (int i = 0; i < 400 && scene.events.getOrDefault("native_route_finished", 0) == 0; i++) scene.ticks(1);
        scene.ticks(later);
        build(WALL);
        Set<Cell> cut = editsIn(WALL);
        scene.ticks(500);
        assertEquals(cut, editsIn(WALL), scene::toString);
        near();
    }

    @Test
    void nothingIsBuiltWhereAnotherJobBuilds() {
        scene.world.fill(PIT, "minecraft:air");
        Box space = Box.of(PIT.min(), PIT.max().offset(0, 8, 0));
        build(space);
        scene.steve.at(1).moveTo(cell(30, 64, 0));
        scene.follow(3).ticks(600);
        near();
        assertEquals(Set.of(), editsIn(space), scene::toString);
    }

    @Test
    void theOnlyWayIsTakenOnceTheBuildInItEnds() {
        // The bot's side is a room shut in bedrock (walls, ceiling, and below the floor); the plug is the door.
        scene.world.fill(Box.of(cell(-12, 55, -12), cell(20, 90, 12)), "minecraft:bedrock");
        scene.world.fill(Box.of(cell(-10, 60, -10), cell(19, 63, 10)), Scene.STONE);
        scene.world.fill(Box.of(cell(-10, 64, -10), cell(19, 85, 10)), "minecraft:air");
        Box plug = Box.of(cell(20, 64, 0), cell(20, 65, 0));
        scene.world.fill(plug, Scene.STONE);
        build(plug);
        scene.steve.at(1).moveTo(cell(30, 64, 0));
        scene.follow(3).ticks(300);
        assertTrue(bot.pose().x() < 20, scene::toString);
        assertEquals(Set.of(), editsIn(plug), scene::toString);
        assertEquals("RUNNING", scene.status(), scene::toString);

        buildEnds();
        scene.ticks(500);
        near();
        assertFalse(editsIn(plug).isEmpty(), scene::toString);
    }

    /** The same cells of the Nether: a build there keeps nothing of this world. */
    private void buildInTheNether(Box cells) {
        var nether = new SimWorld().dimension("minecraft:the_nether");
        scene.sim.hub().register("build", (request, context) -> new OwningJob(cells));
        scene.sim.hub().start(new JobRequest(OwningJob.ID, "build", Map.of()), nether, List.of());
    }

    @Test
    void aFollowerCutsThroughTheCellsOfABuildInAnotherDimension() {
        controlFollowerCuts();
        wall();
        buildInTheNether(WALL);
        scene.steve.at(1).moveTo(cell(30, 64, -5));
        scene.follow(3).ticks(400);
        near();
        assertFalse(editsIn(WALL).isEmpty(), "through the wall is the shortest way: " + scene);
    }

    @Test
    void aGotoCutsThroughTheCellsOfABuildInAnotherDimension() {
        controlGotoCuts();
        wall();
        buildInTheNether(WALL);
        scene.world.listen((c, was, now) -> scene.edits.add(c));
        scene.go(Map.of("pos", List.of(30, 64, -5)));
        for (int i = 0; i < 500 && scene.status().equals("RUNNING"); i++) scene.ticks(1);
        assertEquals("DONE", scene.status(), scene::toString);
        assertFalse(editsIn(WALL).isEmpty(), scene::toString);
    }

    @Test
    void aGotoGoesRoundARunningBuild() {
        controlGotoCuts();
        wall();
        build(WALL);
        scene.world.listen((c, was, now) -> scene.edits.add(c));
        scene.go(Map.of("pos", List.of(30, 64, -5)));
        for (int i = 0; i < 500 && scene.status().equals("RUNNING"); i++) scene.ticks(1);
        assertEquals("DONE", scene.status(), scene::toString);
        assertEquals(Set.of(), scene.edits);
    }

    /** The build ends DONE: its cells stay its own, so the hub keeps them and the job itself is gone. */
    private void buildFinishes(OwningJob job) {
        job.finish();
        scene.sim.step();
        scene.sim.step();
        assertEquals(1, scene.sim.hub().kept().size(), "kept: " + scene.sim.hub().kept());
    }

    @Test
    void aGotoGoesRoundAFinishedBuild() {
        controlGotoCuts();
        wall();
        OwningJob house = new OwningJob(WALL);
        scene.sim.start(house, List.of());
        buildFinishes(house);
        scene.world.listen((c, was, now) -> scene.edits.add(c));
        scene.go(Map.of("pos", List.of(30, 64, -5)));
        for (int i = 0; i < 500 && scene.status().equals("RUNNING"); i++) scene.ticks(1);
        assertEquals("DONE", scene.status(), scene::toString);
        assertEquals(Set.of(), scene.edits, "a finished build is gone round like a running one");
    }

    @Test
    void aGotoCutsThroughAFinishedBuildOnceItIsReleased() {
        wall();
        OwningJob house = new OwningJob(WALL);
        scene.sim.start(house, List.of());
        buildFinishes(house);
        assertTrue(scene.sim.hub().release(OwningJob.ID));
        scene.world.listen((c, was, now) -> scene.edits.add(c));
        scene.go(Map.of("pos", List.of(30, 64, -5)));
        for (int i = 0; i < 500 && scene.status().equals("RUNNING"); i++) scene.ticks(1);
        assertEquals("DONE", scene.status(), scene::toString);
        assertFalse(editsIn(WALL).isEmpty(), "released: through the wall is the shortest way again: " + scene);
    }

    @Test
    void aFollowerGoesRoundAFinishedBuild() {
        controlFollowerCuts();
        wall();
        OwningJob house = new OwningJob(WALL);
        scene.sim.start(house, List.of());
        buildFinishes(house);
        scene.steve.at(scene.sim.tick() + 1).moveTo(cell(30, 64, -5));
        scene.follow(3).ticks(400);
        near();
        assertEquals(Set.of(), scene.edits, "there is a way round");
    }
}
