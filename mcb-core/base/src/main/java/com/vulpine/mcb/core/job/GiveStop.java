package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.job.Rendezvous.Leg;
import com.vulpine.mcb.core.job.Rendezvous.Meet;
import com.vulpine.mcb.core.job.Rendezvous.Side;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * The giver's half of a hand-off (D11): a stop on the body that has the items. At its break it names where it stands (or
 * walks to the receiver's place, {@link Meet}), faces the receiver and throws level so that the items land about where
 * the receiver stands, and watches them until the receiver's {@link TakeStop} has them.
 *
 * <p>A thrown item cannot be picked up for 40 ticks and then goes to any body in reach, the giver too. So the giver
 * steps off a landing spot it stands near; and when the items still come back into its bag, both repositions (the
 * receiver stands where they landed, the giver steps back from it) and the giver throws them again. The second
 * suck-back ends the hand-off {@code sucked_back}: never an endless try.
 *
 * <p>It moves only its own body and reads the other through the {@link Rendezvous}. Ends DONE when the receiver's leg is
 * done; FAILED with {@code thrower_missing_items}, {@code thrower_busy}, {@code receiver_not_ready}, {@code no_drop_seen},
 * {@code drop_lost}, {@code no_pickup}, {@code sucked_back}, {@code reposition_stuck}, the reason of a walk or throw that
 * failed, {@code partner:<reason>} when the receiver ended it, or the reason it was cancelled with.
 */
public final class GiveStop implements Task {
    /** The receiver stops this far from the giver before the throw, as a player stands to be thrown to. */
    public static final double NEAR = 3;
    public static final int NEAR_HEIGHT = 2;
    /** The giver steps back to where the landing is this far, at least. */
    public static final double CLEAR = HandoffSite.CLEAR;
    /** The longest the giver's own body may stay busy with something else, in ticks. */
    public static final int BUSY_TICKS = 200;
    /** The throw shows within this many ticks, or the world does not show it at all. */
    public static final long SEEN_TICKS = 60;
    /** Nothing lies and nothing came: this long before the stack is called lost. */
    public static final long LOST_TICKS = 20;
    /** The receiver's own partial-receipt end is given this long to show before the stack is called lost. */
    static final long LOST_GRACE = 5;
    /** From the throw: the pickup delay plus the walk. */
    public static final long PICKUP_TICKS = 240;
    /** The two repositioning walks. */
    public static final long REPOSITION_TICKS = 300;
    /** The longest it waits for the receiver to be ready, in ticks. */
    public static final long MEET_TICKS = 900;
    /** A reservation lapses by itself this long after the throw, should the hand-off never end it. */
    public static final long RESERVE_TICKS = 600;

    private enum Phase { START, MEET, WATCH, REPOSITION }

    private final Body giver;
    private final HandoffRendezvous rv;
    private final Supplier<Map<String, Integer>> offer;
    private final HandoffSite site;

    private Status status = Status.RUNNING;
    private String reason = "";
    private Phase phase = Phase.START;
    private long since = -1;
    private long readySince = -1;

    private Action toss;
    private Action walk;
    private Map<String, Integer> thrown = Map.of();
    private final Map<String, Integer> low = new TreeMap<>();
    private final Map<String, Integer> back = new TreeMap<>();
    private boolean asked;
    private boolean armed;
    private boolean everSeen;
    private boolean stepped;
    private boolean repositionOrdered;
    private long tossDoneAt = -1;
    private long thrownAt;
    private long repositionAt;
    private long lostSince = -1;

    /** {@code offer} is asked when the giver is about to throw: what it can spare then (null or empty: nothing). */
    public GiveStop(Body giver, HandoffRendezvous rv, Supplier<Map<String, Integer>> offer, HandoffSite site) {
        this.giver = Objects.requireNonNull(giver, "giver");
        this.rv = Objects.requireNonNull(rv, "rv");
        this.offer = Objects.requireNonNull(offer, "offer");
        this.site = Objects.requireNonNull(site, "site");
    }

    /** The stop as the agenda makes it: on whatever body it is given. */
    public static StopWork work(HandoffRendezvous rv, Supplier<Map<String, Integer>> offer, HandoffSite site) {
        return (body, tick) -> new GiveStop(body, rv, offer, site);
    }

    @Override public String reason() { return reason; }

    @Override
    public void cancel() {
        cancel("cancelled");
    }

    @Override
    public void cancel(String why) {
        if (status != Status.RUNNING) return;
        fail(why);
    }

    /** Ends it FAILED with its own reason, which is the rendezvous' too. */
    private void fail(String why) {
        rv.end(why);
        over(Status.FAILED, why);
    }

