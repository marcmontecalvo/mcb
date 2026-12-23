package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Flying a route with a real body, one straight leg at a time. */
class FlyerTest {
    private static final String STONE = "minecraft:stone";
    private final SimWorld world = new SimWorld();
    private final Simulation sim = new Simulation(world);

    @BeforeEach
    void ground() {
        world.fill(Box.of(new Cell(-3, 1, -3), new Cell(3, 1, 3)), STONE);
    }

    private Air air() {
        return new Air(sim.reachWorld());
    }

    private Flyer.State run(Flyer flyer, int ticks) {
        Flyer.State state = Flyer.State.FLYING;
        for (int i = 0; i < ticks && state == Flyer.State.FLYING; i++) {
            state = flyer.tick(air());
            if (state == Flyer.State.FLYING) sim.step();
        }
        return state;
    }

    private static void route(Flyer flyer, Air air, SimBody body, Cell to) {
        flyer.follow(FlyPath.to(air, new Vec(body.pose().x(), body.pose().y(), body.pose().z()), to).orElseThrow());
    }

    @Test
    void itArrivesBehindAWall() {
        world.fill(Box.of(new Cell(3, 0, -4), new Cell(3, 8, 4)), STONE);
        SimBody body = sim.addBody("Ada", new Cell(0, 2, 0), Map.of()).creative(true);
        Flyer flyer = new Flyer(body);
        route(flyer, air(), body, new Cell(6, 2, 0));
        assertEquals(Flyer.State.ARRIVED, run(flyer, 200));
        assertEquals(new Cell(6, 2, 0), body.pose().cell());
    }

    @Test
    void aRouteBlockedSinceIsReportedNotFlown() {
        SimBody body = sim.addBody("Ada", new Cell(0, 2, 0), Map.of()).creative(true);
        Flyer flyer = new Flyer(body);
        route(flyer, air(), body, new Cell(6, 2, 0));
        world.fill(Box.of(new Cell(1, 0, -1), new Cell(1, 5, 1)), STONE);
        assertEquals(Flyer.State.BLOCKED, run(flyer, 200));
        assertEquals(new Cell(0, 2, 0), body.pose().cell());
    }

    @Test
    void aBodyThatCannotFlyFailsWithItsReason() {
        SimBody body = sim.addBody("Ada", new Cell(0, 2, 0), Map.of()).creative(true);
        Flyer flyer = new Flyer(body);
        route(flyer, air(), body, new Cell(0, 9, 0));
        body.creative(false);
        assertEquals(Flyer.State.BLOCKED, run(flyer, 200));
        assertTrue(!flyer.reason().isEmpty());
    }
}
