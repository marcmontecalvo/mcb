package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Two bodies and one door: the door is a toggle, so a body that closes what the board still shows open (the other body
 * just did) opens it again. Run 20261207T074435634117Z (house-large details) lost two hours to that, and to a door shut in
 * the face of a body on its way out.
 */
class DoorPingPongTest {
    static final String PLANKS = "minecraft:oak_planks";
    static final String LOWER = "minecraft:birch_door[facing=south,half=lower,hinge=right,open=false,powered=false]";
    static final String UPPER = "minecraft:birch_door[facing=south,half=upper,hinge=right,open=false,powered=false]";
    static final String LOWER_OPEN = LOWER.replace("open=false", "open=true");
    static final String UPPER_OPEN = UPPER.replace("open=false", "open=true");
    static final String IRON_LOWER = "minecraft:iron_door[facing=south,half=lower,hinge=right,open=false,powered=false]";
    static final String GATE = "minecraft:oak_fence_gate[facing=south,in_wall=false,open=false,powered=false]";
    static final Cell DOOR = new Cell(2, 65, 4);

    private SimWorld world(Map<Cell, String> cells) {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), "minecraft:stone");
        return w;
    }

    private Map<Cell, String> doorOnly() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        cells.put(DOOR, LOWER);
        cells.put(DOOR.offset(0, 1, 0), UPPER);
        return cells;
    }

    private SimBuild build(Map<Cell, String> template, SimWorld w, Cell... bodies) {
        SimBuild b = new SimBuild(w, BuildRig.template(template), BuildOptions.defaults(), List.of());
        for (int i = 0; i < bodies.length; i++) b.add("b" + i, bodies[i], Map.of());
        return b.start();
    }

    private int failures(SimBuild b, String reason) {
        Map<?, ?> bodies = (Map<?, ?>) b.job.snapshot().get("bodies");
        int n = 0;
        for (Object body : bodies.values()) {
            Object count = ((Map<?, ?>) ((Map<?, ?>) body).get("failed")).get(reason);
            if (count != null) n += (Integer) count;
        }
        return n;
    }

    @Test
    void twoBodiesAfterTheSameOpenDoorShutItOnce() {
        SimWorld w = world(doorOnly());
        w.set(DOOR, LOWER_OPEN);
        w.set(DOOR.offset(0, 1, 0), UPPER_OPEN);
        SimBuild b = build(doorOnly(), w, new Cell(1, 65, 2), new Cell(3, 65, 2));
        b.run(400);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(0, failures(b, "no_effect"), "the second body looked at the door before it used it");
        assertEquals(LOWER, w.state(DOOR), "the door ends shut");
        assertEquals(1, uses(b), "shut once, not shut and opened again: " + b.job.snapshot().get("bodies"));
    }

    private int uses(SimBuild b) {
        int n = 0;
        for (Object body : ((Map<?, ?>) b.job.snapshot().get("bodies")).values()) n += (Integer) ((Map<?, ?>) body).get("used");
        return n;
    }

    /** The job here never hears of a change to the world: its board is as it was when the job began. */
    @Test
    void aBodyDoesNotToggleADoorThatTheWorldHasAlreadyShut() {
        MemoryWorld mem = new MemoryWorld();
        mem.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), "minecraft:stone");
        mem.set(DOOR, LOWER_OPEN);
        mem.set(DOOR.offset(0, 1, 0), UPPER_OPEN);
        JobHub hub = new JobHub();
        BuildRig rig = new BuildRig(mem, hub);
        BuildJob job = rig.job(BuildRig.template(doorOnly()), BuildOptions.defaults());
        ScriptedBody a = new ScriptedBody("a").pose(Puppet.at(new Cell(2, 65, 2))).inventory(Puppet.items());
        hub.start(job, "minecraft:overworld", List.of(a));
        assertTrue(job.crew().board.index(DOOR) >= 0);
        mem.set(DOOR, LOWER); // somebody shut it, and the board has not heard
        mem.set(DOOR.offset(0, 1, 0), UPPER);
        hub.tick(1);
        assertTrue(a.calls().stream().noneMatch(k -> k.op().equals("useBlock")), "it looked before it used: " + a.calls());
        for (int t = 2; t < 20 && !job.status().terminal(); t++) hub.tick(t);
        assertEquals(JobStatus.DONE, job.status(), String.valueOf(job.snapshot()));
        assertEquals(Map.of(), ((Map<?, ?>) ((Map<?, ?>) job.snapshot().get("bodies")).get("a")).get("failed"));
    }

    /** A body that walks out through the door in the clean-up opens it; shutting it then is for after the clean-up. */
    @Test
    void aDoorOpenedInTheCleanUpDoesNotSendTheJobBackToTheDetails() {
        MemoryWorld mem = new MemoryWorld();
        mem.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), "minecraft:stone");
        mem.set(DOOR, LOWER);
        mem.set(DOOR.offset(0, 1, 0), UPPER);
        JobHub hub = new JobHub();
        BuildRig rig = new BuildRig(mem, hub);
        BuildJob job = rig.job(BuildRig.template(doorOnly()), BuildOptions.defaults());
        mem.listen(job.changes());
        ScriptedBody a = new ScriptedBody("a").pose(Puppet.at(new Cell(2, 65, 2))).inventory(Puppet.items());
        hub.start(job, "minecraft:overworld", List.of(a));
        Cell tower = new Cell(6, 65, 6);
        job.crew().board.expectScaffold(tower, "minecraft:dirt", "a", 0);
        mem.set(tower, "minecraft:dirt"); // a temporary block still to come down
        hub.tick(1);
        assertEquals(Phase.CLEANUP, job.phase(), String.valueOf(job.snapshot()));
        mem.set(DOOR, LOWER_OPEN); // a body went out through it
        mem.set(DOOR.offset(0, 1, 0), UPPER_OPEN);
        hub.tick(2);
        hub.tick(3);
        assertEquals(Verdict.USE, job.crew().board.verdict(DOOR));
        assertEquals(Phase.CLEANUP, job.phase(), "the tower comes down first: " + job.snapshot());
    }

    @Test
    void aDoorIsBusyWhileAnotherBodyIsWalkingAtIt() {
        SimBuild b = build(doorOnly(), world(doorOnly()), new Cell(2, 65, 8), new Cell(2, 65, 5));
        Crew crew = b.job.crew();
        assertFalse(crew.doorwayBusy(DOOR, "b0"), "nobody is moving yet");
        crew.moving("b1", true);
        assertTrue(crew.doorwayBusy(DOOR, "b0"), "b1 is a cell from the door and walking");
        assertFalse(crew.doorwayBusy(DOOR, "b1"), "a body is never in its own way");
        crew.moving("b1", false);
        assertFalse(crew.doorwayBusy(DOOR, "b0"), "it stopped");
    }

    @Test
    void aBodyFarFromTheDoorOrOnAnotherFloorIsNotInTheDoorway() {
        SimWorld w = world(doorOnly());
        w.set(new Cell(2, 71, 5), "minecraft:stone");
        SimBuild b = build(doorOnly(), w, new Cell(2, 65, 8), new Cell(2, 65, 12), new Cell(2, 72, 5));
        Crew crew = b.job.crew();
        crew.moving("b1", true);
        crew.moving("b2", true);
        assertFalse(crew.doorwayBusy(DOOR, "b0"), "b1 is eight cells off, b2 on a floor far above");
    }

    @Test
    void aMovingBodyIsForgottenWhenItLeavesTheCrew() {
        SimBuild b = build(doorOnly(), world(doorOnly()), new Cell(2, 65, 8), new Cell(2, 65, 5));
        Crew crew = b.job.crew();
        crew.moving("b1", true);
        crew.remove("b1");
        assertFalse(crew.doorwayBusy(DOOR, "b0"));
    }

    @Test
    void anOpenDoorIsNeverBusyAndNeitherIsAnIronOneOrACellOutsideTheTemplate() {
        Map<Cell, String> cells = doorOnly();
        Cell iron = new Cell(6, 65, 4), gate = new Cell(8, 65, 4);
        cells.put(iron, IRON_LOWER);
        cells.put(gate, GATE);
        SimWorld w = world(cells);
        SimBuild b = build(cells, w, new Cell(2, 65, 8), new Cell(3, 65, 5));
        Crew crew = b.job.crew();
        crew.moving("b1", true);
        assertTrue(crew.doorwayBusy(DOOR, "b0"));
        assertFalse(crew.doorwayBusy(iron, "b0"), "no hand opens an iron door");
        assertFalse(crew.doorwayBusy(new Cell(2, 65, 5), "b0"), "not a cell of the template");
        crew.moving("b1", false);
        b = build(cells, w, new Cell(2, 65, 8), new Cell(8, 65, 5));
        b.job.crew().moving("b1", true);
        assertTrue(b.job.crew().doorwayBusy(gate, "b0"), "a fence gate is a door too");
    }

    @Test
    void aTemplateDoorLeftOpenIsNotOneToKeepOpenForAnyone() {
        Cell gate = new Cell(8, 65, 4);
        Map<Cell, String> cells = doorOnly();
        cells.put(gate, GATE.replace("open=false", "open=true"));
        SimBuild b = build(cells, world(cells), new Cell(2, 65, 8), new Cell(8, 65, 5));
        b.job.crew().moving("b1", true);
        assertFalse(b.job.crew().doorwayBusy(gate, "b0"), "the template wants it open: there is nothing to hold off");
    }

    @Test
    void aPlanOfNothingButDoorsToShutIsOnlyHandDoors() {
        SimWorld w = world(doorOnly());
        w.set(DOOR, LOWER_OPEN);
        w.set(DOOR.offset(0, 1, 0), UPPER_OPEN);
        SimBuild b = build(doorOnly(), w, new Cell(2, 65, 8));
        assertTrue(b.job.onlyHandDoors(b.job.crew().work(0).plan()));
    }

    @Test
    void aPlanWithNothingToUseOrWithBlocksToPlaceIsNotOnlyHandDoors() {
        SimBuild shut = build(doorOnly(), world(doorOnly()), new Cell(2, 65, 8));
        assertFalse(shut.job.onlyHandDoors(shut.job.crew().work(0).plan()), "no door is open");
        Map<Cell, String> cells = doorOnly();
        cells.put(new Cell(2, 65, 2), PLANKS);
        SimWorld w = world(cells);
        w.set(DOOR, LOWER_OPEN);
        w.set(DOOR.offset(0, 1, 0), UPPER_OPEN);
        SimBuild open = build(cells, w, new Cell(2, 65, 8));
        assertFalse(open.job.onlyHandDoors(open.job.crew().work(0).plan()), "a plank is still to place");
    }

    @Test
    void theHouseWithTwoBodiesShutsItsDoorBehindThemAndEndsDone() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 4; x++) for (int z = 0; z <= 4; z++) {
            for (int y = 65; y <= 67; y++) if (x % 4 == 0 || z % 4 == 0) cells.put(new Cell(x, y, z), PLANKS);
            cells.put(new Cell(x, 68, z), PLANKS);
        }
        cells.put(DOOR, LOWER);
        cells.put(DOOR.offset(0, 1, 0), UPPER);
        SimWorld w = world(cells);
        cells.forEach(w::set);
        cells.put(new Cell(2, 65, 2), PLANKS);
        cells.put(new Cell(1, 65, 1), PLANKS);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(2, 65, 7), Map.of(PLANKS, 2));
        b.add("b1", new Cell(3, 65, 7), Map.of(PLANKS, 2));
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(0, failures(b, "no_effect"));
        assertEquals(PLANKS, w.state(new Cell(2, 65, 2)));
        assertEquals(PLANKS, w.state(new Cell(1, 65, 1)));
        assertEquals(LOWER, w.state(DOOR), "the door is shut behind them");
    }
}
