package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Rendezvous.Leg;
import com.vulpine.mcb.core.job.Rendezvous.Meet;
import com.vulpine.mcb.core.job.Rendezvous.Side;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/**
 * A hand-off as two stops that meet through a {@link Rendezvous}: the giver's walk, throw and watch, the receiver's walk
 * and pickup, what is reserved, and what each side says when the other ends.
 */
class GiveTakeStopTest {
    private static final String BREAD = "minecraft:bread";

    private final List<Drop> ground = new ArrayList<>();
    private final Handoffs registry = new Handoffs();
    private final ScriptedBody giver = new ScriptedBody("t").inventory(new Inventory(Map.of(BREAD, 8), 30))
        .pose(new Pose(0.5, 64, 0.5, 0, 0, true));
    private final ScriptedBody receiver = new ScriptedBody("r").inventory(new Inventory(Map.of(), 30))
        .pose(new Pose(3.5, 64, 0.5, 0, 0, true));
    private final List<Cell> thrownToward = new ArrayList<>();
    private int drops;
    /** Where the next throw lands. */
    private double landX = 5.5, landY = 64, landZ = 0.5;
    private Predicate<Cell> standable = c -> true;
    /** Liquid cells; null where the site knows of none. */
    private Predicate<Cell> liquid;
    /** How the next throw lands: on the ground, floating on water, or still in the air. */
    private boolean landsOnGround = true, landsInWater;
    private HandoffRendezvous rv;
    private GiveStop give;
    private TakeStop take;
    private long tick;

