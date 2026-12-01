package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.WalkThenAct;
import com.vulpine.mcb.core.world.Box;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SimulationTest {
    private static final String STONE = T.STONE;
    private static final String SAND = "minecraft:sand";

    @Test
    void exposesWhatItWasBuiltWith() {
        SimWorld w = new SimWorld();
        Simulation sim = new Simulation(w);
        assertEquals(w, sim.world());
        assertEquals(SimCosts.measured(), sim.costs());
        assertTrue(sim.rules() instanceof ReachRules);
        assertEquals(0, sim.tick());
        assertTrue(sim.bodies().isEmpty());
        assertTrue(sim.humans().isEmpty());
        ReachRules rules = new ReachRules(com.vulpine.mcb.core.reach.ShapeTable.vanilla(),
            com.vulpine.mcb.core.reach.BlockTable.vanilla(), 3.0);
        SimCosts slow = SimCosts.measured().withWalkSpeed(0.1);
        Simulation custom = new Simulation(w, slow, rules);
        assertEquals(slow, custom.costs());
        assertEquals(rules, custom.rules());
    }

    @Test
    void bodiesKeepTheOrderTheyWereAddedIn() {
        Simulation sim = T.flat();
        sim.addBody("b", c(0, 1, 0));
        sim.addBody("a", c(2, 1, 0));
        assertEquals(List.of("b", "a"), sim.bodies().stream().map(SimBody::id).toList());
        assertEquals("a", sim.body("a").id());
        assertThrows(IllegalArgumentException.class, () -> sim.body("zzz"));
        SimBody withItems = sim.addBody("c", c(4, 1, 0), T.items(STONE, 3));
        assertEquals(3, withItems.items().count(STONE));
        assertEquals(36, withItems.items().slots());
    }

    @Test
    void duplicateIdsAreRefusedAlsoAgainstPeople() {
        Simulation sim = T.flat();
        sim.addBody("a", c(0, 1, 0));
        sim.addHuman(SimHuman.scripted("p", c(5, 1, 5)));
        assertThrows(IllegalArgumentException.class, () -> sim.addBody("a", c(2, 1, 0)));
        assertThrows(IllegalArgumentException.class, () -> sim.addBody("p", c(2, 1, 0)));
        assertThrows(IllegalArgumentException.class, () -> sim.addHuman(SimHuman.scripted("a", c(7, 1, 7))));
        assertThrows(IllegalArgumentException.class, () -> sim.addHuman(SimHuman.scripted("p", c(7, 1, 7))));
        assertEquals(1, sim.humans().size());
    }

    @Test
    void aBodyNeedsAStandableFreeCell() {
        Simulation sim = T.flat();
        assertThrows(IllegalArgumentException.class, () -> sim.addBody("x", c(0, 5, 0)));
        assertThrows(IllegalArgumentException.class, () -> sim.addBody("x", c(0, 0, 0)));
        sim.addBody("a", c(0, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> sim.addBody("b", c(0, 1, 0)));
        sim.addHuman(SimHuman.scripted("p", c(3, 1, 3)));
        assertThrows(IllegalArgumentException.class, () -> sim.addBody("b", c(3, 1, 3)));
        // a cell whose head is held by someone else is not free either
        sim.addHuman(SimHuman.scripted("q", c(8, 2, 8)));
        assertThrows(IllegalArgumentException.class, () -> sim.addBody("c", c(8, 1, 8)));
        assertThrows(IllegalArgumentException.class, () -> sim.addBody("c", c(8, 2, 8)));
    }

    @Test
    void peopleHoldTheirFeetAndHeadCells() {
        Simulation sim = T.flat();
        SimHuman p = sim.addHuman(SimHuman.scripted("p", c(4, 1, 4)));
        assertEquals("p", sim.occupant(c(4, 1, 4)).orElseThrow());
        assertEquals("p", sim.occupant(c(4, 2, 4)).orElseThrow());
        assertTrue(sim.occupant(c(4, 3, 4)).isEmpty());
        assertEquals(p, sim.humans().get(0));
    }

    @Test
    void stepRunsPeopleThenJobsThenBodiesThenGravity() {
        Simulation sim = T.flat();
        sim.world().set(c(3, 1, 0), T.DIRT);
        sim.world().set(c(3, 2, 0), SAND);
        sim.world().settle();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:iron_shovel", 1));
        sim.addHuman(SimHuman.scripted("p", c(9, 1, 9)).at(2).place(c(6, 5, 0), STONE));
        List<String> seen = new ArrayList<>();
        Action[] h = new Action[1];
        sim.start(new T.ProbeJob("j", t -> {
            if (t == 1) h[0] = b.breakBlock(c(3, 1, 0));
            if (t == 2) seen.add("job sees person's stone: " + sim.world().state(c(6, 5, 0)));
            seen.add("tick " + t + " world tick " + sim.tick());
        }));
        sim.step();
        assertEquals(1, sim.tick());
        assertEquals("minecraft:air", sim.world().state(c(6, 5, 0)));
        sim.step();
        assertEquals(STONE, sim.world().state(c(6, 5, 0)));
        assertEquals("job sees person's stone: " + STONE, seen.get(1));
        T.steps(sim, 7);
        assertEquals(Action.Status.DONE, h[0].status());
        // the dirt went in phase 4 and the sand above fell in phase 5 of the same step
        assertEquals(SAND, sim.world().state(c(3, 1, 0)));
        assertEquals("minecraft:air", sim.world().state(c(3, 2, 0)));
        assertEquals("tick 1 world tick 1", seen.get(0));
    }

    @Test
    void worldChangesAreReportedToListeners() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), T.DIRT);
        List<String> log = new ArrayList<>();
        sim.world().listen((cell, was, now) -> log.add(cell.text() + " " + was + ">" + now));
        SimBody b = sim.addBody("a", c(0, 1, 0));
        sim.addHuman(SimHuman.scripted("p", c(9, 1, 9)).at(1).place(c(5, 1, 5), STONE));
        T.run(sim, b.breakBlock(c(2, 1, 0)), 50);
        assertEquals(List.of("5,1,5 minecraft:air>minecraft:stone", "2,1,0 minecraft:dirt>minecraft:air"), log);
    }

    @Test
    void startGivesTheJobEveryBodyOrTheOnesNamed() {
        Simulation sim = T.flat();
        SimBody a = sim.addBody("a", c(0, 1, 0));
        SimBody b = sim.addBody("b", c(2, 1, 0));
        sim.start(new T.ProbeJob("j1", t -> {}), List.of(a));
        assertTrue(sim.hub().jobOf("a").isPresent());
        assertTrue(sim.hub().jobOf("b").isEmpty());
        assertThrows(IllegalStateException.class, () -> sim.start(new T.ProbeJob("j2", t -> {})));
        sim.start(new T.ProbeJob("j3", t -> {}), List.of(b));
        assertEquals(List.of("j1", "j3"), sim.hub().running());
    }

    @Test
    void runUntilChecksAfterEveryStepAndStopsAtTheCap() {
        Simulation sim = T.flat();
        SimResult hit = sim.runUntil(s -> s.tick() == 5, 100);
        assertEquals(5, hit.ticks());
        assertTrue(hit.finished());
        SimResult capped = sim.runUntil(s -> false, 7);
        assertEquals(12, capped.ticks());
        assertFalse(capped.finished());
        assertEquals(13, sim.runUntil(s -> true, 100).ticks());
    }

    @Test
    void runJobsStopsWhenNoJobRunsAndStepsAtLeastOnce() {
        Simulation sim = T.flat();
        SimResult none = sim.runJobs(10);
        assertEquals(1, none.ticks());
        assertTrue(none.finished());
        SimBody b = sim.addBody("a", c(0, 1, 0));
        sim.start(new T.ProbeJob("j", t -> {}));
        SimResult capped = sim.runJobs(3);
        assertFalse(capped.finished());
        assertEquals(4, capped.ticks());
        assertEquals("RUNNING", capped.jobs().get("j"));
        assertTrue(b.feet().equals(c(0, 1, 0)));
    }

    @Test
    void theJobsMapKeepsFinishedAndCancelledJobs() {
        Simulation sim = T.flat();
        SimBody a = sim.addBody("a", c(0, 1, 0), T.items(STONE, 1));
        sim.start(new T.TaskJob("done", new WalkThenAct(a, Goal.standOn(c(3, 1, 0)), x -> x.equip(STONE))));
        SimResult r1 = sim.runJobs(100);
        assertEquals("DONE", r1.jobs().get("done"));
        sim.start(new T.ProbeJob("later", t -> {}));
        sim.hub().cancel("later", "test");
        sim.step();
        SimResult r2 = sim.result();
        assertEquals("DONE", r2.jobs().get("done"));
        assertEquals(JobStatus.CANCELLED.name(), r2.jobs().get("later"));
        assertEquals(List.of("done", "later"), List.copyOf(r2.jobs().keySet()));
    }

    @Test
    void everyJobTickOfABodyIsExactlyWalkingActingOrIdle() {
        Simulation sim = T.flat();
        SimBody a = sim.addBody("a", c(0, 1, 0));
        sim.addBody("i", c(0, 1, 5));
        sim.start(new T.TaskJob("j", new WalkThenAct(a, Goal.reachToBreak(c(12, 1, 0)), x -> x.breakBlock(c(12, 1, 0)))));
        sim.world().set(c(12, 1, 0), T.DIRT);
        SimResult r = sim.runJobs(300);
        assertEquals("DONE", r.jobs().get("j"));
        SimResult.BodyStats sa = r.bodies().get("a");
        SimResult.BodyStats si = r.bodies().get("i");
        long inJob = r.ticks() - 1; // the job ends in phase 3 of the last tick: that tick is not sampled
        assertEquals(inJob, sa.walking() + sa.acting() + sa.idle());
        assertEquals(inJob, si.walking() + si.acting() + si.idle());
        assertEquals(inJob, si.idle());
        assertTrue(sa.walking() > 10);
        assertEquals(sim.costs().breakTicks(T.DIRT, null), sa.acting());
        assertEquals(0, sa.idle());
        assertEquals(2, sa.actions());
    }

    @Test
    void aBodyOutsideAJobIsNotSampled() {
        Simulation sim = T.flat();
        SimBody a = sim.addBody("a", c(0, 1, 0));
        a.goTo(Goal.standOn(c(3, 1, 0)));
        T.steps(sim, 20);
        SimResult.BodyStats s = sim.result().bodies().get("a");
        assertEquals(0, s.walking() + s.acting() + s.idle());
        // the three blocks, and the little it goes to and fro until it is at rest on the centre
        assertTrue(s.walkedBlocks() >= 2.9 && s.walkedBlocks() < 3.8, "walked " + s.walkedBlocks());
    }

    @Test
    void anInstantActionCountsOneActingTickOnlyWhenNothingElseRan() {
        Simulation sim = T.flat();
        SimBody a = sim.addBody("a", c(0, 1, 0), T.items(STONE, 3));
        List<Action> handles = new ArrayList<>();
        sim.start(new T.ProbeJob("j", t -> {
            if (t == 2) handles.add(a.equip(STONE));
            if (t == 3) {
                handles.add(a.equip(STONE));
                handles.add(a.goTo(Goal.standOn(c(8, 1, 0))));
            }
            if (t == 4) handles.add(a.equip(STONE)); // refused: busy walking, not an acting tick
        }));
        T.steps(sim, 6);
        SimResult.BodyStats s = sim.result().bodies().get("a");
        assertEquals(1, s.idle(), "tick 1");
        assertEquals(1, s.acting(), "tick 2: the equip; tick 3 has an equip too but the walk ran");
        assertEquals(4, s.walking(), "ticks 3 to 6");
        assertEquals(4, handles.size());
    }

    @Test
    void closestApproachAndTicksWithinTwoBlocks() {
        Simulation sim = T.flat();
        assertEquals(Double.POSITIVE_INFINITY, sim.result().closestBodies());
        sim.addBody("a", c(0, 1, 0));
        assertEquals(Double.POSITIVE_INFINITY, sim.runUntil(s -> s.tick() == 2, 5).closestBodies());
        sim.addBody("b", c(0, 1, 1));
        SimResult r = sim.runUntil(s -> s.tick() == 5, 10);
        assertEquals(1.0, r.closestBodies(), 1e-9);
        assertEquals(3, r.ticksWithin2());
        Simulation far = T.flat();
        far.addBody("a", c(0, 1, 0));
        far.addBody("b", c(10, 1, 0));
        SimResult fr = far.runUntil(s -> s.tick() == 3, 10);
        assertEquals(10.0, fr.closestBodies(), 1e-9);
        assertEquals(0, fr.ticksWithin2());
    }

    @Test
    void theSameScenarioTwiceGivesTheSameJson() {
        assertEquals(scenario().json(), scenario().json());
        assertTrue(scenario().json().contains("\"DONE\""));
    }

    private static SimResult scenario() {
        Simulation sim = T.flat();
        sim.world().fill(new Box(c(10, 1, 0), c(12, 1, 2)), T.DIRT);
        sim.addHuman(SimHuman.helpful("h", c(20, 1, 8), 42,
            java.util.Map.of(c(15, 1, 5), STONE, c(16, 1, 5), STONE, c(17, 1, 5), STONE), 7));
        SimBody a = sim.addBody("a", c(0, 1, 0));
        SimBody b = sim.addBody("b", c(0, 1, 2));
        sim.start(new T.TaskJob("j",
            new WalkThenAct(a, Goal.reachToBreak(c(11, 1, 0)), x -> x.breakBlock(c(11, 1, 0))),
            new WalkThenAct(b, Goal.reachToBreak(c(11, 1, 2)), x -> x.breakBlock(c(11, 1, 2)))));
        return sim.runJobs(500);
    }
}
