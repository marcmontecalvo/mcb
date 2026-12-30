package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** One standing spot, many edits. */
class BatchTest {
    private static final String STONE = "minecraft:stone";
    private static final Cell STAND = new Cell(0, 64, 0);

    private static MemoryWorld flat() {
        return new MemoryWorld().fill(new Box(new Cell(-14, 63, -14), new Cell(14, 63, 14)), STONE);
    }

    private static Batch batch(MemoryWorld w) {
        return new Batch(ReachFixtures.world(w));
    }

    @Test
    void takesEveryWorkDoableFromTheStandInInputOrderWhenIndependent() {
        var works = List.of(Work.place(new Cell(0, 64, 2), STONE), Work.place(new Cell(1, 64, 2), STONE));
        assertEquals(works, batch(flat()).from(STAND, works));
    }

    @Test
    void aRowPlacedAlongItsOwnNewFacesCountsWhole() {
        // (0,65,3) has nothing to click until (0,64,3) is there: the second item is checked after the first
        var top = Work.place(new Cell(0, 65, 3), STONE);
        var below = Work.place(new Cell(0, 64, 3), STONE);
        assertEquals(List.of(below, top), batch(flat()).from(STAND, List.of(top, below)));
    }

    @Test
    void laterSpotsSeeTheEarlierSpotsWorkDone() {
        // A bridge at y=66 off a pillar at x=-1: each cell is held only by the one before it, and the
        // run is longer than one spot reaches. Spots planned on the untouched world find nothing past
        // the first batch, so the planner must stand on the world with the earlier batches placed.
        var w = flat().set(new Cell(-1, 64, 0), STONE).set(new Cell(-1, 65, 0), STONE).set(new Cell(-1, 66, 0), STONE);
        var works = new ArrayList<Work>();
        for (int x = 0; x <= 11; x++) works.add(Work.place(new Cell(x, 66, 0), STONE));
        var plan = batch(w).plan(new Cell(-3, 64, 0), works, Set.of(), Set.of(), 3, 10);
        var done = new ArrayList<Work>();
        plan.forEach(s -> done.addAll(s.works()));
        assertTrue(plan.size() > 1, "one spot cannot reach 12 cells");
        assertEquals(Set.copyOf(works), Set.copyOf(done));
    }

    /** Work that only comes along (a build's cells above the layer) makes no stand worth a walk, but counts at one. */
    @Test
    void ridersAreDoneOnTheWayAndNoStandIsPlannedForThemAlone() {
        var near = new ArrayList<Work>();
        for (int x = 0; x <= 3; x++) near.add(Work.place(new Cell(x, 64, 3), STONE));
        var wanted = Work.place(new Cell(10, 64, 0), STONE);
        var beside = Work.place(new Cell(10, 64, 1), STONE);
        var riders = new ArrayList<>(near);
        riders.add(beside);
        var plan = batch(flat()).plan(STAND, List.of(wanted), riders, Set.of(), Set.of(), 3, 8).spots();
        assertEquals(1, plan.size(), () -> String.valueOf(plan));
        assertEquals(wanted, plan.getFirst().works().getFirst());
        assertTrue(plan.getFirst().works().contains(beside));
    }

    private static MemoryWorld field() {
        return new MemoryWorld().fill(new Box(new Cell(-60, 63, -60), new Cell(60, 63, 60)), STONE);
    }

    /** In open country the flood from the body is always cut off; that nothing leads up to a roof is known all the same. */
    @Test
    void inOpenCountryAStandNoWalkLeadsToIsKnownFromItsOwnSide() {
        var roof = field().fill(new Box(new Cell(4, 70, 4), new Cell(7, 70, 7)), STONE);
        var plan = batch(roof).plan(STAND, List.of(Work.place(new Cell(5, 71, 5), STONE)), List.of(), Set.of(), Set.of(), 3, 8);
        assertTrue(plan.spots().stream().allMatch(s -> s.spot().walk() < 0), () -> String.valueOf(plan));
        assertFalse(plan.unseen());
    }

    @Test
    void aStandBeyondTheFloodIsWalkedTo() {
        var plan = batch(field()).plan(STAND, List.of(Work.place(new Cell(40, 64, 15), STONE)), List.of(), Set.of(), Set.of(), 3, 8);
        assertTrue(plan.spots().getFirst().spot().walk() >= 48, () -> String.valueOf(plan));
    }

    /** The far end of a large site: the search from the stand goes toward the body. */
    @Test
    void aStandAcrossALargeSiteIsWalkedTo() {
        var w = new MemoryWorld().fill(new Box(new Cell(-60, 63, -60), new Cell(160, 63, 60)), STONE);
        var plan = batch(w).plan(STAND, List.of(Work.place(new Cell(120, 64, 0), STONE)), List.of(), Set.of(), Set.of(), 3, 8);
        assertTrue(plan.spots().getFirst().spot().walk() >= 110, () -> String.valueOf(plan));
        assertFalse(plan.unseen());
    }

