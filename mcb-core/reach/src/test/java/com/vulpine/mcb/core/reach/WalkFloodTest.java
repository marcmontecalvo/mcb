package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The edit-free walk costs spots rank by (companion_body._walkable). */
class WalkFloodTest {
    private static final Cell HERE = new Cell(0, 64, 0);
    private static final String SCAFFOLD = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";

    private static MemoryWorld flat() {
        return new MemoryWorld().fill(new Box(new Cell(-12, 63, -12), new Cell(12, 63, 12)), "minecraft:stone");
    }

    private static Map<Cell, Integer> flood(MemoryWorld w, int drop) {
        return WalkFlood.costs(ReachFixtures.world(w), HERE, drop, WalkFlood.LIMIT);
    }

    @Test
    void levelStepsCostOneEach() {
        var costs = flood(flat(), 3);
        assertEquals(0, costs.get(HERE));
        assertEquals(1, costs.get(new Cell(1, 64, 0)));
        assertEquals(5, costs.get(new Cell(2, 64, 3)), "steps are four-way: 2 + 3");
    }

    @Test
    void aStepUpCostsTwo() {
        var costs = flood(flat().set(new Cell(1, 64, 0), "minecraft:stone"), 3);
        assertEquals(2, costs.get(new Cell(1, 65, 0)));
        assertNull(costs.get(new Cell(1, 64, 0)), "a stone block is not a cell to stand in");
    }

    @Test
    void aDropIsWalkedToTheFirstStandableCellUpToMaxDrop() {
        // a one-cell pit 2 deep beside the body: the first standable cell down the column is its floor
        var w = flat().set(new Cell(1, 63, 0), "minecraft:air").set(new Cell(1, 62, 0), "minecraft:stone");
        assertEquals(1, flood(w, 3).get(new Cell(1, 63, 0)));
        assertNull(flood(w, 0).get(new Cell(1, 63, 0)), "max_drop 0 never steps down");
    }

    @Test
    void aDropBeyondMaxDropIsNotTaken() {
        var w = flat();
        for (int y = 63; y >= 59; y--) w.set(new Cell(1, y, 0), "minecraft:air");
        w.set(new Cell(1, 58, 0), "minecraft:stone");
        assertNull(flood(w, 3).get(new Cell(1, 59, 0)));
        assertEquals(1, flood(w, 5).get(new Cell(1, 59, 0)));
    }

    @Test
    void aWoodenDoorInAWallIsWalkedThrough() {
        // the flood treats either half of a door as passable; _walkable steps up onto the upper half (2) and
        // down the far side (1). (Whether an iron door is standable is RouteGeometry's call, not the flood's.)
        var w = flat();
        for (int z = -12; z <= 12; z++) for (int y = 64; y <= 65; y++) w.set(new Cell(1, y, z), "minecraft:stone");
        w.set(new Cell(1, 64, 0), "minecraft:oak_door[facing=east,half=lower,hinge=left,open=false,powered=false]");
        w.set(new Cell(1, 65, 0), "minecraft:oak_door[facing=east,half=upper,hinge=left,open=false,powered=false]");
        assertEquals(3, flood(w, 3).get(new Cell(2, 64, 0)));
    }

    @Test
    void aFenceGateOverAFloorIsPassable() {
        var w = flat().set(new Cell(1, 64, 0), "minecraft:oak_fence_gate[facing=east,in_wall=false,open=false,powered=false]");
        assertEquals(1, flood(w, 3).get(new Cell(1, 64, 0)));
    }

    @Test
    void aGateOverAirIsNotPassable() {
        var w = flat().set(new Cell(1, 63, 0), "minecraft:air")
            .set(new Cell(1, 64, 0), "minecraft:oak_fence_gate[facing=east,in_wall=false,open=false,powered=false]");
        assertFalse(flood(w, 0).containsKey(new Cell(1, 64, 0)));
    }

    @Test
    void aClimbInsideScaffoldingCostsThreeAndTheDescentTwo() {
        var w = flat();
        for (int y = 64; y <= 67; y++) w.set(new Cell(0, y, 0), SCAFFOLD);
        var world = ReachFixtures.world(w);
        var up = WalkFlood.costs(world, new Cell(0, 64, 0), 3, WalkFlood.LIMIT);
        assertEquals(3, up.get(new Cell(0, 65, 0)));
        assertEquals(6, up.get(new Cell(0, 66, 0)));
        assertEquals(9, up.get(new Cell(0, 67, 0)));
        assertEquals(12, up.get(new Cell(0, 68, 0)), "the air over the top is a stance of its own");
        // max_drop 0: a side step would otherwise drop off the tower to the floor
        var down = WalkFlood.costs(world, new Cell(0, 68, 0), 0, WalkFlood.LIMIT);
        assertEquals(2, down.get(new Cell(0, 67, 0)));
        assertEquals(8, down.get(new Cell(0, 64, 0)));
    }

    @Test
    void theFloodStopsAtTheLimit() {
        var costs = WalkFlood.costs(ReachFixtures.world(flat()), HERE, 3, 50);
        assertTrue(costs.size() < 100, "bounded by the limit, give or take one expansion: " + costs.size());
    }

    @Test
    void anUnknownNeighbourIsNotWalkedInto() {
        var costs = flood(flat().unload(new Cell(1, 64, 0)).unload(new Cell(1, 63, 0)), 0);
        assertFalse(costs.containsKey(new Cell(1, 64, 0)));
    }

    @Test
    void theOriginIsAlwaysCostZeroEvenWhenNotStandable() {
        var costs = WalkFlood.costs(ReachFixtures.world(flat()), new Cell(0, 70, 0), 3, WalkFlood.LIMIT);
        assertEquals(0, costs.get(new Cell(0, 70, 0)));
    }

    @Test
    void theOrderOfTheResultDoesNotChangeBetweenRuns() {
        assertEquals(flood(flat(), 3).keySet().stream().toList(), flood(flat(), 3).keySet().stream().toList());
    }
}