    private HandoffSite site() {
        return new HandoffSite(registry, (x, y, z, r) -> ground.stream()
            .filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= r).toList(), standable, liquid, WalkRules.OPEN);
    }

    private static Consumer<ScriptedBody.Call> walkScript(ScriptedBody b) {
        return call -> {
            if (!call.op().equals("goTo")) return;
            if (call.args().getFirst() instanceof Goal.Near n) {
                b.pose(new Pose(n.centre().x() + .5, n.centre().y(), n.centre().z() + .5, 0, 0, true));
            } else if (call.args().getFirst() instanceof Goal.StandOn s) {
                Cell c = s.cells().first();
                b.pose(new Pose(c.x() + .5, c.y(), c.z() + .5, 0, 0, true));
            }
            call.handle().done("arrived");
        };
    }

    private Consumer<ScriptedBody.Call> throwScript() {
        return call -> {
            if (!call.op().equals("drop")) return;
            @SuppressWarnings("unchecked") Map<String, Integer> given = (Map<String, Integer>) call.args().getFirst();
            thrownToward.add((Cell) call.args().get(1));
            giver.inventory(new Inventory(Map.of(BREAD, giver.inventory().count(BREAD) - given.get(BREAD)), 30));
            ground.add(new Drop("d" + ++drops, BREAD, given.get(BREAD), landX, landsInWater ? landY + .7 : landY, landZ, landsOnGround,
                Drop.UNKNOWN_LIFETIME, landsInWater));
            call.handle().done("threw");
        };
    }

    private void play() {
        giver.onCall(throwScript().andThen(walkScript(giver)));
        receiver.onCall(walkScript(receiver));
    }

    private void start(Meet meet) {
        play();
        make(meet, () -> Map.of(BREAD, 4));
    }

    private void make(Meet meet, java.util.function.Supplier<Map<String, Integer>> offer) {
        rv = new HandoffRendezvous("h1", giver.id(), receiver.id(), meet);
        give = new GiveStop(giver, rv, offer, site());
        take = new TakeStop(receiver, rv, site());
    }

    private void start() {
        start(Meet.AT_GIVER);
    }

    /** One tick of both stops, the giver's first; stops once either has ended. */
    private void run(int ticks) {
        for (int i = 0; i < ticks; i++) {
            ++tick;
            if (give.tick(tick) == Task.Status.RUNNING | take.tick(tick) == Task.Status.RUNNING) continue;
            return;
        }
    }

    /** Runs until the giver's stop ends. */
    private void runGive(int ticks) {
        for (int i = 0; i < ticks; i++) {
            ++tick;
            Task.Status g = give.tick(tick);
            take.tick(tick);
            if (g != Task.Status.RUNNING) return;
        }
    }

    /** Runs until both ended. */
    private void runBoth(int ticks) {
        for (int i = 0; i < ticks; i++) {
            ++tick;
            Task.Status g = give.tick(tick);
            Task.Status t = take.tick(tick);
            if (g != Task.Status.RUNNING && t != Task.Status.RUNNING) return;
        }
    }

    /** The game lets the body take every stack within its reach. */
    private void take(ScriptedBody who) {
        var p = who.pose();
        for (Drop d : List.copyOf(ground)) {
            if (Math.hypot(d.x() - p.x(), d.z() - p.z()) > 1.3) continue;
            ground.remove(d);
            who.inventory(new Inventory(Map.of(BREAD, who.inventory().count(BREAD) + d.count()), 30));
        }
    }

    private long throwsOf(ScriptedBody b) {
        return b.calls().stream().filter(c -> c.op().equals("drop")).count();
    }

    @Test
    void theGiverNamesItsPlaceAndTheReceiverWalksOntoWhatLandedBehindItAndTakesIt() {
        start();
        run(1);
        assertEquals(new Cell(0, 64, 0), rv.point(), "the giver stayed: that is the meeting point");
        assertEquals(Leg.READY, rv.leg(Side.GIVER));
        assertEquals(Leg.READY, rv.leg(Side.RECEIVER), "the receiver was close enough already");
        run(2);
        assertEquals(1, throwsOf(giver));
        assertEquals(new Cell(3, 65, 0), thrownToward.getFirst(), "thrown level at the receiver, not down at its feet");
        assertEquals(Leg.THROWN, rv.leg(Side.GIVER));
        assertEquals(List.of(BREAD), List.copyOf(rv.items().keySet()));
        run(2);
        assertEquals(Goal.near(new Cell(5, 64, 0), 0, 1), receiver.calls().getLast().args().getFirst(),
            "it goes to where the items lie, past where it stood");
        take(receiver);
        runBoth(4);
        assertEquals(Task.Status.DONE, take.tick(tick + 1));
        assertEquals(4, receiver.inventory().count(BREAD));
        assertEquals(4, giver.inventory().count(BREAD));
        assertEquals(List.of(), registry.live(), "the reservation ends with the hand-off");
        assertTrue(rv.ended());
        assertEquals("", rv.reason());
        assertEquals(Leg.DONE, rv.leg(Side.RECEIVER));
    }

    @Test
    void whenTheGiverComesOverTheReceiverStaysAndNamesItsPlace() {
        giver.pose(new Pose(20.5, 64, 0.5, 0, 0, true));
        start(Meet.AT_RECEIVER);
        run(2);
        assertEquals(new Cell(3, 64, 0), rv.point(), "the receiver kept working where it was");
        assertEquals(Goal.near(new Cell(3, 64, 0), GiveStop.NEAR, GiveStop.NEAR_HEIGHT), giver.calls().getFirst().args().getFirst());
        assertEquals(Leg.COMING, rv.leg(Side.GIVER));
        run(2);
        assertEquals(1, throwsOf(giver));
        assertTrue(receiver.calls().isEmpty() || receiver.calls().stream().noneMatch(c -> c.op().equals("goTo")),
            "the receiver did not walk to the giver");
    }

    @Test
    void theReceiverWalksUpToTheGiverFirstWhenItIsFar() {
        receiver.pose(new Pose(20.5, 64, 0.5, 0, 0, true));
        start();
        receiver.onCall(call -> { });
        run(2);
        assertEquals(Goal.near(new Cell(0, 64, 0), GiveStop.NEAR, GiveStop.NEAR_HEIGHT), receiver.calls().getFirst().args().getFirst());
        assertEquals(Leg.COMING, rv.leg(Side.RECEIVER));
        assertEquals(0, throwsOf(giver), "no throw until the receiver is close enough to be thrown to");
    }

    @Test
    void theReceiverWaitsForTheGiversBreakAndEndsNamingItWhenItNeverComes() {
        start();
        receiver.pose(new Pose(20.5, 64, 0.5, 0, 0, true));
        for (int i = 0; i < TakeStop.GIVER_WAIT_TICKS + 5 && take.tick(++tick) == Task.Status.RUNNING; i++) {
            assertTrue(receiver.calls().isEmpty(), "it does not walk until the giver has said where");
        }
        assertEquals(Task.Status.FAILED, take.tick(++tick));
        assertEquals("giver_not_ready", take.reason());
        assertEquals("giver_not_ready", rv.reason());
        assertEquals(Task.Status.FAILED, give.tick(++tick));
        assertEquals("partner:giver_not_ready", give.reason(), "the giver, starting late, sees it was given up on");
        assertEquals(0, throwsOf(giver));
    }

    @Test
    void whatIsThrownIsReservedFromTheThrowOnAndHiddenFromEverybodyElse() {
        var all = site().drops();
        var hidden = registry.hide(all);
        start();
        run(3);
        assertEquals(1, registry.live().size());
        assertEquals(1, all.near(5.5, 64, 0.5, 20).size());
        assertEquals(List.of(), hidden.near(5.5, 64, 0.5, 20), "a third body does not see it");
        assertEquals(1, hidden.withReserved().near(5.5, 64, 0.5, 20).size(), "the hand-off does");
        take(receiver);
        runBoth(5);
        assertEquals(List.of(), registry.live());
    }

    @Test
    void whatLiesAfterTheGiveStopIsCancelledIsEverybodysAgain() {
        var hidden = registry.hide(site().drops());
        start();
        run(3);
        assertEquals(List.of(), hidden.near(5.5, 64, 0.5, 20));
        give.cancel();
        assertEquals(1, hidden.near(5.5, 64, 0.5, 20).size());
        assertEquals(Task.Status.FAILED, give.tick(++tick));
        assertEquals("cancelled", give.reason());
    }

    @Test
    void theGiverStepsOffALandingWithinItsOwnReach() {
        landX = 1.5;
        start();
        run(5);
        var walk = giver.calls().getLast();
        assertEquals("goTo", walk.op());
        var stands = assertInstanceOf(Goal.StandOn.class, walk.args().getFirst()).cells();
        assertFalse(stands.isEmpty());
        assertTrue(stands.stream().allMatch(c -> Math.hypot(c.x() - 1, c.z()) >= GiveStop.CLEAR - 1e-9), "every stand is clear of the landing");
    }

    @Test
    void aGiverWithNoKnowledgeOfWhereToStandDoesNotWalkOff() {
        landX = 1.5;
        standable = null;
        start();
        run(7);
        assertTrue(giver.calls().stream().noneMatch(c -> c.op().equals("goTo")));
    }

    @Test
    void whatComesBackIsThrownAgainAfterBothRepositionAndTheReceiverGetsIt() {
        landX = 1.5;
        standable = null; // it stays where it is: no stepping aside
        start();
        run(5);
        assertEquals(4, giver.inventory().count(BREAD));
        take(giver); // the delay is over: the giver is nearest and takes them back
        assertEquals(8, giver.inventory().count(BREAD));
        landX = 2.5; // thrown again from the same place, it lands a block further
        run(2);
        assertEquals(1, rv.suckbacks());
        assertEquals(new Cell(1, 64, 0), rv.landed());
        assertEquals(Goal.near(new Cell(1, 64, 0), 0, 1), receiver.calls().getLast().args().getFirst(),
            "the receiver had stood where the items landed");
        run(4);
        assertEquals(2, throwsOf(giver), "thrown again");
        run(1);
        take(receiver);
        runBoth(6);
        assertEquals(Task.Status.DONE, take.tick(tick + 1));
        assertEquals(4, receiver.inventory().count(BREAD));
        assertEquals("", rv.reason());
    }

    @Test
    void theSecondTimeItComesBackBothEndSayingSo() {
        landX = 1.5;
        standable = null;
        start();
        run(5);
        take(giver);
        run(5);
        take(giver);
        runBoth(10);
        assertEquals(Task.Status.FAILED, give.tick(tick + 1));
        assertEquals("sucked_back", give.reason());
        assertEquals("sucked_back", rv.reason());
        assertEquals(Task.Status.FAILED, take.tick(tick + 2));
        assertEquals("partner:sucked_back", take.reason());
        assertEquals(List.of(), registry.live());
        assertEquals(2, throwsOf(giver), "no third throw");
    }

    @Test
    void aGiverWithNothingToSpareEndsItAtOnceAndTheReceiverEndsNamingIt() {
        giver.inventory(new Inventory(Map.of(), 30));
        start();
        run(3);
        assertEquals(Task.Status.FAILED, give.tick(++tick));
        assertEquals("thrower_missing_items", give.reason());
        assertEquals(Task.Status.FAILED, take.tick(++tick));
        assertEquals("partner:thrower_missing_items", take.reason());
        make(Meet.AT_GIVER, () -> null);
        run(3);
        assertEquals("thrower_missing_items", give.reason());
    }

    @Test
    void aGiverBusyForTooLongEndsNamingIt() {
        giver.goTo(Goal.near(new Cell(40, 64, 0), 1));
        start();
        giver.onCall(call -> { });
        runGive(GiveStop.BUSY_TICKS + 10);
        assertEquals(Task.Status.FAILED, give.tick(tick + 1));
        assertEquals("thrower_busy", give.reason());
    }

    @Test
    void aReceiverBusyForTooLongEndsNamingIt() {
        receiver.pose(new Pose(20.5, 64, 0.5, 0, 0, true));
        receiver.goTo(Goal.near(new Cell(40, 64, 0), 1));
        start();
        for (int i = 0; i < GiveStop.BUSY_TICKS + 10; i++) {
            give.tick(++tick);
            if (take.tick(tick) != Task.Status.RUNNING) break;
        }
        assertEquals("receiver_busy", take.reason());
        assertEquals("receiver_busy", rv.reason());
    }

    @Test
    void aFailedWalkToTheGiverEndsWithTheWalksReasonAndTheGiverSaysPartner() {
        receiver.pose(new Pose(20.5, 64, 0.5, 0, 0, true));
        start();
        receiver.onCall(call -> call.handle().fail("no_path", "x"));
        run(4);
        assertEquals("no_path", take.reason());
        assertEquals(Task.Status.FAILED, give.tick(++tick));
        assertEquals("partner:no_path", give.reason());
    }

    @Test
    void aWalkThatEndsFarAwayStillGoesOnToTheThrow() {
        receiver.pose(new Pose(20.5, 64, 0.5, 0, 0, true));
        start();
        receiver.onCall(call -> call.handle().done("arrived"));
        run(5);
        assertEquals(1, throwsOf(giver));
    }

    @Test
    void aThrowThatFailsEndsItWithItsReasonAndReleasesWhatWasReserved() {
        start();
        giver.onCall(call -> call.handle().fail("missing_item", "x"));
        run(3);
        assertEquals(Task.Status.FAILED, give.tick(++tick));
        assertEquals("missing_item", give.reason());
        assertEquals(List.of(), registry.live());
    }

    @Test
    void aThrowStillGoingOnIsWaitedFor() {
        start();
        giver.onCall(call -> { });
        run(30);
        assertEquals(Task.Status.RUNNING, give.tick(++tick));
        giver.inventory(new Inventory(Map.of(BREAD, 4), 30));
        giver.last().done("threw");
        run(3);
        assertEquals(Task.Status.RUNNING, give.tick(++tick));
    }

    @Test
    void aThrowNobodyEverSeesEndsNoDropSeen() {
        start();
        giver.onCall(call -> {
            giver.inventory(new Inventory(Map.of(BREAD, 4), 30));
            call.handle().done("threw");
        });
        runGive(300);
        assertEquals("no_drop_seen", give.reason());
    }

    @Test
    void itemsNobodyTakesEndTheHandoffNoPickup() {
        start();
        receiver.onCall(call -> { }); // its walk to the items never ends
        runGive(400);
        assertEquals("no_pickup", give.reason());
        assertEquals(List.of(), registry.live());
    }

    @Test
    void itemsThatVanishWithoutReachingTheReceiverAreLost() {
        start();
        run(5);
        ground.clear();
        runGive(60);
        assertEquals("drop_lost", give.reason());
    }

    @Test
    void whatCouldBeHadIsEnoughWhenTheRestIsGone() {
        start();
        run(5);
        receiver.inventory(new Inventory(Map.of(BREAD, 2), 30));
        ground.clear();
        runBoth(60);
        assertEquals(Task.Status.DONE, take.tick(tick + 1));
        assertEquals(Task.Status.DONE, give.tick(tick + 2));
        assertEquals("", rv.reason());
    }

    @Test
    void aStackThatRollsOnSendsTheReceiverAfterItAgain() {
        start();
        run(3);
        receiver.onCall(call -> { }); // a long walk
        receiver.cancel();
        run(2);
        assertEquals(Goal.near(new Cell(5, 64, 0), 0, 1), receiver.calls().getLast().args().getFirst());
        ground.clear();
        ground.add(new Drop("d1", BREAD, 4, 8.5, 64, 0.5, true));
        run(3);
        assertEquals(Goal.near(new Cell(8, 64, 0), 0, 1), receiver.calls().getLast().args().getFirst());
    }

    @Test
    void aFailedWalkToTheItemsEndsTheHandoffWithItsReason() {
        start();
        run(3);
        receiver.onCall(call -> call.handle().fail("unreachable", "x"));
        receiver.cancel();
        ground.clear();
        ground.add(new Drop("d9", BREAD, 4, 9.5, 64, 0.5, true));
        runBoth(8);
        assertEquals("unreachable", take.reason());
        assertEquals("partner:unreachable", give.reason());
    }

    @Test
    void aReceiverThatNeverGetsThereEndsNoPickupAfterAFewWalks() {
        start();
        receiver.onCall(call -> call.handle().done("stopped short"));
        runBoth(80);
        assertEquals("no_pickup", take.reason());
        assertEquals("partner:no_pickup", give.reason());
    }

    @Test
    void cancellingTheTakeStopStopsItsWalkAndTheGiverEndsNamingThePartnersReason() {
        receiver.pose(new Pose(20.5, 64, 0.5, 0, 0, true));
        start();
        receiver.onCall(call -> { });
        run(3);
        assertTrue(receiver.busy());
        take.cancel("preempted:defend");
        assertFalse(receiver.busy());
        assertEquals(Task.Status.FAILED, take.tick(++tick));
        assertEquals("preempted:defend", take.reason());
        assertEquals("preempted:defend", rv.reason());
        assertEquals(Task.Status.FAILED, give.tick(++tick));
        assertEquals("partner:preempted:defend", give.reason());
        take.cancel("late");
        assertEquals("preempted:defend", rv.reason());
    }

    @Test
    void cancellingWithNoReasonSaysCancelled() {
        start();
        run(2);
        take.cancel();
        assertEquals("cancelled", rv.reason());
    }

    @Test
    void theGiveStopCancelledMidWalkEndsTheReceiversToo() {
        giver.pose(new Pose(20.5, 64, 0.5, 0, 0, true));
        start(Meet.AT_RECEIVER);
        giver.onCall(call -> { });
        run(2);
        assertTrue(giver.busy());
        give.cancel("preempted:defend");
        assertFalse(giver.busy());
        assertEquals(Task.Status.FAILED, take.tick(++tick));
        assertEquals("partner:preempted:defend", take.reason());
    }

    @Test
    void aRepositionThatNeverEndsFailsNamingIt() {
        landX = 1.5;
        standable = null;
        start();
        run(5);
        take(giver);
        receiver.pose(new Pose(8.5, 64, 0.5, 0, 0, true));
        receiver.onCall(call -> { });
        run(3);
        runGive((int) GiveStop.REPOSITION_TICKS + 5);
        assertEquals("reposition_stuck", give.reason());
    }

    @Test
    void aFailedRepositionWalkEndsWithItsReason() {
        landX = 1.5;
        standable = null;
        start();
        run(5);
        take(giver);
        receiver.pose(new Pose(8.5, 64, 0.5, 0, 0, true));
        receiver.onCall(call -> call.handle().fail("unreachable", "x"));
        runBoth(10);
        assertEquals("unreachable", take.reason());
        assertEquals("partner:unreachable", give.reason());
    }

    @Test
    void anItemOfAnotherKindOrBeforeTheThrowIsNotReserved() {
        ground.add(new Drop("old", BREAD, 2, 5.5, 64, 0.5, true));
        ground.add(new Drop("other", "minecraft:stone", 2, 5.5, 64, 0.5, true));
        start();
        run(3);
        var hidden = registry.hide(site().drops());
        assertEquals(List.of("old", "other"), hidden.near(5.5, 64, 0.5, 5).stream().map(Drop::uuid).sorted().toList());
        assertEquals(List.of("d1"), registry.lying(registry.live().getFirst(), site().drops()).stream().map(Drop::uuid).toList());
    }

    // ---- what the game's pickup reaches -----------------------------------------------------------------------

    @Test
    void aStackLyingABlockBelowTheReceiverIsWalkedDownTo() {
        // house-large 20261218T232742: the stack rested at y 67.0, 0.66 off flat from a receiver standing at 68.0; the
        // game picks up nothing that far below the feet, and the receiver stood there waiting until no_pickup
        landX = 3.9;
        landY = 63;
        start();
        run(4);
        assertEquals(1, throwsOf(giver));
        assertEquals(Goal.near(new Cell(3, 63, 0), 0, 1), receiver.calls().getLast().args().getFirst(),
            "the receiver steps down to the stack: from a block above it never comes into reach");
    }

    @Test
    void theReachIsTheGamesPickupBoxNotJustTheFlatDistance() {
        // a player's box (0.6 x 1.8) grown by 0.5 up and down meets an item's (0.25 tall): from 0.75 under the feet
        // to 2.3 over them
        ScriptedBody body = new ScriptedBody("b").pose(new Pose(0.5, 64, 0.5, 0, 0, true));
        assertTrue(HandoffSite.within(body, new Drop("a", BREAD, 1, 0.5, 63.5, 0.5), HandoffSite.RANGE), "on a slab half a block down");
        assertTrue(HandoffSite.within(body, new Drop("b", BREAD, 1, 0.5, 63.3, 0.5), HandoffSite.RANGE));
        assertFalse(HandoffSite.within(body, new Drop("c", BREAD, 1, 0.5, 63.2, 0.5), HandoffSite.RANGE));
        assertFalse(HandoffSite.within(body, new Drop("d", BREAD, 1, 0.5, 63.0, 0.5), HandoffSite.RANGE), "a full block down");
        assertTrue(HandoffSite.within(body, new Drop("e", BREAD, 1, 0.5, 66.2, 0.5), HandoffSite.RANGE));
        assertFalse(HandoffSite.within(body, new Drop("f", BREAD, 1, 0.5, 66.4, 0.5), HandoffSite.RANGE), "over its head");
        assertFalse(HandoffSite.within(body, new Drop("g", BREAD, 1, 1.6, 64, 0.5), HandoffSite.RANGE), "too far flat");
    }

    // ---- a stack that lands in water --------------------------------------------------------------------------

    /** The giver's last throw, as the cell it was aimed at. */
    private Cell aimed() {
        return thrownToward.getLast();
    }

    @Test
    void aStackFloatingOnWaterBeyondReachIsWadedForAndTheHandoffEndsDone() {
        // house-large 20261218T231124: the stack flew past the receiver onto a pond and floated there, 1.46 blocks off
        landX = 5.0;
        landsOnGround = false;
        landsInWater = true;
        start();
        run(4);
        assertEquals(1, throwsOf(giver));
        assertEquals(new Cell(5, 64, 0), rv.landed(), "the giver saw where it floats");
        assertEquals(Goal.near(new Cell(5, 64, 0), 0, 1), receiver.calls().getLast().args().getFirst(),
            "the receiver walks to the floating stack: it does not wait for it to land");
        take(receiver);
        runBoth(6);
        assertEquals(Task.Status.DONE, take.tick(tick + 1));
        assertEquals(Task.Status.DONE, give.tick(tick + 2));
        assertEquals(4, receiver.inventory().count(BREAD));
        assertEquals("", rv.reason());
        assertEquals(List.of(), registry.live());
    }

    @Test
    void aStackStillFallingIsWaitedForAndFetchedOnceItHasLanded() {
        landX = 8.5;
        landsOnGround = false;
        start();
        run(4);
        assertEquals(1, throwsOf(giver));
        long walks = receiver.calls().stream().filter(c -> c.op().equals("goTo")).count();
        run(30);
        assertEquals(walks, receiver.calls().stream().filter(c -> c.op().equals("goTo")).count(),
            "it does not chase what is still in the air");
        assertEquals(Task.Status.RUNNING, take.tick(tick + 1));
        assertEquals(Task.Status.RUNNING, give.tick(tick + 1));
        assertEquals(null, rv.landed(), "the giver does not call it landed either");
        ground.clear();
        ground.add(new Drop("d1", BREAD, 4, 8.5, 64, 0.5, true));
        run(3);
        assertEquals(Goal.near(new Cell(8, 64, 0), 0, 1), receiver.calls().getLast().args().getFirst());
    }

    @Test
    void theGiverTossesAwayFromAPondWhenAnotherHeadingLandsOnDryGround() {
        // the pond lies where a level throw at the receiver comes down: x 3 to 5, z -1 to 1
        liquid = c -> c.x() >= 3 && Math.abs(c.z()) <= 1;
        start();
        run(3);
        assertEquals(1, throwsOf(giver));
        Cell at = aimed();
        assertEquals(65, at.y(), "still thrown level, a block over its feet");
        assertTrue(Math.abs(at.z()) >= 2, "aimed off the pond, beside the receiver: " + at);
        assertTrue(Math.hypot(at.x() - 3, at.z()) <= 2.9, "and still near the receiver: " + at);
    }

    @Test
    void theGiverKeepsTheDirectTossWhenNoHeadingLandsDry() {
        liquid = c -> true;
        start();
        run(3);
        assertEquals(new Cell(3, 65, 0), aimed(), "at the receiver, as before");
    }

    @Test
    void theGiverKeepsTheDirectTossWhenItLandsDry() {
        liquid = c -> false;
        start();
        run(3);
        assertEquals(new Cell(3, 65, 0), aimed());
    }

    @Test
    void aTossNeedsStandableGroundToLandOnNotJustNoWater() {
        liquid = c -> false;
        standable = c -> c.x() < 3 || c.z() >= 2; // a drop beyond x 3 on the receiver's row is into a chasm
        start();
        run(3);
        assertEquals(65, aimed().y());
        assertTrue(aimed().z() >= 2, "aimed to where there is ground: " + aimed());
    }

    @Test
    void aSiteThatKnowsOfNoLiquidNeverAimsOff() {
        liquid = null;
        start();
        run(3);
        assertEquals(new Cell(3, 65, 0), aimed());
    }

    @Test
    void theGiverFinishesItsOwnUnitBeforeTheStopStartsSoItNeverThrowsMidWork() {
        // The agenda starts a give stop only at a break; here the stop's first tick is the giver's first free moment.
        start();
        assertEquals(Leg.WAITING, rv.leg(Side.GIVER));
        assertEquals(Leg.WAITING, rv.leg(Side.RECEIVER));
        assertTrue(giver.calls().isEmpty());
        run(1);
        assertEquals(Leg.READY, rv.leg(Side.GIVER));
    }
}