    private static final Box LARGE_ROOF = new Box(new Cell(-55, 75, -55), new Cell(55, 75, 55));
    private static final Work ON_THE_ROOF = Work.place(new Cell(0, 76, 0), STONE);

    /** A roof with more cells than a search from its side takes in: the body's own walk goes on until it has been everywhere. */
    @Test
    void aLargeRoofIsKnownToBeOutOfReachOnceTheGroundIsWalked() {
        var w = field().fill(LARGE_ROOF, STONE);
        var plan = batch(w).plan(STAND, List.of(ON_THE_ROOF), List.of(), Set.of(), Set.of(), 3, 8);
        assertFalse(plan.unseen());
        assertTrue(plan.spots().getFirst().spot().walk() < 0);
        assertFalse(plan.apart().contains(new Cell(30, 64, 30)), "from the ground nobody gets there");
        assertTrue(plan.apart().contains(new Cell(20, 76, 20)), "one who is on the roof may");
    }

    /** With country round it that neither search comes to the end of, it is not known. */
    @Test
    void aStandNeitherSideGetsToIsUnseen() {
        var w = new MemoryWorld().fill(new Box(new Cell(-105, 63, -105), new Cell(105, 63, 105)), STONE).fill(LARGE_ROOF, STONE);
        var plan = batch(w).plan(STAND, List.of(ON_THE_ROOF), List.of(), Set.of(), Set.of(), 3, 8);
        assertTrue(plan.unseen());
    }

    @Test
    void whatIsKnownOfAFarStandIsNotLookedForAgain() {
        var w = new MemoryWorld().fill(new Box(new Cell(-60, 63, -60), new Cell(160, 63, 60)), STONE).fill(LARGE_ROOF, STONE)
            .fill(new Box(new Cell(90, 64, -50), new Cell(90, 67, 60)), STONE); // the straight way is barred
        var far = Work.place(new Cell(120, 64, 0), STONE);
        var told = Batch.sharing(new ReachWorld(w, ShapeTable.vanilla(), BlockTable.vanilla()), (from, to) -> to.y() > 70 ? Batch.NEVER : 500);
        assertEquals(500, told.plan(STAND, List.of(far), List.of(), Set.of(), Set.of(), 3, 8).spots().getFirst().spot().walk());
        assertEquals(500, told.walk(STAND, new Cell(119, 64, 0), 3));
        var roof = told.plan(STAND, List.of(ON_THE_ROOF), List.of(), Set.of(), Set.of(), 3, 8);
        assertTrue(roof.spots().getFirst().spot().walk() < 0);
        assertFalse(roof.unseen());
        assertEquals(-1, told.walk(STAND, new Cell(0, 76, 0), 3));
    }

    @Test
    void aBreakMakesItsCellAirForTheLaterItems() {
        var cell = new Cell(0, 64, 2);
        var place = Work.place(cell, STONE);
        var brk = Work.breakAt(cell);
        var got = batch(flat().set(cell, STONE)).from(STAND, List.of(place, brk));
        assertEquals(List.of(brk, place), got);
    }

    @Test
    void whatIsOutOfReachOrOccupiedIsLeftOut() {
        var far = Work.place(new Cell(0, 64, 30), STONE);
        var occupied = Work.place(new Cell(0, 64, 2), STONE);
        var ok = Work.place(new Cell(1, 64, 2), STONE);
        assertEquals(List.of(ok), batch(flat().set(new Cell(0, 64, 2), STONE)).from(STAND, List.of(far, occupied, ok)));
    }

    @Test
    void workInTheBodysOwnCellsIsNeverIncluded() {
        var feet = Work.place(STAND, STONE);
        var head = Work.place(STAND.offset(0, 1, 0), STONE);
        var ahead = Work.place(new Cell(0, 64, 2), STONE);
        assertEquals(List.of(ahead), batch(flat()).from(STAND, List.of(feet, head, ahead)));
    }

    @Test
    void usesAreCheckedToo() {
        var table = new Cell(0, 64, 2);
        var w = flat().set(table, "minecraft:crafting_table");
        assertEquals(List.of(Work.use(table)), batch(w).from(STAND, List.of(Work.use(table), Work.use(new Cell(5, 64, 5)))));
    }

    @Test
    void emptyPendingGivesNothing() {
        assertEquals(List.of(), batch(flat()).from(STAND, List.of()));
    }

    @Test
    void planCoversNearbyWorkFromOneSpotAndTheRestFromAnother() {
        var near = new ArrayList<Work>();
        for (int x = -1; x <= 1; x++) near.add(Work.place(new Cell(x, 64, 3), STONE));
        var far = Work.place(new Cell(12, 64, 12), STONE);
        var pending = new ArrayList<>(near);
        pending.add(far);
        var plan = batch(flat()).plan(STAND, pending, Set.of(), Set.of(), 3, 5);
        assertEquals(2, plan.size());
        assertEquals(near, plan.get(0).works());
        assertEquals(List.of(far), plan.get(1).works());
        assertTrue(plan.get(0).spot().walk() >= 0, "the first stop is one the body can walk to");
        var all = new ArrayList<Work>();
        plan.forEach(p -> all.addAll(p.works()));
        assertEquals(4, all.size());
    }

