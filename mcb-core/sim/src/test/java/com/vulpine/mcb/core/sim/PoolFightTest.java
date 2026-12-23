package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.world.Box;
import org.junit.jupiter.api.Test;

/** A fight begun on the bed of a two-deep pool, as in the lagoon arena (match 20261223T090458026962Z: a bot drowned in it). */
class PoolFightTest {
    private static final String SWORD = "minecraft:iron_sword", ZOMBIE = "minecraft:zombie", STONE = "minecraft:stone";
    private static final Vitals HUNGRY = new Vitals(20, 20, 17, 0);

    private final Simulation sim = new Simulation(new SimWorld().fill(new Box(c(-20, 0, -20), c(20, 3, 20)), STONE));

    /** A body on the bed: put down in the dry pit, which then fills. */
    private SimBody drenched() {
        var pit = new Box(c(-3, 2, -3), c(3, 3, 3));
        sim.world().fill(pit, "minecraft:air");
        var body = sim.addBody("b", c(0, 2, 0), T.items(SWORD, 1));
        sim.world().fill(pit, "minecraft:water[level=0]");
        return body;
    }

    @Test
    void itComesUpForAirWhileItsTargetKeepsOutOfReach() {
        // walled in on a pillar: no way to it, so the body can only wait, over and over
        sim.world().fill(new Box(c(12, 4, 0), c(12, 8, 0)), STONE);
        sim.addMob("z", ZOMBIE, c(12, 9, 0), 1);
        var body = drenched().vitals(HUNGRY);
        int lowest = body.air();
        Action fight = null;
        for (int i = 0; i < 700; i++) {
            if (fight == null || fight.status().terminal())
                fight = body.fight(new FightOrder("z", SWORD, FightOrder.Tactic.hunt(true), 32, 1, 400));
            sim.step();
            lowest = Math.min(lowest, body.air());
        }
        assertEquals(20, body.vitals().health(), 1e-9, "it drowned a little; air got down to " + lowest);
        assertTrue(lowest > 200, "it surfaced late: " + lowest);
    }

    @Test
    void itSwimsOutToItsTargetAndKillsIt() {
        var body = drenched();
        sim.addMob("z", ZOMBIE, c(9, 4, 0), 1);
        Action fight = body.fight(new FightOrder("z", SWORD, FightOrder.Tactic.hunt(true), 32, 1, 400));
        T.run(sim, fight, 400);
        assertEquals(Action.Status.DONE, fight.status(), fight.reason());
        assertTrue(fight.fight().orElseThrow().killed());
    }
}
