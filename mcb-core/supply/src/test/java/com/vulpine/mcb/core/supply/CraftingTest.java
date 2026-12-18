package com.vulpine.mcb.core.supply;

import static com.vulpine.mcb.core.supply.Rig.MID;
import static com.vulpine.mcb.core.supply.Rig.NEAR;
import static com.vulpine.mcb.core.supply.Rig.PLANKS;
import static com.vulpine.mcb.core.supply.Rig.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.Recipe.Ingredient;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.job.Task.Status;
import com.vulpine.mcb.core.sim.SimHuman;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Fetch ends short -> Crafting: stock into lanterns, one shared table, never eating the job's need. */
class CraftingTest {
    private static final String LANTERN = "minecraft:lantern";
    private static final String NUGGET = "minecraft:iron_nugget";
    private static final String TORCH = "minecraft:torch";
    private static final String INGOT = "minecraft:iron_ingot";
    private static final String COAL = "minecraft:coal";
    private static final String LOG = "minecraft:oak_log";
    private static final String STICK = "minecraft:stick";
    private static final String TABLE = ItemIds.CRAFTING_TABLE;
    private static final Cell SPOT = new Cell(12, 64, 4);
    private static final Cell SPOT2 = new Cell(12, 64, 6);

    private Rig rig;
    private Seen a;
    private Ticker clock;

    @BeforeEach
    void setUp() {
        rig = new Rig();
        a = rig.body("a");
        clock = rig.ticker();
    }

    private List<Seen.Call> placements(Seen... bodies) {
        List<Seen.Call> out = new ArrayList<>();
        for (Seen b : bodies) out.addAll(b.calls("placeBlock"));
        return out;
    }

    /** The placements that went through (the simulator refuses a bad spot, and the request is still written down). */
    private List<Seen.Call> placed(Seen... bodies) {
        return placements(bodies).stream().filter(c -> c.result().status() == Action.Status.DONE).toList();
    }

    private Optional<Cell> table() {
        return rig.ledger.station(Station.CRAFTING_TABLE);
    }

    // ---- one body ----

    @Test
    void theWalksToTheTablesSpotAndToTheTableKeepTheJobsRules() {
        WalkRules rules = WalkRules.OPEN.withProtected(Set.of(new Cell(6, 63, 2)));
        rig.ledger.walkRules(() -> rules);
        rig.spotsAt(SPOT);
        rig.known(NEAR, NUGGET, 8, TORCH, 1, PLANKS, 4);

        assertEquals(Status.DONE, clock.run(rig.ledger.fetch(a, map(LANTERN, 1))));

        assertEquals(1, a.count(LANTERN));
        assertEquals(Set.of(rules.withPurpose("chest"), rules.withPurpose("station"), rules.withPurpose("craft")),
            Set.copyOf(a.calls("goTo").stream().map(c -> c.args().get(1)).toList()), "the job's rules, each walk tagged with what it is for");
        assertTrue(a.calls("goTo").size() >= 3, "to the chest, to the spot, to the table");
    }

    @Test
    void lanternFromChestStockAtAStandingTable() {
        Cell standing = new Cell(5, 64, 5);
        rig.world.set(standing, TABLE);
        rig.ledger.noteStation(Station.CRAFTING_TABLE, standing);
        rig.known(NEAR, NUGGET, 16, TORCH, 2);
        Fetch f = rig.ledger.fetch(a, map(LANTERN, 2));

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(2, a.count(LANTERN));
        assertEquals(map(LANTERN, 2), f.result().got());
        assertTrue(f.result().shortBy().isEmpty());
        assertEquals(List.of(List.of(LANTERN, 2, standing)), a.calls("craft").stream().map(Seen.Call::args).toList());
        assertTrue(a.calls("goTo").stream().anyMatch(c -> c.args().get(0).equals(Goal.reachToUse(standing))));
        assertTrue(placements(a).isEmpty());
        assertTrue(rig.ledger.shortfall().isEmpty());
    }

