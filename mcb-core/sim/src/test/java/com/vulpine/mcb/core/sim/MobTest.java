package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.Hostiles;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Entity;
import org.junit.jupiter.api.Test;

/** A zombie as the game plays it against a body: it comes, strikes on its cooldown, and takes the body's blows. */
class MobTest {
    private static final String SWORD = "minecraft:iron_sword", ZOMBIE = "minecraft:zombie", COW = "minecraft:cow";
    /** Hungry enough that nothing heals, so a count of blows is a count of health. */
    private static final Vitals HUNGRY = new Vitals(20, 20, 17, 0);

    private static Simulation field() {
        var sim = new Simulation(new SimWorld().fill(new Box(c(-60, 0, -60), c(60, 0, 60)), "minecraft:grass_block"));
        sim.world().drops(SimWorld.DropMode.ENTITIES);
        return sim;
    }

    private static FightOrder hunt(String id) {
        return new FightOrder(id, SWORD, FightOrder.Tactic.hunt(true), 32, 6, 400);
    }

    @Test
    void aZombieIsAHostileEntityOfTheWorld() {
        var sim = field();
        sim.addBody("b", c(0, 1, 0));
        sim.addMob("z", ZOMBIE, c(5, 1, 0), 1);
        Entity seen = sim.world().entities().near(0, 1, 0, 10).stream().filter(e -> e.uuid().equals("z")).findFirst().orElseThrow();
        assertEquals(ZOMBIE, seen.type());
        assertTrue(Hostiles.isHostile(seen.type()));
        assertFalse(seen.player());
        assertEquals(.6, seen.width(), 1e-9);
        assertEquals(1.95, seen.height(), 1e-9);
    }

    @Test
    void onlyHostilesAreMobsAndOnlyPassivesAreAnimals() {
        var sim = field();
        assertThrows(IllegalArgumentException.class, () -> sim.addMob("c", COW, c(0, 1, 0), 1));
        assertThrows(IllegalArgumentException.class, () -> sim.addAnimal("z", ZOMBIE, c(0, 1, 0), 1));
    }

    @Test
    void aZombieWalksToTheBodyAndStrikesThreeHealthEveryTwentyTicks() {
        var sim = field();
        var body = sim.addBody("b", c(0, 1, 0)).vitals(HUNGRY);
        var zombie = sim.addMob("z", ZOMBIE, c(10, 1, 0), 1);
        int first = 0;
        while (body.vitals().health() == 20 && first < 200) {
            sim.step();
            first++;
        }
        assertEquals(17, body.vitals().health(), 1e-9, "first blow after " + first + " ticks");
        assertTrue(first >= 30 && first < 100, "ten blocks at a walk: " + first);
        assertTrue(zombie.feet().x() < 3, zombie.feet().text());
        T.steps(sim, 19);
        assertEquals(17, body.vitals().health(), 1e-9, "still cooling down");
        T.steps(sim, 1);
        assertEquals(14, body.vitals().health(), 1e-9);
    }

    @Test
    void aBodyAtZeroHealthIsLeftAlone() {
        var sim = field();
        var body = sim.addBody("b", c(0, 1, 0)).vitals(new Vitals(3, 20, 17, 0));
        sim.addMob("z", ZOMBIE, c(1, 1, 0), 1);
        T.steps(sim, 100);
        assertEquals(0, body.vitals().health(), 1e-9);
    }

    @Test
    void aZombieBeyondItsFollowRangeStaysWhereItIs() {
        var sim = field();
        sim.addBody("b", c(0, 1, 0));
        var zombie = sim.addMob("z", ZOMBIE, c(40, 1, 0), 1);
        T.steps(sim, 100);
        assertEquals(c(40, 1, 0), zombie.feet());
        sim.addBody("near", c(10, 1, 0));
        T.steps(sim, 40);
        assertTrue(zombie.feet().x() < 40);
    }

    @Test
    void aZombieWontWalkOffTheGroundIntoAHole() {
        var sim = new Simulation(new SimWorld().fill(new Box(c(0, 0, 0), c(3, 0, 0)), "minecraft:stone"));
        sim.world().fill(new Box(c(7, 0, 0), c(9, 0, 0)), "minecraft:stone");
        sim.addBody("b", c(8, 1, 0));
        var zombie = sim.addMob("z", ZOMBIE, c(2, 1, 0), 1);
        T.steps(sim, 100);
        assertEquals(3, zombie.feet().x());
    }

    @Test
    void aSwordKillsAZombieInFourBlowsWhileItStrikesBack() {
        var sim = field();
        var body = sim.addBody("b", c(0, 1, 0), T.items(SWORD, 1));
        sim.addMob("z", ZOMBIE, c(4, 1, 0), 3);
        Action fight = body.fight(hunt("z"));
        int ticks = T.run(sim, fight, 400);
        assertEquals(Action.Status.DONE, fight.status(), fight.reason());
        var report = fight.fight().orElseThrow();
        assertTrue(report.killed());
        assertEquals(1, report.kills());
        assertTrue(sim.mobs().isEmpty());
        assertEquals(4, report.hits(), "20 health, iron sword blows of 6 and its charge: " + report);
        assertEquals(ticks, report.ticks());
        assertTrue(report.damage() >= 20 && report.damage() <= 24, "" + report.damage());
        assertTrue(report.closest() > 0 && report.closest() < 2, "" + report.closest());
        assertTrue(body.vitals().health() < 20, "it struck back: " + body.vitals());
    }

    @Test
    void aFightThatEndsAtTheFloorKeepsWhatItCounted() {
        var sim = field();
        var body = sim.addBody("b", c(0, 1, 0), T.items(SWORD, 1)).vitals(new Vitals(7, 20, 20, 5));
        sim.addMob("z", ZOMBIE, c(2, 1, 0), 3);
        Action fight = body.fight(new FightOrder("z", SWORD, FightOrder.Tactic.hunt(true), 32, 6, 400));
        T.run(sim, fight, 400);
        assertEquals(Action.Status.FAILED, fight.status());
        assertEquals("low_health", fight.reason());
        assertTrue(fight.fight().orElseThrow().ticks() > 0);
    }
}
