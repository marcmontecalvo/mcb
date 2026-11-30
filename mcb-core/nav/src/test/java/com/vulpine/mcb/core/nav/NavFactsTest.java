package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** What the planner and the motors read of a cell: the door rule and the facts over a real block table. */
class NavFactsTest {
    private static final Cell AT = new Cell(1, 64, 1);
    private static final String DOOR = "minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]";

    private static Map<String, Object> facts(String state) {
        return TestFacts.facts(state);
    }

    private static RouteGeometry.Reader live(MemoryWorld world, Set<Cell> keepShut) {
        return NavFacts.reader(new NavTerrain() {
            @Override public WorldView world() { return world; }

            @Override public BlockShapes shapes() { return ShapeTable.vanilla(); }

            @Override public BlockTable blocks() { return ReachFixtures.blocks(); }
        }, keepShut);
    }

    @Test
    void aClosedWoodenDoorReadsAsAnOpenPassage() {
        Map<String, Object> door = facts("minecraft:oak_door[facing=north,open=false]");
        assertEquals(List.of(List.of(0.0, 0.0, 1 - 3 / 16.0, 1.0, 1.0, 1.0)), door.get("collision_boxes"));
        Map<String, Object> open = NavFacts.openable(door, AT, Set.of());
        assertEquals(List.of(), open.get("collision_boxes"));
        assertEquals("minecraft:oak_door", open.get("block"));
    }

    @Test
    void aFenceGateReadsAsOpenToo() {
        Map<String, Object> gate = facts("minecraft:oak_fence_gate[facing=north]");
        assertEquals(List.of(), NavFacts.openable(gate, AT, Set.of()).get("collision_boxes"));
    }

    @Test
    void anIronDoorStaysClosedBecauseNobodyOpensItByHand() {
        Map<String, Object> iron = facts("minecraft:iron_door[facing=north,open=false]");
        assertSame(iron, NavFacts.openable(iron, AT, Set.of()));
    }

    @Test
    void aDoorTheOwnerKeepsShutStaysClosed() {
        Map<String, Object> door = facts("minecraft:oak_door[facing=north,open=false]");
        assertSame(door, NavFacts.openable(door, AT, Set.of(AT)));
    }

    @Test
    void otherBlocksAndUnloadedCellsPassThroughUntouched() {
        Map<String, Object> stone = facts("minecraft:stone");
        assertSame(stone, NavFacts.openable(stone, AT, Set.of()));
        assertNull(NavFacts.openable(null, AT, Set.of()));
    }

    @Test
    void theReaderGivesRouteFactsWithTheReplaceableFlagAndOpenDoors() {
        MemoryWorld world = new MemoryWorld();
        world.set(new Cell(0, 63, 0), "minecraft:stone");
        world.set(new Cell(0, 64, 0), "minecraft:short_grass");
        world.set(AT, DOOR);
        world.unload(new Cell(9, 9, 9));
        RouteGeometry.Reader reader = live(world, Set.of());
        Map<String, Object> stone = reader.cell(0, 63, 0);
        assertEquals("minecraft:stone", stone.get("block"));
        assertEquals(false, stone.get("replaceable"));
        assertEquals(1, ((List<?>) stone.get("collision_boxes")).size());
        assertEquals(true, reader.cell(0, 64, 0).get("replaceable"));
        assertEquals(List.of(), reader.cell(AT.x(), AT.y(), AT.z()).get("collision_boxes"));
        assertNull(reader.cell(9, 9, 9), "an unloaded cell stays unknown");
    }

    @Test
    void aKeptShutDoorKeepsItsShapeInTheReader() {
        MemoryWorld world = new MemoryWorld();
        world.set(AT, DOOR);
        Map<String, Object> door = live(world, Set.of(AT)).cell(AT.x(), AT.y(), AT.z());
        assertTrue(!((List<?>) door.get("collision_boxes")).isEmpty());
    }
}
