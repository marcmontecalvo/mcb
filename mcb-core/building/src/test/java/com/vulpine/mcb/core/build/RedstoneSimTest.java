package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A circuit goes in as the game places it, is set by hand, and gets its power last. */
class RedstoneSimTest {
    private static final String STONE = "minecraft:stone_bricks";
    private static final Cell CHEST = new Cell(-4, 65, -4);
    private static final Cell LEVER = new Cell(0, 66, 0), REPEATER = new Cell(1, 66, 0), COMPARATOR = new Cell(3, 66, 0), LAMP = new Cell(5, 66, 0);

    @Test
    void whatIsSetByHandIsSetAndTheLeverComesLast() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 6; x++) cells.put(new Cell(x, 65, 0), STONE);
        cells.put(LEVER, "minecraft:lever[face=floor,facing=north,powered=true]");
        cells.put(REPEATER, "minecraft:repeater[delay=4,facing=west,locked=false,powered=true]");
        cells.put(new Cell(2, 66, 0), "minecraft:redstone_wire[east=side,north=none,power=15,south=none,west=side]");
        cells.put(COMPARATOR, "minecraft:comparator[facing=west,mode=subtract,powered=true]");
        cells.put(new Cell(4, 66, 0), "minecraft:redstone_wire[east=side,north=none,power=15,south=none,west=side]");
        cells.put(LAMP, "minecraft:redstone_lamp[lit=true]");
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", Map.of(STONE, 16, "minecraft:lever", 1, "minecraft:repeater", 1, "minecraft:redstone", 2,
            "minecraft:comparator", 1, "minecraft:redstone_lamp", 1, "minecraft:scaffolding", 16));
        List<Cell> changed = new ArrayList<>();
        w.listen((c, was, now) -> { if (cells.containsKey(c)) changed.add(c); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("4", property(w, REPEATER, "delay"));
        assertEquals("subtract", property(w, COMPARATOR, "mode"));
        assertEquals("true", property(w, LEVER, "powered"));
        assertEquals(LEVER, changed.getLast());
    }

    private static String property(SimWorld w, Cell c, String name) {
        return com.vulpine.mcb.core.world.BlockState.property(w.state(c), name);
    }
}
