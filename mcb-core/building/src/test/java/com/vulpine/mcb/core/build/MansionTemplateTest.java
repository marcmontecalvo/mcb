package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The large mansion estate (tests/fixtures/schematics/mansion-large.build.json), converted as its litematic is: a
 * 169 x 40 x 142 box, 81,985 blocks, water kept. A build job takes it whole.
 */
class MansionTemplateTest {
    private static Template mansion() {
        return Template.load(Golden.dir().toAbsolutePath().getParent().getParent()
            .resolve("tests/fixtures/schematics/mansion-large.build.json"), new Cell(0, 63, 0), 0, false);
    }

    @Test
    void theMansionLoadsWholeWithItsWater() {
        Map<Cell, String> cells = mansion().cells();
        assertEquals(169 * 40 * 142, cells.size());
        assertEquals(81_985, cells.values().stream().filter(s -> !BlockState.isAir(s)).count());
        assertEquals(499, cells.values().stream().filter("minecraft:water[level=0]"::equals).count());
    }

    @Test
    void aBuildJobTakesEveryBlockOfIt() {
        SimWorld w = new SimWorld();
        w.rest(c -> c.y() < 62 ? "minecraft:dirt" : c.y() == 62 ? "minecraft:grass_block[snowy=false]" : BlockState.AIR);
        Cell chest = new Cell(-6, 63, -6);
        w.putContainer(chest, "minecraft:chest", Map.of("minecraft:sandstone", 64));
        SimBuild b = new SimBuild(w, mansion(), BuildOptions.defaults(), List.of(chest));
        b.add("b0", new Cell(-4, 63, -4), Map.of());
        b.start();
        assertEquals(JobStatus.RUNNING, b.job.status());
        assertEquals(81_985, b.job.snapshot().get("total"));
    }
}
