package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A creative body flies to a lever in a room ten blocks up, and uses it. */
class FlyThenUseTest {
    private static final String AIR = "minecraft:air", STONE = "minecraft:stone";
    private static final Cell LEVER = new Cell(6, 11, 0), DOOR = new Cell(3, 11, 0);
    private final SimWorld world = SimWorld.sparse().rest(cell -> AIR);
    private final Simulation sim = new Simulation(world);
    private final SimBody body;

    FlyThenUseTest() {
        world.fill(Box.of(new Cell(-16, 0, -16), new Cell(24, 0, 24)), STONE);
        world.fill(Box.of(new Cell(3, 10, -3), new Cell(9, 14, 3)), STONE);
        world.fill(Box.of(new Cell(4, 11, -2), new Cell(8, 13, 2)), AIR);
        world.set(LEVER, "minecraft:lever[face=floor,facing=north,powered=false]");
        body = sim.addBody("Ada", new Cell(-4, 1, 0), Map.of()).creative(true);
    }

    private void door(String name) {
        for (int y = 0; y <= 1; y++) {
            world.set(DOOR.offset(0, y, 0), "minecraft:" + name + "[facing=east,half=" + (y == 0 ? "lower" : "upper") + ",hinge=left,open=false,powered=false]");
        }
    }

    private FlyThenUse run() {
        FlyThenUse task = new FlyThenUse(body, LEVER, () -> new ReachWorld(world, ShapeTable.vanilla(), BlockTable.vanilla()), b -> b.useBlock(LEVER, null));
        Task.Status status = Task.Status.RUNNING;
        for (int t = 0; t < 600 && status == Task.Status.RUNNING; t++) {
            status = task.tick(t);
            sim.step();
        }
        return task;
    }

    private boolean thrown() {
        return "true".equals(BlockState.property(world.state(LEVER), "powered"));
    }

    @Test
    void itStaysClearOfWhatMoves() {
        world.fill(Box.of(new Cell(3, 10, -3), new Cell(9, 14, 3)), AIR);
        world.set(LEVER.offset(0, -1, 0), STONE);
        world.set(LEVER, "minecraft:lever[face=floor,facing=north,powered=false]");
        java.util.Set<Cell> west = new java.util.HashSet<>();
        for (Cell cell : Box.of(new Cell(-6, 4, -8), new Cell(LEVER.x(), 20, 8))) west.add(cell);
        FlyThenUse task = new FlyThenUse(body, LEVER, () -> new ReachWorld(world, ShapeTable.vanilla(), BlockTable.vanilla()), b -> b.useBlock(LEVER, null)).clearOf(west);
        for (int t = 0; t < 600 && task.tick(t) == Task.Status.RUNNING; t++) sim.step();
        assertEquals("", task.reason());
        assertTrue(thrown());
        assertFalse(west.contains(body.pose().cell()), body.pose().cell().text());
    }

    /** A trough of water between panes of glass: nobody can click into it, but one can let something fall into it. */
    @Test
    void itGoesOverWhatItLetsSomethingFallInto() {
        Cell water = new Cell(-6, 5, 6);
        world.fill(Box.of(water.offset(-2, -1, -1), water.offset(2, 0, 1)), "minecraft:glass");
        world.set(water, "minecraft:water[level=0]");
        FlyThenUse task = new FlyThenUse(body, water, () -> new ReachWorld(world, ShapeTable.vanilla(), BlockTable.vanilla()), b -> b.useBlock(LEVER, null)).over();
        for (int t = 0; t < 600 && task.act() == null && task.tick(t) == Task.Status.RUNNING; t++) sim.step();
        Cell at = body.pose().cell();
        assertTrue(at.y() > water.y() && Math.abs(at.x() - water.x()) + Math.abs(at.z() - water.z()) <= 1, at.text());
    }

    /** A cart is reached from three blocks, not from as far as a block. */
    @Test
    void itGoesCloseToWhatRidesOnSomething() {
        Cell rail = new Cell(-8, 1, 8);
        world.set(rail, "minecraft:rail[shape=north_south,waterlogged=false]");
        FlyThenUse task = new FlyThenUse(body, rail, () -> new ReachWorld(world, ShapeTable.vanilla(), BlockTable.vanilla()), b -> b.useBlock(LEVER, null)).near();
        for (int t = 0; t < 600 && task.act() == null && task.tick(t) == Task.Status.RUNNING; t++) sim.step();
        var eye = com.vulpine.mcb.core.reach.ReachCheck.eye(body.pose());
        assertTrue(Math.hypot(Math.hypot(eye.x() - rail.x() - .5, eye.z() - rail.z() - .5), eye.y() - rail.y()) <= 3.6, body.pose().toString());
    }

