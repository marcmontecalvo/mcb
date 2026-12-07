package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.reach.drops.Strays;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.FurnaceState.Slot;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.EntityView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GatherJobTest {
    static final String LOG = "minecraft:oak_log";
    /** Out of reach from where the body starts. */
    static final Cell TARGET = new Cell(8, 64, 0);
    final MemoryWorld world = new MemoryWorld().set(TARGET, LOG);
    final JobHub hub = new JobHub();
    final ScriptedBody body = new ScriptedBody("bot");
    final List<Cell> loaded = new ArrayList<>(List.of(TARGET));
    final List<Entity> living = new ArrayList<>();
    final List<Drop> drops = new ArrayList<>();

    void start(Map<String, Object> payload) {
        start(payload, List.of(body));
    }

    void start(Map<String, Object> payload, List<ScriptedBody> bodies) {
        hub.register(GatherJob.KIND, GatherJob.factory(GamePack.vanilla(), ReachFixtures::world));
        hub.start(new JobRequest("g", "gather", payload), feed(), bodies);
    }

    WorldFeed feed() {
        return new WorldFeed() {
            @Override public String dimension() { return "minecraft:overworld"; }
            @Override public WorldView world() { return world; }
            @Override public EntityView entities() { return (x, y, z, radius) -> List.copyOf(living); }
            @Override public DropView drops() { return (x, y, z, radius) -> List.copyOf(GatherJobTest.this.drops); }
            @Override public Watch watch(Box box, WorldChanges changes) { return () -> {}; }
            @Override public WorldScan scan() {
                return query -> loaded.stream().filter(query.area()::contains).map(cell ->
                    new WorldScan.Found(cell, BlockState.name(world.state(cell))))
                    .filter(found -> query.blocks().contains(found.block())).limit(query.limit()).toList();
            }
        };
    }

    @Test
    void inventoryCraftsAndCancelsASecondJob() {
        body.inventory(new Inventory(Map.of(LOG, 1), 35));
        start(Map.of("want", Map.of("oak_planks", 4)));
        hub.tick(1);
        assertEquals("craft", body.calls().getLast().op());
        assertEquals("minecraft:oak_planks", body.calls().getLast().args().getFirst());
        assertTrue(hub.cancel("g", "operator"));
        assertFalse(body.busy());
        assertEquals("cancelled", state().get("stop"));
    }

    @Test
    void unavailableWantEndsWithReason() {
        start(Map.of("want", Map.of("unknown_thing", 1)));
        hub.tick(1);
        assertEquals("missing", state().get("stop"));
        assertEquals(List.of(Map.of("item", "minecraft:unknown_thing", "reason", "unknown item")), state().get("missing"));
    }

    @Test
    void unknownGroupEndsWithReason() {
        start(Map.of("want", Map.of("#no_such_tag", 4)));
        hub.tick(1);
        assertEquals("missing", state().get("stop"));
        assertEquals(List.of(Map.of("item", "#minecraft:no_such_tag", "reason", "no member of this group can be got")),
            state().get("missing"));
    }

    @Test
    void minesWithLowestHeldToolThenWalksOntoDrop() {
        String cobble = "minecraft:cobblestone";
        String wooden = "minecraft:wooden_pickaxe", iron = "minecraft:iron_pickaxe";
        world.set(TARGET, "minecraft:stone");
        // The drop lies on a floor: a body could stand there.
        world.set(TARGET.offset(0, -1, 0), "minecraft:stone");
        body.inventory(new Inventory(Map.of(wooden, 1, iron, 1), 34));
        start(Map.of("want", Map.of(cobble, 1)));
        hub.tick(1);
        assertEquals(Goal.reachToBreakAny(Set.of(TARGET)), call("goTo").args().getFirst());
        arrive();
        hub.tick(2);
        assertEquals(List.of(TARGET, wooden), call("breakBlock").args());
        world.set(TARGET, "minecraft:air");
        Drop lying = new Drop("cobble", cobble, 1, TARGET.x() + 0.5, 64, 0.5);
        drops.add(lying);
        body.last().done("");
        hub.tick(3);
        hub.tick(4);
        var stands = new DropWatch((x, y, z, radius) -> List.of(), List.of(cobble), () -> ReachFixtures.world(world), null).stands(lying);
        assertTrue(stands.contains(new Cell(8, 64, 0)));
        assertEquals(Goal.standOn(stands), call("goTo").args().getFirst());
        body.inventory(new Inventory(Map.of(wooden, 1, iron, 1, cobble, 1), 33));
        drops.clear();
        body.last().done("");
        for (long tick = 5; tick <= 8; tick++) hub.tick(tick);
        assertEquals("done", state().get("stop"));
        assertEquals(1, metrics().get("picked"));
        assertEquals(1, metrics().get("mined"));
    }

    @Test
    void dropInPickupRangeIsWaitedForBeforeAnyWalk() {
        String cobble = "minecraft:cobblestone", wooden = "minecraft:wooden_pickaxe";
        world.set(TARGET, "minecraft:stone");
        body.inventory(new Inventory(Map.of(wooden, 1), 35));
        start(Map.of("want", Map.of(cobble, 1)));
        hub.tick(1);
        arrive();
        hub.tick(2);
        call("breakBlock");
        world.set(TARGET, "minecraft:air");
        // The item lands under the body's feet: the pickup delay runs out without a walk.
        drops.add(new Drop("cobble", cobble, 1, 5.7, 64.1, 0.4));
        body.last().done("");
        hub.tick(3);
        for (long tick = 4; tick < 13; tick++) {
            hub.tick(tick);
            assertEquals("breakBlock", body.calls().getLast().op());
            assertEquals("pickup_delay", metrics().get("state"));
        }
        body.inventory(new Inventory(Map.of(wooden, 1, cobble, 1), 34));
        drops.clear();
        for (long tick = 13; tick < 17; tick++) hub.tick(tick);
        assertEquals("breakBlock", body.calls().getLast().op());
        assertEquals("done", state().get("stop"));
        assertEquals(1, metrics().get("picked"));
    }

    @Test
    void dropInPickupRangeIsWalkedToOnceTheWaitRunsOut() {
        String cobble = "minecraft:cobblestone", wooden = "minecraft:wooden_pickaxe";
        world.set(TARGET, "minecraft:stone");
        body.inventory(new Inventory(Map.of(wooden, 1), 35));
        start(Map.of("want", Map.of(cobble, 1)));
        hub.tick(1);
        arrive();
        hub.tick(2);
        world.set(TARGET, "minecraft:air");
        Drop lying = new Drop("cobble", cobble, 1, 5.7, 64.1, 0.4);
        drops.add(lying);
        body.last().done("");
        for (long tick = 3; tick <= 14; tick++) hub.tick(tick);
        assertEquals(Goal.standOn(DropWatch.around(lying)), call("goTo").args().getFirst());
        // Within range and still not in: the next walk goes onto it.
        body.last().done("");
        for (long tick = 15; tick <= 35; tick++) hub.tick(tick);
        assertEquals(Goal.standOn(lying.cell()), call("goTo").args().getFirst());
    }

    @Test
    void targetTakenDuringWalkIsNeverBroken() {
        start(Map.of("want", Map.of(LOG, 1), "explore_cap", 0));
        hub.tick(1);
        call("goTo");
        world.set(TARGET, "minecraft:air");
        body.last().done("");
        for (long tick = 2; tick <= 7; tick++) hub.tick(tick);
        assertEquals(1, body.calls().size());
        assertEquals("missing", state().get("stop"));
        assertEquals(0, hub.claims().size());
    }

    @Test
    void eatsMostNutritiousFoodThenHunts() {
        String beef = "minecraft:beef", steak = "minecraft:cooked_beef";
        body.vitals(new Vitals(20, 20, 14, 0));
        body.inventory(new Inventory(Map.of("minecraft:apple", 1, steak, 1), 34));
        living.add(new Entity("cow", "minecraft:cow", 2, 64, 0.5, 1, 1, null, false, false));
        start(Map.of("want", Map.of(beef, 1)));
        hub.tick(1);
        assertEquals(List.of(steak), call("eat").args());
        body.inventory(new Inventory(Map.of("minecraft:apple", 1), 35));
        body.vitals(Vitals.FULL);
        body.last().done("");
        hub.tick(2);
        var fight = (com.vulpine.mcb.core.body.FightOrder) call("fight").args().getFirst();
        assertEquals("cow", fight.entity());
        assertEquals(6, fight.floor());
        body.inventory(new Inventory(Map.of("minecraft:apple", 1, beef, 2), 34));
        living.clear();
        body.last().done("", new FightReport(1, true, new FightReport.At(2.5, 64, 0.5)));
        for (long tick = 3; tick < 8; tick++) hub.tick(tick);
        assertEquals("done", state().get("stop"));
        assertEquals(1, metrics().get("killed"));
    }

    @Test
    void shearsOnlyReadyAdults() {
        String shears = "minecraft:shears", wool = "minecraft:white_wool";
        body.inventory(new Inventory(Map.of(shears, 1), 35));
        living.add(new Entity("baby", "minecraft:sheep", 1, 64, 0.5, 1, 1, null, false, false,
            Set.of(Entity.BABY, Entity.SHEARABLE)));
        living.add(new Entity("bare", "minecraft:sheep", 1, 64, 0.5, 1, 1, null, false, false));
        living.add(new Entity("adult", "minecraft:sheep", 2, 64, 0.5, 1, 1, null, false, false,
            Set.of(Entity.SHEARABLE)));
        start(Map.of("want", Map.of(wool, 1)));
        hub.tick(1);
        assertEquals(List.of("adult", shears), call("useEntity").args());
        assertTrue(hub.claims().ofKind("zone", 1).keySet().stream().anyMatch(k -> k.value().equals("mob:adult")));
        body.inventory(new Inventory(Map.of(shears, 1, wool, 2), 34));
        body.last().done("");
        for (long tick = 2; tick < 7; tick++) hub.tick(tick);
        assertEquals("done", state().get("stop"));
    }

    @Test
    void furnaceHasClaimAndDeclaredWaitUntilOutput() {
        String furnace = "minecraft:furnace", raw = "minecraft:raw_iron", fuel = "minecraft:coal", iron = "minecraft:iron_ingot";
        floor();
        body.inventory(new Inventory(Map.of(furnace, 1, raw, 1, fuel, 1), 33));
        start(Map.of("want", Map.of(iron, 1)));
        hub.tick(1);
        var spot = ((Goal.Reach) call("goTo").args().getFirst()).target();
        // The walk is planned for the state being placed, as Python's placing_state.
        assertEquals(Goal.reachToPlace(spot, furnace), call("goTo").args().getFirst());
        body.last().done("");
        hub.tick(2);
        call("placeBlock");
        world.set(spot, furnace);
        body.inventory(new Inventory(Map.of(raw, 1, fuel, 1), 34));
        body.last().done("");
        hub.tick(3);
        assertEquals(Goal.reachToUse(spot), call("goTo").args().getFirst());
        body.last().done("");
        hub.tick(4);
        assertFurnace(FurnaceOrder.peek(), new FurnaceState(Slot.EMPTY, Slot.EMPTY, Slot.EMPTY, false, 0));
        hub.tick(5);
        body.inventory(new Inventory(Map.of(raw, 1), 35));
        assertFurnace(FurnaceOrder.fuel(fuel, 1), new FurnaceState(Slot.EMPTY, Slot.of(fuel, 1), Slot.EMPTY, false, 0));
        hub.tick(6);
        body.inventory(Inventory.empty(36));
        assertFurnace(FurnaceOrder.load(raw, 1), new FurnaceState(Slot.of(raw, 1), Slot.EMPTY, Slot.EMPTY, true, 0));
        hub.tick(7);
        hub.tick(106);
        assertEquals("furnace_cooking", metrics().get("state"));
        assertEquals("smelting", state().get("phase"));
        assertTrue(hub.claims().ofKind("zone", 106).keySet().stream().anyMatch(k -> k.value().startsWith("furnace:")));
        hub.tick(207);
        call("goTo");
        body.last().done("");
        hub.tick(208);
        body.inventory(new Inventory(Map.of(iron, 1), 35));
        assertFurnace(FurnaceOrder.take(), new FurnaceState(Slot.EMPTY, Slot.EMPTY, Slot.EMPTY, true, 0));
        hub.tick(209);
        assertEquals("done", state().get("stop"));
        assertEquals(1, metrics().get("smelted"));
        assertEquals(0, hub.claims().size());
    }

    @Test
    void deliversEverythingHeldOfTheWantedToolAndRetainsTheOtherItems() {
        String axe = "minecraft:stone_axe";
        Cell chest = new Cell(1, 64, 1);
        world.set(chest, "minecraft:chest");
        body.inventory(new Inventory(Map.of(axe, 2, LOG, 5), 33));
        start(Map.of("want", Map.of(axe, 1), "deliver", Map.of("container", List.of(1, 64, 1)), "keep", List.of(LOG)));
        hub.tick(1);
        assertEquals(Goal.reachToUse(chest), call("goTo").args().getFirst());
        body.last().done("");
        hub.tick(2);
        assertEquals(List.of(chest, ContainerOp.PEEK, Map.of()), call("container").args());
        body.last().done("", Map.of());
        hub.tick(3);
        assertEquals(List.of(chest, ContainerOp.DEPOSIT, Map.of(axe, 2)), call("container").args());
        body.inventory(new Inventory(Map.of(LOG, 5), 34));
        body.last().done("", Map.of(axe, 2));
        hub.tick(4);
        assertEquals("done", state().get("stop"));
        assertEquals(Map.of(axe, 2), state().get("have"));
    }

    @Test
    void protectedCellsAreNeverBrokenAndKeptItemsAreNeverDelivered() {
        String axe = "minecraft:stone_axe";
        Cell chest = new Cell(1, 64, 1);
        world.set(chest, "minecraft:chest");
        body.inventory(new Inventory(Map.of(axe, 2, LOG, 5), 33));
        // The only log in sight is part of the house (protected); the logs in hand are kept for the build.
        start(Map.of("want", Map.of(axe, 1), "deliver", Map.of("container", List.of(1, 64, 1)), "keep", List.of(LOG),
            "protected_cells", List.of(List.of(8, 64, 0))));
        hub.tick(1);
        body.last().done("");
        hub.tick(2);
        body.last().done("", Map.of());
        hub.tick(3);
        assertEquals(List.of(chest, ContainerOp.DEPOSIT, Map.of(axe, 2)), call("container").args(), "kept logs stay in hand");
        body.inventory(new Inventory(Map.of(LOG, 5), 34));
        body.last().done("", Map.of(axe, 2));
        hub.tick(4);
        assertEquals("done", state().get("stop"));
        assertTrue(body.calls().stream().noneMatch(c -> c.op().equals("breakBlock")), "the house is not broken");
        assertEquals(LOG, BlockState.name(world.state(TARGET)), "still standing");
    }

    @Test
    void aProtectedCellIsTheOnlyLogAndIsLeftAlone() {
        start(Map.of("want", Map.of(LOG, 1), "explore_cap", 0, "protected_cells", List.of(List.of(8, 64, 0))));
        for (long tick = 1; tick <= 6; tick++) hub.tick(tick);
        assertTrue(body.calls().stream().noneMatch(c -> c.op().equals("breakBlock")), "the house is not broken");
        assertEquals("missing", state().get("stop"));
        assertEquals(LOG, BlockState.name(world.state(TARGET)), "still standing");
    }

    @Test
    void stripsAStoredLogInAClaimedSpot() {
        String axe = "minecraft:stone_axe", stripped = "minecraft:stripped_oak_log";
        floor();
        body.inventory(new Inventory(Map.of(axe, 1, LOG, 1), 34));
        start(Map.of("want", Map.of(stripped, 1)));
        hub.tick(1);
        Cell spot = ((Goal.Reach) call("goTo").args().getFirst()).target();
        assertEquals(Goal.reachToPlace(spot, LOG), call("goTo").args().getFirst());
        body.last().done("");
        hub.tick(2);
        assertEquals(List.of(spot, LOG), call("placeBlock").args());
        body.inventory(new Inventory(Map.of(axe, 1), 35));
        world.set(spot, LOG);
        body.last().done("");
        hub.tick(3);
        assertEquals(List.of(spot, axe), call("useBlock").args());
        world.set(spot, stripped);
        body.last().done("");
        hub.tick(4);
        call("breakBlock");
        world.set(spot, "minecraft:air");
        body.inventory(new Inventory(Map.of(axe, 1, stripped, 1), 34));
        body.last().done("");
        for (long tick = 5; tick < 8; tick++) hub.tick(tick);
        assertEquals("done", state().get("stop"));
    }

    @Test
    void noSourcesExploresWhenAllowed() {
        world.set(TARGET, "minecraft:air");
        start(Map.of("want", Map.of(LOG, 1), "explore_cap", 8));
        hub.tick(1);
        hub.tick(2);
        assertEquals(new Cell(8, 64, 0), ((Goal.Near) call("goTo").args().getFirst()).centre());
        world.set(TARGET, LOG);
        body.last().done("");
        hub.tick(3);
        assertEquals(Goal.reachToBreakAny(Set.of(TARGET)), call("goTo").args().getFirst());
    }

    @Test
    void onlyABodyThatMakesNoProgressStalls() {
        start(Map.of("want", Map.of(LOG, 1)));
        hub.tick(1);
        call("goTo");
        // A slow walk that advances is not a stall, however long it takes.
        for (long tick = 2; tick <= 1500; tick++) {
            if (tick % 90 == 0) body.pose(new Pose(0.5 + tick / 90.0, 64, 0.5, 0, 0, true));
            hub.tick(tick);
        }
        assertNull(state().get("stop"));
        assertEquals("bot", hub.claims().owner(ClaimKey.cell(TARGET), 1500).orElse(null), "held while it walks there");
        assertEquals("bot", hub.claims().owner(MineTargets.patchOf(TARGET), 1500).orElse(null));
        for (long tick = 1501; tick <= 4000; tick++) hub.tick(tick);
        assertEquals("stalled", state().get("stop"));
        assertEquals(0, hub.claims().size());
        assertFalse(body.busy());
    }

    @Test
    void aJobWhoseLastBodyStalledReportsWhatThatBodyHeld() {
        body.inventory(new Inventory(Map.of(LOG, 5), 35));
        start(Map.of("want", Map.of(LOG, 8)));
        for (long tick = 1; tick <= 4000; tick++) hub.tick(tick);
        assertEquals("FAILED", hub.snapshot("g").orElseThrow().get("status"));
        assertEquals("stalled", state().get("stop"));
        assertEquals(Map.of(LOG, 5), state().get("have"));
        assertEquals(Map.of(LOG, 3), state().get("short"));
    }

    @Test
    void bodiesThatLeaveOnTheSameTickAreSummedWhenNoneIsLeft() {
        var other = new ScriptedBody("bot2");
        body.inventory(new Inventory(Map.of(LOG, 2), 35));
        other.inventory(new Inventory(Map.of(LOG, 3), 35));
        start(Map.of("want", Map.of(LOG, 8)), List.of(body, other));
        hub.tick(1);
        hub.leave("g", "bot");
        hub.leave("g", "bot2");
        hub.tick(2);
        assertEquals("FAILED", hub.snapshot("g").orElseThrow().get("status"));
        assertEquals(Map.of(LOG, 5), state().get("have"));
        assertEquals(Map.of(LOG, 3), state().get("short"));
    }

    private static final Vitals DEAD = new Vitals(0, 20, 20, 0);

    /** Death with keepInventory off: the items lie on the ground, so the body's own inventory reads empty. */
    private void dieDroppingEverything(ScriptedBody who) {
        who.vitals(DEAD);
        who.inventory(new Inventory(Map.of(), 36));
    }

    /** Death with keepInventory on: the body keeps what it carried, so its inventory is not touched. */
    private void dieKeepingEverything(ScriptedBody who) {
        who.vitals(DEAD);
    }

    /** What a body dead with keepInventory off held lies on the ground: its inventory reads empty, and the job has nothing. */
    @Test
    void aBodyThatDiesWithKeepInventoryOffHasWhatItReallyHoldsWhichIsNothing() {
        body.inventory(new Inventory(Map.of(LOG, 5), 35));
        start(Map.of("want", Map.of(LOG, 8)));
        hub.tick(1);
        dieDroppingEverything(body);
        hub.tick(2);
        assertEquals("FAILED", hub.snapshot("g").orElseThrow().get("status"));
        assertEquals(Map.of(), state().get("have"));
        assertEquals(Map.of(LOG, 8), state().get("short"));
    }

    /** With keepInventory on the dead body still holds its items: the job counts them. */
    @Test
    void aBodyThatDiesWithKeepInventoryOnStillCountsItsItems() {
        body.inventory(new Inventory(Map.of(LOG, 5), 35));
        start(Map.of("want", Map.of(LOG, 8)));
        hub.tick(1);
        dieKeepingEverything(body);
        hub.tick(2);
        assertEquals("FAILED", hub.snapshot("g").orElseThrow().get("status"));
        assertEquals(Map.of(LOG, 5), state().get("have"));
        assertEquals(Map.of(LOG, 3), state().get("short"));
    }

    /** The body leaves in the same breath it dies, before the job's tick looks at its health: only its inventory tells. */
    @Test
    void aBodyThatLeavesRightAfterDyingIsCountedFromItsRealInventory() {
        body.inventory(new Inventory(Map.of(LOG, 5), 35));
        start(Map.of("want", Map.of(LOG, 8)));
        hub.tick(1);
        dieKeepingEverything(body);
        hub.leave("g", "bot");
        hub.tick(2);
        assertEquals(Map.of(LOG, 5), state().get("have"));
        assertEquals(Map.of(LOG, 3), state().get("short"));
    }

    @Test
    void aBodyThatLeavesRightAfterDyingWithKeepInventoryOffIsCountedAsEmpty() {
        body.inventory(new Inventory(Map.of(LOG, 5), 35));
        start(Map.of("want", Map.of(LOG, 8)));
        hub.tick(1);
        dieDroppingEverything(body);
        hub.leave("g", "bot");
        hub.tick(2);
        assertEquals(Map.of(), state().get("have"));
        assertEquals(Map.of(LOG, 8), state().get("short"));
    }

    /** The body has stood up again (full health) by the time it leaves: what it holds is what it holds, either way. */
    @Test
    void aBodyThatLeavesAfterRespawningWithKeepInventoryOnIsCountedFromItsRealInventory() {
        body.inventory(new Inventory(Map.of(LOG, 5), 35));
        start(Map.of("want", Map.of(LOG, 8)));
        hub.tick(1);
        dieKeepingEverything(body);
        body.vitals(Vitals.FULL);
        hub.leave("g", "bot");
        hub.tick(2);
        assertEquals(Map.of(LOG, 5), state().get("have"));
    }

    @Test
    void aBodyThatLeavesAfterRespawningWithKeepInventoryOffIsCountedFromItsRealInventory() {
        body.inventory(new Inventory(Map.of(LOG, 5), 35));
        start(Map.of("want", Map.of(LOG, 8)));
        hub.tick(1);
        dieDroppingEverything(body);
        body.vitals(Vitals.FULL);
        hub.leave("g", "bot");
        hub.tick(2);
        assertEquals(Map.of(), state().get("have"));
    }

    @Test
    void ofTwoLastBodiesWhatEachReallyHoldsCountsWhetherOneDiedWithKeepInventoryOffOrOn() {
        var other = new ScriptedBody("bot2");
        body.inventory(new Inventory(Map.of(LOG, 2), 35));
        other.inventory(new Inventory(Map.of(LOG, 3), 35));
        start(Map.of("want", Map.of(LOG, 8)), List.of(body, other));
        hub.tick(1);
        dieDroppingEverything(body);
        hub.leave("g", "bot2");
        hub.tick(2);
        assertEquals("FAILED", hub.snapshot("g").orElseThrow().get("status"));
        assertEquals(Map.of(LOG, 3), state().get("have"));
        assertEquals(Map.of(LOG, 5), state().get("short"));
    }

    @Test
    void ofTwoLastBodiesOneThatDiedKeepingItsInventoryCountsToo() {
        var other = new ScriptedBody("bot2");
        body.inventory(new Inventory(Map.of(LOG, 2), 35));
        other.inventory(new Inventory(Map.of(LOG, 3), 35));
        start(Map.of("want", Map.of(LOG, 8)), List.of(body, other));
        hub.tick(1);
        dieKeepingEverything(body);
        hub.leave("g", "bot2");
        hub.tick(2);
        assertEquals("FAILED", hub.snapshot("g").orElseThrow().get("status"));
        assertEquals(Map.of(LOG, 5), state().get("have"));
        assertEquals(Map.of(LOG, 3), state().get("short"));
    }

    @Test
    void aBodyThatDiesIsNamedDeadNotStalledAndLeavesTheJob() {
        start(Map.of("want", Map.of(LOG, 1)));
        hub.tick(1);
        body.vitals(DEAD);
        hub.tick(2);
        var event = hub.events(0).stream().filter(e -> e.type().equals("job_worker_stalled")).findFirst().orElseThrow();
        assertEquals("died", event.data().get("reason"));
        assertEquals("bot", event.data().get("body"));
        assertFalse(hub.running().contains("g"), "the only body is gone, so the job is over");
        assertEquals("died", state().get("stop"), "the job ends naming the death, not a stall");
    }

    @Test
    void aGatherRunOnAnotherJobsBodyLetsTheBodyGoItselfNotThroughTheHub() {
        // Run 20261207T031405937820Z: a build's restock errand stalled and its gather, running under the build's id,
        // took the builder out of the build through the hub, inside the build's own tick.
        var host = new Host();
        hub.register("host", (request, context) -> host.on(request, context));
        hub.start(new JobRequest("house", "host", Map.of()), feed(), List.of(body));
        hub.tick(1);
        body.vitals(DEAD);
        hub.tick(2);
        assertEquals(List.of(), host.left, "the body is still the host's");
        assertEquals(java.util.Optional.of("house"), hub.jobOf("bot"));
        assertEquals("FAILED", host.errand.status().name());
        assertEquals("died", host.errand.snapshot().get("stop"));
        assertTrue(hub.events(0).stream().noneMatch(e -> e.type().equals("job_left")), hub.events(0).toString());
    }

    /** A job that sends its one body on a gather errand, as a build's restock does (mcb-body GatherErrand). */
    private final class Host implements com.vulpine.mcb.core.job.Job {
        final List<String> left = new ArrayList<>();
        JobRequest request;
        com.vulpine.mcb.core.job.JobContext context;
        com.vulpine.mcb.core.job.Job errand;
        Body member;

        Host on(JobRequest request, com.vulpine.mcb.core.job.JobContext context) {
            this.request = request;
            this.context = context;
            return this;
        }

        @Override public String id() { return request.id(); }
        @Override public String kind() { return "host"; }
        @Override public com.vulpine.mcb.core.job.JobStatus status() { return com.vulpine.mcb.core.job.JobStatus.RUNNING; }
        @Override public Map<String, Object> snapshot() { return Map.of(); }
        @Override public void join(Body body) { member = body; }
        @Override public void leave(String bodyId) { left.add(bodyId); }
        @Override public void suspend(String bodyId, String reason) { }
        @Override public void resume(String bodyId) { }
        @Override public void cancel(String why) {}

        @Override
        public void tick(long tick) {
            if (errand == null) {
                errand = GatherJob.factory(GamePack.vanilla(), ReachFixtures::world)
                    .create(new JobRequest(id(), GatherJob.KIND, Map.of("want", Map.of(LOG, 1))), context);
                errand.join(member);
            }
            errand.tick(tick);
        }
    }

    @Test
    void theJobEndsWithWhatStoppedItsLastBody() {
        var other = new ScriptedBody("bot2");
        start(Map.of("want", Map.of(LOG, 1)), List.of(body, other));
        hub.tick(1);
        body.vitals(DEAD);
        hub.tick(2);
        other.vitals(DEAD);
        hub.tick(3);
        assertEquals("died", state().get("stop"), "both died, so the job died");
    }

    @Test
    void aBodyThatDiesDoesNotEndTheJobWhileAnotherIsAtWork() {
        var other = new ScriptedBody("bot2");
        start(Map.of("want", Map.of(LOG, 1)), List.of(body, other));
        hub.tick(1);
        body.vitals(DEAD);
        hub.tick(2);
        assertEquals("RUNNING", hub.snapshot("g").orElseThrow().get("status"));
        var event = hub.events(0).stream().filter(e -> e.type().equals("job_worker_stalled")).findFirst().orElseThrow();
        assertEquals("died", event.data().get("reason"));
    }

    @Test
    void whileABodyIsLeftOnlyTheBodiesPresentCount() {
        var other = new ScriptedBody("bot2");
        body.inventory(new Inventory(Map.of(LOG, 2), 35));
        other.inventory(new Inventory(Map.of(LOG, 3), 35));
        start(Map.of("want", Map.of(LOG, 8)), List.of(body, other));
        hub.tick(1);
        body.vitals(new Vitals(0, 20, 20, 0));
        hub.tick(2);
        assertEquals("RUNNING", hub.snapshot("g").orElseThrow().get("status"));
        assertEquals(Map.of(LOG, 3), state().get("have"));
        assertEquals(Map.of(LOG, 5), state().get("short"));
    }

    @Test
    void aDeliverWalkThatDigsSlowlyWithoutMovingIsNotTimedOut() {
        // Live run 20261201T154444725221Z: a step of four blocks dug by hand took about 640 ticks with the body
        // standing still; each block broken is the walk's progress, and the job must not cancel it at 600.
        String axe = "minecraft:stone_axe";
        Cell chest = new Cell(1, 64, 1);
        world.set(chest, "minecraft:chest");
        body.inventory(new Inventory(Map.of(axe, 2), 34));
        start(Map.of("want", Map.of(axe, 1), "deliver", Map.of("container", List.of(1, 64, 1))));
        hub.tick(1);
        assertEquals(Goal.reachToUse(chest), call("goTo").args().getFirst());
        int walks = body.calls().size();
        for (long tick = 2; tick <= 2000; tick++) {
            if (tick % 160 == 0) body.last().advance();
            hub.tick(tick);
        }
        assertNull(state().get("stop"));
        assertTrue(body.busy(), "the walk is still running");
        assertEquals(walks, body.calls().size(), "no cancel and no new walk");
        assertEquals(Goal.reachToUse(chest), call("goTo").args().getFirst());
        body.last().done("");
        hub.tick(2001);
        assertEquals(List.of(chest, ContainerOp.PEEK, Map.of()), call("container").args());
    }

    /** The walk to {@link #TARGET} ends where it can be broken from. */
    private void arrive() {
        body.pose(new Pose(5.5, 64, 0.5, 0, 0, true));
        body.last().done("");
    }

    private void floor() {
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) world.set(new Cell(x, 63, z), "minecraft:stone");
    }

    private void assertFurnace(FurnaceOrder expected, FurnaceState after) {
        assertEquals(expected, call("furnace").args().get(1));
        body.last().done("", after);
    }

    private ScriptedBody.Call call(String op) {
        var call = body.calls().getLast();
        assertEquals(op, call.op());
        return call;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> metrics() {
        return ((Map<String, Map<String, Object>>) state().get("bodies")).get(body.id());
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> state() {
        return (Map<String, Object>) hub.snapshot("g").orElseThrow().get("state");
    }
}
