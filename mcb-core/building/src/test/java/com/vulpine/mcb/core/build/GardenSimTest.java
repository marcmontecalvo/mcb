package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The garden live fixture (tests/test_garden_fixture.py) from the chests its own bill fills. */
class GardenSimTest {
    private static final Cell CHEST = new Cell(-4, 65, -4), TOOLS = new Cell(-4, 65, -6), ORIGIN = new Cell(0, 65, 0);

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void aCrewBuildsAllOfIt(int bodies) {
        Path file = Golden.dir().toAbsolutePath().getParent().getParent().resolve("tests/fixtures/schematics/garden.build.json");
        Template garden = Template.load(file, ORIGIN);
        Map<String, Integer> tools = Map.of("minecraft:scaffolding", 64, "minecraft:iron_hoe", 1, "minecraft:iron_shovel", 1, "minecraft:iron_pickaxe", 1);
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 60, -12), new Cell(28, 63, 24)), "minecraft:dirt");
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(28, 64, 24)), "minecraft:grass_block[snowy=false]");
        w.putContainer(CHEST, "minecraft:chest", garden.materials());
        w.putContainer(TOOLS, "minecraft:chest", tools);
        SimBuild b = new SimBuild(w, garden, BuildOptions.defaults(), List.of(CHEST, TOOLS));
        for (int i = 0; i < bodies; i++) b.add("b" + i, new Cell(-6 + i, 65, -2), Map.of());
        b.start();
        b.run(12_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(w.state(ORIGIN.offset(3, 3, 8)).startsWith("minecraft:oak_log"), "the oak grew");
        assertEquals("minecraft:nether_portal[axis=z]", w.state(ORIGIN.offset(1, 3, 2)));
        assertTrue(w.state(ORIGIN.offset(13, 3, 8)).startsWith("minecraft:kelp"), "kelp up to the surface");
    }
}
