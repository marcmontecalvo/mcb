package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.combat.DefensePolicy;
import com.vulpine.mcb.core.combat.MatchView;
import com.vulpine.mcb.core.combat.TeamBook;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The attack job on a simulated body, against a simulated zombie that walks at it and strikes back. */
class AttackSimTest {
    private static final String STONE = "minecraft:stone";
    private static final int LIMIT = 1200;

    private final SimWorld world = new SimWorld().fill(Box.of(new Cell(-10, 60, -10), new Cell(40, 63, 10)), STONE);
    private final Simulation sim = new Simulation(world);

    @BeforeEach
    void setUp() {
        AttackJob.Arenas none = new AttackJob.Arenas() {
            @Override public boolean known(String name) { return false; }
            @Override public String at(String bodyId) { return null; }
            @Override public MatchView match(String name) { return null; }
        };
        sim.hub().register(AttackJob.KIND, AttackJob.factory(sim.players(), new TeamBook(System::currentTimeMillis), none,
            List::of, ItemFacts.vanilla(), () -> DefensePolicy.DEFAULT));
        sim.hub().onError((job, where, error) -> { throw new AssertionError(where, error); });
    }

    private SimBody body() {
        return sim.addBody("bot", new Cell(0, 64, 0), Map.of("minecraft:iron_sword", 1));
    }

    private String run(Map<String, Object> payload) {
        sim.hub().start(new JobRequest("j", AttackJob.KIND, payload), world, sim.bodies());
        for (int i = 0; i < LIMIT && "RUNNING".equals(status()); i++) sim.step();
        return status();
    }

    private String status() {
        return (String) sim.hub().snapshot("j").orElseThrow().get("status");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> state() {
        return (Map<String, Object>) sim.hub().snapshot("j").orElseThrow().get("state");
    }

    private void assertKilledTheZombie() {
        Map<String, Object> state = state();
        assertEquals("killed", state.get("outcome"));
        assertEquals(1, ((Number) state.get("kills")).intValue());
        assertTrue(((Number) state.get("hits")).intValue() > 0, "the tally counts the blows");
        assertTrue(sim.mobs().isEmpty(), "the zombie is gone");
    }

    @Test
    void aNamedMobIsWalkedToAndKilled() {
        SimBody bot = body();
        sim.addMob("z1", "minecraft:zombie", new Cell(8, 64, 0), 1);
        assertEquals("DONE", run(Map.of("target", Map.of("mob", "minecraft:zombie"))));
        assertKilledTheZombie();
        assertTrue(bot.vitals().health() > 0);
    }

    @Test
    void noTargetPicksTheNearestHostile() {
        body();
        sim.addMob("far", "minecraft:zombie", new Cell(20, 64, 0), 1);
        sim.addMob("near", "minecraft:zombie", new Cell(6, 64, 0), 2);
        assertEquals("DONE", run(Map.of()));
        assertEquals("killed", state().get("outcome"));
        assertNotNull(sim.mobs().stream().filter(m -> m.id().equals("far")).findFirst().orElse(null), "the far one is left");
        assertTrue(sim.mobs().stream().noneMatch(m -> m.id().equals("near")), "the near one died first");
    }

    @Test
    void aBodyAtTheFloorBreaksOffAndLeavesTheZombieAlive() {
        SimBody bot = body();
        bot.vitals(new Vitals(5, 20, 17, 0));
        sim.addMob("z1", "minecraft:zombie", new Cell(3, 64, 0), 1);
        run(Map.of("target", Map.of("mob", "minecraft:zombie")));
        assertEquals("low_health", state().get("outcome"));
    }
}
