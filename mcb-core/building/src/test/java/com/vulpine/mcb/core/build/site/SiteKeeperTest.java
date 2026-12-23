package com.vulpine.mcb.core.build.site;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The plan kept by column against the plan of the same site made from nothing, over a site that changes at random. */
class SiteKeeperTest {
    private static final List<String> BLOCKS = List.of("minecraft:air", "minecraft:dirt", "minecraft:stone", "minecraft:water[level=0]",
        "minecraft:oak_log[axis=y]", "minecraft:chest[facing=north]", "minecraft:bedrock");

    @Test
    void itIsTheWholePlanAfterEveryChange() {
        Random random = new Random(7);
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        for (int y = 64; y < 68; y++) {
            for (int z = 0; z < 6; z++) for (int x = 0; x < 6; x++) cells.put(new Cell(x, y, z), x + z > 6 ? "minecraft:air" : "minecraft:stone");
        }
        Template template = Template.of("t", new Cell(0, 64, 0), new Cell(6, 4, 6), cells);
        Site site = Site.of(template);
        Map<Cell, String> blocks = new HashMap<>();
        Set<Cell> unloaded = new HashSet<>();
        WorldView world = c -> unloaded.contains(c) ? null : blocks.getOrDefault(c, c.y() < 64 ? "minecraft:dirt" : "minecraft:air");
        List<Cell> log = new ArrayList<>();
        SiteKeeper keeper = new SiteKeeper(site, template);
        Set<Cell> keep = new HashSet<>(), guarded = new HashSet<>();
        for (int round = 0; round < 400; round++) {
            for (int n = random.nextInt(3); n > 0; n--) {
                Cell c = cell(random);
                blocks.put(c, BLOCKS.get(random.nextInt(BLOCKS.size())));
                log.add(c);
            }
            if (round % 7 == 0 && !keep.remove(cell(random))) keep.add(cell(random));
            if (round % 11 == 0) { // nobody hears of a chunk that loads; one that unloads is told
                Cell c = cell(random);
                if (unloaded.isEmpty()) {
                    unloaded.add(c);
                    log.add(c);
                } else {
                    unloaded.clear();
                }
            }
            if (round % 50 == 49) {
                guarded.add(cell(random));
                keeper.forget();
            }
            boolean dropped = round % 60 == 59;
            SitePlan got = keeper.plan(world, guarded, keep, log.size(), (since, out) -> {
                if (dropped) return false;
                log.subList((int) since, log.size()).forEach(out);
                return true;
            });
            assertEquals(SitePlan.plan(site, template, world, guarded, null, keep), got, "round " + round);
        }
    }

    private static Cell cell(Random random) {
        return new Cell(random.nextInt(9) - 1, 60 + random.nextInt(9), random.nextInt(9) - 1);
    }
}
