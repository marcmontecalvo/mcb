package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import org.junit.jupiter.api.Test;

/** Where the planner starts from, in the spots run logs showed the body standing without a plain floor. */
class StartNodeTest {
    private final MemoryWorld world = new MemoryWorld().fill(new Box(new Cell(-3, 63, -3), new Cell(5, 63, 5)), "minecraft:stone");

    private Node start(double x, double y, double z, Vitals vitals) {
        Pose pose = new Pose(x, y, z, 0f, 0f, true);
        return StartNode.of(pose, vitals, new RouteGeometry(TestFacts.of(world)));
    }

    private Node start(double x, double y, double z) {
        return start(x, y, z, Vitals.STILL);
    }

    @Test
    void centreOnFlatGround() {
        assertEquals(new Node(1, 64, 1), start(1.5, 64, 1.5));
    }

    @Test
    void onABottomSlabTheStartIsHalfABlockUp() {
        world.set(new Cell(1, 64, 1), "minecraft:oak_slab[type=bottom]");
        assertEquals(new Node(1, 64.5, 1), start(1.5, 64.5, 1.5));
    }

    @Test
    void stairEdgeWithTheCentreColumnOnTheStepStartsFromTheLowerCell() {
        // Feet on the low step of one stair (y 64.5) with the centre over the next column,
        // whose own stance is the lower stair's high half, half a block down.
        world.set(new Cell(1, 63, 1), "minecraft:birch_stairs[facing=north,half=bottom]");
        world.set(new Cell(1, 64, 0), "minecraft:birch_stairs[facing=north,half=bottom]");
        assertEquals(new Node(1, 64, 1), start(1.5, 64.5, 1.2));
    }

    @Test
    void sliverOfAStairOverADropStartsFromTheStairTop() {
        // The hitbox rests 0.12 on a roof stair's low step, the centre over open air.
        for (int x = -3; x <= 5; x++) {
            world.set(new Cell(x, 63, 0), "minecraft:air");
            world.set(new Cell(x, 62, 0), "minecraft:air");
        }
        world.set(new Cell(1, 64, 1), "minecraft:oak_stairs[facing=south,half=bottom]");
        assertEquals(new Node(1, 65, 1), start(1.5, 64.5, 0.82));
    }

    @Test
    void pondRimShoreColumnWinsOverTheWaterSurface() {
        // Centre over the pond, hitbox resting on the dirt rim: planning from the water put the
        // start inside the rim and every route was refused.
        for (int x = -3; x <= 5; x++) {
            world.set(new Cell(x, 63, 1), "minecraft:water");
            world.set(new Cell(x, 62, 1), "minecraft:water");
            world.set(new Cell(x, 61, 1), "minecraft:stone");
        }
        Vitals wet = new Vitals(0, 0, true, false, 300, 300, 20, com.vulpine.mcb.body.FallDamage.Body.HEALTHY);
        assertEquals(new Node(1, 64, 0), start(1.5, 64, 1.05, wet));
    }

    @Test
    void swimmingOverOpenWaterStartsInTheFeetCell() {
        for (int x = -3; x <= 5; x++) for (int z = -3; z <= 5; z++) {
            world.set(new Cell(x, 63, z), "minecraft:water");
            world.set(new Cell(x, 62, z), "minecraft:water");
            world.set(new Cell(x, 61, z), "minecraft:stone");
        }
        Vitals wet = new Vitals(0, 0, true, false, 300, 300, 20, com.vulpine.mcb.body.FallDamage.Body.HEALTHY);
        assertEquals(new Node(1, 63, 1), start(1.5, 63.4, 1.5, wet));
    }

    @Test
    void lilyPadHeightIsTheBodysOwnHeight() {
        world.set(new Cell(1, 63, 1), "minecraft:water").set(new Cell(1, 64, 1), "minecraft:lily_pad");
        assertEquals(new Node(1, 64.09375, 1), start(1.5, 64.09375, 1.5));
    }

    @Test
    void insideAScaffoldingColumnTheStartIsTheFeetCell() {
        world.set(new Cell(1, 64, 1), "minecraft:scaffolding").set(new Cell(1, 65, 1), "minecraft:scaffolding");
        assertEquals(new Node(1, 64, 1), start(1.5, 64.125, 1.5));
    }

    @Test
    void onALadderTheStartIsTheFeetCell() {
        world.set(new Cell(1, 64, 1), "minecraft:ladder[facing=north]").set(new Cell(1, 65, 1), "minecraft:ladder[facing=north]");
        assertEquals(new Node(1, 65, 1), start(1.5, 65.3, 1.5));
    }

    @Test
    void nothingToStandOnFallsBackToTheCentreColumn() {
        // The planner then reports the start as unreachable, which is the honest answer.
        world.set(new Cell(1, 63, 1), "minecraft:air");
        assertEquals(new Node(1, 64, 1), start(1.5, 64, 1.5));
    }

    @Test
    void tiesBetweenColumnsBreakByXThenZ() {
        // Body centred on a corner over a hole that is level with four supported columns' edges.
        for (int x = 0; x <= 1; x++) for (int z = 0; z <= 1; z++) world.set(new Cell(x, 63, z), "minecraft:air");
        world.set(new Cell(0, 63, 0), "minecraft:stone").set(new Cell(1, 63, 0), "minecraft:stone");
        // centre (1,1) is air; touched: (0,0) and (1,0) both at distance sqrt(0.5^2+... ) equal -> lowest x
        assertEquals(new Node(0, 64, 0), start(1.0, 64, 1.0));
    }
}
