package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Animals as the game and the live body's fight and use_entity treat them. */
class AnimalTest {
    private static final String SWORD = "minecraft:iron_sword", SHEARS = "minecraft:shears";
    private static final String COW = "minecraft:cow", SHEEP = "minecraft:sheep";

    private static Simulation pasture() {
        var sim = new Simulation(new SimWorld().fill(new Box(c(-20, 0, -20), c(20, 0, 20)), "minecraft:grass_block"));
        sim.world().drops(SimWorld.DropMode.ENTITIES);
        return sim;
    }

    private static FightOrder hunt(String id, String weapon) {
        return new FightOrder(id, weapon, FightOrder.Tactic.hunt(weapon != null), 16, 6, 400);
    }

    private static void failed(Action a, String reason) {
        assertEquals(Action.Status.FAILED, a.status(), a::detail);
        assertEquals(reason, a.reason());
    }

    @Test
    void aCowDiesOfTwoSwordBlowsACooldownApartAndLeavesItsDrops() {
        var sim = pasture();
        var body = sim.addBody("b", c(0, 1, 0), T.items(SWORD, 1));
        sim.addAnimal("cow", COW, c(2, 1, 0), 3);
        Action fight = body.fight(hunt("cow", SWORD));
        int ticks = T.run(sim, fight, 400);
        assertEquals(Action.Status.DONE, fight.status(), fight.reason());
        var report = fight.fight().orElseThrow();
        assertTrue(report.killed());
        assertEquals(1, report.kills());
        assertTrue(ticks > 12, "two blows need a cooldown between: " + ticks);
        assertTrue(sim.animals().isEmpty());
        assertEquals(List.of(248), body.inventory().uses(SWORD));
        var drop = sim.world().itemEntities().getFirst();
        assertEquals(report.where().x(), drop.x(), 1);
        assertEquals(0, body.items().count("minecraft:beef"));
    }

    @Test
    void aHitAnimalRunsAndIsChasedRoundAWall() {
        var sim = pasture();
        sim.world().fill(new Box(c(3, 1, -2), c(3, 2, 2)), T.STONE);
        var body = sim.addBody("b", c(0, 1, 0));
        var cow = sim.addAnimal("cow", COW, c(5, 1, 0), 3);
        Action fight = body.fight(hunt("cow", null));
        sim.runUntil(s -> cow.health() < 10, 200);
        assertEquals(9, cow.health(), .3);
        Entity hit = cow.entity();
        T.steps(sim, 12);
        assertTrue(Math.hypot(cow.entity().x() - hit.x(), cow.entity().z() - hit.z()) > 1, "it runs");
        T.run(sim, fight, 500);
        assertEquals(Action.Status.DONE, fight.status(), fight.reason());
        assertTrue(body.pose().x() > 3 || Math.abs(body.pose().z()) > 2, "went round the wall");
    }

    @Test
    void endsWhenTheTargetIsTooFarOrTheBodyTooWeak() {
        var sim = pasture();
        var body = sim.addBody("b", c(0, 1, 0));
        sim.addAnimal("far", COW, c(18, 1, 0), 3);
        Action far = body.fight(hunt("far", null));
        T.run(sim, far, 5);
        assertFalse(far.fight().orElseThrow().killed());
        body.vitals(new Vitals(6, 20, 20, 5));
        Action weak = body.fight(hunt("far", null));
        T.run(sim, weak, 5);
        failed(weak, "low_health");
    }

    @Test
    void failsWhenUnreachableOutOfTimeOrCancelled() {
        var sim = pasture();
        var body = sim.addBody("b", c(0, 1, 0));
        sim.world().fill(new Box(c(5, 1, -2), c(9, 2, 2)), T.STONE);
        sim.world().fill(new Box(c(7, 1, 0), c(7, 2, 0)), T.AIR);
        sim.addAnimal("penned", COW, c(7, 1, 0), 3);
        Action walled = body.fight(hunt("penned", null));
        T.run(sim, walled, 100);
        failed(walled, "unreachable");
        sim.addAnimal("cow", COW, c(0, 1, 3), 3);
        Action brief = body.fight(new FightOrder("cow", null, FightOrder.Tactic.hunt(false), 16, 6, 10));
        T.run(sim, brief, 40);
        failed(brief, "timeout");
        Action stopped = body.fight(hunt("cow", null));
        sim.step();
        assertTrue(body.busy());
        assertEquals("fight", body.currentOp());
        body.cancel();
        failed(stopped, "cancelled");
        assertFalse(body.busy());
    }

    @Test
    void aShoveIsOneHitThatSendsTheAnimalRunning() {
        var sim = pasture();
        var body = sim.addBody("b", c(0, 1, 0));
        var cow = sim.addAnimal("cow", COW, c(2, 1, 0), 3);
        assertEquals("", body.travel().strike("cow"));
        assertEquals(9, cow.health(), .01);
        Entity hit = cow.entity();
        T.steps(sim, 12);
        assertTrue(Math.hypot(cow.entity().x() - hit.x(), cow.entity().z() - hit.z()) > 1, "it runs off");
    }

    @Test
    void aShoveThatKillsLeavesTheDrops() {
        var sim = pasture();
        var body = sim.addBody("b", c(0, 1, 0), T.items(SWORD, 1));
        body.hold(SWORD);
        var chick = sim.addAnimal("chick", "minecraft:chicken", c(2, 1, 0), 3);
        assertEquals("", body.travel().strike("chick"));
        assertTrue(chick.health() <= 0);
        assertTrue(sim.animals().isEmpty());
        assertEquals(List.of(249), body.inventory().uses(SWORD));
    }