    private void over(Status s, String why) {
        status = s;
        reason = why;
        stopWalk();
        if (rv.reservation() != null) site.registry().release(rv.reservation());
        rv.reservation(null);
        if (s == Status.DONE) rv.advance(Side.GIVER, Leg.DONE);
    }

    private void stopWalk() {
        if (walk != null && walk.status() == Action.Status.RUNNING) giver.cancel();
        walk = null;
    }

    @Override
    public Status tick(long tick) {
        if (status != Status.RUNNING) return status;
        if (since < 0) since = tick;
        if (rv.ended()) {
            if (rv.reason().isEmpty()) over(Status.DONE, "");
            else over(Status.FAILED, "partner:" + rv.reason());
            return status;
        }
        switch (phase) {
            case START -> start(tick);
            case MEET -> meet(tick);
            case WATCH -> watch(tick);
            case REPOSITION -> reposition(tick);
        }
        return status;
    }

    private void enter(Phase next, long tick) {
        phase = next;
        since = tick;
    }

    /** The giver's first free moment: what it can spare, then where it stands for the throw. */
    private void start(long tick) {
        if (missing(clean(offer.get()))) {
            fail("thrower_missing_items");
            return;
        }
        if (giver.busy()) {
            if (tick - since > BUSY_TICKS) fail("thrower_busy");
            return;
        }
        enter(Phase.MEET, tick);
        readySince = tick;
        if (rv.meet() == Meet.AT_GIVER) {
            rv.meetAt(giver.pose().cell());
            rv.advance(Side.GIVER, Leg.READY);
        }
    }

    private boolean missing(Map<String, Integer> give) {
        return give.isEmpty() || give.entrySet().stream().anyMatch(e -> giver.inventory().count(e.getKey()) < e.getValue());
    }

    private static Map<String, Integer> clean(Map<String, Integer> wanted) {
        Map<String, Integer> kept = new TreeMap<>();
        if (wanted != null) wanted.forEach((item, n) -> { if (n > 0) kept.put(item, n); });
        return kept;
    }

    /** Walks to the receiver if it stays, and throws once both are ready. */
    private void meet(long tick) {
        if (tick - readySince > MEET_TICKS) {
            fail("receiver_not_ready");
            return;
        }
        if (rv.leg(Side.RECEIVER) == Leg.REPOSITION && stuck(tick)) return;
        Leg mine = rv.leg(Side.GIVER);
        if (mine == Leg.READY && rv.leg(Side.RECEIVER) == Leg.READY) {
            throwItems(tick);
            return;
        }
        if (mine == Leg.WAITING) {
            if (rv.point() == null || giver.busy()) {
                if (giver.busy() && tick - since > BUSY_TICKS) fail("thrower_busy");
                return;
            }
            walk = giver.goTo(Goal.near(rv.point(), NEAR, NEAR_HEIGHT), site.walk());
            rv.advance(Side.GIVER, Leg.COMING);
        } else if (mine == Leg.COMING) {
            if (walk.status() == Action.Status.RUNNING) return;
            if (walk.status() == Action.Status.FAILED) {
                fail(walk.reason());
                return;
            }
            walk = null;
            rv.advance(Side.GIVER, Leg.READY); // a walk that ended short is still as close as it will get
        }
    }

    /** The two repositioning walks took too long: ends it {@code reposition_stuck}. */
    private boolean stuck(long tick) {
        if (tick - repositionAt <= REPOSITION_TICKS) return false;
        fail("reposition_stuck");
        return true;
    }

    /** The giver faces the receiver and throws level, so that the items fly to about where it stands. */
    private void throwItems(long tick) {
        Map<String, Integer> give = back.isEmpty() ? clean(offer.get()) : Map.copyOf(back);
        if (missing(give)) {
            fail("thrower_missing_items");
            return;
        }
        if (giver.busy()) {
            if (tick - since > BUSY_TICKS) fail("thrower_busy");
            return;
        }
        if (!asked) {
            asked = true;
            rv.offer(give);
        }
        if (rv.reservation() != null) site.registry().release(rv.reservation());
        var at = giver.pose();
        rv.reservation(site.registry().reserve(giver.id(), rv.receiver(), give.keySet(), at.x(), at.y(), at.z(),
            site.drops(), tick + RESERVE_TICKS));
        Cell to = rv.place(Side.RECEIVER) != null ? rv.place(Side.RECEIVER) : rv.point();
        thrown = give;
        low.clear();
        give.forEach((item, n) -> low.put(item, giver.inventory().count(item) - n));
        back.clear();
        armed = false;
        everSeen = false;
        stepped = false;
        lostSince = -1;
        tossDoneAt = -1;
        thrownAt = tick;
        rv.advance(Side.GIVER, Leg.THROWN);
        toss = giver.drop(give, new Cell(to.x(), giver.pose().cell().y() + 1, to.z()));
        enter(Phase.WATCH, tick);
        if (toss.status() == Action.Status.FAILED) fail(toss.reason());
    }

