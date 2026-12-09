package com.vulpine.mcb.core.supply;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Task.Status;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.SimWorld.DropMode;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ChestLidsAndFootholdGrabTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String DIRT = "minecraft:dirt";
    private static final String STONE = "minecraft:stone";

    @Test
    void chestLidsHandlesNullProtectedOthersDoubleChestAndPartialBlocks() {
        assertNull(ChestLids.blocker(null, new Cell(0, 64, 0), c -> false, c -> false, Set.of()));

        SimWorld w = new SimWorld();
        Cell left = new Cell(4, 64, 0), right = new Cell(5, 64, 0);
        w.putContainer(left, "minecraft:chest[facing=north,type=left,waterlogged=false]", Map.of());
        w.putContainer(right, "minecraft:chest[facing=north,type=right,waterlogged=false]", Map.of());
        assertNull(ChestLids.blocker(w, left, c -> false, c -> false, Set.of()));

        Cell leftUp = left.offset(0, 1, 0), rightUp = right.offset(0, 1, 0);
        w.set(leftUp, "minecraft:torch");
        w.set(rightUp, DIRT);
        // Prefers fullCube on right half over torch on left half
        ChestLids.Blocker hit = ChestLids.blocker(w, left, c -> false, c -> false, Set.of());
        assertEquals(new ChestLids.Blocker(rightUp, DIRT, false), hit);

        // Skipping rightUp falls back to partial torch on leftUp
        ChestLids.Blocker partial = ChestLids.blocker(w, left, c -> false, c -> false, Set.of(rightUp));
        assertEquals(new ChestLids.Blocker(leftUp, "minecraft:torch", false), partial);

        // Protected rightUp is skipped unless owned by another job
        assertEquals(partial, ChestLids.blocker(w, left, rightUp::equals, c -> false, Set.of()));
        ChestLids.Blocker others = ChestLids.blocker(w, left, rightUp::equals, rightUp::equals, Set.of());
        assertEquals(new ChestLids.Blocker(rightUp, DIRT, true), others);

        assertEquals(Body.BARE_HAND, ChestLids.breakTool(DIRT, Inventory.empty(36)));
        assertEquals("minecraft:wooden_pickaxe", ChestLids.breakTool(STONE,
            new Inventory(Map.of("minecraft:wooden_pickaxe", 1, "minecraft:diamond_pickaxe", 1), 34)));
        assertNull(ChestLids.breakTool(STONE, Inventory.empty(36)));
    }

    @Test
    void footholdGrabComputesSpendableTargetAndFiltersSafely() {
        Inventory mixed = new Inventory(Map.of(
            DIRT, 10,
            "minecraft:scaffolding", 4,
            "minecraft:chest", 5,
            "minecraft:sand", 8,
            "minecraft:iron_ore", 6,
            "minecraft:cobblestone", 6
        ), 30);
        assertEquals(16, FootholdGrab.spendable(mixed, Map.of(DIRT, 4)));
        assertEquals(4, FootholdGrab.targetFor(new Cell(0, 64, 0), new Cell(10, 64, 0)));
        assertEquals(10, FootholdGrab.targetFor(new Cell(0, 64, 0), new Cell(0, 74, 0)));
        assertEquals(24, FootholdGrab.targetFor(new Cell(0, 64, 0), new Cell(0, 120, 0)));
        assertNull(FootholdGrab.find(null, new Cell(0, 64, 0), new Cell(5, 64, 0), Inventory.empty(36),
            WalkRules.OPEN, c -> false, Set.of(), Set.of()));

        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-8, 63, -8), new Cell(8, 63, 8)), STONE);
        Cell feet = new Cell(0, 64, 0);
        Cell chest = new Cell(0, 74, 0);
        w.putContainer(chest, "minecraft:chest", Map.of());

        // Unsafe floor candidates: under feet, beside water, under sand, under solid stone wall, under torch, thin floor
        Cell underFeet = new Cell(0, 63, 0);
        Cell wet = new Cell(2, 64, 0);
        w.set(wet, DIRT);
        w.set(wet.offset(1, 0, 0), "minecraft:water");
        Cell sandy = new Cell(4, 64, 0);
        w.set(sandy, DIRT);
        w.set(sandy.offset(0, 1, 0), "minecraft:sand");
        Cell underWall = new Cell(-2, 64, 0);
        w.set(underWall, DIRT);
        w.set(underWall.offset(0, 1, 0), STONE);
        Cell torched = new Cell(0, 64, 3);
        w.set(torched, DIRT);
        w.set(torched.offset(0, 1, 0), "minecraft:torch");
        Cell thin = new Cell(0, 63, -3);
        w.set(thin, DIRT);
        w.set(thin.offset(0, -1, 0), "minecraft:air");
        // Stone floor block (needs pickaxe) and safe bank vs safe floor
        Cell cobbleBank = new Cell(1, 64, 1);
        w.set(cobbleBank, "minecraft:cobblestone");
        Cell dirtFloor = new Cell(0, 63, 2);
        w.set(dirtFloor, "minecraft:grass_block");
        w.set(dirtFloor.offset(0, -1, 0), STONE);
        Cell dirtBank = new Cell(-4, 64, 0);
        w.set(dirtBank, "minecraft:coarse_dirt");

        Inventory withPick = new Inventory(Map.of("minecraft:wooden_pickaxe", 1), 35);
        // Bank dirt beats floor grass and cobble bank when unreserved
        var pick1 = FootholdGrab.find(w, feet, chest, withPick, WalkRules.OPEN, c -> false, Set.of(chest), Set.of(underFeet));
        assertNotNull(pick1);
        assertEquals(dirtBank, pick1.cell());
        assertEquals("minecraft:coarse_dirt", pick1.dropItem());

        // With coarse_dirt reserved > held (0 < 5), coarse_dirt is skipped and cobbleBank (tier 1) beats grass floor if cobble is unreserved,
        // or dirtFloor beats cobbleBank if tier 0 unreserved vs bank tier 1 unreserved? Wait: bank comes before floor!
        WalkRules reserveCoarse = WalkRules.OPEN.withReserved(Map.of("minecraft:coarse_dirt", 5));
        var pick2 = FootholdGrab.find(w, feet, chest, withPick, reserveCoarse, c -> false, Set.of(chest), Set.of());
        assertNotNull(pick2);
        assertEquals(cobbleBank, pick2.cell());

        // Without pickaxe, cobbleBank is unharvestable so grass floor wins and none of wet/sandy/wall/torched/thin match
        var pick3 = FootholdGrab.find(w, feet, chest, Inventory.empty(36), reserveCoarse, c -> false, Set.of(chest), Set.of());
        assertNotNull(pick3);
        assertEquals(dirtFloor, pick3.cell());
        assertEquals(DIRT, pick3.dropItem());

        // With grass dirt also skipped, none of the unsafe candidates may be chosen
        assertNull(FootholdGrab.find(w, feet, chest, Inventory.empty(36), reserveCoarse, c -> false, Set.of(chest), Set.of(dirtFloor)));

        // Full inventory rejects fresh items, allows stacking onto partial stack
        Inventory fullNoDirt = new Inventory(Map.of(STONE, 64), 0);
        assertNull(FootholdGrab.find(w, feet, chest, fullNoDirt, WalkRules.OPEN, c -> false, Set.of(chest), Set.of()));
        Inventory fullPartialCoarse = new Inventory(Map.of("minecraft:coarse_dirt", 3), 0);
        assertEquals(dirtBank, FootholdGrab.find(w, feet, chest, fullPartialCoarse, WalkRules.OPEN, c -> false, Set.of(chest), Set.of()).cell());

        // Landing traces down to floor
        Cell midAir = new Cell(-4, 66, 0);
        assertEquals(new Cell(-4, 65, 0), FootholdGrab.landing(w, midAir));
    }

    @ParameterizedTest
    @EnumSource(DropMode.class)
    void peekCrossesAChasmByGrabbingNearbyDirtWhenEmptyHanded(DropMode mode) {
        Rig rig = new Rig();
        rig.world.drops(mode);
        // Carve a 3-block deep chasm between x=4 and x=7 (platform near chest is x=8..12)
        for (int x = 4; x <= 6; x++) {
            for (int z = -5; z <= 25; z++) {
                rig.world.set(new Cell(x, 63, z), "minecraft:air");
            }
        }
        rig.world.fill(Box.of(new Cell(-4, 64, -1), new Cell(-1, 64, 2)), DIRT);
        Cell chest = rig.unknown(new Cell(10, 64, 0), PLANKS, 12);
        Seen b0 = rig.body("b0", new Cell(0, 64, 0));

        Peek p = rig.ledger.peek(b0, chest);
        assertEquals(Status.DONE, rig.ticker().run(3000, t -> {}, p)[0], p.reason());
        assertTrue(rig.ledger.container(chest).orElseThrow().known());
        assertEquals(Map.of(PLANKS, 12), rig.ledger.container(chest).orElseThrow().contents());
    }

    @Test
    void peekReachesAnElevatedChestViaGrabPickupAndWaitInEntityDropMode() {
        Rig rig = new Rig();
        rig.world.drops(DropMode.ENTITIES);
        rig.world.fill(Box.of(new Cell(-5, 63, -2), new Cell(-2, 63, 2)), DIRT);
        rig.world.fill(Box.of(new Cell(-5, 62, -2), new Cell(-2, 62, 2)), STONE);
        Cell floating = rig.unknown(new Cell(6, 72, 0), PLANKS, 8);
        Seen b0 = rig.body("b0", new Cell(0, 64, 0));

        Peek p = rig.ledger.peek(b0, floating);
        assertEquals(Status.DONE, rig.ticker().run(4000, t -> {}, p)[0], p.reason());
        assertEquals(Map.of(PLANKS, 8), rig.ledger.container(floating).orElseThrow().contents());
    }

    @Test
    void chestLidsIgnoresWaterAndLavaAboveChest() {
        SimWorld w = new SimWorld();
        Cell single = new Cell(2, 64, 0);
        w.putContainer(single, "minecraft:chest[facing=north,type=single,waterlogged=true]", Map.of());
        for (String liquid : Set.of("minecraft:water", "minecraft:water[level=0]", "minecraft:lava")) {
            w.set(single.offset(0, 1, 0), liquid);
            assertNull(ChestLids.blocker(w, single, c -> false, c -> false, Set.of()), liquid);
        }

        Cell left = new Cell(6, 64, 0), right = new Cell(7, 64, 0);
        w.putContainer(left, "minecraft:chest[facing=north,type=left,waterlogged=true]", Map.of());
        w.putContainer(right, "minecraft:chest[facing=north,type=right,waterlogged=true]", Map.of());
        w.set(left.offset(0, 1, 0), "minecraft:water[level=0]");
        w.set(right.offset(0, 1, 0), DIRT);
        assertEquals(new ChestLids.Blocker(right.offset(0, 1, 0), DIRT, false),
            ChestLids.blocker(w, left, c -> false, c -> false, Set.of()));
    }

    @Test
    void containerRunSkipsFootholdGrabWhenWalkFailsTooDeepToDive() {
        Rig rig = new Rig();
        rig.world.fill(Box.of(new Cell(-4, 64, -1), new Cell(-1, 64, 2)), DIRT);
        Cell chest = rig.unknown(new Cell(10, 40, 0), PLANKS, 8);
        ScriptedBody bot = new ScriptedBody("s");
        rig.ledger.track(bot);
        bot.onCall(call -> {
            if (call.op().equals("goTo")) call.handle().fail("unreachable", "end=0.50,62.50,0.50 motor=too_deep_to_dive");
        });

        Peek p = rig.ledger.peek(bot, chest);
        Status status = Status.RUNNING;
        for (int t = 1; t <= 20 && status == Status.RUNNING; t++) status = p.tick(t);

        assertEquals(Status.FAILED, status);
        assertEquals("unreachable", p.reason());
        assertEquals(1, bot.calls().stream().filter(c -> c.op().equals("goTo")).count());
        assertEquals(0, bot.calls().stream().filter(c -> c.op().equals("breakBlock")).count(),
            "must not grab dirt when chest is too_deep_to_dive");
    }

    @Test
    void containerRunRetriesClearBreakOnceOnDrowningThenFailsCleanlyOnSecondDrowning() {
        Rig retryRig = new Rig();
        Cell retryChest = retryRig.unknown(new Cell(10, 64, 0), PLANKS, 8);
        retryRig.world.set(retryChest.offset(0, 1, 0), DIRT);
        ScriptedBody retryBot = new ScriptedBody("s");
        retryRig.ledger.track(retryBot);
        AtomicInteger breaks = new AtomicInteger();
        retryBot.onCall(call -> {
            switch (call.op()) {
                case "goTo" -> call.handle().done("arrived");
                case "container" -> {
                    if (!BlockState.isAir(retryRig.world.state(retryChest.offset(0, 1, 0)))) {
                        call.handle().fail("cannot_open", "lid blocked");
                    } else {
                        call.handle().done("", retryRig.contents(retryChest));
                    }
                }
                case "breakBlock" -> {
                    if (breaks.incrementAndGet() == 1) {
                        call.handle().fail("drowning", "low air while breaking");
                    } else {
                        retryRig.world.set((Cell) call.args().getFirst(), "minecraft:air");
                        call.handle().done("");
                    }
                }
                default -> call.handle().fail("unsupported", call.op());
            }
        });
        Peek retryPeek = retryRig.ledger.peek(retryBot, retryChest);
        Status s1 = Status.RUNNING;
        for (int t = 1; t <= 40 && s1 == Status.RUNNING; t++) s1 = retryPeek.tick(t);
        assertEquals(Status.DONE, s1, retryPeek.reason());
        assertEquals(2, breaks.get());
        assertEquals(Map.of(PLANKS, 8), retryRig.ledger.container(retryChest).orElseThrow().contents());

        Rig failRig = new Rig();
        Cell failChest = failRig.unknown(new Cell(10, 64, 0), PLANKS, 8);
        failRig.world.set(failChest.offset(0, 1, 0), DIRT);
        ScriptedBody failBot = new ScriptedBody("s");
        failRig.ledger.track(failBot);
        AtomicInteger failBreaks = new AtomicInteger();
        failBot.onCall(call -> {
            switch (call.op()) {
                case "goTo" -> call.handle().done("arrived");
                case "container" -> call.handle().fail("cannot_open", "lid blocked");
                case "breakBlock" -> {
                    failBreaks.incrementAndGet();
                    call.handle().fail("drowning", "low air while breaking");
                }
                default -> call.handle().fail("unsupported", call.op());
            }
        });
        Peek failPeek = failRig.ledger.peek(failBot, failChest);
        Status s2 = Status.RUNNING;
        for (int t = 1; t <= 40 && s2 == Status.RUNNING; t++) s2 = failPeek.tick(t);
        assertEquals(Status.FAILED, s2);
        assertEquals(2, failBreaks.get());
    }
}
