package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.world.Box;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A mace opener on flat ground: the body pops a wind charge at its feet, falls on the target and finishes with the sword. */
class SmashFightTest {
    private static final String MACE = "minecraft:mace", SWORD = "minecraft:iron_sword", CHARGE = "minecraft:wind_charge";
    private static final String ZOMBIE = "minecraft:zombie", VINDICATOR = "minecraft:vindicator", ZOGLIN = "minecraft:zoglin";
    /** Hungry enough that nothing heals, so a count of health is a count of blows and falls. */
    private static final Vitals HUNGRY = new Vitals(20, 20, 17, 0);

    private static Simulation flat() {
        var sim = new Simulation(new SimWorld().fill(new Box(c(-60, 0, -60), c(60, 0, 60)), "minecraft:grass_block"));
        sim.world().drops(SimWorld.DropMode.ENTITIES);
        return sim;
    }

    private static FightOrder smash(String id) {
        return smash(id, FightOrder.Lift.WIND);
    }

    private static FightOrder smash(String id, FightOrder.Lift lift) {
        return new FightOrder(id, MACE, FightOrder.Tactic.smash(lift, SWORD), 32, 6, 600);
    }

    private static com.vulpine.mcb.core.sim.SimBody armed(Simulation sim, int charges) {
        var kit = charges > 0 ? T.items(MACE, 1, SWORD, 1, CHARGE, charges) : T.items(MACE, 1, SWORD, 1);
        return sim.addBody("b", c(0, 1, 0), kit).vitals(HUNGRY);
    }

    @Test
    void aWindSmashOnFlatGroundKillsAZombieAndTheFallIsForgiven() {
        var sim = flat();
        var body = armed(sim, 2);
        sim.addMob("z", ZOMBIE, c(4, 1, 0), 1);
        Action fight = body.fight(smash("z"));
        T.run(sim, fight, 600);
        assertEquals(Action.Status.DONE, fight.status(), fight.reason());
        var report = fight.fight().orElseThrow();
        assertTrue(report.killed(), "" + report);
        assertEquals(1, report.details().smashes(), "" + report);
        assertTrue(report.details().smashDamage() >= 15, "a fall of six or so blocks lands a heavy blow: " + report.details());
        assertEquals(0, report.details().fallTaken(), 1e-9, "a blow that lands forgives the fall");
        assertEquals("", report.details().smashGivenUp());
        assertEquals(1, body.items().count(CHARGE), "one charge spent");
        assertTrue(body.vitals().health() >= 14, "no fall damage, at most a blow or two of the zombie's: " + body.vitals());
    }

    @Test
    void aWindSmashKillsAVindicatorInTheOneBlow() {
        var sim = flat();
        var body = armed(sim, 1);
        sim.addMob("v", VINDICATOR, c(4, 1, 0), 1);
        Action fight = body.fight(smash("v"));
        T.run(sim, fight, 900);
        assertEquals(Action.Status.DONE, fight.status(), fight.reason());
        var report = fight.fight().orElseThrow();
        assertTrue(report.killed(), "" + report);
        assertEquals(1, report.details().smashes(), "" + report);
        assertEquals(1, report.hits(), "the blow from the air is the only one: " + report);
        assertEquals(0, report.details().fallTaken(), 1e-9);
        assertEquals(0, body.items().count(CHARGE));
    }

    @Test
    void theTopOfTheLaunchIsNotOutOfTheFightsRadius() {
        var sim = flat();
        var body = armed(sim, 1);
        sim.addMob("z", ZOMBIE, c(4, 1, 0), 1);
        Action fight = body.fight(new FightOrder("z", MACE, FightOrder.Tactic.smash(FightOrder.Lift.WIND, SWORD), 8, 6, 600));
        T.run(sim, fight, 600);
        var report = fight.fight().orElseThrow();
        assertTrue(report.killed(), "a 12-block rise over a target 4 blocks off, in a fight of radius 8: " + report);
        assertEquals(1, report.details().smashes(), "" + report);
    }