    /** What lies thrown: the giver keeps clear of it, counts what came back, and waits for the receiver to have it. */
    private void watch(long tick) {
        if (toss.status() == Action.Status.RUNNING) return;
        if (toss.status() == Action.Status.FAILED) {
            fail(toss.reason());
            return;
        }
        if (tossDoneAt < 0) tossDoneAt = tick;
        if (!armed) {
            armed = true;
            thrown.forEach((item, n) -> low.put(item, Math.min(low.get(item), giver.inventory().count(item))));
        }
        if (rv.leg(Side.RECEIVER) == Leg.DONE) {
            rv.end("");
            over(Status.DONE, "");
            return;
        }
        if (tookBack()) {
            rv.suckedBack(rv.landed());
            if (rv.ended()) {
                over(Status.FAILED, rv.reason());
                return;
            }
            stopWalk();
            repositionOrdered = false;
            repositionAt = tick;
            enter(Phase.REPOSITION, tick);
            return;
        }
        if (tick - thrownAt > PICKUP_TICKS) {
            fail("no_pickup");
            return;
        }
        List<Drop> lying = site.registry().lying(rv.reservation(), site.drops());
        if (lying.isEmpty()) {
            lost(tick);
            return;
        }
        everSeen = true;
        lostSince = -1;
        List<Drop> settled = lying.stream().filter(Drop::onGround).toList();
        if (settled.isEmpty()) return;
        Cell at = rv.place(Side.RECEIVER);
        Drop mine = settled.stream().min(Comparator.comparingDouble((Drop d) -> at == null ? 0 : fromPlace(d, at))
            .thenComparing(Drop::uuid)).orElseThrow();
        rv.landed(mine.cell());
        stepAside(settled);
    }

    private static double fromPlace(Drop d, Cell c) {
        return Math.hypot(d.x() - (c.x() + 0.5), d.z() - (c.z() + 0.5)) + Math.abs(d.y() - c.y());
    }

    /** Nothing of it lies: taken (inventories settle within a few ticks), never seen, or gone. */
    private void lost(long tick) {
        if (!everSeen) {
            if (tick - tossDoneAt > SEEN_TICKS) fail("no_drop_seen");
            return;
        }
        if (lostSince < 0) lostSince = tick;
        if (tick - lostSince < LOST_TICKS + LOST_GRACE) return;
        fail("drop_lost");
    }

    /** What came back to the giver since the throw lands in {@code back}; true when anything did. */
    private boolean tookBack() {
        for (String item : thrown.keySet()) {
            int now = giver.inventory().count(item);
            if (now > low.get(item)) {
                // never more than was thrown: a stack the giver picked up on its own is not the hand-off's
                back.merge(item, Math.min(now - low.get(item), thrown.get(item)), Integer::sum);
                low.put(item, now);
            }
        }
        back.values().removeIf(n -> n <= 0);
        return !back.isEmpty();
    }

    /** The giver walks off a spot where what landed is within its own reach: it would take it back. */
    private void stepAside(List<Drop> settled) {
        if (stepped || giver.busy()) return;
        Drop close = settled.stream().filter(d -> HandoffSite.within(giver, d, HandoffSite.SUCK)).findFirst().orElse(null);
        if (close == null) return;
        var stands = site.stands(close.cell());
        if (stands.isEmpty()) return;
        stepped = true;
        walk = giver.goTo(new Goal.StandOn(stands), site.walk());
    }

    /**
     * The items are back in the giver's bag: the receiver stands where they had landed, the giver steps back from that
     * spot, and throws again from there.
     */
    private void reposition(long tick) {
        if (stuck(tick)) return;
        if (!repositionOrdered) {
            if (giver.busy()) return;
            repositionOrdered = true;
            Cell spot = rv.landed() != null ? rv.landed() : giver.pose().cell();
            var stands = site.stands(spot);
            if (!stands.isEmpty() && !stands.contains(giver.pose().cell())) {
                walk = giver.goTo(new Goal.StandOn(stands), site.walk());
                return;
            }
        } else if (walk != null) {
            if (walk.status() == Action.Status.RUNNING) return;
            if (walk.status() == Action.Status.FAILED) {
                fail(walk.reason());
                return;
            }
            walk = null;
        }
        if (giver.busy()) return;
        rv.advance(Side.GIVER, Leg.READY);
        readySince = tick;
        enter(Phase.MEET, tick);
    }
}