    @Test
    void fullChainFromIngotCoalLogAndPlanksPlacesANewTable() {
        rig.spotsAt(SPOT);
        rig.known(NEAR, INGOT, 1, COAL, 1, LOG, 1, PLANKS, 2);
        Fetch f = rig.ledger.fetch(a, map(LANTERN, 1));

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(1, a.count(LANTERN));
        assertTrue(f.result().shortBy().isEmpty());
        assertEquals(1, placements(a).size());
        assertEquals(List.of(SPOT, TABLE), placements(a).getFirst().args());
        assertEquals(Optional.of(SPOT), table());
        assertTrue(rig.claims.owner(ClaimKey.station(SPOT), clock.tick()).isEmpty());
        assertEquals(0, a.count(TABLE));
    }

    @Test
    void aTableInStockIsPlacedWithoutCraftingAnother() {
        rig.spotsAt(SPOT);
        rig.known(NEAR, NUGGET, 8, TORCH, 1, TABLE, 1);
        Fetch f = rig.ledger.fetch(a, map(LANTERN, 1));

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(1, a.count(LANTERN));
        assertEquals(1, placements(a).size());
        assertTrue(a.calls("craft").stream().noneMatch(c -> c.args().get(0).equals(TABLE)));
    }

    @Test
    void craftingTheOwnInventoryGridNeedsNoTable() {
        rig.known(NEAR, LOG, 10);
        Fetch f = rig.ledger.fetch(a, map(PLANKS, 8));

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(8, a.count(PLANKS));
        assertTrue(f.result().shortBy().isEmpty());
        assertTrue(placements(a).isEmpty());
        assertEquals(null, a.calls("craft").getFirst().args().get(2));
        assertTrue(rig.ledger.shortfall().isEmpty());
    }

    // ---- shared tables ----

    @Test
    void twoBodiesShareOneCraftingTable() {
        Seen b = rig.body("b");
        rig.spotsAt(SPOT, SPOT2);
        rig.known(NEAR, NUGGET, 16, TORCH, 2, PLANKS, 20);
        Fetch fa = rig.ledger.fetch(a, map(LANTERN, 1));
        Fetch fb = rig.ledger.fetch(b, map(LANTERN, 1));

        Status[] end = clock.run(5000, t -> {}, fa, fb);

        assertEquals(Status.DONE, end[0]);
        assertEquals(Status.DONE, end[1]);
        assertEquals(1, a.count(LANTERN));
        assertEquals(1, b.count(LANTERN));
        assertEquals(1, placements(a, b).size());
        assertEquals(1, a.calls("craft").stream().filter(c -> c.args().get(0).equals(LANTERN)).count());
        assertEquals(1, b.calls("craft").stream().filter(c -> c.args().get(0).equals(LANTERN)).count());
        assertEquals(Optional.of(SPOT), table());
    }

    @Test
    void threeBodiesStillShareOneTable() {
        Seen b = rig.body("b");
        Seen c = rig.body("c");
        rig.spotsAt(SPOT, SPOT2);
        rig.known(NEAR, NUGGET, 24, TORCH, 3, PLANKS, 20);
        Fetch fa = rig.ledger.fetch(a, map(LANTERN, 1));
        Fetch fb = rig.ledger.fetch(b, map(LANTERN, 1));
        Fetch fc = rig.ledger.fetch(c, map(LANTERN, 1));

        Status[] end = clock.run(5000, t -> {}, fa, fb, fc);

        for (Status s : end) assertEquals(Status.DONE, s);
        assertEquals(1, placements(a, b, c).size());
        assertEquals(3, a.count(LANTERN) + b.count(LANTERN) + c.count(LANTERN));
        assertTrue(fa.result().shortBy().isEmpty() && fb.result().shortBy().isEmpty()
            && fc.result().shortBy().isEmpty());
    }