    @Test
    void aShoveNeedsTheAnimalInReachAndInSight() {
        var sim = pasture();
        var body = sim.addBody("b", c(0, 1, 0));
        sim.addBody("friend", c(1, 1, 0));
        assertEquals("not_found", body.travel().strike("nobody"));
        assertEquals("not_found", body.travel().strike("friend"), "a shove is for animals");
        sim.addAnimal("far", COW, c(9, 1, 0), 1);
        assertEquals("out_of_reach", body.travel().strike("far"));
        sim.addAnimal("hidden", SHEEP, c(0, 1, 3), 1);
        sim.world().fill(new Box(c(-1, 1, 2), c(1, 3, 2)), T.STONE);
        assertEquals("no_line_of_sight", body.travel().strike("hidden"));
    }

    @Test
    void refusesWhatTheLiveBodyRefuses() {
        var sim = pasture();
        var body = sim.addBody("b", c(0, 1, 0), T.items(SHEARS, 1));
        sim.addBody("friend", c(1, 1, 0));
        failed(body.fight(hunt("nobody", null)), "not_found");
        failed(body.fight(hunt("friend", null)), "not_allowed");
        failed(body.useEntity("nobody", SHEARS), "not_found");
        sim.addAnimal("far", SHEEP, c(9, 1, 0), 1);
        failed(body.useEntity("far", SHEARS), "out_of_reach");
        sim.addAnimal("hidden", SHEEP, c(0, 1, 3), 1);
        sim.world().fill(new Box(c(-1, 1, 2), c(1, 3, 2)), T.STONE);
        failed(body.useEntity("hidden", SHEARS), "no_line_of_sight");
        sim.addAnimal("cow", COW, c(-2, 1, 0), 1);
        failed(body.useEntity("cow", SHEARS), "no_effect");
        failed(body.useEntity("cow", "minecraft:bucket"), "missing_item");
        Action calm = body.fight(new FightOrder(null, null, FightOrder.Tactic.MELEE, 8, 6, 100));
        T.run(sim, calm, 5);
        assertEquals(0, calm.fight().orElseThrow().kills(), "nothing hostile here");
        failed(body.fight(new FightOrder("cow", null, FightOrder.Tactic.snipe(6, 12), 16, 6, 100)), SimReasons.NOT_SIMULATED);
    }

    @Test
    void sheepShowThatTheyCanBeShornAndDropWoolOnce() {
        var sim = pasture();
        var body = sim.addBody("b", c(0, 1, 0), T.items(SHEARS, 1));
        var sheep = sim.addAnimal("sheep", SHEEP, c(2, 1, 0), 12);
        sim.addAnimal("lamb", SHEEP, c(0, 1, 2), 12).baby();
        assertTrue(entity(sim, "sheep").has(Entity.SHEARABLE));
        assertTrue(entity(sim, "lamb").has(Entity.BABY));
        assertFalse(entity(sim, "lamb").has(Entity.SHEARABLE));
        Action shear = body.useEntity("sheep", SHEARS);
        assertEquals(Action.Status.DONE, shear.status(), shear.reason());
        assertTrue(sheep.sheared());
        assertFalse(entity(sim, "sheep").has(Entity.SHEARABLE));
        assertEquals("minecraft:white_wool", sim.world().itemEntities().getFirst().item());
        assertEquals(List.of(237), body.inventory().uses(SHEARS));
        failed(body.useEntity("sheep", SHEARS), "no_effect");
        failed(body.useEntity("lamb", SHEARS), "no_effect");
    }

    @Test
    void aCowFillsABucket() {
        var sim = pasture();
        var body = sim.addBody("b", c(0, 1, 0), T.items("minecraft:bucket", 2));
        sim.addAnimal("cow", COW, c(2, 1, 0), 12);
        assertEquals(Action.Status.DONE, body.useEntity("cow", "minecraft:bucket").status());
        assertEquals(1, body.items().count("minecraft:bucket"));
        assertEquals(1, body.items().count("minecraft:milk_bucket"));
    }

    @Test
    void walksAboutContinuouslyOnFootingAndFallsWhenItIsDugAway() {
        var sim = new Simulation(new SimWorld().fill(new Box(c(-1, 0, -1), c(1, 0, 1)), T.STONE));
        sim.world().fill(new Box(c(-1, -4, -1), c(1, -4, 1)), T.STONE);
        var cow = sim.addAnimal("cow", COW, c(0, 1, 0), 5);
        double biggest = 0;
        Set<Cell> seen = new HashSet<>();
        for (int i = 0; i < 600; i++) {
            Entity was = cow.entity();
            sim.step();
            biggest = Math.max(biggest, Math.hypot(cow.entity().x() - was.x(), cow.entity().z() - was.z()));
            seen.add(cow.feet());
        }
        assertTrue(biggest < .25, "no teleports: " + biggest);
        assertTrue(seen.size() > 2 && seen.stream().allMatch(f -> f.y() == 1), seen.toString());
        sim.world().fill(new Box(c(-1, 0, -1), c(1, 0, 1)), T.AIR);
        T.steps(sim, 40);
        assertEquals(-3, cow.feet().y());
    }

    private static Entity entity(Simulation sim, String id) {
        return sim.world().entities().near(c(0, 1, 0), 30).stream().filter(e -> e.uuid().equals(id)).findFirst().orElseThrow();
    }
}
