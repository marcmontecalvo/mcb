package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A bot sat for hours in a hole one block wide with a dirt path at its bottom (live base, January 1). */
class PathPitTest {
    private static final Cell PIT = new Cell(0, 62, 0);

    /** Flat ground with a hole two deep, and with {@code crawl} a space one block high all round its bottom. */
    private static Action walkOut(String floor, boolean crawl, Map<String, Integer> bag) {
        SimWorld w = new SimWorld();
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) for (int y = 58; y <= 63; y++) w.set(new Cell(x, y, z), "minecraft:dirt");
        for (Cell c : Set.of(PIT, PIT.offset(0, 1, 0))) w.set(c, BlockState.AIR);
        if (crawl) for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) w.set(new Cell(x, 62, z), BlockState.AIR);
        Simulation sim = new Simulation(w);
        SimBody body = sim.addBody("b", PIT, bag);
        if (floor.endsWith("_path")) {
            w.set(PIT.offset(0, -1, 0), floor);
            body.setPose(0.5, 61.9375, 0.5);
        }
        Action walk = body.goTo(Goal.standOn(Set.of(new Cell(8, 64, 0))), WalkRules.OPEN);
        for (int t = 0; t < 1500 && !walk.status().terminal(); t++) sim.step();
        return walk;
    }

    @Test
    void aBodyOnAPathDigsAndBuildsAsFromABlock() {
        for (boolean crawl : new boolean[] {false, true}) {
            for (Map<String, Integer> bag : Set.of(Map.of("minecraft:diamond_shovel", 1), Map.of("minecraft:dirt", 8), Map.of("minecraft:scaffolding", 8))) {
                for (String floor : Set.of("minecraft:dirt", "minecraft:dirt_path")) {
                    Action walk = walkOut(floor, crawl, bag);
                    assertEquals(Action.Status.DONE, walk.status(), floor + (crawl ? " over a crawl space " : " ") + bag + ": " + walk.detail());
                }
            }
        }
    }
}
