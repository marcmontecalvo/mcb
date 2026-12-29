package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Standing spots and arrival (CompanionBody.stances and the executor's arrival test). */
class SpotsTest {
    private static final String STONE = "minecraft:stone";
    private static final Cell FROM = new Cell(0, 64, 0);

    private static MemoryWorld flat() {
        return new MemoryWorld().fill(new Box(new Cell(-12, 63, -12), new Cell(12, 63, 12)), STONE);
    }

    private static List<Spot> find(MemoryWorld w, SpotRequest r) {
        return new Spots(ReachFixtures.world(w)).find(r);
    }

    private static Goal.Reach breakAt(Cell c) {
        return (Goal.Reach) Goal.reachToBreak(c);
    }

    private static Goal.Reach placeAt(Cell c) {
        return (Goal.Reach) Goal.reachToPlace(c, STONE);
    }

    @Test
    void breakSpotsAreStandableCellsInReachNearestWalkFirst() {
        var target = new Cell(0, 64, 4);
        var spots = find(flat().set(target, STONE), SpotRequest.of(breakAt(target), FROM));
        assertFalse(spots.isEmpty());
        assertEquals(FROM, spots.get(0).stand(), "the body already stands in reach");
        assertEquals(0, spots.get(0).walk());
        int last = -1;
        for (Spot s : spots) {
            assertTrue(s.walk() >= last, "walk never goes down: " + s);
            last = s.walk();
            assertFalse(s.sound(), "soundness is a place's margin");
        }
        var world = ReachFixtures.world(flat().set(target, STONE));
        for (Spot s : spots) assertTrue(world.standable(s.stand()), s.toString());
    }

    /** Vanilla allows it: from the rim the far half of a two-deep hole's floor is in reach and in sight. */
    @Test
    void theBottomOfATwoDeepHoleIsFilledFromItsRim() {
        var w = flat().set(new Cell(0, 63, 3), "minecraft:air").set(new Cell(0, 62, 3), "minecraft:air").set(new Cell(0, 61, 3), STONE);
        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            for (int y = 61; y <= 62; y++) w.set(new Cell(d[0], y, 3 + d[1]), STONE);
        }
        var stands = find(w, SpotRequest.of(placeAt(new Cell(0, 62, 3)), FROM)).stream().map(Spot::stand).toList();
        assertTrue(stands.contains(new Cell(0, 64, 2)), stands.toString());
    }

    @Test
    void neverOffersTheTargetTheCellUnderItAvoidedOrOccupiedCells() {
        var target = new Cell(0, 64, 3);
        var w = flat();
        var all = find(w, SpotRequest.of(placeAt(target), FROM)).stream().map(Spot::stand).toList();
        assertFalse(all.contains(target));
        assertFalse(all.contains(target.offset(0, -1, 0)));
        var avoid = Set.of(FROM, new Cell(1, 64, 0));
        var goal = (Goal.Reach) Goal.reachToPlace(target, STONE, avoid);
        var avoided = find(w, SpotRequest.of(goal, FROM)).stream().map(Spot::stand).toList();
        assertFalse(avoided.contains(FROM));
        assertFalse(avoided.contains(new Cell(1, 64, 0)));
        var occupied = find(w, SpotRequest.of(placeAt(target), FROM).occupied(Set.of(new Cell(-1, 64, 0)))).stream().map(Spot::stand).toList();
        assertFalse(occupied.contains(new Cell(-1, 64, 0)));
        assertTrue(all.contains(new Cell(-1, 64, 0)));
    }

    @Test
    void aClaimedSpotRanksAfterEveryUnclaimedOneButIsStillOffered() {
        var target = new Cell(0, 64, 3);
        var spots = find(flat(), SpotRequest.of(placeAt(target), FROM).claimed(Set.of(FROM)));
        assertTrue(spots.get(spots.size() - 1).claimed());
        assertEquals(FROM, spots.get(spots.size() - 1).stand());
        assertEquals(1, spots.stream().filter(Spot::claimed).count());
    }

    @Test
    void whatTheBodyCannotWalkToHasNoWalkAndRanksLast() {
        // on a two-high pillar with max_drop 0 the body cannot step off: only its own cell is walkable
        var w = flat().set(new Cell(0, 64, 0), STONE);
        var from = new Cell(0, 65, 0);
        var target = new Cell(3, 64, 3);
        var spots = find(w.set(target, STONE), SpotRequest.of(breakAt(target), from).maxDrop(0));
        assertEquals(from, spots.get(0).stand());
        assertEquals(0, spots.get(0).walk());
        assertTrue(spots.size() > 1);
        for (Spot s : spots.subList(1, spots.size())) assertEquals(-1, s.walk());
    }

    @Test
    void aSpotWithCleanFeetOutranksOneStandingInASlab() {
        // the body stands on a slab (feet cell has collision): the clean cell beside it goes first although it is farther
        // a stand whose feet cell has a collision box (a slab) is no clean stand, and the ranking puts it after clean
        // ones even when it is nearer and cheaper to walk to
        var world = ReachFixtures.world(flat().set(FROM, "minecraft:oak_slab[type=bottom,waterlogged=false]"));
        assertFalse(Stands.cleanFeet(world, FROM));
        assertTrue(Stands.cleanFeet(world, FROM.offset(1, 0, 0)));
        var slab = new Stands.Ranked(FROM, 0, 0, Stands.cleanFeet(world, FROM), false, 0);
        var clean = new Stands.Ranked(FROM.offset(1, 0, 0), 5, 25, true, false, 0);
        assertTrue(Stands.ORDER.compare(clean, slab) < 0);
    }

    @Test
    void aSpotThatAlsoPlacesTheNextCellsOutranksTheNearestOne() {
        var target = new Cell(0, 64, 2);
        var w = flat();
        assertEquals(FROM, find(w, SpotRequest.of(placeAt(target), FROM)).get(0).stand());
        var cover = Map.of(new Cell(0, 64, 6), STONE, new Cell(1, 64, 6), STONE);
        var spots = find(w, SpotRequest.of(placeAt(target), FROM).cover(cover));
        assertEquals(2, spots.get(0).covers());
        assertTrue(spots.get(0).walk() > 0);
        assertTrue(spots.stream().anyMatch(s -> s.stand().equals(FROM) && s.covers() == 0));
    }

    @Test
    void aCoverCellInTheBodysOwnCellsIsNotCovered() {
        var target = new Cell(0, 64, 2);
        var cover = Map.of(FROM, STONE, FROM.offset(0, 1, 0), STONE);
        var spots = find(flat(), SpotRequest.of(placeAt(target), FROM).cover(cover));
        // standing in a cover cell is not covering it; standing beside it is
        var inIt = spots.stream().filter(s -> s.stand().equals(FROM)).findFirst().orElseThrow();
        assertEquals(0, inIt.covers());
        assertTrue(spots.stream().anyMatch(s -> s.covers() > 0));
    }

    @Test
    void soundMeansTheGoalWorksFromEyesOffTheCentre() {
        var target = new Cell(0, 64, 3);
        var world = ReachFixtures.world(flat());
        var goal = placeAt(target);
        var check = new ReachCheck(world);
        for (Spot s : new Spots(world).find(SpotRequest.of(goal, FROM))) {
            var e = ReachCheck.eyeAt(s.stand());
            boolean sound = true;
            for (double[] o : new double[][] {{0.15, 0}, {-0.15, 0}, {0, 0.15}, {0, -0.15}}) {
                sound &= check.check(e.add(o[0], 0, o[1]), goal, Set.of()).ok();
            }
            assertEquals(sound, s.sound(), s.stand().toString());
        }
    }

    @Test
    void theHeadOfAPlaceRankingIsSoundFirst() {
        // a floor cell one block wide ahead of the target: the 0.15 eyes still see it, so build a case with a
        // narrow window: a wall with a slit the centre eye sees through and the off-centre eyes do not
        var target = new Cell(0, 65, 4);
        var w = flat().set(new Cell(0, 64, 4), STONE);
        for (int x = -6; x <= 6; x++) for (int y = 64; y <= 66; y++) {
            if (x == 0 && y == 65) continue;
            w.set(new Cell(x, y, 2), STONE);
        }
        var spots = find(w, SpotRequest.of(placeAt(target), new Cell(0, 64, 1)));
        int head = Math.min(Spots.SOUND_RANKED, spots.size());
        boolean seenUnsound = false;
        for (Spot s : spots.subList(0, head)) {
            if (!s.sound()) seenUnsound = true;
            else assertFalse(seenUnsound, "a sound spot behind an unsound one in the head: " + spots.subList(0, head));
        }
    }

    @Test
    void aTargetNothingReachesHasNoSpots() {
        assertTrue(find(flat(), SpotRequest.of(breakAt(new Cell(0, 64, 40)), FROM)).isEmpty());
    }

    @Test
    void aScaffoldingColumnTargetIsReachedFromDownTheColumn() {
        // python col_low: a scaffolding place on top of a column is searched down to the column's foot
        var scaffold = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
        var w = flat();
        for (int y = 64; y <= 71; y++) w.set(new Cell(5, y, 5), scaffold);
        var target = new Cell(5, 72, 5);
        var goal = (Goal.Reach) Goal.reachToPlace(target, scaffold);
        var spots = find(w, SpotRequest.of(goal, new Cell(5, 64, 8)));
        assertFalse(spots.isEmpty());
        assertTrue(spots.stream().anyMatch(s -> s.stand().y() <= 66), "a ground spot beside the column is offered");
    }

    @Test
    void arrivedNeedsTheRealEyeToWork() {
        var target = new Cell(0, 64, 3);
        var spots = new Spots(ReachFixtures.world(flat()));
        var goal = placeAt(target);
        assertTrue(spots.arrived(new Pose(0.5, 64, 0.5, 0, 0, true), goal, Set.of()).ok());
        var far = spots.arrived(new Pose(0.5, 64, -20.5, 0, 0, true), goal, Set.of());
        assertFalse(far.ok());
        assertEquals("out_of_reach", far.reason());
    }

    @Test
    void arrivedRefusesABodyInAnAvoidedCell() {
        var target = new Cell(0, 64, 3);
        var goal = (Goal.Reach) Goal.reachToPlace(target, STONE, Set.of(FROM));
        var verdict = new Spots(ReachFixtures.world(flat())).arrived(new Pose(0.5, 64, 0.5, 0, 0, true), goal, Set.of());
        assertEquals("avoided", verdict.reason());
    }

    @Test
    void arrivedRefusesAPlaceWhenTheBodyBoxIsInTheTarget() {
        // the 0.6 arrival radius lets the body stand 0.4 into a neighbour (live run: 21 state_unreachable)
        var target = new Cell(0, 64, 3);
        var spots = new Spots(ReachFixtures.world(flat()));
        var verdict = spots.arrived(new Pose(0.5, 64, 2.8, 0, 0, true), placeAt(target), Set.of());
        assertEquals("crowded", verdict.reason());
        // a break has no such rule
        var broke = spots.arrived(new Pose(0.5, 64, 2.8, 0, 0, true), breakAt(target), Set.of());
        assertFalse("crowded".equals(broke.reason()));
    }

    @Test
    void arrivedUsesTheSupportsGiven() {
        var target = new Cell(0, 64, 3);
        var spots = new Spots(ReachFixtures.world(flat()));
        var body = new Pose(0.5, 64, 0.5, 0, 0, true);
        assertFalse(spots.arrived(body, placeAt(target), Set.of(new Cell(0, 64, 40))).ok());
        assertTrue(spots.arrived(body, placeAt(target), Set.of(new Cell(0, 63, 3))).ok());
    }

    @Test
    void anotherReachChangesWhatIsOffered() {
        var target = new Cell(0, 64, 4);
        var w = flat().set(target, STONE);
        var near = new Spots(ReachFixtures.world(w), 2.0).find(SpotRequest.of(breakAt(target), FROM));
        var far = new Spots(ReachFixtures.world(w)).find(SpotRequest.of(breakAt(target), FROM));
        assertTrue(near.size() < far.size());
    }

    @Test
    void theGoalsOwnDistanceIsHonoured() {
        var target = new Cell(0, 64, 4);
        var spots = new Spots(ReachFixtures.world(flat().set(target, STONE)));
        var close = spots.find(SpotRequest.of(breakAt(target).within(2.5), FROM));
        assertFalse(close.isEmpty());
        for (Spot s : close) assertTrue(s.stand().distanceSquared(target) <= 9, s.toString());
        var body = new Pose(0.5, 64, 0.5, 0, 0, true);
        assertTrue(spots.arrived(body, breakAt(target), Set.of()).ok());
        assertEquals("out_of_reach", spots.arrived(body, breakAt(target).within(2.5), Set.of()).reason());
        // a goal cannot lengthen the arm
        assertEquals(spots.find(SpotRequest.of(breakAt(target), FROM)), spots.find(SpotRequest.of(breakAt(target).within(20), FROM)));
        assertEquals("out_of_reach", spots.refusals(SpotRequest.of(breakAt(target).within(0.2), FROM)).keySet().stream()
            .filter(r -> r.equals("out_of_reach")).findFirst().orElse(null));
    }

    @Test
    void theWalkToASpotIsTheFloodsOwn() {
        var target = new Cell(0, 64, 9);
        var spots = new Spots(ReachFixtures.world(flat().set(target, STONE)));
        Spot best = spots.find(SpotRequest.of(breakAt(target), FROM)).getFirst();
        var walk = spots.flood(FROM, SpotRequest.DEFAULT_DROP);
        assertEquals(best.walk(), walk.cost(best.stand()));
        assertEquals(best.walk() + 1, walk.route(best.stand()).size(), "one cell per step of one, and the start");
    }

    @Test
    void theSameAskTwiceGivesTheSameList() {
        var target = new Cell(0, 64, 3);
        var spots = new Spots(ReachFixtures.world(flat()));
        var r = SpotRequest.of(placeAt(target), FROM);
        assertEquals(spots.find(r), spots.find(r));
    }

    /** Feet in a shut trapdoor's cell are no clean stand either, whatever the walk to it costs. */
    @Test
    void aSpotWithCleanFeetOutranksOneStandingOnATrapdoor() {
        var world = ReachFixtures.world(flat().set(FROM, "minecraft:oak_trapdoor[facing=north,half=bottom,open=false,powered=false,waterlogged=false]"));
        assertFalse(Stands.cleanFeet(world, FROM));
        assertTrue(Stands.ORDER.compare(new Stands.Ranked(FROM.offset(1, 0, 0), 5, 25, true, false, 0),
            new Stands.Ranked(FROM, 0, 0, Stands.cleanFeet(world, FROM), false, 0)) < 0);
    }
}