    @Test
    void planStopsAtTheLimit() {
        var pending = List.of(Work.place(new Cell(0, 64, 3), STONE), Work.place(new Cell(12, 64, 12), STONE));
        assertEquals(1, batch(flat()).plan(STAND, pending, Set.of(), Set.of(), 3, 1).size());
        assertEquals(List.of(), batch(flat()).plan(STAND, pending, Set.of(), Set.of(), 3, 0));
    }

    @Test
    void planNeverUsesAnOccupiedStandAndRanksClaimedLast() {
        var pending = List.of(Work.place(new Cell(0, 64, 3), STONE));
        var plan = batch(flat()).plan(STAND, pending, Set.of(STAND), Set.of(), 3, 1);
        assertFalse(plan.get(0).spot().stand().equals(STAND));
        var claimed = batch(flat()).plan(STAND, pending, Set.of(), Set.of(STAND), 3, 1);
        assertFalse(claimed.get(0).spot().claimed(), "an unclaimed spot is as good: it goes first");
    }

    @Test
    void planWorkNobodyReachesIsNotInThePlan() {
        var pending = List.of(Work.place(new Cell(0, 64, 3), STONE), Work.place(new Cell(0, 90, 3), STONE));
        var plan = batch(flat()).plan(STAND, pending, Set.of(), Set.of(), 3, 5);
        assertEquals(1, plan.size());
        assertEquals(List.of(pending.get(0)), plan.get(0).works());
    }

    @Test
    void planWalkingCostBreaksTheTieBetweenSpotsThatDoTheSameWork() {
        var pending = List.of(Work.place(new Cell(0, 64, 3), STONE));
        var plan = batch(flat()).plan(STAND, pending, Set.of(), Set.of(), 3, 1);
        assertEquals(STAND, plan.get(0).spot().stand(), "doing it where the body already is costs no walking");
        assertTrue(plan.get(0).spot().walk() == 0);
    }

    /**
     * A place right at the edge of the arm works from the stand's exact centre only: the motor stops up to 0.2 off it,
     * so the body arrives and misses, again and again. A stand a step further that still works off its centre goes first,
     * as {@link Spots#find} ranks them.
     */
    @Test
    void aPlaceIsPlannedFromAStandThatStillWorksOffItsCentre() {
        // a wall with a slit the centre eye sees through and the off-centre eyes do not (as SpotsTest builds it)
        var place = Work.place(new Cell(0, 65, 4), STONE);
        var w = flat().set(new Cell(0, 64, 4), STONE);
        for (int x = -6; x <= 6; x++) for (int y = 64; y <= 66; y++) {
            if (x == 0 && y == 65) continue;
            w.set(new Cell(x, y, 2), STONE);
        }
        Cell edge = null;
        for (Spot s : new Spots(ReachFixtures.world(w)).find(SpotRequest.of(place.goal(), new Cell(0, 64, 1)))) {
            if (!s.sound() && !batch(w).from(s.stand(), List.of(place)).isEmpty()) {
                edge = s.stand();
                break;
            }
        }
        assertTrue(edge != null, "some stand reaches the place from its centre only");
        Cell from = edge;
        var plan = batch(w).plan(from, List.of(place), Set.of(), Set.of(), 3, 1);
        assertTrue(plan.get(0).spot().sound(), () -> "chose " + plan.get(0).spot());
        assertFalse(plan.get(0).spot().stand().equals(from));
    }

    /** A break is no miss from a stand a little off: the stand that does it for the fewest steps is kept. */
    @Test
    void aBreakKeepsTheNearestStand() {
        var w = flat();
        var check = new ReachCheck(ReachFixtures.world(w), ReachCheck.REACH);
        Work edge = null;
        for (int x = 1; x <= 6 && edge == null; x++) {
            var cell = new Cell(x, 63, 0);
            var w0 = Work.breakAt(cell);
            boolean centre = !batch(w).from(STAND, List.of(w0)).isEmpty();
            if (centre && !Stands.sound(STAND, eye -> check.check(eye, w0.goal(), Set.of()).ok())) edge = w0;
        }
        if (edge == null) return; // every floor cell reached at all is reached soundly
        var plan = batch(w).plan(STAND, List.of(edge), Set.of(), Set.of(), 3, 1);
        assertEquals(STAND, plan.get(0).spot().stand());
    }

    @Test
    void planSoundnessIsReportedForTheWholeSet() {
        var pending = List.of(Work.place(new Cell(0, 64, 3), STONE));
        assertTrue(batch(flat()).plan(STAND, pending, Set.of(), Set.of(), 3, 1).get(0).spot().sound());
    }
}
