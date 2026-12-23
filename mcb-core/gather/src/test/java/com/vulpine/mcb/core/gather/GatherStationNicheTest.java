package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.supply.RecipeBook;
import com.vulpine.mcb.core.supply.StationSpots;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * A body in a shaft or tunnel with no free spot to put its station digs a niche in the wall beside it and places the
 * station there. The rig's body stands at (0,64,0); the shaft is a column of air one wide and two high in solid stone.
 */
class GatherStationNicheTest {
    private static final String DIRT = "minecraft:dirt", GRAVEL = "minecraft:gravel", WATER = "minecraft:water",
        LAVA = "minecraft:lava";
    private static final Cell FEET = new Cell(0, 64, 0);
    /** The wall cells beside the body, upper ones first, in the order the niche looks at them. */
    private static final Cell UP_W = new Cell(-1, 65, 0), UP_N = new Cell(0, 65, -1), UP_S = new Cell(0, 65, 1),
        UP_E = new Cell(1, 65, 0), LOW_W = new Cell(-1, 64, 0), LOW_N = new Cell(0, 64, -1);

    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);
    private final GatherOps ops = new GatherOps(bot, new StepBoard(rig.hub.claims(), "bot"));
    private SupplyLedger supply;

    /** Solid {@code wall} all round the body, over bedrock, with its feet and head free. */
    private void shaft(String wall) {
        for (int x = -3; x <= 3; x++) for (int y = 64; y <= 67; y++) for (int z = -3; z <= 3; z++) rig.put(x, y, z, wall);
        rig.put(0, 64, 0, "minecraft:air");
        rig.put(0, 65, 0, "minecraft:air");
    }

    private void noSpot() { supply = ledger((center, feet, taken) -> Optional.empty()); }

    private SupplyLedger ledger(StationSpots spots) {
        return new SupplyLedger("g", rig.hub.claims(), rig.world, rig.pack.items(), new RecipeBook(), spots);
    }

    private GatherStation station(String item) {
        return GatherStation.shared(ops, supply, rig.pack, item, Optional::empty, WalkRules.OPEN);
    }

    /** Ticks the task to its end; the tick it ended at. */
    private long run(GatherStation task, long from) {
        long tick = from;
        for (; tick < 600; tick++) {
            rig.tick();
            if (task.tick(tick) != Task.Status.RUNNING) break;
        }
        return tick;
    }

    private long countOf(String block) {
        long n = 0;
        for (int x = -3; x <= 3; x++) for (int y = 64; y <= 67; y++) for (int z = -3; z <= 3; z++) {
            String state = rig.world.state(new Cell(x, y, z));
            if (state != null && BlockState.name(state).equals(block)) n++;
        }
        return n;
    }

    private int at(String line) { return bot.log.indexOf(line); }

    // ---- the niche is dug and the station placed in it ----

    @Test
    void withNoFreeSpotTheUpperWallBesideItIsDugAndTheStationPlacedThere() {
        shaft("minecraft:stone");
        noSpot();
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        var task = station(FURNACE);
        run(task, 1);
        assertEquals(Task.Status.DONE, task.tick(999), task.reason());
        assertFalse(task.stoppedShort());
        assertEquals(UP_W, task.cell());
        assertEquals(FURNACE, BlockState.name(rig.world.state(UP_W)));
        assertEquals(1, rig.placed(FURNACE));
        assertEquals(0, bot.count(FURNACE));
        assertTrue(rig.furnaces.containsKey(UP_W), "the furnace is a working one");
    }

    @Test
    void aCraftingTableGoesInTheNicheToo() {
        shaft("minecraft:stone");
        noSpot();
        bot.give(PICKAXE, 1).give(TABLE, 1);
        var task = station(TABLE);
        run(task, 1);
        assertEquals(Task.Status.DONE, task.tick(999), task.reason());
        assertEquals(UP_W, task.cell());
        assertEquals(TABLE, BlockState.name(rig.world.state(UP_W)));
        assertEquals(0, bot.count(TABLE));
    }

    @Test
    void theNicheIsDugBeforeThePlaceAndOnlyThatOneBlockIsTaken() {
        shaft("minecraft:stone");
        noSpot();
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        long stone = countOf("minecraft:stone");
        var task = station(FURNACE);
        run(task, 1);
        int dig = at("break " + UP_W.text()), place = at("place " + FURNACE + " " + UP_W.text());
        assertTrue(dig >= 0, bot.log.toString());
        assertTrue(place > dig, "the cell is cleared before the station is put in it: " + bot.log);
        assertEquals(1, bot.asked("break"));
        assertEquals(1, bot.asked("place"));
        assertEquals(stone - 1, countOf("minecraft:stone"));
    }

    @Test
    void theNicheTakesItsClaimAndTheDugStoneIsPickedUp() {
        shaft("minecraft:stone");
        noSpot();
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        var task = station(FURNACE);
        rig.tick();
        task.tick(1);
        assertTrue(ops.active());
        assertTrue(rig.hub.claims().keysOf("bot", rig.now).contains(ClaimKey.station(UP_W)), "no one else digs or places there");
        run(task, 2);
        assertEquals(1, bot.count(COBBLE));
    }

    // ---- which cell is dug ----

    @Test
    void whenTheFirstUpperWallHasWaterBehindItTheNextSideIsDug() {
        shaft("minecraft:stone");
        rig.put(-2, 65, 0, WATER);
        noSpot();
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        var task = station(FURNACE);
        run(task, 1);
        assertEquals(UP_N, task.cell());
        assertEquals(0, bot.asked("break " + UP_W.text()));
        assertEquals(WATER, BlockState.name(rig.world.state(new Cell(-2, 65, 0))));
    }

    @Test
    void whenNoUpperWallIsSafeALowerOneIsDug() {
        shaft("minecraft:stone");
        for (var wall : new Cell[] {UP_W, UP_N, UP_S, UP_E}) rig.put(wall.x() * 2, 65, wall.z() * 2, LAVA);
        noSpot();
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        var task = station(FURNACE);
        run(task, 1);
        assertEquals(LOW_W, task.cell());
        assertEquals(FURNACE, BlockState.name(rig.world.state(LOW_W)));
    }

    @Test
    void protectedCellsAreNotDug() {
        shaft("minecraft:stone");
        noSpot();
        supply.protect(c -> c.y() == 65 || c.equals(LOW_W));
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        var task = station(FURNACE);
        run(task, 1);
        assertEquals(LOW_N, task.cell());
        assertEquals(0, bot.asked("break " + UP_W.text()));
        assertEquals(0, bot.asked("break " + LOW_W.text()));
    }

    @Test
    void aWallWithNothingSafeToDigLeavesTheStationUnplaced() {
        shaft("minecraft:stone");
        for (var wall : new Cell[] {UP_W, UP_N, UP_S, UP_E, LOW_W, LOW_N, new Cell(0, 64, 1), new Cell(1, 64, 0)}) {
            rig.put(wall.x() * 2, wall.y(), wall.z() * 2, WATER);
        }
        noSpot();
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        var task = station(FURNACE);
        run(task, 1);
        assertEquals(Task.Status.FAILED, task.tick(999));
        assertEquals("no_free_spot", task.reason());
        assertEquals(0, bot.asked("break"));
        assertEquals(1, bot.count(FURNACE));
    }

    /** Its last pickaxe broke at the bottom of the shaft: a player opens the stone by hand, slowly, to set the table down. */
    @Test
    void withNoToolLeftAStoneWallIsOpenedByHand() {
        shaft("minecraft:stone");
        noSpot();
        bot.give(FURNACE, 1);
        var task = station(FURNACE);
        run(task, 1);
        assertEquals(Task.Status.DONE, task.tick(999), task.reason());
        assertEquals(1, bot.asked("break"));
        assertEquals(0, bot.count(FURNACE));
    }

    @Test
    void aWallOfDirtIsDugByHand() {
        shaft(DIRT);
        noSpot();
        bot.give(FURNACE, 1);
        var task = station(FURNACE);
        run(task, 1);
        assertEquals(Task.Status.DONE, task.tick(999), task.reason());
        assertEquals(UP_W, task.cell());
        assertEquals(FURNACE, BlockState.name(rig.world.state(UP_W)));
    }

    @Test
    void aNicheThatCouldNotBeDugIsNotTriedAgain() {
        shaft("minecraft:stone");
        noSpot();
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        bot.breakFails.put("minecraft:stone", "obstructed");
        var task = station(FURNACE);
        long tick = 1;
        while (bot.asked("break") == 0 && tick < 50) {
            rig.tick();
            task.tick(tick++);
        }
        // Only the first wall is refused: the refusal is already in the handle the task polls next.
        bot.breakFails.clear();
        run(task, tick);
        assertEquals(Task.Status.DONE, task.tick(999), task.reason());
        assertNotEquals(UP_W, task.cell(), "the refused wall is skipped");
        assertEquals(FURNACE, BlockState.name(rig.world.state(task.cell())));
        assertFalse(rig.hub.claims().keysOf("bot", rig.now).contains(ClaimKey.station(UP_W)), "its claim was given back");
    }

    @Test
    void aWallAnotherBodyHoldsTheClaimOnIsLeftAndTheNextOneDug() {
        shaft("minecraft:stone");
        rig.hold(ClaimKey.station(UP_W), 1000);
        noSpot();
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        var task = station(FURNACE);
        run(task, 1);
        assertEquals(Task.Status.DONE, task.tick(999), task.reason());
        assertEquals(UP_N, task.cell());
        assertEquals(0, bot.asked("break " + UP_W.text()));
    }

    // ---- when it does not dig ----

    @Test
    void aFreeSpotOnTheBodysLevelIsWalkedToAndNothingIsDug() {
        shaft("minecraft:stone");
        var spot = new Cell(2, 64, 0);
        supply = ledger((center, feet, taken) -> taken.contains(spot) ? Optional.empty() : Optional.of(spot));
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        var task = station(FURNACE);
        run(task, 1);
        assertEquals(Task.Status.DONE, task.tick(999), task.reason());
        assertEquals(spot, task.cell());
        assertEquals(0, bot.asked("break"));
        assertEquals(FURNACE, BlockState.name(rig.world.state(spot)));
        assertEquals(1, bot.asked("goTo"));
    }

    @Test
    void onOpenGroundTheRealSpotSearchFindsPlaceAndNothingIsDug() {
        supply = ledger(StationSpots.reach(() -> ReachFixtures.world(rig.world)));
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        var task = station(FURNACE);
        run(task, 1);
        assertEquals(Task.Status.DONE, task.tick(999), task.reason());
        assertEquals(0, bot.asked("break"));
        assertEquals(1, rig.placed(FURNACE));
    }

    @Test
    void anOpenFloorWithNoSpotAndNoWallFailsWithoutDigging() {
        noSpot();
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        var task = station(FURNACE);
        run(task, 1);
        assertEquals(Task.Status.FAILED, task.tick(999));
        assertEquals("no_free_spot", task.reason());
        assertEquals(0, bot.asked("break"));
        assertEquals(0, rig.placed(FURNACE));
    }

    @Test
    void aSpotOnAnotherLevelLosesToTheWallBesideTheBodyAndItsClaimIsGivenBack() {
        shaft("minecraft:stone");
        var far = new Cell(6, 70, 0);
        supply = ledger((center, feet, taken) -> taken.contains(far) ? Optional.empty() : Optional.of(far));
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        var task = station(FURNACE);
        rig.tick();
        task.tick(1);
        assertEquals(1, bot.asked("break"), "the wall is nearer than a place on another level");
        assertFalse(rig.hub.claims().keysOf("bot", rig.now).contains(ClaimKey.station(far)));
        run(task, 2);
        assertEquals(UP_W, task.cell());
        assertEquals(FURNACE, BlockState.name(rig.world.state(UP_W)));
        assertTrue(BlockState.isAir(rig.world.state(far)), "nothing was put at the far spot");
        assertEquals(1, rig.placed(FURNACE));
    }

    @Test
    void aBodyThatHoldsNoStationDigsNothing() {
        shaft("minecraft:stone");
        noSpot();
        bot.give(PICKAXE, 1);
        var task = station(FURNACE);
        run(task, 1);
        assertEquals(Task.Status.FAILED, task.tick(999));
        assertEquals("missing_station_item", task.reason());
        assertEquals(0, bot.asked("break"));
    }

    // ---- wrapping up ----

    @Test
    void aNicheBeingDugIsFinishedAndTheStationPlacedWhenToldToWrapUp() {
        shaft("minecraft:stone");
        noSpot();
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        var task = station(FURNACE);
        rig.tick();
        task.tick(1);
        assertEquals(1, bot.asked("break"));
        task.wrapUp();
        run(task, 2);
        assertEquals(Task.Status.DONE, task.tick(999));
        assertFalse(task.stoppedShort(), "a niche half dug is a hole");
        assertEquals(FURNACE, BlockState.name(rig.world.state(UP_W)));
        assertEquals(0, bot.count(FURNACE));
    }

    // ---- the niche rules ----

    private Niche niche(String station) {
        noSpot();
        return Niche.beside(ops, supply, rig.pack, station, new java.util.HashSet<>(), ops.spared).orElse(null);
    }

    @Test
    void theNicheNamesTheToolThatBreaksTheWall() {
        shaft("minecraft:stone");
        bot.give(PICKAXE, 1);
        var niche = niche(FURNACE);
        assertEquals(UP_W, niche.cell());
        assertEquals(PICKAXE, niche.tool());
    }

    // ---- worn tools the plan spares ----

    @Test
    void aSparedToolIsPassedOverForAnotherOfItsKind() {
        shaft("minecraft:stone");
        bot.give(PICKAXE, 1).give("minecraft:stone_pickaxe", 1);
        ops.spared = java.util.Set.of(PICKAXE);
        assertEquals("minecraft:stone_pickaxe", niche(FURNACE).tool());
    }

    @Test
    void aWallTheHandCanDigIsDugByHandWhenItsOnlyToolIsSpared() {
        shaft(DIRT);
        bot.give("minecraft:wooden_shovel", 1);
        ops.spared = java.util.Set.of("minecraft:wooden_shovel");
        var niche = niche(FURNACE);
        assertEquals(UP_W, niche.cell());
        assertEquals(com.vulpine.mcb.core.body.Body.BARE_HAND, niche.tool());
    }

    @Test
    void anotherWallIsChosenOverOneOnlyASparedToolOpens() {
        shaft("minecraft:stone");
        rig.put(0, 65, -1, DIRT);
        bot.give(PICKAXE, 1);
        ops.spared = java.util.Set.of(PICKAXE);
        assertEquals(UP_N, niche(FURNACE).cell());
    }

    @Test
    void noWallIsANicheWhenOnlyASparedToolOpensAny() {
        shaft("minecraft:stone");
        bot.give(PICKAXE, 1);
        ops.spared = java.util.Set.of(PICKAXE);
        assertNull(niche(FURNACE));
    }

    /** As a plan does with a block no other tool gets: rather than leave the body without its station. */
    @Test
    void aSparedToolOpensTheNicheWhenThereIsNoOtherPlaceForTheStation() {
        shaft("minecraft:stone");
        noSpot();
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        ops.spared = java.util.Set.of(PICKAXE);
        var task = station(FURNACE);
        run(task, 1);
        assertEquals(Task.Status.DONE, task.tick(999), task.reason());
        assertEquals(UP_W, task.cell());
        assertEquals(1, rig.placed(FURNACE));
    }

    @Test
    void aSpotOnAnotherLevelIsWalkedToRatherThanASparedToolWornOnTheWall() {
        shaft("minecraft:stone");
        var far = new Cell(6, 70, 0);
        supply = ledger((center, feet, taken) -> taken.contains(far) ? Optional.empty() : Optional.of(far));
        bot.give(PICKAXE, 1).give(FURNACE, 1);
        ops.spared = java.util.Set.of(PICKAXE);
        var task = station(FURNACE);
        rig.tick();
        task.tick(1);
        assertEquals(0, bot.asked("break"), bot.log.toString());
        assertTrue(rig.hub.claims().keysOf("bot", rig.now).contains(ClaimKey.station(far)));
    }

    @Test
    void aLogOfATreeIsNotANiche() {
        shaft("minecraft:stone");
        for (var wall : new Cell[] {UP_W, UP_N, UP_S, UP_E}) rig.put(wall.x(), 65, wall.z(), LOG);
        bot.give(PICKAXE, 1);
        assertEquals(LOW_W, niche(FURNACE).cell());
    }

    @Test
    void aWallWithGravelOverItIsNotANiche() {
        shaft("minecraft:stone");
        rig.put(-1, 66, 0, GRAVEL);
        bot.give(PICKAXE, 1);
        assertEquals(UP_N, niche(FURNACE).cell());
    }

    @Test
    void aWallWithNothingSolidUnderItIsNotANiche() {
        shaft("minecraft:stone");
        rig.put(-1, 64, 0, "minecraft:air");
        bot.give(PICKAXE, 1);
        assertEquals(UP_N, niche(FURNACE).cell());
    }

    @Test
    void aWallNextToWhatIsNotYetKnownIsNotANiche() {
        shaft("minecraft:stone");
        rig.world.unload(new Cell(-2, 65, 0));
        bot.give(PICKAXE, 1);
        assertEquals(UP_N, niche(FURNACE).cell());
    }

    @Test
    void aChestNeedsRoomToOpenOverItsNiche() {
        shaft("minecraft:stone");
        bot.give(PICKAXE, 1);
        // Stone over every upper wall: only the lower wall has the body's own air... which is stone too, so none has room.
        assertNull(niche(CHEST));
        rig.put(-1, 66, 0, "minecraft:air");
        assertEquals(UP_W, niche(CHEST).cell());
        assertEquals(UP_W, niche(FURNACE).cell());
    }

    @Test
    void cellsAlreadyTriedAreSkipped() {
        shaft("minecraft:stone");
        noSpot();
        bot.give(PICKAXE, 1);
        var tried = new java.util.HashSet<Cell>(java.util.Set.of(UP_W, UP_N));
        assertEquals(UP_S, Niche.beside(ops, supply, rig.pack, FURNACE, tried, ops.spared).orElseThrow().cell());
    }
}
