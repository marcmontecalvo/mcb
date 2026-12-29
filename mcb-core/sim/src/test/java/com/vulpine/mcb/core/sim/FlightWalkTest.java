package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.nav.GoToAction;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Whole walks by the real navigator and the real flight motor over the simulated player. */
class FlightWalkTest {
    private final SimWorld world = new SimWorld().rest(c -> c.y() < 64 ? "minecraft:stone" : "minecraft:air");
    private final List<Simulation.NavigationEvent> events = new ArrayList<>();
    private final Simulation sim = new Simulation(world).onNavigation((id, e) -> events.add(e));

    private SimBody body(int rockets) {
        SimBody body = sim.addBody("bot", new Cell(0, 64, 0));
        body.items().add(ItemIds.ELYTRA, 1);
        if (rockets > 0) body.items().add(ItemIds.ROCKET, rockets);
        return body;
    }

    private int walk(Action walk, int most) {
        int t = 0;
        for (; t < most && walk.status() == Action.Status.RUNNING; t++) sim.step();
        return t;
    }

    private List<Simulation.NavigationEvent> named(String name) {
        return events.stream().filter(e -> e.name().equals(name)).toList();
    }

    @Test
    void aThousandBlocksAreFlownAndTheLastStepsWalked() {
        SimBody body = body(20);
        var walk = body.goTo(Goal.near(new Cell(1000, 64, 40), 1), WalkRules.OPEN);
        int ticks = walk(walk, 2000);
        assertEquals(Action.Status.DONE, walk.status(), events::toString);
        assertTrue(ticks < 1100, "ticks " + ticks);
        assertEquals(1, named("flight_started").size());
        assertEquals("done", named("flight_finished").getFirst().fields().get("state"));
        assertTrue(body.items().count(ItemIds.ROCKET) >= 15, "rockets left " + body.items().count(ItemIds.ROCKET));
        assertEquals(0, body.travel().physics().hurt());
    }

    @Test
    void fromUnderARoofItWalksOutAndFliesFromThere() {
        world.fill(new com.vulpine.mcb.core.world.Box(new Cell(-6, 67, -6), new Cell(40, 67, 6)), "minecraft:stone");
        var body = body(20);
        var walk = body.goTo(Goal.near(new Cell(700, 64, 0), 1), WalkRules.OPEN);
        walk(walk, 2500);
        assertEquals(Action.Status.DONE, walk.status(), events::toString);
        assertEquals("no_sky", named("flight_not_taken").getFirst().fields().get("reason"));
        assertEquals(1, named("flight_started").size());
    }

    @Test
    void aWalkStoppedInTheAirComesDownUnhurtBeforeTheNextOneSetsOut() {
        SimBody body = body(20);
        var walk = body.goTo(Goal.near(new Cell(1000, 64, 0), 1), WalkRules.OPEN);
        walk(walk, 150);
        assertTrue(body.travel().physics().y() > 70, "in the air");
        body.travel().navigator().cancel();
        assertEquals(GoToAction.CANCELLED, walk.reason());
        double x = body.travel().physics().x();
        sim.step();
        var next = body.goTo(Goal.near(new Cell((int) x + 60, 64, 20), 1), WalkRules.OPEN);
        walk(next, 1500);
        assertEquals(Action.Status.DONE, next.status(), () -> next.reason() + next.detail());
        assertEquals(0, body.travel().physics().hurt());
    }
}
