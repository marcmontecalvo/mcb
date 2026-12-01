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
    /** Across the whole floor but for the cells from z = 8 on. */
    private static final Box WALL = Box.of(cell(20, 64, -10), cell(20, 70, 7));
    /** Through the whole floor, too wide to jump. */
    private static final Box PIT = Box.of(cell(18, 60, -10), cell(22, 63, 10));

    private final Scene scene = new Scene(cell(5, 64, 0));
    private final SimBody bot = scene.bot("bot", 0, 0);

    private Scene wall() {
        scene.world.fill(WALL, Scene.STONE);
        return scene;
    }

    private void build(Box cells) {
        scene.sim.hub().start(new OwningJob(cells), List.of());
    }

    private void buildEnds() {
        assertTrue(scene.sim.hub().cancel(OwningJob.ID, "done"));
    }

    private Set<Cell> editsIn(Box cells) {
        Set<Cell> in = new TreeSet<>(scene.edits);
        in.removeIf(c -> !cells.contains(c));
        return in;
    }

    private void near() {
        assertTrue(scene.gap(bot) <= 4, scene::toString);
        assertEquals("RUNNING", scene.status(), scene::toString);
    }

    @Test
    void aFollowerGoesRoundARunningBuildAndThroughItOnceThatEnded() {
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
        scene.world.fill(Box.of(cell(20, 64, -10), cell(20, 75, 10)), "minecraft:bedrock");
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
        wall();
        buildInTheNether(WALL);
        scene.steve.at(1).moveTo(cell(30, 64, -5));
        scene.follow(3).ticks(400);
        near();
        assertFalse(editsIn(WALL).isEmpty(), "through the wall is the shortest way: " + scene);
    }

    @Test
    void aGotoCutsThroughTheCellsOfABuildInAnotherDimension() {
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
        wall();
        build(WALL);
        scene.world.listen((c, was, now) -> scene.edits.add(c));
        scene.go(Map.of("pos", List.of(30, 64, -5)));
        for (int i = 0; i < 500 && scene.status().equals("RUNNING"); i++) scene.ticks(1);
        assertEquals("DONE", scene.status(), scene::toString);
        assertEquals(Set.of(), scene.edits);
    }
}
