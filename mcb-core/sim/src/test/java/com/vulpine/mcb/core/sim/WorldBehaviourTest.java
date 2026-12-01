package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.Drop;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WorldBehaviourTest {
    private static final Cell START = new Cell(0, 1, 0);
    private static final String SCAFFOLD = "minecraft:scaffolding";

    private static Simulation flat() {
        return new Simulation(new SimWorld().fill(new Box(new Cell(-6, 0, -6), new Cell(6, 0, 6)), "minecraft:stone"));
    }

    @Test
    void theWholeScaffoldColumnCollapsesWhenItsRootBreaks() {
        var sim = flat();
        Cell root = new Cell(2, 1, 0);
        for (int y = 0; y < 4; y++) sim.world().set(root.offset(0, y, 0), SCAFFOLD);
        sim.step();
        var body = sim.addBody("climber", START);
        Cell top = root.offset(0, 3, 0);
        Action climb = body.goTo(Goal.standOn(top));
        settle(sim, climb);
        assertEquals(top, body.feet());
        sim.world().set(root, BlockState.AIR);
        sim.runUntil(s -> body.feet().y() == 1, 100);
        assertEquals(BlockState.AIR, sim.world().state(top));
        assertEquals(1, body.feet().y());
    }

    @Test
    void aPotConsumesItsPotAndPlantSeparately() {
        var sim = flat();
        var body = sim.addBody("gardener", START, Map.of("minecraft:flower_pot", 1, "minecraft:poppy", 1));
        Cell target = new Cell(2, 1, 0);
        settle(sim, body.placeBlock(target, "minecraft:flower_pot"));
        assertEquals("minecraft:flower_pot", sim.world().state(target));
        settle(sim, body.useBlock(target, "minecraft:poppy"));
        assertEquals("minecraft:potted_poppy", sim.world().state(target));
        assertEquals(0, body.inventory().count("minecraft:poppy"));
        settle(sim, body.breakBlock(target));
        assertEquals(1, body.inventory().count("minecraft:flower_pot"));
        assertEquals(1, body.inventory().count("minecraft:poppy"));
    }

    @Test
    void aFullInventoryKeepsWhatFitsAndStopsAtTheFailedLine() {
        var sim = flat();
        String dirt = "minecraft:dirt", stone = "minecraft:stone";
        Cell chest = new Cell(2, 1, 0);
        sim.world().putContainer(chest, "minecraft:chest", Map.of(dirt, 8, stone, 8));
        var body = sim.addBody("carrier", START, Map.of(dirt, 36 * 64 - 3));
        var request = new LinkedHashMap<String, Integer>();
        request.put(dirt, 5);
        request.put(stone, 1);
        Action action = body.container(chest, ContainerOp.WITHDRAW, request);
        assertEquals("inventory_full", action.reason());
        assertEquals(Map.of(dirt, 3), action.moved());
        assertEquals(Map.of(dirt, 5, stone, 8), sim.world().container(chest).orElseThrow().contents());
    }

    @Test
    void oreDropsRequireTheRightTierAndMustBePickedUpInEntityMode() {
        var sim = flat();
        sim.world().drops(SimWorld.DropMode.ENTITIES);
        String wood = "minecraft:wooden_pickaxe", stone = "minecraft:stone_pickaxe", raw = "minecraft:raw_iron";
        var body = sim.addBody("miner", START, Map.of(wood, 1, stone, 1));
        Cell target = new Cell(3, 1, 0);
        sim.world().set(target, "minecraft:iron_ore");
        assertEquals("wrong_tool", body.breakBlock(target, wood).reason());
        assertTrue(sim.world().itemEntities().isEmpty());
        int before = body.items().durabilityLeft(stone);
        settle(sim, body.breakBlock(target, stone));
        assertEquals(before - 1, body.items().durabilityLeft(stone));
        assertEquals(raw, sim.world().itemEntities().getFirst().item());
        assertEquals(0, body.items().count(raw));
        settle(sim, body.goTo(Goal.standOn(target)));
        sim.runUntil(s -> body.items().count(raw) > 0, 30);
        assertEquals(1, body.items().count(raw));
        assertTrue(sim.world().itemEntities().isEmpty());
    }

    @Test
    void canPlantAWholeTreeAboveTheGround() {
        var world = flat().world().plantTree(new Cell(2, 1, 0), "oak", 4);
        assertEquals("minecraft:oak_log[axis=y]", world.state(new Cell(2, 4, 0)));
        assertEquals("minecraft:oak_leaves[persistent=false]", world.state(new Cell(2, 5, 0)));
    }

    @Test
    void leavesNoLogHoldsDecayAndLeaveTheirLoot() {
        var sim = flat();
        var world = sim.world().drops(SimWorld.DropMode.ENTITIES).plantTree(new Cell(2, 1, 0), "oak", 4);
        world.set(new Cell(9, 1, 0), "minecraft:oak_leaves[persistent=true]");
        var trunk = new Box(new Cell(2, 1, 0), new Cell(2, 4, 0));
        var query = new WorldScan.Query(java.util.Set.of("minecraft:oak_leaves"), new Cell(2, 4, 0), 10, 8, 8, 200);
        int grown = world.scan().find(query).size();
        world.fill(new Box(trunk.min(), trunk.max().offset(0, -1, 0)), "minecraft:air");
        sim.runUntil(s -> false, 3000);
        assertEquals(grown, world.scan().find(query).size(), "the last log holds them");
        world.set(trunk.max(), "minecraft:air");
        sim.runUntil(s -> world.scan().find(query).size() == 1 || !world.itemEntities().isEmpty() && s.tick() > 9000, 20000);
        assertTrue(!world.itemEntities().isEmpty(), "saplings, sticks");
        sim.runUntil(s -> world.scan().find(query).size() == 1, 12000);
        assertEquals(1, world.scan().find(query).size(), "what a player put stays");
    }

    @Test
    void aScanSeesWhatChangedSinceTheLastOne() {
        var world = flat().world();
        var query = new WorldScan.Query(java.util.Set.of("minecraft:iron_ore"), START, 20, 4, 4, 9);
        assertEquals(List.of(), world.scan().find(query));
        world.set(new Cell(5, 0, 5), "minecraft:iron_ore");
        assertEquals(List.of(new WorldScan.Found(new Cell(5, 0, 5), "minecraft:iron_ore")), world.scan().find(query));
        world.set(new Cell(5, 0, 5), "minecraft:stone");
        assertEquals(List.of(), world.scan().find(query));
        world.rest(c -> c.y() == -2 ? "minecraft:iron_ore" : "minecraft:air");
        assertEquals(9, world.scan().find(query).size());
    }

    @Test
    void whatLiesOnTheGroundIsSeenByJobs() {
        var sim = flat();
        sim.world().drops(SimWorld.DropMode.ENTITIES);
        sim.world().drop(new Cell(5, 1, 5), Map.of("minecraft:mutton", 2), null);
        List<Drop> seen = sim.world().drops().near(new Cell(5, 1, 5), 3);
        assertEquals(1, seen.size());
        assertEquals("minecraft:mutton", seen.getFirst().item());
        assertEquals(2, seen.getFirst().count());
        assertTrue(sim.world().drops().near(START, 2).isEmpty());
    }

    private static void settle(Simulation sim, Action action) {
        if (!action.status().terminal()) sim.runUntil(s -> action.status().terminal(), 300);
        assertEquals(Action.Status.DONE, action.status(), action::detail);
    }
}