    /** Both bodies carry a table and everything else, so both plan to place one on the same tick. */
    @Test
    void twoBodiesPlanningAPlacementOnTheSameTickPlaceExactlyOneTable() {
        Seen b = rig.body("b");
        a.give(NUGGET, 8).give(TORCH, 1).give(TABLE, 1);
        b.give(NUGGET, 8).give(TORCH, 1).give(TABLE, 1);
        rig.spotsAt(SPOT, SPOT2);
        rig.known(NEAR);
        Fetch fa = rig.ledger.fetch(a, map(LANTERN, 1));
        Fetch fb = rig.ledger.fetch(b, map(LANTERN, 1));

        Status[] end = clock.run(5000, t -> {}, fa, fb);

        assertEquals(Status.DONE, end[0]);
        assertEquals(Status.DONE, end[1]);
        assertEquals(1, placed(a, b).size(), "tables placed: " + placements(a, b));
        assertEquals(1, tablesInWorld());
        assertEquals(1, a.count(LANTERN));
        assertEquals(1, b.count(LANTERN));
        // The body that did not place keeps its table and crafts at the other's.
        assertEquals(1, a.count(TABLE) + b.count(TABLE));
        Cell placedAt = (Cell) placed(a, b).getFirst().args().getFirst();
        assertEquals(Optional.of(placedAt), table());
        for (Seen who : List.of(a, b)) {
            assertEquals(List.of(placedAt), who.calls("craft").stream().map(c -> c.args().get(2)).toList());
        }
        assertTrue(rig.claims.keysOf("a", clock.tick()).isEmpty() && rig.claims.keysOf("b", clock.tick()).isEmpty());
    }

    private int tablesInWorld() {
        int n = 0;
        for (Cell c : Rig.FLOOR.grow(5)) {
            String s = rig.world.state(c);
            if (s != null && s.startsWith(TABLE)) n++;
        }
        return n;
    }

    @Test
    void aBodyWaitsWhileAnotherHoldsThePlacementThenTakesOverWhenItExpires() {
        rig.spotsAt(SPOT);
        rig.known(NEAR, NUGGET, 8, TORCH, 1, PLANKS, 8);
        rig.claims.claim(ClaimKey.station(SPOT), "ghost", 0, 100);
        rig.ledger.markPlacing(Station.CRAFTING_TABLE, SPOT);
        Fetch f = rig.ledger.fetch(a, map(LANTERN, 1));

        long[] placedAt = {-1};
        Status[] end = clock.run(5000, t -> {
            if (placedAt[0] < 0 && !placements(a).isEmpty()) placedAt[0] = t;
        }, f);

        assertEquals(Status.DONE, end[0]);
        assertEquals(1, a.count(LANTERN));
        assertTrue(placedAt[0] >= 100, "placed while the ghost held the spot: " + placedAt[0]);
        assertEquals(Optional.of(SPOT), table());
    }

    // ---- choosing spots ----

    @Test
    void theSpotSearchSkipsProtectedCells() {
        rig.spotsAt(SPOT, SPOT2);
        rig.ledger.protect(c -> c.equals(SPOT));
        rig.known(NEAR, NUGGET, 8, TORCH, 1, PLANKS, 4);
        Fetch f = rig.ledger.fetch(a, map(LANTERN, 1));

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(List.of(SPOT2, TABLE), placements(a).getFirst().args());
        assertEquals(1, placements(a).size());
        assertTrue(rig.asked.stream().anyMatch(t -> t.contains(SPOT)));
    }

    @Test
    void aFailedPlacementTriesAnotherSpot() {
        rig.sim.addHuman(SimHuman.scripted("person", SPOT)); // nothing is placed where someone stands
        rig.spotsAt(SPOT, SPOT2);
        rig.known(NEAR, NUGGET, 8, TORCH, 1, PLANKS, 4);
        Fetch f = rig.ledger.fetch(a, map(LANTERN, 1));

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(2, placements(a).size());
        assertEquals(Optional.of(SPOT2), table());
        assertEquals(1, a.count(LANTERN));
        assertTrue(rig.claims.owner(ClaimKey.station(SPOT), clock.tick()).isEmpty());
    }

