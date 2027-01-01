package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Where the planner starts from, in the spots run logs showed the body standing without a plain floor. */
class StartNodeTest {
    private final MemoryWorld world = new MemoryWorld().fill(new Box(new Cell(-3, 63, -3), new Cell(5, 63, 5)), "minecraft:stone");

    private Node start(double x, double y, double z, Condition body) {
        Pose pose = new Pose(x, y, z, 0f, 0f, true);
        return StartNode.of(pose, body,new RouteGeometry(TestFacts.of(world)));
    }

    private Node start(double x, double y, double z) {
        return start(x, y, z, Condition.STILL);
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

    /** On the low step of the stairs at the corner, under a cornice, with its middle over nothing: two bots stood there for good (giant base, December 31). */
    @Test
    void onALowStepBesideTheMiddleTheStartIsTheFloorHalfABlockDown() {
        for (int y = 62; y <= 63; y++) world.set(new Cell(1, y, 1), "minecraft:air");
        world.set(new Cell(2, 64, 2), "minecraft:birch_stairs[facing=south,half=bottom]");
        world.set(new Cell(2, 66, 2), "minecraft:birch_stairs[facing=south,half=top]");
        assertEquals(new Node(2, 64, 1), start(1.92, 64.5, 1.77));
    }

    /** On the edge of a lantern in a corner, between a pane and a flower pot: a bot stood there for an hour (live tower, January 1). */
    @Test
    void onALanternTheStartIsTheFloorBesideIt() {
        for (int x = 0; x <= 3; x++) for (int y = 64; y <= 65; y++) world.set(new Cell(x, y, 0), "minecraft:stone");
        world.set(new Cell(1, 64, 1), "minecraft:soul_lantern[hanging=false,waterlogged=false]");
        world.set(new Cell(2, 64, 1), "minecraft:potted_poppy");
        assertEquals(new Node(1, 64, 2), start(1.925, 64.4375, 1.5638));
    }

    /** In a cubicle on a seat with an open trapdoor for its back, by a hair beside the middle of two columns. */
    @Test
    void onASeatWithATrapdoorBehindItTheStartIsTheSeat() {
        for (int y = 64; y <= 66; y++) {
            for (int x = -1; x <= 2; x++) world.set(new Cell(x, y, 0), "minecraft:stone");
            world.set(new Cell(2, y, 1), "minecraft:stone");
        }
        for (int z = 1; z <= 2; z++) world.set(new Cell(0, 63, z), "minecraft:air").set(new Cell(0, 62, z), "minecraft:stone");
        world.set(new Cell(1, 63, 1), "minecraft:quartz_stairs[facing=north,half=top,shape=straight,waterlogged=false]");
        world.set(new Cell(1, 64, 1), "minecraft:pale_oak_trapdoor[facing=south,half=bottom,open=true,powered=false,waterlogged=false]");
        assertEquals(new Node(1, 64, 1), start(1.0172, 64, 1.4645));
    }

    /** On its rim, at the very edge, with the bowl under the centre: every plan from there was "boxed in". */
    @Test
    void onTheRimOfAHopperTheStartIsItsBowl() {
        world.set(new Cell(1, 64, 1), "minecraft:hopper[enabled=true,facing=down]");
        assertEquals(new Node(1, 64 + 11 / 16.0, 1), start(1.61, 65, 1.5));
    }

    /** Giant base, December 31: a bot stood on the rim with its middle over the gap where the next hopper was still missing. */
    @Test
    void onTheRimOfAHopperBesideAGapTheStartIsTheBowlBeside() {
        world.set(new Cell(1, 64, 1), "minecraft:hopper[enabled=true,facing=east]");
        for (int y = 62; y <= 64; y++) world.set(new Cell(1, y, 2), "minecraft:air");
        assertEquals(new Node(1, 64 + 11 / 16.0, 1), start(1.51, 65, 2.13));
    }

    /** Live tower, December 30: 0.02 of a bot rested on a slab that carries a wall's post, the rest of it over the floor beside. */
    @Test
    void onTheEdgeOfASlabWithAPostOnItTheStartIsTheFloorBeside() {
        world.set(new Cell(0, 64, 1), "minecraft:dark_oak_slab[type=top]");
        world.set(new Cell(0, 65, 1), "minecraft:diorite_wall[east=none,north=none,south=none,up=true,waterlogged=false,west=low]");
        assertEquals(new Node(1, 64, 1), start(1.28, 65, 1.69));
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
        assertEquals(new Node(1, 64, 0), start(1.5, 64, 1.05, FakeBody.WET));
    }

    @Test
    void swimmingOverOpenWaterStartsInTheFeetCell() {
        for (int x = -3; x <= 5; x++) for (int z = -3; z <= 5; z++) {
            world.set(new Cell(x, 63, z), "minecraft:water");
            world.set(new Cell(x, 62, z), "minecraft:water");
            world.set(new Cell(x, 61, z), "minecraft:stone");
        }
        assertEquals(new Node(1, 63, 1), start(1.5, 63.4, 1.5, FakeBody.WET));
    }

    @Test
    void withTheHeadUnderWaterOnTheBedTheStartIsTheFeetCellOnTheBed() {
        // Two blocks of water over a stone bed: the feet stand on the bed, the head is under the surface.
        for (int x = -3; x <= 5; x++) for (int z = -3; z <= 5; z++) {
            world.set(new Cell(x, 64, z), "minecraft:water");
            world.set(new Cell(x, 65, z), "minecraft:water");
        }
        assertEquals(new Node(1, 64, 1), start(1.5, 64, 1.5, FakeBody.WET));
    }

    @Test
    void onAPlainLedgeEdgeTheStartIsTheLedgeColumnNotTheDropUnderTheCentre() {
        // The centre is over the drop, the hitbox rests 0.2 on the ledge: the ledge column is the stance.
        for (int z = -3; z <= 5; z++) for (int x = 2; x <= 5; x++) world.set(new Cell(x, 63, z), "minecraft:air");
        assertEquals(new Node(1, 64, 1), start(2.1, 64, 1.5));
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

    /** A scaffold with its bottom plate (2/16 up) and air under it. */
    private static final String HANGING = "minecraft:scaffolding[bottom=true,distance=1,waterlogged=false]";

    private void hangAt(int x, int y, int z) {
        world.set(new Cell(x, y, z), HANGING).set(new Cell(x, y - 1, z), "minecraft:air");
    }

    @Test
    void onAHangingPlateBesideTheCentreColumnTheStartIsThePlatesColumn() {
        // The bench pose (-16.4999, 70.125, 69.106): centre over a floor 1/8 below the feet, the hitbox
        // 0.194 into a hanging scaffold's column. Planning from the centre at 70.125 was refused, 0 expanded.
        hangAt(1, 64, 0);
        assertEquals(new Node(1, 64, 0), start(1.5001, 64.125, 1.106));
    }

    @Test
    void onAHangingPlateInTheOwnColumnTheStartIsThatColumn() {
        hangAt(1, 64, 1);
        assertEquals(new Node(1, 64, 1), start(1.5, 64.125, 1.5));
    }

    @Test
    void touchingTwoHangingPlatesTheNearestColumnWins() {
        hangAt(1, 64, 0);
        hangAt(0, 64, 1);
        // Hitbox x 0.8..1.4, z 0.95..1.55: column (0,1) is 0.65 from the feet, column (1,0) 0.85.
        assertEquals(new Node(0, 64, 1), start(1.1, 64.125, 1.25));
    }

    @Test
    void nearAHangingScaffoldWithoutTouchingItsColumnTheStartIsAsBefore() {
        hangAt(1, 64, 0);
        assertEquals(new Node(1, 64.125, 1), start(1.5, 64.125, 1.4));
    }

    @Test
    void aScaffoldStandingOnTheGroundHasNoPlateToStartFrom() {
        world.set(new Cell(1, 64, 0), "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]");
        assertEquals(new Node(1, 64.125, 1), start(1.5, 64.125, 1.106));
    }

    @Test
    void aGroundedScaffoldWithASolidHeadCellHasNoPlateToStartFrom() {
        world.set(new Cell(1, 64, 0), "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]")
            .set(new Cell(1, 65, 0), "minecraft:stone");
        assertEquals(new Node(1, 64.125, 1), start(1.5, 64.125, 1.106));
    }

    @Test
    void aHangingScaffoldWithASolidHeadCellStillStartsFromItsPlate() {
        hangAt(1, 64, 0);
        world.set(new Cell(1, 65, 0), "minecraft:stone");
        assertEquals(new Node(1, 64, 0), start(1.5001, 64.125, 1.106));
    }

    @Test
    void aBodyOnAHangingPlateGetsAPlanAndNotUnreachable() {
        NavRig rig = NavRig.scripted().floor(-4, 10, -4, 4, 64);
        rig.block(0, 64, -1, HANGING).block(0, 63, -1, "minecraft:air");
        rig.body.at(0.5001, 64.125, 0.106);
        GoToAction walk = rig.goTo(NavRig.standOn(6, 64, 0));
        for (int i = 0; i < 5 && rig.count("plan_finished") == 0; i++) rig.tick();
        var finished = rig.named("plan_finished");
        assertFalse(finished.isEmpty(), "no plan finished: " + walk.detail());
        assertNotEquals("unreachable", finished.get(0).fields().get("status"), finished.toString());
        assertTrue((int) finished.get(0).fields().get("expanded") > 0, finished.toString());
    }

    /** Between a low wall and a chain hung as a railing there is just room for a body, in the middle of no column: two bots stood there for minutes (live tower, December 31). */
    @Test
    void betweenAWallAndAChainTheBodyHopsOntoTheChainAndIsOut() {
        for (int z = 0; z <= 2; z++) {
            world.set(new Cell(0, 64, z), "minecraft:cobblestone_wall[east=none,north=low,south=low,up=false,waterlogged=false,west=none]");
            world.set(new Cell(1, 64, z), "minecraft:iron_chain[axis=z,waterlogged=false]");
        }
        assertEquals(new Node(1, 64 + 19.0 / 32, 1), start(0.9875, 64, 1.5));
    }

    /** The rim of a bath: the stairs hold water, and a body on top of them stands dry. One bot found no way off them for half an hour (live tower, December 31). */
    @Test
    void fromTheTopOfAWateredStairAPlanIsFound() {
        for (String shape : List.of("straight", "inner_right", "inner_left")) {
            NavRig rig = NavRig.scripted().floor(-4, 10, -8, 8, 64);
            for (int x = 0; x <= 1; x++) for (int z = -3; z <= 0; z++) rig.block(x, 64, z, "minecraft:smooth_quartz_stairs[facing=south,half=bottom,shape=" + shape + ",waterlogged=true]");
            rig.body.at(0.49998, 65, 0.50025);
            GoToAction walk = rig.goTo(NavRig.standOn(0, 64, 1));
            for (int i = 0; i < 5 && rig.count("plan_finished") == 0; i++) rig.tick();
            var finished = rig.named("plan_finished");
            assertFalse(finished.isEmpty(), "no plan finished: " + walk.detail());
            assertEquals("reached", finished.get(0).fields().get("status"), shape + " " + finished);
        }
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
