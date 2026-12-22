package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A creative body flies: any open cell with head room is somewhere it can hang, and it moves one cell in any of six ways. */
class FlyingReachTest {
    private static final Cell HERE = new Cell(0, 64, 0);
    private static final Cell HIGH = new Cell(3, 70, 2);

    private static MemoryWorld flat() {
        return new MemoryWorld().fill(new Box(new Cell(-12, 63, -12), new Cell(12, 63, 12)), "minecraft:stone");
    }

    @Test
    void anOpenCellInTheAirIsNotAStandOnFoot() {
        var world = ReachFixtures.world(flat());
        assertFalse(world.standable(HIGH));
        assertFalse(world.walkable(HIGH));
    }

    @Test
    void anOpenCellInTheAirIsStandableAndWalkableToAFlyer() {
        var world = ReachFixtures.world(flat()).flying();
        assertTrue(world.standable(HIGH));
        assertTrue(world.walkable(HIGH));
        assertEquals(HIGH.y(), world.floor(HIGH));
    }

    @Test
    void aSolidCellOrOneWithABlockOverItIsNoPlaceToHang() {
        var w = flat();
        w.set(new Cell(3, 70, 2), "minecraft:stone");
        w.set(new Cell(5, 71, 2), "minecraft:stone");
        var world = ReachFixtures.world(w).flying();
        assertFalse(world.standable(HIGH));
        assertFalse(world.standable(new Cell(5, 70, 2)), "no head room under a block");
    }

    @Test
    void aFlyingFloodClimbsStraightUpWithNothingToStandOn() {
        var flood = WalkFlood.from(ReachFixtures.world(flat()).flying(), HERE, SpotRequest.DEFAULT_DROP, WalkFlood.LIMIT);
        assertTrue(flood.cost(HIGH) > 0, "the high cell is reached");
        assertEquals(HIGH, flood.route(HIGH).get(flood.route(HIGH).size() - 1));
    }

    @Test
    void aWalkingFloodCannotReachTheSameCell() {
        var flood = WalkFlood.from(ReachFixtures.world(flat()), HERE, SpotRequest.DEFAULT_DROP, WalkFlood.LIMIT);
        assertEquals(-1, flood.cost(HIGH));
    }

    @Test
    void theFlyingModeSurvivesAVirtualOverlay() {
        var world = ReachFixtures.world(flat()).flying().with(Map.of(new Cell(9, 66, 9), "minecraft:stone"));
        assertTrue(world.standable(HIGH));
        assertFalse(world.standable(new Cell(9, 66, 9)));
    }
}
