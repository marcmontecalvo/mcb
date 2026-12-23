package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ReachWorldTest {
    private static final Cell C = new Cell(0, 64, 0);

    private static MemoryWorld flat() {
        return new MemoryWorld().fill(new com.vulpine.mcb.core.world.Box(new Cell(-3, 63, -3), new Cell(3, 63, 3)), "minecraft:stone");
    }

    @Test
    void readsTheViewAndKnowsUnloadedCells() {
        var world = ReachFixtures.world(flat().unload(C));
        assertEquals("minecraft:stone", world.state(new Cell(0, 63, 0)));
        assertNull(world.state(C));
        assertTrue(world.collision(C).isEmpty(), "an unknown cell has no collision to report");
        assertTrue(world.outline(C, false).isEmpty());
        assertNull(world.routeFacts(C));
    }

    @Test
    void liquidIsWaterOrLavaFlowingOrNotAndWaterloggedBlocksAndNotAnUnknownCell() {
        var world = ReachFixtures.world(flat().unload(new Cell(3, 64, 0))
            .set(new Cell(0, 64, 0), "minecraft:water[level=0]")
            .set(new Cell(1, 64, 0), "minecraft:water[level=3]")
            .set(new Cell(2, 64, 0), "minecraft:lava[level=0]")
            .set(new Cell(0, 65, 0), "minecraft:seagrass")
            .set(new Cell(1, 65, 0), "minecraft:oak_slab[type=bottom,waterlogged=true]"));
        assertTrue(world.liquid(new Cell(0, 64, 0)));
        assertTrue(world.liquid(new Cell(1, 64, 0)), "flowing");
        assertTrue(world.liquid(new Cell(2, 64, 0)), "lava burns a stack as water floats it off");
        assertTrue(world.liquid(new Cell(0, 65, 0)), "a water plant");
        assertTrue(world.liquid(new Cell(1, 65, 0)), "waterlogged");
        assertFalse(world.liquid(new Cell(0, 63, 0)), "stone");
        assertFalse(world.liquid(new Cell(0, 66, 0)), "air");
        assertFalse(world.liquid(new Cell(3, 64, 0)), "not loaded");
    }

    @Test
    void readsEachCellOncePerWorld() {
        var reads = new AtomicInteger();
        var world = new ReachWorld(c -> { reads.incrementAndGet(); return "minecraft:air"; }, ShapeTable.vanilla(), ReachFixtures.blocks());
        world.state(C);
        world.state(C);
        world.outline(C, false);
        assertEquals(1, reads.get(), "one decision asks for the same cell again and again");
    }

    @Test
    void aLookNamesTheFirstOutlineOnTheRay() {
        var world = ReachFixtures.world(flat().set(new Cell(2, 64, 0), "minecraft:stone"));
        var look = world.look(new Vec(.5, 64.5, .5), new Vec(4.5, 64.5, .5), false);
        assertEquals(new Look(new Cell(2, 64, 0), Face.WEST, new Vec(2, 64.5, .5)), look);
        assertNull(world.look(new Vec(.5, 64.5, .5), new Vec(1.5, 64.5, .5), false), "nothing that near");
        assertNull(ReachFixtures.world(flat().unload(new Cell(1, 64, 0))).look(new Vec(.5, 64.5, .5), new Vec(4.5, 64.5, .5), false),
            "a ray does not see past an unloaded cell");
    }

    /** LivingEntity.hasLineOfSight: the game's COLLIDER ray, fluids ignored, from one eye to the other. */
    @Test
    void aClearLineIsBlockedOnlyByWhatABodyCollidesWith() {
        var from = new Vec(.5, 65.62, .5);
        var to = new Vec(4.5, 64.45, .5);
        assertTrue(ReachFixtures.world(flat()).sees(from, to), "open ground");
        assertFalse(ReachFixtures.world(flat().set(new Cell(2, 64, 0), "minecraft:stone").set(new Cell(2, 65, 0), "minecraft:stone"))
            .sees(from, to), "a wall between");
        assertTrue(ReachFixtures.world(flat().set(new Cell(2, 64, 0), "minecraft:short_grass")).sees(from, to),
            "grass has an outline but no collision: it hides nothing");
        assertTrue(ReachFixtures.world(flat().set(new Cell(2, 64, 0), "minecraft:water").set(new Cell(2, 65, 0), "minecraft:water"))
            .sees(from, to), "water hides nothing");
        assertFalse(ReachFixtures.world(flat().unload(new Cell(2, 64, 0))).sees(from, to), "nothing is seen past an unloaded cell");
        // a cave below the floor: the floor is in the way
        assertFalse(ReachFixtures.world(flat()).sees(from, new Vec(2.5, 60.45, .5)), "under the ground");
    }

    @Test
    void virtualCellsWinAndNullMeansUnknown() {
        var base = ReachWorld.class.cast(ReachFixtures.world(flat()));
        var virtual = new HashMap<Cell, String>();
        virtual.put(C, "minecraft:stone");
        virtual.put(new Cell(0, 63, 0), null);
        var layered = base.with(virtual);
        assertEquals("minecraft:stone", layered.state(C));
        assertNull(layered.state(new Cell(0, 63, 0)));
        assertEquals("minecraft:air", base.state(C), "the base world is untouched");
        assertSame(base.shapes(), layered.shapes());
        assertSame(base.blocks(), layered.blocks());
        // layers stack: the second layer keeps the first one's cells
        var second = layered.with(Map.of(new Cell(1, 64, 0), "minecraft:dirt[snowy=false]"));
        assertEquals("minecraft:stone", second.state(C));
        assertEquals("minecraft:dirt[snowy=false]", second.state(new Cell(1, 64, 0)));
    }

    /** The plain world has read a cell, its facts, its outline and the stand over it: a virtual cell still wins every one of them. */
    @Test
    void aVirtualCellNeverHidesBehindWhatThePlainWorldHasRead() {
        var plain = ReachFixtures.world(flat());
        var floor = new Cell(0, 63, 0);
        assertEquals("minecraft:stone", plain.state(floor));
        assertEquals("minecraft:stone", plain.routeFacts(floor).get("block"));
        assertFalse(plain.seen(floor).isEmpty());
        assertTrue(plain.standable(C));

        var unknown = new HashMap<Cell, String>();
        unknown.put(floor, null);
        var made = plain.with(unknown);
        assertNull(made.state(floor));
        assertNull(made.routeFacts(floor), "a cell made unknown has no facts");
        assertNull(made.seen(floor), "nor an outline");
        assertFalse(made.standable(C), "unknown support is not support");

        var dug = plain.with(Map.of(floor, "minecraft:air"));
        assertEquals("minecraft:air", dug.routeFacts(floor).get("block"));
        assertFalse(dug.standable(C), "nothing under the feet");
        assertFalse(plain.with(Map.of(C.offset(0, 1, 0), "minecraft:stone")).standable(C), "no head room");

        // a layer over a layer keeps the first one's unknown cell, and the plain world is as it was
        var second = made.with(Map.of(C.offset(1, 0, 0), "minecraft:stone"));
        assertNull(second.state(floor));
        assertNull(second.routeFacts(floor));
        assertFalse(second.standable(C));
        assertEquals("minecraft:stone", plain.state(floor));
        assertTrue(plain.standable(C));

        // facts are one map per state, whichever world and cell asked: nothing is kept for each cell
        assertSame(plain.routeFacts(new Cell(1, 63, 0)), second.routeFacts(new Cell(2, 63, 0)));
        assertSame(plain.routeFacts(floor), second.routeFacts(C.offset(1, 0, 0)), "a virtual cell of a known state shares its facts");
    }

    @Test
    void virtualStatesAreCanonical() {
        var layered = ReachFixtures.world(flat()).with(Map.of(C, "oak_slab[waterlogged=false,type=top]"));
        assertEquals("minecraft:oak_slab[type=top,waterlogged=false]", layered.state(C));
    }

    @Test
    void shapesComeFromTheTable() {
        var world = ReachFixtures.world(flat().set(C, "minecraft:oak_slab[type=bottom,waterlogged=false]"));
        assertEquals(List.of(new Box3(0, 0, 0, 1, 0.5, 1)), world.collision(C));
        assertEquals(List.of(new Box3(0, 0, 0, 1, 0.5, 1)), world.outline(C, false));
    }

    @Test
    void heldScaffoldingIsAFullCubeToClicksOnly() {
        var scaffold = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
        var world = ReachFixtures.world(flat().set(C, scaffold));
        assertEquals(List.of(Box3.FULL), world.outline(C, true));
        assertFalse(world.outline(C, false).contains(Box3.FULL), "empty hand: the top and four legs");
        assertEquals(5, world.outline(C, false).size());
        // another block is unchanged by what is held
        assertEquals(world.outline(new Cell(0, 63, 0), true), world.outline(new Cell(0, 63, 0), false));
    }

    @Test
    void routeFactsAreWhatTheRoutePlannerReads() {
        var world = ReachFixtures.world(flat()
            .set(C, "minecraft:oak_slab[type=bottom,waterlogged=false]")
            .set(C.offset(1, 0, 0), "minecraft:water[level=3]")
            .set(C.offset(2, 0, 0), "minecraft:lava")
            .set(C.offset(0, 0, 1), "minecraft:seagrass")
            .set(C.offset(0, 0, 2), "minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=true]")
            .set(C.offset(0, 0, 3), "minecraft:water"));
        var slab = world.routeFacts(C);
        assertEquals("minecraft:oak_slab", slab.get("block"));
        assertEquals("minecraft:oak_slab[type=bottom,waterlogged=false]", slab.get("state"));
        assertEquals("minecraft:empty", slab.get("fluid"));
        assertEquals(List.of(List.of(0.0, 0.0, 0.0, 1.0, 0.5, 1.0)), slab.get("collision_boxes"));
        assertEquals(Map.of("type", "bottom", "waterlogged", "false"), slab.get("properties"));
        assertEquals("minecraft:flowing_water", world.routeFacts(C.offset(1, 0, 0)).get("fluid"));
        assertEquals("minecraft:water", world.routeFacts(C.offset(0, 0, 3)).get("fluid"));
        assertEquals("minecraft:lava", world.routeFacts(C.offset(2, 0, 0)).get("fluid"));
        assertEquals("minecraft:water", world.routeFacts(C.offset(0, 0, 1)).get("fluid"));
        assertEquals("minecraft:water", world.routeFacts(C.offset(0, 0, 2)).get("fluid"), "a waterlogged block holds water");
        assertEquals(List.of(), world.routeFacts(C.offset(1, 0, 0)).get("collision_boxes"));
        assertEquals(false, slab.get("replaceable"));
        assertEquals(true, world.routeFacts(C.offset(0, 0, 3)).get("replaceable"));
        // A route search reads tens of thousands of cells and keeps what it reads: one map for each state, not for each cell.
        assertSame(world.routeFacts(new Cell(40, 70, 40)), world.routeFacts(new Cell(41, 70, 40)));
    }

    @Test
    void standsOnFloorsAndNotInStone() {
        var world = ReachFixtures.world(flat());
        assertTrue(world.standable(C));
        assertFalse(world.standable(new Cell(0, 63, 0)), "inside the floor");
        assertFalse(world.standable(C.offset(0, 1, 0)), "in the air, no support below");
        assertFalse(ReachFixtures.world(flat().unload(new Cell(0, 63, 0))).standable(C), "unknown support is not support");
    }

    @Test
    void standsOnTheTopOfAScaffoldingTower() {
        // scaffolding has no collision for a body beside it, so only the tower-top rule offers its top
        var tower = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
        var world = ReachFixtures.world(flat().set(C, tower).set(C.offset(0, 1, 0), tower));
        assertTrue(world.standable(C.offset(0, 2, 0)), "air over scaffolding with air above");
        var capped = ReachFixtures.world(flat().set(C, tower).set(C.offset(0, 1, 0), tower).set(C.offset(0, 3, 0), "minecraft:stone"));
        assertFalse(capped.standable(C.offset(0, 2, 0)), "no head room above the top is not a tower top");
        var unknownAbove = ReachFixtures.world(flat().set(C, tower).unload(C.offset(0, 2, 0)));
        assertFalse(unknownAbove.standable(C.offset(0, 1, 0)));
    }

    @Test
    void swimmableIdentifiesDeepAndSurfaceWaterWhileKeepingStandableDry() {
        var pool = flat()
            .fill(new com.vulpine.mcb.core.world.Box(new Cell(-2, 58, -2), new Cell(2, 58, 2)), "minecraft:stone")
            .fill(new com.vulpine.mcb.core.world.Box(new Cell(-2, 59, -2), new Cell(2, 63, 2)), "minecraft:water")
            .fill(new com.vulpine.mcb.core.world.Box(new Cell(-2, 64, -2), new Cell(2, 67, 2)), "minecraft:air");
        var world = ReachFixtures.world(pool);
        Cell deepFeet = new Cell(0, 60, 0);
        Cell surface = new Cell(0, 64, 0);
        Cell belowAirHead = new Cell(0, 63, 0);
        assertTrue(world.swimmable(deepFeet), "submerged feet + water head is swimmable");
        assertFalse(world.standable(deepFeet), "deep water must remain non-standable for DropWatch");
        assertTrue(world.swimmable(belowAirHead), "water feet with dry air head is swimmable");
        assertTrue(world.swimmable(surface), "water surface stance is swimmable");
        assertFalse(world.swimmable(new Cell(0, 65, 0)), "mid-air above water is not swimmable");
        assertFalse(world.swimmable(new Cell(0, 58, 0)), "solid bed is not swimmable");
        assertFalse(world.with(Map.of(deepFeet.offset(0, 1, 0), "minecraft:stone")).swimmable(deepFeet),
            "virtual stone in head cell removes swimmable");
        assertTrue(world.swimmable(deepFeet), "plain world remains swimmable");
        assertFalse(world.with(Map.of(deepFeet, "minecraft:lava")).swimmable(deepFeet), "lava is never swimmable");
    }

    /** Run 20261223T170151313931Z: a tulip shifted to one side of its block was aimed at where it was not, twice, and stayed. */
    @Test
    void aFlowerIsAimedAtWhereItStandsInItsBlock() {
        Cell flower = new Cell(0, 64, 2);
        BlockShapes shifted = new BlockShapes() {
            private final BlockShapes table = ShapeTable.vanilla();

            @Override
            public List<Box3> collision(String state) {
                return table.collision(state);
            }

            @Override
            public List<Box3> outline(String state) {
                return table.outline(state);
            }

            @Override
            public List<Box3> outline(String state, Cell cell) {
                return cell.equals(flower) ? List.of(Box3.px(9, 0, 9, 15, 10, 15)) : outline(state);
            }
        };
        var world = new ReachWorld(flat().set(flower, "minecraft:orange_tulip"), shifted, BlockTable.vanilla());
        var hit = new ReachCheck(world).breakFrom(ReachCheck.eyeAt(new Cell(0, 64, 0)), flower).hit();
        assertTrue(hit.x() >= 9 / 16.0 && hit.z() >= 2 + 9 / 16.0, () -> "aims at " + hit);
        assertTrue(world.outline(flower, false).equals(shifted.outline("", flower)));
    }
}