    /** A spawner in a closed room works for whoever is near, on whichever side of the wall. */
    @Test
    void itOnlyComesNearWhatItNeedNotReach() {
        world.fill(Box.of(new Cell(4, 11, -2), new Cell(8, 13, 2)), AIR);
        Cell far = new Cell(24, 11, 0);
        world.fill(Box.of(far.offset(-2, -2, -2), far.offset(2, 2, 2)), STONE);
        world.set(far, "minecraft:spawner");
        FlyThenUse task = new FlyThenUse(body, far, () -> new ReachWorld(world, ShapeTable.vanilla(), BlockTable.vanilla()), b -> b.useBlock(LEVER, null)).within(12);
        for (int t = 0; t < 600 && task.act() == null && task.tick(t) == Task.Status.RUNNING; t++) sim.step();
        assertTrue(Math.abs(body.pose().cell().x() - far.x()) <= 13, body.pose().toString());
        assertTrue(task.act() != null, task.reason());
    }

    @Test
    void itFliesInThroughAnOpenDoorway() {
        world.fill(Box.of(DOOR, DOOR.offset(0, 1, 0)), AIR);
        FlyThenUse task = run();
        assertEquals("", task.reason());
        assertTrue(thrown());
        assertEquals(Action.Status.DONE, task.act().status());
    }

    @Test
    void itOpensADoorAndShutsItBehind() {
        door("oak_door");
        assertEquals("", run().reason());
        assertTrue(thrown());
        assertEquals("false", BlockState.property(world.state(DOOR), "open"));
        assertTrue(body.pose().x() > 4, "it is inside: " + body.pose());
    }

    @Test
    void aClosedRoomIsLeftAlone() {
        assertEquals("unreachable", run().reason());
        door("iron_door");
        assertEquals("unreachable", run().reason());
        assertTrue(!thrown());
        assertEquals(STONE, world.state(new Cell(3, 13, 0)));
    }

    /** A hall so big that nobody looks at every cell of it, with its only way in high up on the far side. */
    private Cell hall(String way) {
        Box hall = Box.of(new Cell(30, 1, -32), new Cell(98, 60, 36));
        world.fill(hall, STONE);
        world.fill(Box.of(hall.min().offset(1, 1, 1), hall.max().offset(-1, -1, -1)), AIR);
        Cell in = new Cell(98, 50, 30);
        for (int y = 0; y <= 1; y++) world.set(in.offset(0, y, 0), way.replace("half=lower", "half=" + (y == 0 ? "lower" : "upper")));
        Cell lever = new Cell(34, 2, 0);
        world.set(lever, "minecraft:lever[face=floor,facing=north,powered=false]");
        return lever;
    }

    private FlyThenUse through(Cell lever, Airways airways) {
        FlyThenUse task = new FlyThenUse(body, lever, () -> new ReachWorld(world, ShapeTable.vanilla(), BlockTable.vanilla()), b -> b.useBlock(lever, null)).by(airways);
        for (int t = 0; t < 4_000 && task.tick(t) == Task.Status.RUNNING; t++) sim.step();
        return task;
    }

    private Airways airways() {
        return new Airways(Box.of(new Cell(-8, 0, -34), new Cell(100, 62, 38)), () -> new ReachWorld(world, ShapeTable.vanilla(), BlockTable.vanilla()));
    }

    @Test
    void theWayIntoABigBuildingIsFoundFromRoomToRoom() {
        Cell lever = hall(AIR);
        assertEquals("too_far", through(lever, null).reason());
        Airways airways = airways();
        assertEquals("", through(lever, airways).reason());
        assertEquals("true", BlockState.property(world.state(lever), "powered"));
        // what was read before is not true for ever
        world.fill(Box.of(new Cell(98, 50, 30), new Cell(98, 51, 30)), STONE);
        world.fill(Box.of(new Cell(98, 40, -20), new Cell(98, 41, -20)), AIR);
        body.setPose(-4.5, 1, .5);
        assertEquals("", through(lever, airways).reason());
        world.fill(Box.of(new Cell(98, 40, -20), new Cell(98, 41, -20)), STONE);
        body.setPose(-4.5, 1, .5);
        assertEquals("unreachable", through(lever, airways).reason());
    }

    @Test
    void aDoorIsOpenedOnALongWay() {
        Cell lever = hall("minecraft:oak_door[facing=east,half=lower,hinge=left,open=false,powered=false]");
        assertEquals("", through(lever, airways()).reason());
        assertEquals("true", BlockState.property(world.state(lever), "powered"));
        assertEquals("false", BlockState.property(world.state(new Cell(98, 50, 30)), "open"));
    }

    @Test
    void cancelledItStops() {
        FlyThenUse task = new FlyThenUse(body, LEVER, () -> new ReachWorld(world, ShapeTable.vanilla(), BlockTable.vanilla()), b -> b.useBlock(LEVER, null));
        task.tick(0);
        task.cancel();
        assertEquals(Task.Status.FAILED, task.tick(1));
        assertEquals("cancelled", task.reason());
    }
}
