package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.combat.Burrow;
import com.vulpine.mcb.core.combat.Guard;
import com.vulpine.mcb.core.combat.Point;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The guard layer over simulated bodies: a zombie walks at them and strikes back. */
class GuardSimTest {
    private static final String STONE = "minecraft:stone";
    private static final int LIMIT = 1200;

    private final SimWorld world = new SimWorld().fill(Box.of(new Cell(-10, 60, -10), new Cell(80, 63, 10)), STONE);
    private final Simulation sim = new Simulation(world);
    private final List<String> types = new ArrayList<>();
    private final List<Map<String, Object>> ends = new ArrayList<>();
    private GuardLayer layer;

    @BeforeEach
    void setUp() {
        sim.hub().register(GotoJob.KIND, GotoJob.factory(sim.players(), new PlaceBook(), Gates.none(world)));
        sim.hub().onError((job, where, error) -> { throw new AssertionError(where, error); });
        layer = new GuardLayer(sim.hub(), b -> world, List::of, ItemFacts.vanilla(), Burrow.Knowledge.vanilla(),
            new GuardLayer.Bases() {
                @Override public Point base(String bodyId) { return null; }
                @Override public List<Guard.Stocked> weapons(String bodyId, Point base) { return List.of(); }
            }, body -> 6000L, (id, type, data) -> {
                types.add(type);
                if (type.equals("defense_end")) ends.add(data);
            });
    }

    private void step() {
        layer.tick(sim.tick() + 1, sim.bodies());
        sim.step();
    }

    @Test
    void anIdleBodyKillsAZombieThatComesAtIt() {
        SimBody bot = sim.addBody("bot", new Cell(0, 64, 0), Map.of("minecraft:iron_sword", 1));
        sim.addMob("z1", "minecraft:zombie", new Cell(8, 64, 0), 1);
        for (int i = 0; i < LIMIT && ends.isEmpty(); i++) step();
        assertEquals(1, ends.size(), types.toString());
        assertEquals("clear", ends.getFirst().get("end"));
        assertNull(ends.getFirst().get("job"));
        assertTrue(sim.mobs().isEmpty(), "the zombie is dead");
        assertTrue(bot.vitals().health() > 0);
        assertEquals("defense", types.getFirst());
    }

    @Test
    void aWalkingBodyStopsForTheZombieThenWalksOn() {
        sim.addBody("bot", new Cell(0, 64, 0), Map.of("minecraft:iron_sword", 1));
        sim.hub().start(new JobRequest("j", GotoJob.KIND,
            Map.of("target", Map.of("pos", List.of(40, 64, 0)), "radius", 2)), world, sim.bodies());
        sim.addMob("z1", "minecraft:zombie", new Cell(10, 64, 0), 1);
        boolean suspended = false;
        for (int i = 0; i < LIMIT && !"DONE".equals(status()); i++) {
            step();
            suspended |= sim.hub().away("bot").isPresent();
        }
        assertTrue(suspended, "the walk was suspended for the fight");
        assertFalse(sim.hub().away("bot").isPresent());
        assertEquals("DONE", status());
        assertEquals(1, ends.size(), types.toString());
        assertEquals("clear", ends.getFirst().get("end"));
        assertEquals("j", ends.getFirst().get("job"));
        assertTrue(sim.mobs().isEmpty());
    }

    private String status() {
        return (String) sim.hub().snapshot("j").orElseThrow().get("status");
    }
}
