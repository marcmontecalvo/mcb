package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Something small set into the ground as it is, a portal's frame say, in a cave no walk leads out of: the body that dug
 * its way in builds it there and stays, as a player does. It is not shut in by what it builds.
 */
class SetInTest {
    private static final String OBSIDIAN = "minecraft:obsidian", COBBLE = "minecraft:cobblestone", ROCK = "minecraft:netherrack";

    /** A room of 13 by 13 and 7 high in the rock, and another cave under it. */
    private static SimWorld cave() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-16, 45, -16), new Cell(16, 80, 16)), ROCK);
        w.fill(Box.of(new Cell(-6, 65, -6), new Cell(6, 71, 6)), "minecraft:air");
        w.fill(Box.of(new Cell(-16, 55, -16), new Cell(16, 58, 16)), "minecraft:air");
        return w;
    }

    private static Map<Cell, String> frame() {
        Map<Cell, String> out = new LinkedHashMap<>();
        for (int x = 0; x < 2; x++) {
            out.put(new Cell(x, 64, 0), OBSIDIAN);
            out.put(new Cell(x, 68, 0), OBSIDIAN);
        }
        for (int y = 65; y <= 67; y++) {
            out.put(new Cell(-1, y, 0), OBSIDIAN);
            out.put(new Cell(2, y, 0), OBSIDIAN);
        }
        out.put(new Cell(-1, 68, 0), COBBLE);
        return out;
    }

    private static SimBuild build(BuildOptions options) {
        SimBuild b = new SimBuild(cave(), BuildRig.template(frame()), options, List.of());
        b.add("b0", new Cell(3, 65, 4), Map.of(OBSIDIAN, 20, COBBLE, 32, "minecraft:diamond_pickaxe", 1));
        return b.start();
    }

    @Test
    void aFrameIsFinishedInACaveWithoutAWayOut() {
        SimBuild b = build(new BuildOptions(0, null, Set.of(), Set.of()).settingIn());
        SimBody body = b.sim.bodies().getFirst();
        b.run(j -> {
            assertTrue(body.feet().y() >= 65 && Math.abs(body.feet().x()) <= 6 && Math.abs(body.feet().z()) <= 6, "it left for " + body.feet().text());
            return false;
        }, 4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        frame().forEach((c, s) -> assertEquals(s, b.sim.world().state(c), c.text()));
        assertTrue(b.job.board().scaffolds().isEmpty());
        assertEquals(31, body.inventory().count(COBBLE), "the pillars came back");
    }

    /** In solid rock, at the end of the tunnel a body has dug to it: all of it is dug out from there. */
    @Test
    void aFrameIsDugIntoTheRock() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-16, 45, -16), new Cell(16, 90, 16)), ROCK);
        w.fill(Box.of(new Cell(0, 65, 1), new Cell(0, 66, 12)), "minecraft:air");
        Map<Cell, String> template = frame();
        for (int y = 65; y <= 66; y++) for (int x = 0; x < 2; x++) for (int z : new int[] {-1, 1}) template.put(new Cell(x, y, z), "minecraft:air");
        for (int y = 65; y <= 67; y++) for (int x = 0; x < 2; x++) template.put(new Cell(x, y, 0), "minecraft:air");
        SimBuild b = new SimBuild(w, BuildRig.template(template), new BuildOptions(0, null, Set.of(), Set.of()).settingIn(), List.of());
        b.add("b0", new Cell(0, 65, 1), Map.of(OBSIDIAN, 20, COBBLE, 32, "minecraft:diamond_pickaxe", 1));
        b.start().run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        template.forEach((c, s) -> assertEquals(s, w.state(c), c.text()));
    }

    /** Out over nothing, on the eight blocks a body has laid at the end of its bridge: the frame's foot goes in between them. */
    @Test
    void aFrameIsBuiltOnAFloorOverNothing() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-20, 64, -1), new Cell(0, 64, -1)), COBBLE);
        w.fill(Box.of(new Cell(0, 64, -1), new Cell(1, 64, 1)), COBBLE);
        w.fill(Box.of(new Cell(-1, 64, 0), new Cell(2, 64, 0)), COBBLE);
        SimBuild b = new SimBuild(w, BuildRig.template(frame()), new BuildOptions(0, null, Set.of(), Set.of()).settingIn(), List.of());
        SimBody body = b.add("b0", new Cell(1, 65, 1), Map.of(OBSIDIAN, 20, COBBLE, 32, "minecraft:diamond_pickaxe", 1));
        b.start().run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        frame().forEach((c, s) -> assertEquals(s, w.state(c), c.text()));
        assertTrue(b.job.board().scaffolds().isEmpty());
        assertTrue(body.feet().y() >= 65, "it fell");
    }
}
