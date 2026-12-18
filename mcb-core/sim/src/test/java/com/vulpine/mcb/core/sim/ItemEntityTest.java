package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Item entities as the game moves, merges and hands them over. */
class ItemEntityTest {
    private static final String STONE = "minecraft:stone", COBBLE = "minecraft:cobblestone";
    private static final Cell SPOT = new Cell(0, 1, 0);

    private static Simulation flat() {
        var sim = new Simulation(new SimWorld().fill(new Box(new Cell(-8, 0, -8), new Cell(8, 0, 8)), STONE));
        sim.world().drops(SimWorld.DropMode.ENTITIES);
        return sim;
    }

    private static List<Drop> seen(Simulation sim) {
        return sim.world().drops().near(SPOT, 200);
    }

    private static void steps(Simulation sim, int n) {
        for (int i = 0; i < n; i++) sim.step();
    }

    @Test
    void popsOutOfItsCellFallsAndComesToRest() {
        var sim = flat();
        sim.world().drop(SPOT, Map.of(COBBLE, 1), null);
        Drop first = seen(sim).getFirst();
        assertFalse(first.onGround(), "just popped out");
        assertEquals(SPOT, first.cell());
        steps(sim, 40);
        Drop rest = seen(sim).getFirst();
        assertTrue(rest.onGround());
        assertEquals(1, rest.y(), 1e-6);
        assertEquals(first.uuid(), rest.uuid());
        assertTrue(Math.hypot(rest.x() - .5, rest.z() - .5) > .01, "it scatters");
    }

    @Test
    void fallsDownADeepShaftWithoutPassingItsFloor() {
        var world = new SimWorld().fill(new Box(new Cell(-1, -60, -1), new Cell(1, 0, 1)), STONE);
        world.fill(new Box(new Cell(0, -58, 0), new Cell(0, 0, 0)), BlockState.AIR);
        world.set(new Cell(0, -58, 0), "minecraft:stone_slab[type=bottom]");
        var sim = new Simulation(world);
        world.drops(SimWorld.DropMode.ENTITIES).drop(new Cell(0, 0, 0), Map.of(COBBLE, 1), null);
        steps(sim, 60);
        assertFalse(seen(sim).getFirst().onGround());
        steps(sim, 140);
        assertEquals(-57.5, seen(sim).getFirst().y(), 1e-6);
        assertTrue(seen(sim).getFirst().onGround());
    }

    @Test
    void stacksLyingTogetherMergeUpToAFullStack() {
        var sim = flat();
        for (int i = 0; i < 3; i++) sim.world().drop(SPOT, Map.of(COBBLE, 30), null);
        sim.world().drop(SPOT, Map.of("minecraft:dirt", 1), null);
        steps(sim, 120);
        var counts = seen(sim).stream().filter(d -> d.item().equals(COBBLE)).map(Drop::count).sorted().toList();
        assertEquals(List.of(30, 60), counts);
        assertEquals(1, seen(sim).stream().filter(d -> !d.item().equals(COBBLE)).count());
    }

    @Test
    void floatsOnWaterAndIsNeverOnTheGround() {
        var sim = flat();
        sim.world().fill(new Box(new Cell(-3, 1, -3), new Cell(3, 3, 3)), STONE);
        sim.world().fill(new Box(new Cell(-2, 1, -2), new Cell(2, 3, 2)), "minecraft:water");
        sim.world().drop(new Cell(0, 2, 0), Map.of(COBBLE, 1), null);
        steps(sim, 200);
        Drop d = seen(sim).getFirst();
        assertFalse(d.onGround());
        assertEquals(3.8, d.y(), .3);
        assertTrue(d.inWater(), "it says it floats");
        assertTrue(d.settled());
    }

    @Test
    void onlyWhatIsInWaterSaysSo() {
        var sim = flat();
        sim.world().drop(SPOT, Map.of(COBBLE, 1), null);
        assertFalse(seen(sim).getFirst().inWater(), "falling through the air");
        assertFalse(seen(sim).getFirst().settled());
        steps(sim, 40);
        assertFalse(seen(sim).getFirst().inWater(), "resting on dry ground");
        assertTrue(seen(sim).getFirst().settled());
    }

