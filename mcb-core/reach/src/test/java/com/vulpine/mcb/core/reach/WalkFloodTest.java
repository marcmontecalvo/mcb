package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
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
        return walk(w, HERE, drop, WalkFlood.LIMIT).costs();
    }

    private static WalkFlood walk(MemoryWorld w, Cell from, int drop, int limit) {
        return WalkFlood.from(ReachFixtures.world(w), from, drop, limit);
    }

    @Test
    void theDropABodySurvivesGoesByItsHealthAndIsNeverLessThanTheOneAWalkTakes() {
        assertEquals(SpotRequest.DEFAULT_DROP, WalkFlood.survivableDrop(FallDamage.HEALTH_FLOOR));
        int whole = WalkFlood.survivableDrop(20);
        assertTrue(whole > SpotRequest.DEFAULT_DROP, "a whole body takes a deeper fall: " + whole);
        assertTrue(WalkFlood.survivableDrop(12) < whole, "a hurt one less of it");
        assertTrue(whole <= RoutePlanner.LANDING_MAX);
    }

    private static final String SLAB = "minecraft:oak_slab[type=bottom,waterlogged=false]";

    /**
     * A ridge of full blocks with bottom slabs all round it a block down, and the ground two under those: a body on
     * a house roof (run 20261218T031832897825Z, where the flood found no way off the ridge and the body raised a
     * scaffold wall along it). A player walks down the slabs; the feet are in the slab's own cell.
     */
    @Test
    void aBodyWalksOffARidgeDownTheSlabsBesideIt() {
        var w = flat();
        for (int x = -4; x <= 4; x++) {
            for (int z = -2; z <= 2; z++) {
                boolean ridge = Math.abs(x) <= 3 && z == 0;
                w.set(new Cell(x, 65, z), "minecraft:stone"); // the roof under it all
                if (ridge) w.set(new Cell(x, 66, z), "minecraft:stone");
                else if (Math.abs(x) <= 4 && Math.abs(z) <= 1) w.set(new Cell(x, 66, z), SLAB);
            }
        }
        Cell feet = new Cell(0, 67, 0);
        var walk = walk(w, feet, 3, WalkFlood.LIMIT);
        assertTrue(walk.cost(new Cell(0, 66, 1)) > 0, "onto the slab beside the ridge");
        assertTrue(walk.cost(new Cell(1, 66, 1)) > 0, "along the slabs");
        assertTrue(walk.cost(new Cell(0, 64, 4)) > 0, "down off the roof to the ground");
        var back = walk(w, new Cell(0, 66, 1), 3, WalkFlood.LIMIT);
        assertTrue(back.cost(feet) > 0, "and back up onto the ridge");
    }

    /**
     * A hopper's floor is 11/16 up and its rim a whole block. From one bowl the next hopper up was a step of one block to the crew and 1.3 to the
     * navigator: a bot that had set hoppers and chests round itself was held to be free, and tried 370 walks (the dome in the simulator, December 31).
     */
    @Test
    void fromTheBowlOfAHopperTheRimOfTheNextOneUpIsTooHigh() {
        String hopper = "minecraft:hopper[enabled=true,facing=down]";
        var w = flat();
        for (int x = -1; x <= 4; x++) for (int y = 64; y <= 68; y++) for (int z = -1; z <= 1; z += 2) w.set(new Cell(x, y, z), "minecraft:stone");
        w.set(new Cell(1, 64, 0), hopper).set(new Cell(2, 64, 0), hopper).set(new Cell(2, 65, 0), hopper);
        assertTrue(walk(w, HERE, 3, WalkFlood.LIMIT).cost(new Cell(1, 64, 0)) > 0, "into the first");
        assertFalse(flood(w, 3).containsKey(new Cell(2, 65, 0)), "not from it into the next");
        w.set(new Cell(2, 65, 0), "minecraft:air");
        assertTrue(flood(w, 3).containsKey(new Cell(3, 64, 0)), "over both, side by side, and down again");
    }

    /**
     * The half block up onto a slab takes that much more room over the head where the body comes from. Under a ceiling two high one stood in the
     * dome for good: to the crew it was free to leave (simulator, December 31).
     */
    @Test
    void aHalfStepNeedsItsRoomOverWhereItIsMadeFrom() {
        var w = flat();
        for (int y = 64; y <= 65; y++) for (int[] c : new int[][] {{-1, 0}, {0, 1}, {0, -1}}) w.set(new Cell(c[0], y, c[1]), "minecraft:stone");
        w.set(new Cell(1, 64, 0), SLAB);
        assertTrue(walk(w, HERE, 3, WalkFlood.LIMIT).cost(new Cell(1, 64, 0)) > 0, "under the open sky");
        w.set(new Cell(0, 66, 0), "minecraft:stone");
        assertEquals(-1, walk(w, HERE, 3, WalkFlood.LIMIT).cost(new Cell(1, 64, 0)));
    }

    /** Two bots of the giant base stood on slabs, a ceiling two and a half over the floor beside: nobody walks off there, and to the crew they were free (live, December 31). */
    @Test
    void aHalfStepDownNeedsItsRoomOverWhereItGoes() {
        for (int down = 0; down <= 1; down++) {
            var w = flat();
            for (int y = 64; y <= 65; y++) for (int[] c : new int[][] {{-1, 0}, {0, 1}, {0, -1}}) w.set(new Cell(c[0], y, c[1]), "minecraft:stone");
            w.set(HERE, SLAB);
            if (down == 1) w.set(new Cell(1, 63, 0), "minecraft:air");
            Cell beside = new Cell(1, 64 - down, 0);
            if (down == 1) w.set(new Cell(1, 62, 0), "minecraft:stone");
            assertTrue(walk(w, HERE, 3, WalkFlood.LIMIT).cost(beside) > 0, "under the open sky");
            w.set(new Cell(1, 66, 0), "minecraft:stone");
            assertEquals(-1, walk(w, HERE, 3, WalkFlood.LIMIT).cost(beside), "down " + down);
        }
    }

    /**
     * An open trapdoor stands upright at one side of its cell, a sofa's armrest say: nobody walks through it, though there is room in the cell on
     * either side. Four of the tower's ten bots stood in such a sofa, free to leave to the crew (live, December 31).
     */
    @Test
    void anOpenTrapdoorIsAWallAtTheSideItStandsOn() {
        String open = "minecraft:dark_oak_trapdoor[facing=%s,half=bottom,open=true,powered=false,waterlogged=false]";
        for (int y = 0; y <= 1; y++) {
            var w = flat();
            for (int h = 64; h <= 65; h++) for (int[] c : new int[][] {{-1, 0}, {0, 1}, {0, -1}}) w.set(new Cell(c[0], h, c[1]), "minecraft:stone");
            Cell beside = new Cell(1, 64, 0);
            w.set(beside.offset(0, y, 0), open.formatted("east"));
            assertEquals(-1, walk(w, HERE, 3, WalkFlood.LIMIT).cost(beside), "at the near side, height " + y);
            w.set(beside.offset(0, y, 0), open.formatted("north"));
            assertTrue(walk(w, HERE, 3, WalkFlood.LIMIT).cost(beside) > 0, "along the way, height " + y);
            w.set(beside.offset(0, y, 0), "minecraft:air");
            w.set(HERE.offset(0, y, 0), open.formatted("west"));
            assertEquals(-1, walk(w, HERE, 3, WalkFlood.LIMIT).cost(beside), "at the far side of its own cell, height " + y);
        }
    }

    /** A gate that only things float through, glass right over it: a bot stood in the channel behind for good (giant base, December 31). */
    @Test
    void aGateUnderALowCeilingLetsNobodyThrough() {
        String gate = "minecraft:spruce_fence_gate[facing=west,in_wall=false,open=true,powered=false]";
        Cell beside = new Cell(1, 64, 0);
        var w = flat();
        for (int h = 64; h <= 65; h++) for (int[] c : new int[][] {{-1, 0}, {0, 1}, {0, -1}}) w.set(new Cell(c[0], h, c[1]), "minecraft:stone");
        w.set(beside, gate);
        assertTrue(walk(w, HERE, 3, WalkFlood.LIMIT).cost(beside) > 0, "under the open sky");
        w.set(beside.offset(0, 1, 0), gate.replace("true", "false"));
        assertTrue(walk(w, HERE, 3, WalkFlood.LIMIT).cost(beside) > 0, "two gates, one over the other");
        w.set(beside.offset(0, 1, 0), "minecraft:white_stained_glass");
        assertEquals(-1, walk(w, HERE, 3, WalkFlood.LIMIT).cost(beside));
    }

    /** A bot of the tower stood in a cauldron with scaffolding over the floor beside: over the rim there was no room for it (live, December 31). */
    @Test
    void outOfABowlTheWayGoesOverItsRim() {
        Cell beside = new Cell(1, 64, 0);
        var w = flat();
        for (int h = 64; h <= 65; h++) for (int[] c : new int[][] {{-1, 0}, {0, 1}, {0, -1}}) w.set(new Cell(c[0], h, c[1]), "minecraft:stone");
        w.set(HERE, "minecraft:cauldron");
        assertTrue(walk(w, HERE, 3, WalkFlood.LIMIT).cost(beside) > 0, "under the open sky");
        w.set(beside.offset(0, 2, 0), "minecraft:stone");
        assertEquals(-1, walk(w, HERE, 3, WalkFlood.LIMIT).cost(beside));
    }

    @Test
    void aStepUpRisesABlockAtMost() {
        var w = flat();
        w.set(new Cell(0, 64, 1), "minecraft:stone").set(new Cell(0, 65, 1), SLAB); // a slab on a block: 1.5 up
        w.set(new Cell(3, 64, 0), SLAB).set(new Cell(3, 64, 1), "minecraft:stone").set(new Cell(3, 65, 1), SLAB);
        var walk = walk(w, HERE, 3, WalkFlood.LIMIT);
        assertEquals(-1, walk.cost(new Cell(0, 65, 1)), "a jump does not lift the feet a block and a half");
        assertTrue(walk.cost(new Cell(3, 65, 1)) > 0, "from a slab beside it the same slab is a block up");
    }

    @Test
    void aSlabWithNoHeadRoomOverItIsNoStance() {
        var w = flat();
        w.set(new Cell(0, 64, 1), SLAB).set(new Cell(0, 66, 1), "minecraft:stone");
        var walk = walk(w, HERE, 3, WalkFlood.LIMIT);
        assertEquals(-1, walk.cost(new Cell(0, 64, 1)), "a body on it would put its head in the block 1.5 up");
    }

    @Test
    void theRouteIsTheWalkTheCostWasMadeOf() {
        var w = flat();
        for (int z = -12; z <= 1; z++) for (int y = 64; y <= 66; y++) w.set(new Cell(1, y, z), "minecraft:stone");
        var walk = walk(w, HERE, 3, WalkFlood.LIMIT);
        assertEquals(List.of(HERE, new Cell(0, 64, 1), new Cell(0, 64, 2), new Cell(1, 64, 2), new Cell(2, 64, 2)),
            walk.route(new Cell(2, 64, 2)));
        assertEquals(4, walk.cost(new Cell(2, 64, 2)));
        assertEquals(List.of(HERE), walk.route(HERE));
        assertEquals(HERE, walk.from());
    }

    @Test
    void aCellNotWalkedToHasNoRoute() {
        var walk = walk(flat(), HERE, 3, WalkFlood.LIMIT);
        assertNull(walk.route(new Cell(0, 80, 0)));
        assertEquals(-1, walk.cost(new Cell(0, 80, 0)));
    }

    @Test
    void whereAColumnTiesWithASidewaysWayTheRouteTakesTheColumn() {
        // two towers side by side: the top of one is reached at the same cost up its own column or up the other's
        var w = flat();
        for (int y = 64; y <= 66; y++) w.set(new Cell(0, y, 0), SCAFFOLD).set(new Cell(1, y, 0), SCAFFOLD);
        var walk = walk(w, HERE, 3, WalkFlood.LIMIT);
        Cell top = new Cell(1, 66, 0);
        for (Cell c : walk.route(top).subList(2, walk.route(top).size())) assertEquals(1, c.x(), walk.route(top).toString());
    }

    @Test
    void aFloodSaysWhetherItSawEverything() {
        var island = new MemoryWorld().fill(new Box(new Cell(-12, 60, -12), new Cell(12, 70, 12)), "minecraft:air")
            .fill(new Box(new Cell(-2, 63, -2), new Cell(2, 63, 2)), "minecraft:stone");
        assertFalse(walk(island, HERE, 3, WalkFlood.LIMIT).limited(), "25 cells and no more");
        assertFalse(walk(island, HERE, 3, 26).limited());
        assertTrue(walk(island, HERE, 3, 25).limited(), "stopped with cells it had not walked on from");
        assertTrue(walk(flat(), HERE, 3, 50).limited());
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
        // _walkable stepped up onto the upper half (2) and down the far side (1); a body opens the door.
        var w = flat();
        for (int z = -12; z <= 12; z++) for (int y = 64; y <= 65; y++) w.set(new Cell(1, y, z), "minecraft:stone");
        w.set(new Cell(1, 64, 0), "minecraft:oak_door[facing=east,half=lower,hinge=left,open=false,powered=false]");
        w.set(new Cell(1, 65, 0), "minecraft:oak_door[facing=east,half=upper,hinge=left,open=false,powered=false]");
        assertEquals(2, flood(w, 3).get(new Cell(2, 64, 0)));
    }

    /**
     * Its shut panel is thin enough to stand beside, so the geometry offers the cell: a walk that took it would go
     * through the panel, which only a redstone signal moves.
     */
    @Test
    void aShutIronDoorInAWallIsNotWalkedThrough() {
        for (String facing : new String[] {"east", "west"}) {
            var w = flat();
            for (int z = -12; z <= 12; z++) for (int y = 64; y <= 67; y++) w.set(new Cell(1, y, z), "minecraft:stone");
            String door = "minecraft:iron_door[facing=" + facing + ",half=HALF,hinge=left,open=OPEN,powered=false]";
            w.set(new Cell(1, 64, 0), door.replace("HALF", "lower").replace("OPEN", "false"));
            w.set(new Cell(1, 65, 0), door.replace("HALF", "upper").replace("OPEN", "false"));
            assertFalse(flood(w, 3).containsKey(new Cell(1, 64, 0)), facing);
            assertFalse(flood(w, 3).containsKey(new Cell(2, 64, 0)), facing);
            w.set(new Cell(1, 64, 0), door.replace("HALF", "lower").replace("OPEN", "true"));
            w.set(new Cell(1, 65, 0), door.replace("HALF", "upper").replace("OPEN", "true"));
            assertEquals(2, flood(w, 3).get(new Cell(2, 64, 0)), "an open one is walked through, " + facing);
            w.set(new Cell(1, 64, 0), door.replace("HALF", "lower").replace("OPEN", "false"));
            w.set(new Cell(1, 65, 0), door.replace("HALF", "upper").replace("OPEN", "false"));
            w.set(new Cell(0, 65, 1), "minecraft:stone_button[face=wall,facing=west,powered=false]");
            assertEquals(2, flood(w, 3).get(new Cell(2, 64, 0)), "and so is one with a button, " + facing);
        }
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
        var up = walk(w, new Cell(0, 64, 0), 3, WalkFlood.LIMIT).costs();
        assertEquals(3, up.get(new Cell(0, 65, 0)));
        assertEquals(6, up.get(new Cell(0, 66, 0)));
        assertEquals(9, up.get(new Cell(0, 67, 0)));
        assertEquals(12, up.get(new Cell(0, 68, 0)), "the air over the top is a stance of its own");
        // max_drop 0: a side step would otherwise drop off the tower to the floor
        var down = walk(w, new Cell(0, 68, 0), 0, WalkFlood.LIMIT).costs();
        assertEquals(2, down.get(new Cell(0, 67, 0)));
        assertEquals(8, down.get(new Cell(0, 64, 0)));
    }

    @Test
    void theFloodStopsAtTheLimit() {
        var costs = walk(flat(), HERE, 3, 50).costs();
        assertTrue(costs.size() < 100, "bounded by the limit, give or take one expansion: " + costs.size());
    }

    @Test
    void anUnknownNeighbourIsNotWalkedInto() {
        var costs = flood(flat().unload(new Cell(1, 64, 0)).unload(new Cell(1, 63, 0)), 0);
        assertFalse(costs.containsKey(new Cell(1, 64, 0)));
    }

    @Test
    void theOriginIsAlwaysCostZeroEvenWhenNotStandable() {
        var costs = walk(flat(), new Cell(0, 70, 0), 3, WalkFlood.LIMIT).costs();
        assertEquals(0, costs.get(new Cell(0, 70, 0)));
    }

    @Test
    void theOrderOfTheResultDoesNotChangeBetweenRuns() {
        assertEquals(flood(flat(), 3).keySet().stream().toList(), flood(flat(), 3).keySet().stream().toList());
    }

    /** A body steps off its floor beside the wall: a beam at its knees or its head is in the way of the drop under it. */
    @Test
    void aDropGoesThroughNoBlock() {
        for (int beam : new int[] {66, 67}) {
            var w = flat();
            w.fill(new Box(new Cell(0, 64, 0), new Cell(0, 65, 0)), "minecraft:stone");
            Cell top = new Cell(0, 66, 0), under = new Cell(1, 64, 0);
            assertEquals(1, walk(w, top, 3, WalkFlood.LIMIT).cost(under));
            for (int[] d : WalkFlood.STEPS) for (int y = beam; y <= 67; y++) w.set(new Cell(d[0], y, d[1]), "minecraft:stone");
            assertFalse(walk(w, top, 3, WalkFlood.LIMIT).costs().containsKey(under), "beam at " + beam);
            assertEquals(-1, WalkBack.meet(ReachFixtures.world(w), walk(w, top, 3, WalkFlood.LIMIT), List.of(under), 3, WalkFlood.LIMIT).cost());
        }
    }

    /** ScaffoldingBlock: the plate under a hanging block holds a sneaking body too; a column is sunk through. */
    @Test
    void aBodyDoesNotSinkOutOfTheBottomOfAHangingScaffold() {
        var w = new MemoryWorld().fill(new Box(new Cell(-3, 63, -3), new Cell(3, 63, 3)), "minecraft:stone")
            .fill(new Box(new Cell(-3, 64, -3), new Cell(3, 70, 3)), "minecraft:air");
        Cell hanging = new Cell(0, 66, 0), below = new Cell(0, 65, 0);
        w.set(hanging, "minecraft:scaffolding[bottom=true,distance=1,waterlogged=false]");
        for (int[] d : WalkFlood.STEPS) for (int y = 66; y <= 70; y++) w.set(new Cell(d[0], y, d[1]), "minecraft:stone");
        assertEquals(List.of(hanging, hanging.offset(0, 1, 0)), List.copyOf(walk(w, hanging, 3, WalkFlood.LIMIT).costs().keySet()));
        w.set(below, SCAFFOLD).set(new Cell(0, 64, 0), SCAFFOLD);
        assertTrue(walk(w, hanging, 3, WalkFlood.LIMIT).costs().containsKey(new Cell(1, 64, 0)));
    }

    /** The head goes up with the feet on a jump: a stair's upper half over the take-off stops it. */
    @Test
    void aStepUpNeedsHeadRoomForTheJump() {
        // a pit one deep: the only way out of it is a step up
        var w = new MemoryWorld().fill(new Box(new Cell(-12, 60, -12), new Cell(12, 64, 12)), "minecraft:stone")
            .fill(new Box(new Cell(-12, 65, -12), new Cell(12, 70, 12)), "minecraft:air").set(HERE, "minecraft:air");
        Cell up = new Cell(0, 65, 1);
        assertEquals(WalkFlood.STEP_UP, walk(w, HERE, 3, WalkFlood.LIMIT).cost(up));
        assertEquals(WalkFlood.STEP_UP, WalkBack.meet(ReachFixtures.world(w), walk(w, HERE, 3, 1), List.of(up), 3, WalkFlood.LIMIT).cost());
        w.set(new Cell(0, 66, 0), "minecraft:oak_stairs[facing=south,half=top,shape=straight,waterlogged=false]");
        assertEquals(-1, walk(w, HERE, 3, WalkFlood.LIMIT).cost(up));
        assertEquals(-1, WalkBack.meet(ReachFixtures.world(w), walk(w, HERE, 3, 1), List.of(up), 3, WalkFlood.LIMIT).cost());
    }

    /** Inside scaffolding the body climbs to the height it steps off at: no jump, so less head room. */
    @Test
    void aStepUpOutOfScaffoldingIsAClimb() {
        var w = flat();
        Cell up = new Cell(0, 65, 1);
        w.set(up.offset(0, -1, 0), "minecraft:stone").set(HERE, SCAFFOLD);
        w.set(new Cell(0, 66, 0), "minecraft:oak_trapdoor[facing=south,half=top,open=false,powered=false,waterlogged=false]");
        assertEquals(WalkFlood.STEP_UP, walk(w, HERE, 3, WalkFlood.LIMIT).cost(up));
    }

    /** Its upper half stands over a door, not over a floor: nobody steps up onto a closed door. */
    @Test
    void aDoorIsWalkedThroughNotOver() {
        var w = flat();
        Cell door = new Cell(1, 64, 0);
        w.set(door, "minecraft:oak_door[facing=east,half=lower,hinge=left,open=false,powered=false]");
        w.set(door.offset(0, 1, 0), "minecraft:oak_door[facing=east,half=upper,hinge=left,open=false,powered=false]");
        assertEquals(WalkFlood.STEP_LEVEL, walk(w, HERE, 3, WalkFlood.LIMIT).cost(door));
        assertEquals(-1, walk(w, HERE, 3, WalkFlood.LIMIT).cost(door.offset(0, 1, 0)));
    }

    @Test
    void enclosedMatchesRoutePlannerBoundary() {
        assertEquals(RoutePlanner.ENCLOSED_BLOCKS, WalkFlood.ENCLOSED_BLOCKS);
        int r = WalkFlood.ENCLOSED_BLOCKS;
        assertEquals(new Box(HERE.offset(-r, -r, -r), HERE.offset(r, r, r)), WalkFlood.enclosure(HERE));
        assertFalse(WalkFlood.pastEnclosure(HERE, HERE.offset(r, 0, 0)));
        assertTrue(WalkFlood.pastEnclosure(HERE, HERE.offset(r + 1, 0, 0)));

        var w = new MemoryWorld().fill(new Box(new Cell(-r - 3, 63, -r - 3), new Cell(r + 3, 63, r + 3)), "minecraft:stone")
            .fill(new Box(new Cell(-r - 2, 64, -r - 2), new Cell(r + 2, 67, r + 2)), "minecraft:stone")
            .fill(new Box(new Cell(0, 64, 0), new Cell(r, 66, 0)), "minecraft:air");
        assertTrue(WalkFlood.enclosed(ReachFixtures.world(w), HERE, 3));
        w.fill(new Box(new Cell(r + 1, 64, 0), new Cell(r + 1, 66, 0)), "minecraft:air");
        assertFalse(WalkFlood.enclosed(ReachFixtures.world(w), HERE, 3));
    }

    private static MemoryWorld underwaterShipwreck(boolean doorway) {
        var w = new MemoryWorld()
            .fill(new Box(new Cell(-3, 50, -5), new Cell(10, 63, 5)), "minecraft:stone")
            .fill(new Box(new Cell(0, 51, -3), new Cell(9, 63, 3)), "minecraft:water")
            .fill(new Box(new Cell(-3, 64, -5), new Cell(10, 68, 5)), "minecraft:air");
        for (int x = 4; x <= 8; x++) {
            for (int z = -2; z <= 2; z++) {
                w.set(new Cell(x, 51, z), "minecraft:oak_planks");
                w.set(new Cell(x, 55, z), "minecraft:oak_planks");
                if (x == 4 || x == 8 || z == -2 || z == 2) {
                    for (int y = 52; y <= 54; y++) {
                        boolean open = doorway && x == 4 && z == 0 && (y == 52 || y == 53);
                        w.set(new Cell(x, y, z), open ? "minecraft:water" : "minecraft:oak_planks");
                    }
                }
            }
        }
        return w;
    }

    @Test
    void swimsOutOfARoofedShipwreckToDryShore() {
        var w = underwaterShipwreck(true);
        Cell inside = new Cell(6, 52, 0);
        var wf = walk(w, inside, 3, WalkFlood.LIMIT);
        assertTrue(wf.costs().containsKey(new Cell(-1, 64, 0)), "reaches dry shore: " + wf.costs().size());
        assertFalse(WalkFlood.enclosed(ReachFixtures.world(w), inside, 3));
    }

    @Test
    void enclosedRemainsTrueInsideASealedUnderwaterBox() {
        var w = underwaterShipwreck(false);
        assertTrue(WalkFlood.enclosed(ReachFixtures.world(w), new Cell(6, 52, 0), 3));
    }

    @Test
    void dryWalkFloodDoesNotEnterAdjacentWaterPool() {
        var w = new MemoryWorld()
            .fill(new Box(new Cell(-4, 59, -4), new Cell(6, 63, 4)), "minecraft:stone")
            .fill(new Box(new Cell(1, 60, -2), new Cell(4, 63, 2)), "minecraft:water")
            .fill(new Box(new Cell(-4, 64, -4), new Cell(6, 68, 4)), "minecraft:air");
        var costs = walk(w, new Cell(-1, 64, 0), 3, WalkFlood.LIMIT).costs();
        assertTrue(costs.containsKey(new Cell(-2, 64, 0)));
        assertFalse(costs.containsKey(new Cell(2, 62, 0)));
        assertFalse(costs.containsKey(new Cell(2, 63, 0)));
        assertFalse(costs.containsKey(new Cell(2, 64, 0)));
    }

    /** Live tower, December 30: along the walks from the edge of the site a bot went out of it and in again, 454 cells for 6 up. */
    @Test
    void betweenTwoCellsOfAFloodTheShortWalkIsFound() {
        var w = flat();
        w.fill(new Box(new Cell(-12, 69, -12), new Cell(4, 69, 12)), "minecraft:stone"); // a floor over the ground
        for (int y = 64; y <= 69; y++) {
            w.set(new Cell(5, y, 11), SCAFFOLD); // up to it near where the flood starts,
            w.set(new Cell(-10, y, -10), SCAFFOLD); // and at the other end
        }
        var walk = walk(w, new Cell(12, 64, 12), 3, 5_000);
        Cell under = new Cell(-9, 64, -9), over = new Cell(-9, 70, -9);
        List<Cell> way = walk.between(under, over);
        assertEquals(under, way.getFirst());
        assertEquals(over, way.getLast());
        assertTrue(way.size() <= 12, "up beside it: " + way);
        assertTrue(way.contains(new Cell(-10, 67, -10)));
        assertEquals(List.of(under), walk.between(under, under));
        assertNull(walk.between(under, new Cell(0, 67, 0)), "in the air");
    }

    /** What lies under the edge of a floor is not walked to through the wall that stands on that edge. */
    @Test
    void theShortWalkGoesThroughNoWall() {
        var w = flat();
        w.fill(new Box(new Cell(0, 64, -12), new Cell(0, 69, 12)), "minecraft:stone").fill(new Box(new Cell(-3, 64, -12), new Cell(-1, 65, 12)), "minecraft:stone");
        w.set(new Cell(0, 66, 12), "minecraft:air").set(new Cell(0, 67, 12), "minecraft:air").set(new Cell(1, 64, 12), "minecraft:stone").set(new Cell(1, 65, 12), "minecraft:stone")
            .set(new Cell(2, 64, 12), "minecraft:stone");
        var walk = walk(w, new Cell(8, 64, 0), 3, 5_000);
        List<Cell> way = walk.between(new Cell(-1, 66, -5), new Cell(1, 64, -5));
        assertTrue(way.stream().anyMatch(c -> c.z() == 12), "round by its gap: " + way);
    }
}