    @Test
    void theSimFliesNoElytraOrRiptideSoThoseLiftsGoOnAsMelee() {
        for (FightOrder.Lift lift : List.of(FightOrder.Lift.DIVE, FightOrder.Lift.RIPTIDE)) {
            var sim = flat();
            var body = armed(sim, 0);
            sim.addMob("z", ZOMBIE, c(4, 1, 0), 1);
            Action fight = body.fight(smash("z", lift));
            T.run(sim, fight, 600);
            var report = fight.fight().orElseThrow();
            assertTrue(report.killed(), lift + ": " + report);
            assertEquals(0, report.details().smashes(), lift + ": " + report);
        }
    }

    @Test
    void theHigherLaunchStrikesHarder() {
        double[] dealt = new double[2];
        for (FightOrder.Lift lift : List.of(FightOrder.Lift.WIND, FightOrder.Lift.WIND_STAND)) {
            var sim = flat();
            var body = armed(sim, 1);
            sim.addMob("r", ZOGLIN, c(4, 1, 0), 1);
            Action fight = body.fight(smash("r", lift));
            T.run(sim, fight, 1200);
            var report = fight.fight().orElseThrow();
            assertEquals(1, report.details().smashes(), lift + ": " + report);
            assertEquals(0, report.details().fallTaken(), 1e-9);
            dealt[lift.ordinal()] = report.details().smashDamage();
        }
        // the bonus alone: 22 + (12 - 8) from the high launch, 12 + 2 x (6 - 3) from the standing one, less the last of the fall
        assertTrue(dealt[0] > 24, "high: " + dealt[0]);
        assertTrue(dealt[1] > 14 && dealt[1] < 22, "standing: " + dealt[1]);
    }

    @Test
    void aWindSmashThenTheSwordFinishesWhatTheBlowLeaves() {
        var sim = flat();
        var body = armed(sim, 1);
        sim.addMob("r", ZOGLIN, c(4, 1, 0), 1);
        Action fight = body.fight(smash("r"));
        T.run(sim, fight, 1200);
        assertEquals(Action.Status.DONE, fight.status(), fight.reason());
        var report = fight.fight().orElseThrow();
        assertEquals(1, report.details().smashes(), "" + report);
        assertTrue(report.hits() >= 2, "the opener, then the sword for the rest: " + report);
        assertEquals(0, report.details().fallTaken(), 1e-9);
        assertEquals(0, body.items().count(CHARGE));
    }

    @Test
    void withNoChargeTheFightIsPlainMeleeAndTheReasonIsKept() {
        var sim = flat();
        var body = armed(sim, 0);
        sim.addMob("z", ZOMBIE, c(4, 1, 0), 1);
        Action fight = body.fight(smash("z"));
        T.run(sim, fight, 900);
        assertEquals(Action.Status.DONE, fight.status(), fight.reason());
        var report = fight.fight().orElseThrow();
        assertTrue(report.killed(), "" + report);
        assertEquals(0, report.details().smashes());
        assertEquals("no_charge", report.details().smashGivenUp(), "" + report.details());
    }

    @Test
    void withNoMaceTheFightIsPlainMeleeAndTheReasonIsKept() {
        var sim = flat();
        var body = sim.addBody("b", c(0, 1, 0), T.items(SWORD, 1, CHARGE, 1)).vitals(HUNGRY);
        sim.addMob("z", ZOMBIE, c(4, 1, 0), 1);
        Action fight = body.fight(smash("z"));
        T.run(sim, fight, 900);
        assertEquals(Action.Status.DONE, fight.status(), fight.reason());
        assertTrue(fight.fight().orElseThrow().killed());
        assertEquals("no_mace", fight.fight().orElseThrow().details().smashGivenUp());
        assertEquals(1, body.items().count(CHARGE), "nothing thrown");
    }

    @Test
    void smashDamageFollowsTheFallTable() {
        assertEquals(0, SimWeapons.smashBonus(1.5), 1e-9, "a fall of 1.5 or less adds nothing");
        assertEquals(8, SimWeapons.smashBonus(2), 1e-9);
        assertEquals(12, SimWeapons.smashBonus(3), 1e-9);
        assertEquals(18, SimWeapons.smashBonus(6), 1e-9);
        assertEquals(22, SimWeapons.smashBonus(8), 1e-9);
        assertEquals(27, SimWeapons.smashBonus(13), 1e-9);
        assertEquals(6, SimWeapons.damage(MACE, 100), 1e-9, "the mace's own blow is 6 at full charge");
    }
}