    @Test
    void noFreeSpotLeavesTheLanternsShortAndReportedOnce() {
        List<Map<String, Integer>> heard = new ArrayList<>();
        rig.ledger.onShortfall(heard::add);
        rig.known(NEAR, NUGGET, 8, TORCH, 1, PLANKS, 4);
        Fetch f = rig.ledger.fetch(a, map(LANTERN, 1));

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(map(LANTERN, 1), f.result().shortBy());
        assertEquals(List.of(map(LANTERN, 1)), heard);
        assertTrue(placements(a).isEmpty());
        assertEquals(Status.DONE, clock.run(rig.ledger.fetch(a, map(LANTERN, 1))));
        assertEquals(1, heard.size());
    }

    @Test
    void givesUpAfterFourSpotsThatCannotBePlacedOn() {
        Cell[] spots = new Cell[6];
        for (int i = 0; i < spots.length; i++) {
            spots[i] = new Cell(12, 64, 10 + 2 * i);
            rig.sim.addHuman(SimHuman.scripted("person" + i, spots[i]));
        }
        rig.spotsAt(spots);
        rig.known(NEAR, NUGGET, 8, TORCH, 1, PLANKS, 4);
        Fetch f = rig.ledger.fetch(a, map(LANTERN, 1));

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(4, placements(a).size());
        assertEquals(map(LANTERN, 1), f.result().shortBy());
        assertEquals(map(LANTERN, 1), rig.ledger.shortfall());
        assertTrue(table().isEmpty());
    }

    // ---- what crafting may use ----

    @Test
    void craftingNeverConsumesWhatTheJobStillHasToPlace() {
        rig.known(NEAR, PLANKS, 10);
        rig.ledger.setNeed(map(PLANKS, 10));
        Fetch f = rig.ledger.fetch(a, map(STICK, 4));

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(map(STICK, 4), f.result().shortBy());
        assertTrue(a.calls("craft").isEmpty());
        assertEquals(map(STICK, 4), rig.ledger.shortfall());
        assertEquals(0, a.count(PLANKS));
    }

    @Test
    void craftingMayUseWhatIsBeyondTheNeed() {
        rig.known(NEAR, PLANKS, 12);
        rig.ledger.setNeed(map(PLANKS, 10));
        Fetch f = rig.ledger.fetch(a, map(STICK, 4));

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(4, a.count(STICK));
        assertEquals(0, a.count(PLANKS));
        assertEquals(10, rig.count(NEAR, PLANKS));
    }

    @Test
    void aLanternWithOnlyRawIronIsShortAndReportedOnce() {
        List<Map<String, Integer>> heard = new ArrayList<>();
        rig.ledger.onShortfall(heard::add);
        rig.spotsAt(SPOT);
        rig.known(NEAR, "minecraft:raw_iron", 5, TORCH, 1, PLANKS, 8);
        Fetch f = rig.ledger.fetch(a, map(LANTERN, 1));

        assertEquals(Status.DONE, clock.run(f));
        assertEquals(Status.DONE, clock.run(rig.ledger.fetch(a, map(LANTERN, 1))));

        assertEquals(map(LANTERN, 1), f.result().shortBy());
        assertTrue(a.calls("craft").isEmpty());
        assertTrue(placements(a).isEmpty());
        assertEquals(List.of(map(LANTERN, 1)), heard);
    }

    // ---- the whole crew's stock, not one body's ----

    private static final String COBBLE = "minecraft:cobblestone";
    private static final String FURNACE = "minecraft:furnace";

    @Test
    void aBodysSpareIsWhatItCarriesBeyondWhatTheRestOfTheCrewDoesNotCover() {
        Seen b = rig.body("b");
        assertEquals(0, Crafting.spareCarried(rig.ledger, "a", TABLE), "carries none");

        a.give(TABLE, 1);
        assertEquals(1, Crafting.spareCarried(rig.ledger, "a", TABLE), "nothing is to be placed");

        rig.ledger.setNeed(map(TABLE, 1));
        assertEquals(0, Crafting.spareCarried(rig.ledger, "a", TABLE), "the only table is the job's");

        b.give(TABLE, 1);
        int aSpare = Crafting.spareCarried(rig.ledger, "a", TABLE);
        int bSpare = Crafting.spareCarried(rig.ledger, "b", TABLE);
        assertEquals(1, aSpare + bSpare, "two bodies together have only one table to spare");
        assertEquals(0, aSpare);
        assertEquals(1, bSpare);

        rig.ledger.setNeed(map(TABLE, 2));
        assertEquals(0, Crafting.spareCarried(rig.ledger, "a", TABLE), "each keeps its own for the need of two");
        assertEquals(0, Crafting.spareCarried(rig.ledger, "b", TABLE));
    }