    @Test
    void lavaBurnsIt() {
        var sim = flat();
        sim.world().fill(new Box(new Cell(-3, 1, -3), new Cell(3, 1, 3)), "minecraft:lava");
        sim.world().drop(SPOT.offset(0, 1, 0), Map.of(COBBLE, 1, "minecraft:netherite_scrap", 1), null);
        steps(sim, 60);
        assertEquals(List.of("minecraft:netherite_scrap"), seen(sim).stream().map(Drop::item).toList());
    }

    @Test
    void isTakenWhenThePlayersWideBoxTouchesItAfterTenTicks() {
        var sim = flat();
        sim.addBody("near", SPOT);
        sim.world().drop(new Cell(1, 1, 0), Map.of(COBBLE, 1), null);
        steps(sim, 9);
        assertEquals(1, seen(sim).size());
        steps(sim, 2);
        assertTrue(seen(sim).isEmpty());
        assertEquals(1, sim.body("near").items().count(COBBLE));
        sim.world().drop(new Cell(3, 1, 0), Map.of(COBBLE, 1), null);
        steps(sim, 40);
        assertEquals(1, seen(sim).size(), "two blocks off is out of its reach");
    }

    @Test
    void aFullBodyTakesWhatFitsAndLeavesTheRest() {
        var sim = flat();
        sim.addBody("full", SPOT, Map.of(COBBLE, 36 * 64 - 2));
        sim.world().drop(SPOT, Map.of(COBBLE, 5), null);
        steps(sim, 30);
        assertEquals(3, seen(sim).getFirst().count());
        assertEquals(36 * 64, sim.body("full").items().count(COBBLE));
    }

    @Test
    void isPushedOutOfABlockPutOnIt() {
        var sim = flat();
        sim.world().drop(SPOT, Map.of(COBBLE, 1), null);
        steps(sim, 40);
        sim.world().set(SPOT, STONE);
        steps(sim, 60);
        assertNotEquals(SPOT, seen(sim).getFirst().cell());
        assertTrue(seen(sim).getFirst().y() >= 1 - 1e-6);
    }

    @Test
    void goesAfterFiveMinutes() {
        var sim = flat();
        sim.world().drop(SPOT, Map.of(COBBLE, 1), null);
        steps(sim, 5999);
        assertEquals(1, seen(sim).size());
        steps(sim, 1);
        assertTrue(seen(sim).isEmpty());
    }

    @Test
    void respectsConfiguredShorterAndNeverDespawnTimers() {
        var fast = flat();
        fast.world().despawnTicks(1200);
        assertEquals(1200, fast.world().drops().despawnTicks());
        fast.world().drop(SPOT, Map.of(COBBLE, 1), null);
        steps(fast, 100);
        assertEquals(1100, seen(fast).getFirst().ticksLeft());
        steps(fast, 1099);
        assertEquals(1, seen(fast).size());
        steps(fast, 1);
        assertTrue(seen(fast).isEmpty());

        var endless = flat();
        endless.world().despawnTicks(DropView.NEVER_DESPAWN);
        assertEquals(DropView.NEVER_DESPAWN, endless.world().drops().despawnTicks());
        endless.world().drop(SPOT, Map.of(COBBLE, 1), null);
        steps(endless, 6500);
        assertEquals(1, seen(endless).size());
        assertEquals(Drop.UNLIMITED_LIFETIME, seen(endless).getFirst().ticksLeft());
    }

