package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.combat.DefensePolicy;
import com.vulpine.mcb.core.combat.MatchView;
import com.vulpine.mcb.core.combat.TeamBook;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobFactory;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Armor;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The attack job on a simulated body, against a simulated zombie that walks at it and strikes back. */
class AttackSimTest {
    private static final String STONE = "minecraft:stone";
    private static final int LIMIT = 1200;

    private final SimWorld world = new SimWorld().fill(Box.of(new Cell(-10, 60, -10), new Cell(40, 63, 10)), STONE);
    private final Simulation sim = new Simulation(world);
    private JobFactory attack;

    @BeforeEach
    void setUp() {
        AttackJob.Arenas none = new AttackJob.Arenas() {
            @Override public boolean known(String name) { return false; }
            @Override public String at(String bodyId) { return null; }
            @Override public MatchView match(String name) { return null; }
        };
        attack = AttackJob.factory(sim.players(), new TeamBook(System::currentTimeMillis), none,
            List::of, ItemFacts.vanilla(), id -> DefensePolicy.DEFAULT);
        sim.hub().register(AttackJob.KIND, attack);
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

    private static Entity still(String uuid, String type, double x, double y, double z) {
        return new Entity(uuid, type, x, y, z, 2, 2, null, false, false, Set.of(), null, Armor.NONE, Entity.HEALTH_UNKNOWN);
    }

    /** The job's context with these entities in sight besides the simulated ones, which know no crystal and no dragon. */
    private static JobContext with(JobContext inner, Entity... more) {
        return new JobContext() {
            @Override public String dimension() { return inner.dimension(); }
            @Override public WorldView world() { return inner.world(); }
            @Override public EntityView entities() {
                return (x, y, z, radius) -> {
                    List<Entity> out = new ArrayList<>(inner.entities().near(x, y, z, radius));
                    out.addAll(List.of(more));
                    return out;
                };
            }
            @Override public DropView drops() { return inner.drops(); }
            @Override public WorldScan scan() { return inner.scan(); }
            @Override public void watch(Box box, WorldChanges changes) { inner.watch(box, changes); }
            @Override public JobHub hub() { return inner.hub(); }
        };
    }

    /** The End's caged pillar as the game builds it: obsidian to 78, bedrock under the crystal, bars from 79 to 82. */
    private void cagedPillar(int px, int pz) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx * dx + dz * dz <= 5) world.fill(Box.of(new Cell(px + dx, 60, pz + dz), new Cell(px + dx, 78, pz + dz)), "minecraft:obsidian");
                for (int y = 79; y <= 82; y++) {
                    if (Math.abs(dx) == 2 || Math.abs(dz) == 2 || y == 82) world.set(new Cell(px + dx, y, pz + dz), "minecraft:iron_bars");
                }
            }
        }
        world.set(new Cell(px, 79, pz), "minecraft:bedrock");
    }

    @Test
    void theRealWalkBuildsUpToACagedCrystalOpensItAndComesDownAgain() {
        world.fill(Box.of(new Cell(-40, 60, -60), new Cell(80, 63, 40)), "minecraft:end_stone");
        cagedPillar(12, -40);
        SimBody bot = sim.addBody("bot", new Cell(0, 64, -20), Map.of("minecraft:bow", 1, "minecraft:arrow", 64,
            "minecraft:diamond_pickaxe", 1, "minecraft:cobblestone", 64));
        String kind = "caged_attack";
        sim.hub().register(kind, (request, context) -> attack.create(request, with(context,
            still("caged", "minecraft:end_crystal", 12.5, 80, -39.5), still("d1", "minecraft:ender_dragon", 100, 64, 100))));
        sim.hub().start(new JobRequest("j", kind, Map.of("target", Map.of("mob", "minecraft:ender_dragon"), "boss", true)),
            world, sim.bodies());
        Cell last = new Cell(12, 81, -38);
        double highest = 0;
        long opened = -1, tick = 0;
        for (; tick < 3000 && (opened < 0 || bot.pose().y() > 66); tick++) {
            sim.step();
            highest = Math.max(highest, bot.pose().y());
            if (opened < 0 && "minecraft:air".equals(world.state(last))) opened = tick;
        }
        String how = "tick " + tick + ", opened " + opened + ", highest " + highest + ", " + bot.pose() + ", " + state();
        assertTrue(opened >= 0, how);
        assertTrue(bot.pose().y() <= 66, how);
        assertTrue(bot.vitals().health() > 0, how);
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