    @Test
    void twoBodiesNeverBothCountTheSameSurplusAsSpare() {
        Seen b = rig.body("b");
        a.give(COBBLE, 16);
        b.give(COBBLE, 16);
        rig.ledger.setNeed(map(COBBLE, 16));

        int total = Crafting.spareCarried(rig.ledger, "a", COBBLE) + Crafting.spareCarried(rig.ledger, "b", COBBLE);
        assertEquals(16, total, "sum over all bodies equals the crew's real surplus");
        assertEquals(16, Crafting.pool(rig.ledger, "a", Set.of(), false, Map.of(), 0).getOrDefault(COBBLE, 0)
            + Crafting.pool(rig.ledger, "b", Set.of(), false, Map.of(), 0).getOrDefault(COBBLE, 0));
    }

    @Test
    void stockInChestsCoversTheNeedBeforeABodysOwnDoes() {
        rig.known(NEAR, TABLE, 1);
        a.give(TABLE, 1);
        rig.ledger.setNeed(map(TABLE, 1));

        assertEquals(1, Crafting.spareCarried(rig.ledger, "a", TABLE));
    }

    @Test
    void whatTheCrewMatesCarryCountsTowardTheNeedWhenPoolingForACraft() {
        Seen b = rig.body("b");
        a.give(COBBLE, 8);
        b.give(COBBLE, 8);
        rig.ledger.setNeed(map(COBBLE, 8));

        assertEquals(8, Crafting.pool(rig.ledger, "a", Set.of(), false, Map.of(), 0).getOrDefault(COBBLE, 0)
            + Crafting.pool(rig.ledger, "b", Set.of(), false, Map.of(), 0).getOrDefault(COBBLE, 0));
    }

    @Test
    void chestStockIsStillKeptBackForTheNeedWhenItIsPartOfThePool() {
        rig.known(NEAR, COBBLE, 8);
        rig.ledger.setNeed(map(COBBLE, 8));

        assertFalse(Crafting.pool(rig.ledger, "a", Set.of(), true, Map.of(), 0).containsKey(COBBLE));
    }

    @Test
    void chestStockCoversTheNeedForTheBodyThatCarriesWhenTheChestIsNotPooled() {
        a.give(COBBLE, 8);
        rig.known(NEAR, COBBLE, 8);
        rig.ledger.setNeed(map(COBBLE, 8));

        assertEquals(8, Crafting.pool(rig.ledger, "a", Set.of(), false, Map.of(), 0).get(COBBLE));
    }

    /** A crewmate carries its own spare beyond the job's chest share, or chest spare beyond what chests need. */
    @Test
    void aFurnaceIsCraftedFromChestCobblestoneWhileACrewmateCarriesTheJobsShare() {
        Seen b = rig.body("b");
        b.give(COBBLE, 8);
        Cell standing = new Cell(5, 64, 5);
        rig.world.set(standing, TABLE);
        rig.ledger.noteStation(Station.CRAFTING_TABLE, standing);
        rig.known(NEAR, COBBLE, 16);
        rig.ledger.setNeed(map(COBBLE, 8));
        Fetch f = rig.ledger.fetch(a, map(FURNACE, 1));

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(1, a.count(FURNACE));
        assertEquals(8, b.count(COBBLE), "the crewmate's share is untouched");
        assertEquals(8, rig.count(NEAR, COBBLE), "need stays covered in the chest");
    }