    @Test
    void aBrokenChestAndFurnaceSpillWhatTheyHold() {
        var sim = flat();
        Cell chest = new Cell(2, 1, 0), furnace = new Cell(-2, 1, 0);
        String axe = "minecraft:stone_axe";
        sim.world().putContainer(chest, "minecraft:chest", Map.of(COBBLE, 70));
        var body = sim.addBody("owner", SPOT, Map.of(axe, 1, "minecraft:wooden_pickaxe", 1, "minecraft:raw_iron", 3, "minecraft:coal", 2));
        body.items().wear(axe);
        int left = body.items().durabilityLeft(axe);
        body.container(chest, com.vulpine.mcb.core.body.Body.ContainerOp.DEPOSIT, Map.of(axe, 1));
        sim.world().set(furnace, "minecraft:furnace");
        body.furnace(furnace, com.vulpine.mcb.core.body.FurnaceOrder.load("minecraft:raw_iron", 3));
        sim.world().set(chest, BlockState.AIR);
        sim.world().set(furnace, BlockState.AIR);
        steps(sim, 1);
        int cobble = seen(sim).stream().filter(d -> d.item().equals(COBBLE)).mapToInt(Drop::count).sum();
        assertEquals(70, cobble);
        assertTrue(seen(sim).stream().anyMatch(d -> d.item().equals("minecraft:raw_iron") && d.count() == 3));
        assertTrue(seen(sim).stream().anyMatch(d -> d.item().equals(axe)));
        body.setFeet(chest);
        steps(sim, 30);
        assertEquals(left, body.items().durabilityLeft(axe), "a worn tool stays worn");
        assertTrue(left < ItemFacts.vanilla().durability(axe));
    }

    @Test
    void aBodyThrowsItemsWhereItLooks() {
        var sim = flat();
        SimBody body = sim.addBody("a", SPOT, Map.of(COBBLE, 64));
        assertEquals(Action.Status.DONE, body.drop(Map.of(COBBLE, 40), new Cell(3, 2, 0)).status());
        assertEquals(24, body.inventory().count(COBBLE));
        steps(sim, 60);
        Drop lying = seen(sim).getFirst();
        assertEquals(40, lying.count());
        assertTrue(lying.onGround());
        assertTrue(lying.x() > 2 && lying.x() < 5.5 && Math.abs(lying.z() - .5) < .6, () -> "thrown east, lies at " + lying);
        steps(sim, 40);
        assertEquals(24, body.inventory().count(COBBLE), "out of its own pickup range");
    }

    @Test
    void whatIsThrownCannotBePickedUpForTwoSeconds() {
        var sim = flat();
        SimBody body = sim.addBody("a", SPOT, Map.of(COBBLE, 5));
        sim.world().fill(new Box(new Cell(1, 1, -1), new Cell(1, 4, 1)), STONE);
        body.drop(Map.of(COBBLE, 5), new Cell(1, 2, 0));
        steps(sim, 39);
        assertEquals(0, body.inventory().count(COBBLE));
        steps(sim, 3);
        assertEquals(5, body.inventory().count(COBBLE), "it bounced off the wall and lies at its feet");
    }

    @Test
    void moreThanAStackIsThrownAsStacksWithTheirWear() {
        var sim = flat();
        String pick = "minecraft:stone_pickaxe";
        SimBody body = sim.addBody("a", SPOT, Map.of(COBBLE, 100, pick, 1));
        body.items().wear(pick);
        int left = body.items().durabilityLeft(pick);
        assertEquals(Action.Status.DONE, body.drop(Map.of(COBBLE, 100, pick, 1), new Cell(3, 2, 0)).status());
        assertEquals(List.of(1, 36, 64), seen(sim).stream().map(Drop::count).sorted().toList());
        assertEquals(Map.of(), body.inventory().counts());
        SimBody other = sim.addBody("b", new Cell(3, 1, 0));
        steps(sim, 120);
        assertEquals(1, other.inventory().count(pick), () -> "not picked up: " + seen(sim));
        assertEquals(left, other.items().durabilityLeft(pick));
    }

    @Test
    void whatItDoesNotHoldItCannotThrow() {
        var sim = flat();
        SimBody body = sim.addBody("a", SPOT, Map.of(COBBLE, 5, "minecraft:dirt", 5));
        assertEquals(SimReasons.MISSING_ITEM, body.drop(Map.of("minecraft:dirt", 5, COBBLE, 6), new Cell(3, 2, 0)).reason());
        assertEquals(5, body.inventory().count("minecraft:dirt"), "nothing moved");
        var direct = new Simulation(new SimWorld().fill(new Box(new Cell(-8, 0, -8), new Cell(8, 0, 8)), STONE));
        SimBody builder = direct.addBody("a", SPOT, Map.of(COBBLE, 5));
        assertEquals(SimReasons.NOT_SIMULATED, builder.drop(Map.of(COBBLE, 5), new Cell(3, 2, 0)).reason());
        assertEquals(5, builder.inventory().count(COBBLE));
    }
}
