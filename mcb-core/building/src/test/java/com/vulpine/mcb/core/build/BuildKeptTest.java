package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * A finished build's cells stay owned: another build crosses its doors and never edits its walls, a build without
 * a door in the way is held on it (and goes on when its owner lets it go), and a template over it is refused.
 */
class BuildKeptTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String DOOR_LOWER = "minecraft:oak_door[facing=west,half=lower,hinge=left,open=false]";
    private static final String DOOR_UPPER = "minecraft:oak_door[facing=west,half=upper,hinge=left,open=false]";
    private static final Cell CHEST = new Cell(11, 65, 0);
    private static final String HOUSE = "house";

    /** A planked shed with the chest inside it: the only way to the chest is through it. */
    private static Map<Cell, String> house(boolean doors) {
        return house(doors, false);
    }

    /**
     * {@code air}: the inside is the template's too, as air (a schematic's house lists every cell of its box), so the
     * finished house keeps its inside.
     */
    private static Map<Cell, String> house(boolean doors, boolean air) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 6; x <= 12; x++)
            for (int y = 65; y <= 67; y++)
                for (int z = -1; z <= 1; z++) {
                    boolean interior = x >= 7 && x <= 11 && z == 0 && y <= 66;
                    if (interior) {
                        if (air) cells.put(new Cell(x, y, z), "minecraft:air");
                        continue;
                    }
                    cells.put(new Cell(x, y, z), PLANKS);
                }
        if (doors) {
            for (int x : new int[] {6}) {
                cells.put(new Cell(x, 65, 0), DOOR_LOWER);
                cells.put(new Cell(x, 66, 0), DOOR_UPPER);
            }
        }
        return cells;
    }

    private static SimWorld world(boolean doors) {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-4, 64, -12), new Cell(18, 64, 12)), "minecraft:stone");
        if (doors) {
            w.set(new Cell(6, 65, 0), DOOR_LOWER);
            w.set(new Cell(6, 66, 0), DOOR_UPPER);
        }
        return w;
    }

    private static SimBuild second(SimWorld w) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 4; x++) cells.put(new Cell(x, 65, 4), PLANKS);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        b.add("b0", new Cell(2, 65, 0), Map.of());
        return b;
    }

    /** Builds the house in {@code b}'s simulation with its own body and returns the job (DONE). */
    private static BuildJob finishHouse(SimBuild b, SimWorld w, boolean doors) {
        return finishHouse(b, w, house(doors));
    }

    private static BuildJob finishHouse(SimBuild b, SimWorld w, Map<Cell, String> house) {
        BuildRig rig = new BuildRig(w, b.sim.hub(), c -> b.sim.occupant(c).isPresent());
        BuildJob a = BuildJob.create(HOUSE, BuildRig.template(house), BuildOptions.defaults(), rig.ctx);
        w.listen(a.changes());
        SimBody builder = b.sim.addBody("a0", new Cell(3, 65, 2), Map.of(PLANKS, 128, "minecraft:scaffolding", 16));
        b.sim.start(a, List.of(builder));
        b.sim.runUntil(s -> a.status().terminal(), 6000);
        assertEquals(JobStatus.DONE, a.status(), String.valueOf(a.snapshot()));
        // the chest is put in the finished shed (a chest in the site would be in the way of its build)
        w.putContainer(CHEST, "minecraft:chest", Map.of(PLANKS, 64));
        return a;
    }

    /** Only b0 joins the second build (the house's builder is done and has planks left over). */
    private static void startSecond(SimBuild b) {
        b.sim.start(b.job, List.of(b.sim.body("b0")));
    }

    private static Map<Cell, String> states(SimWorld w, Set<Cell> cells) {
        Map<Cell, String> out = new TreeMap<>();
        for (Cell c : cells) out.put(c, w.state(c));
        return out;
    }

    @Test
    void aFinishedBuildKeepsItsCellsButNotItsInside() {
        SimWorld w = world(true);
        SimBuild b = second(w);
        BuildJob a = finishHouse(b, w, true);
        JobHub hub = b.sim.hub();
        assertEquals(1, hub.kept().size());
        var kept = hub.kept().get(0);
        assertEquals(HOUSE, kept.id());
        assertEquals(a.keeps(), kept.cells());
        assertTrue(kept.cells().contains(new Cell(7, 67, 1)), "the roof");
        assertTrue(kept.cells().contains(new Cell(6, 65, 0)), "the door");
        assertFalse(kept.cells().contains(new Cell(9, 65, 0)), "the inside is left free");
        assertTrue(hub.ownedByOther("someone", BuildRig.DIMENSION, new Cell(7, 67, 1)));
    }

    @Test
    void aBuildGoesThroughAFinishedBuildsDoorsAndNeverEditsItsCells() {
        SimWorld w = world(true);
        SimBuild b = second(w);
        BuildJob a = finishHouse(b, w, true);
        Set<Cell> solid = new java.util.TreeSet<>(a.keeps());
        solid.removeIf(c -> w.state(c).startsWith("minecraft:oak_door"));
        Map<Cell, String> before = states(w, solid);
        startSecond(b);
        b.run(8000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(before, states(w, solid), "the shed's walls, roof and floor read as they did");
        assertTrue(w.state(new Cell(6, 65, 0)).startsWith("minecraft:oak_door"), "the door is still a door");
    }

    /**
     * A schematic's house lists its inside as air, so the finished house keeps its inside too: a chest put in there
     * later is still fetched from, through the door, and nothing of the house is edited.
     */
    @Test
    void aChestInsideAKeptHouseWhoseInsideIsTemplateAirIsFetchedThroughTheDoor() {
        SimWorld w = world(true);
        SimBuild b = second(w);
        BuildJob a = finishHouse(b, w, house(true, true));
        assertTrue(a.keeps().contains(CHEST), "the inside is kept");
        Set<Cell> solid = new java.util.TreeSet<>(a.keeps());
        solid.removeIf(c -> w.state(c).startsWith("minecraft:oak_door") || c.equals(CHEST));
        Map<Cell, String> before = states(w, solid);
        startSecond(b);
        b.run(8000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(before, states(w, solid), "the house's walls, roof, floor and inside read as they did");
    }

    @Test
    void aShedWithoutADoorIsNotCutAndTheBuildWaitsOnItUntilItIsReleased() {
        SimWorld w = world(false);
        SimBuild b = second(w);
        BuildJob a = finishHouse(b, w, false);
        Set<Cell> mine = a.keeps();
        Map<Cell, String> before = states(w, mine);
        startSecond(b);
        b.run(6000);
        assertEquals(before, states(w, mine), "never cut");
        assertEquals(JobStatus.RUNNING, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(true, b.job.snapshot().get("held"), String.valueOf(b.job.snapshot()));
        List<?> waits = (List<?>) b.job.snapshot().get("waits");
        assertEquals(1, waits.size(), String.valueOf(b.job.snapshot()));
        assertEquals(HOUSE, ((Map<?, ?>) waits.get(0)).get("on"));
        assertEquals(before, states(w, mine), "never cut");
        long told = b.sim.hub().events(0).stream().filter(e -> e.type().equals("job_waiting")).count();
        assertEquals(1, told, "held quietly: said once, not every tick");

        assertTrue(b.sim.hub().release(HOUSE));
        b.run(8000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
    }

    /**
     * A job stopped at a milestone ({@code until}) is one phase of a build, not a finished one: it keeps nothing, so the
     * next phase's job over the same template starts (the lab driver runs site, structure and details as three jobs).
     */
    @Test
    void aBuildStoppedAtAMilestoneKeepsNothingAndTheNextPhaseStarts() {
        SimWorld w = world(true);
        SimBuild b = second(w);
        BuildRig rig = new BuildRig(w, b.sim.hub(), c -> b.sim.occupant(c).isPresent());
        var template = BuildRig.template(house(true));
        BuildJob a = BuildJob.create(HOUSE, template, BuildOptions.defaults().withUntil(BuildOptions.UNTIL_STRUCTURE), rig.ctx);
        w.listen(a.changes());
        SimBody builder = b.sim.addBody("a0", new Cell(3, 65, 2), Map.of(PLANKS, 128, "minecraft:scaffolding", 16));
        b.sim.start(a, List.of(builder));
        b.sim.runUntil(s -> a.status().terminal(), 6000);
        assertEquals(JobStatus.DONE, a.status(), String.valueOf(a.snapshot()));
        assertEquals("until_structure", a.stop());
        assertEquals(Set.of(), a.keeps());
        assertTrue(b.sim.hub().kept().isEmpty(), "nothing kept after one phase");
        BuildJob.create(HOUSE + "-details", template, BuildOptions.defaults(), rig.ctx, Phase.DETAILS);
    }

    @Test
    void aTemplateOverAKeptBuildIsRefused() {
        SimWorld w = world(true);
        SimBuild b = second(w);
        finishHouse(b, w, true);
        BuildRig rig = new BuildRig(w, b.sim.hub());
        Map<Cell, String> over = new LinkedHashMap<>();
        over.put(new Cell(7, 67, 0), "minecraft:stone");
        var e = assertThrows(IllegalArgumentException.class,
            () -> BuildJob.create("other", BuildRig.template(over), BuildOptions.defaults(), rig.ctx));
        assertEquals("kept_cells: " + HOUSE, e.getMessage());
        assertTrue(b.sim.hub().release(HOUSE));
        BuildJob.create("other", BuildRig.template(over), BuildOptions.defaults(), rig.ctx);
    }
}