    @Test
    void quantityHoldLeavesExactlyTheReservedAmountForSmelting() {
        Cell standing = new Cell(5, 64, 5);
        rig.world.set(standing, TABLE);
        rig.ledger.noteStation(Station.CRAFTING_TABLE, standing);
        rig.known(NEAR, COBBLE, 20);

        assertEquals(null, Crafting.start(rig.ledger, a, map(FURNACE, 1), map(COBBLE, 14), Set.of(COBBLE, FURNACE), 0),
            "only 6 left after holding 14: not enough for a furnace");

        Crafting task = Crafting.start(rig.ledger, a, map(FURNACE, 1), map(COBBLE, 12), Set.of(COBBLE, FURNACE), 0);
        assertEquals(Status.DONE, clock.run(task));
        assertEquals(1, a.count(FURNACE));
        assertEquals(12, rig.count(NEAR, COBBLE), "smelting input stays untouched in the chest");
    }

    // ---- failures ----

    @Test
    void aCraftThatKeepsFailingEndsTheFetchShortAfterTwoTries() {
        rig.book.add(new Recipe("custom:thing", List.of(Ingredient.of(NUGGET, 1)), "minecraft:thing", 1,
            Station.INVENTORY));
        rig.known(NEAR, NUGGET, 4);
        Fetch f = rig.ledger.fetch(a, map("minecraft:thing", 1));

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(2, a.calls("craft").size());
        assertEquals(map("minecraft:thing", 1), f.result().shortBy());
        assertFalse(rig.ledger.shortfall().isEmpty());
    }

    @Test
    void cancellingDuringCraftingFailsTheFetch() {
        rig.known(NEAR, LOG, 10);
        Fetch f = rig.ledger.fetch(a, map(PLANKS, 8));
        for (int i = 0; i < 3; i++) clock.once(t -> {}, f);

        f.cancel();

        assertEquals(Status.FAILED, f.tick(99));
        assertEquals("cancelled", f.reason());
    }

    @Test
    void aMissingTableThatCannotBeMadeEndsShortWithoutWalking() {
        rig.spotsAt(SPOT);
        rig.known(NEAR, NUGGET, 8, TORCH, 1, PLANKS, 3);
        Fetch f = rig.ledger.fetch(a, map(LANTERN, 1));

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(map(LANTERN, 1), f.result().shortBy());
        assertEquals(map(LANTERN, 1), rig.ledger.shortfall());
        assertTrue(a.calls("craft").isEmpty());
    }

    private static final List<String> EXTRA_DETAILS = List.of(
        "minecraft:white_carpet", "minecraft:orange_carpet", "minecraft:magenta_carpet", "minecraft:light_blue_carpet",
        "minecraft:yellow_carpet", "minecraft:lime_carpet", "minecraft:pink_carpet", "minecraft:gray_carpet",
        "minecraft:light_gray_carpet", "minecraft:cyan_carpet", "minecraft:purple_carpet", "minecraft:blue_carpet",
        "minecraft:brown_carpet", "minecraft:green_carpet", "minecraft:red_carpet", "minecraft:black_carpet",
        "minecraft:oak_trapdoor", "minecraft:spruce_trapdoor", "minecraft:birch_trapdoor", "minecraft:jungle_trapdoor",
        "minecraft:acacia_trapdoor", "minecraft:dark_oak_trapdoor", "minecraft:cherry_trapdoor"
    );

    @Test
    void fullInventoryOfDetailsStillCraftsLanternsByStashingMinimalDetails() {
        Cell standing = new Cell(5, 64, 5);
        rig.world.set(standing, TABLE);
        rig.ledger.noteStation(Station.CRAFTING_TABLE, standing);
        rig.known(NEAR, INGOT, 18, COAL, 5, LOG, 1);
        rig.known(MID);

        a.give("minecraft:iron_pickaxe", 1).give("minecraft:iron_axe", 1)
            .give("minecraft:iron_shovel", 1).give("minecraft:diamond_shovel", 1).give("minecraft:stone_shovel", 1)
            .give("minecraft:iron_hoe", 1).give("minecraft:cooked_beef", 16)
            .give("minecraft:scaffolding", 49).give("minecraft:dirt", 1)
            .give(STICK, 4)
            .give("minecraft:oak_sapling", 4).give("minecraft:flint", 1).give("minecraft:bone", 1);
        Map<String, Integer> need = new LinkedHashMap<>();
        for (String item : EXTRA_DETAILS) {
            a.give(item, 1);
            need.put(item, 1);
        }
        rig.ledger.setNeed(need);
        assertEquals(0, a.inventory().freeSlots());

        Fetch f = rig.ledger.fetch(a, map(LANTERN, 20));
        assertEquals(Status.DONE, clock.run(f));
        assertEquals(20, a.count(LANTERN));
        assertTrue(a.calls("craft").stream().allMatch(c -> c.result().status() == Action.Status.DONE),
            "expected zero failed crafts: " + a.calls("craft"));
        long keptDetails = EXTRA_DETAILS.stream().filter(d -> a.count(d) > 0).count();
        assertTrue(keptDetails >= 18, "only minimal details deposited, kept " + keptDetails);
    }

    @Test
    void alreadyCarryingAllInputsWithZeroFreeSlotsStillMakesRoomToCraft() {
        Cell standing = new Cell(5, 64, 5);
        rig.world.set(standing, TABLE);
        rig.ledger.noteStation(Station.CRAFTING_TABLE, standing);
        rig.known(NEAR);

        a.give("minecraft:iron_pickaxe", 1).give("minecraft:iron_axe", 1)
            .give("minecraft:iron_shovel", 1).give("minecraft:iron_hoe", 1)
            .give("minecraft:cooked_beef", 16).give("minecraft:scaffolding", 49)
            .give(INGOT, 18).give(COAL, 5).give(LOG, 1).give(STICK, 4)
            .give("minecraft:oak_sapling", 4).give("minecraft:flint", 1).give("minecraft:bone", 1);
        Map<String, Integer> need = new LinkedHashMap<>();
        for (String item : EXTRA_DETAILS) {
            a.give(item, 1);
            need.put(item, 1);
        }
        rig.ledger.setNeed(need);
        assertEquals(0, a.inventory().freeSlots());

        Fetch f = rig.ledger.fetch(a, map(LANTERN, 20));
        assertEquals(Status.DONE, clock.run(f));
        assertEquals(20, a.count(LANTERN));
        assertTrue(a.calls("craft").stream().allMatch(c -> c.result().status() == Action.Status.DONE),
            "expected zero failed crafts: " + a.calls("craft"));
    }

    @Test
    void extraSlotsNeededCountsPeakIntermediateSlots() {
        a.give(STICK, 4);
        Map<String, Integer> incoming = map(INGOT, 18, COAL, 5, LOG, 1);
        Map<String, Integer> pool = map(INGOT, 18, COAL, 5, LOG, 1, STICK, 4);
        CraftPlan lanternPlan = rig.book.plan(map(LANTERN, 20), pool, Set.of(Station.INVENTORY, Station.CRAFTING_TABLE));
        assertEquals(3, Crafting.extraSlotsNeeded(lanternPlan, a.inventory(), incoming, rig.facts));

        CraftPlan planksPlan = rig.book.plan(map(PLANKS, 4), map(LOG, 1), Set.of(Station.INVENTORY));
        assertEquals(0, Crafting.extraSlotsNeeded(planksPlan, a.inventory(), map(LOG, 1), rig.facts));
    }

    @Test
    void craftingSticksNeverStealsNeededBirchPlanks() {
        String birchPlanks = "minecraft:birch_planks";
        a.give(birchPlanks, 5);
        rig.known(NEAR, LOG, 1);
        rig.ledger.setNeed(map(birchPlanks, 5));

        Fetch f = rig.ledger.fetch(a, map(STICK, 4));
        assertEquals(Status.DONE, clock.run(f));

        assertEquals(4, a.count(STICK));
        assertEquals(5, a.count(birchPlanks), "reserved birch_planks must stay untouched when oak_planks are crafted");
        assertEquals(2, a.count(PLANKS));
    }
}
