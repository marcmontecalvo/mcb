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

/**
 * The receiver's half of a hand-off (D11): a stop on the body that is given the items. It walks up to where the giver
 * says it stands (or stays, when the giver comes over), stands ready to be thrown to, and once the giver has thrown walks
 * onto what landed and takes it. It moves only its own body and reads the other through the {@link Rendezvous}.
 *
 * <p>Ends DONE when its bag holds what was offered, or, when part was lost, what could be had and nothing lies any more;
 * FAILED with {@code giver_not_ready}, {@code receiver_busy}, {@code no_pickup}, {@code no_room} (its bag is full of what
 * the job needs, so no junk could be thrown away for the stack), the reason of a walk or a throw that failed,
 * {@code partner:<reason>} when the giver ended it, or the reason it was cancelled with.
 */
public final class TakeStop implements Task {
    /** The longest it waits for the giver to say where it stands, in ticks (more than the giver's own busy wait). */
    public static final long GIVER_WAIT_TICKS = GiveStop.BUSY_TICKS + 100;
    /** Walks to a lying stack that ended without reaching it. */
    static final int MAX_WALKS = 4;

    private final Body receiver;
    private final HandoffRendezvous rv;
    private final HandoffSite site;

    private Status status = Status.RUNNING;
    private String reason = "";
    private long since = -1;
    private boolean pointSeen;
    private Action walk;
    private Map<String, Integer> baseline;
    private boolean fetching;
    private boolean repositionOrdered;
    private boolean retargeting;
    private Cell goal;
    private int walks;
    private long lostSince = -1;

    /** Makes room in a full bag by throwing junk away; null when the stop may throw nothing. */
    private final RoomMaker room;

    public TakeStop(Body receiver, HandoffRendezvous rv, HandoffSite site) {
        this(receiver, rv, site, null);
    }

    /** As above; with a {@code spare} the receiver whose bag is full throws away what the job has no use for to take its stack. */
    public TakeStop(Body receiver, HandoffRendezvous rv, HandoffSite site, Spare spare) {
        this.receiver = Objects.requireNonNull(receiver, "receiver");
        this.rv = Objects.requireNonNull(rv, "rv");
        this.site = Objects.requireNonNull(site, "site");
        this.room = spare == null ? null : new RoomMaker(spare);
    }

    /** The stop as the agenda makes it: on whatever body it is given. */
    public static StopWork work(HandoffRendezvous rv, HandoffSite site) {
        return (body, tick) -> new TakeStop(body, rv, site);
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
        if (s == Status.DONE) rv.advance(Side.RECEIVER, Leg.DONE);
    }

    private void stopWalk() {
        if (walk != null && walk.status() == Action.Status.RUNNING) receiver.cancel();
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
        Leg mine = rv.leg(Side.RECEIVER);
        if (mine == Leg.REPOSITION) {
            reposition();
        } else if (rv.leg(Side.GIVER) == Leg.THROWN) {
            fetch(tick);
        } else {
            fetching = false;
            approach(tick, mine);
        }
        return status;
    }

    private boolean near(Cell centre) {
        return Goal.near(centre, GiveStop.NEAR, GiveStop.NEAR_HEIGHT).contains(receiver.pose().cell());
    }

    private void ready() {
        rv.place(Side.RECEIVER, receiver.pose().cell());
        rv.advance(Side.RECEIVER, Leg.READY);
    }

    /** Gets to where the giver will throw from, or stays where it is and says so. */
    private void approach(long tick, Leg mine) {
        switch (mine) {
            case WAITING -> {
                if (rv.meet() == Meet.AT_RECEIVER) {
                    rv.meetAt(receiver.pose().cell());
                    ready();
                    return;
                }
                if (rv.point() == null) {
                    if (tick - since > GIVER_WAIT_TICKS) fail("giver_not_ready");
                    return;
                }
                if (!pointSeen) {
                    pointSeen = true;
                    since = tick;
                }
                if (near(rv.point())) {
                    ready();
                    return;
                }
                if (receiver.busy()) {
                    if (tick - since > GiveStop.BUSY_TICKS) fail("receiver_busy");
                    return;
                }
                walk = receiver.goTo(Goal.near(rv.point(), GiveStop.NEAR, GiveStop.NEAR_HEIGHT), site.walk());
                rv.advance(Side.RECEIVER, Leg.COMING);
            }
            case COMING -> {
                if (walk.status() == Action.Status.RUNNING) return;
                if (walk.status() == Action.Status.FAILED) {
                    fail(walk.reason());
                    return;
                }
                walk = null;
                ready(); // a walk that ended short is still as close as it will get
            }
            case READY -> rv.place(Side.RECEIVER, receiver.pose().cell());
            default -> { }
        }
    }

    // ---- after the throw ----------------------------------------------------------------------------------------

    /** The receiver goes to what lies thrown, and counts what it holds of it. */
    private void fetch(long tick) {
        if (!fetching) {
            fetching = true;
            if (baseline == null) {
                baseline = new TreeMap<>();
                rv.items().keySet().forEach(item -> baseline.put(item, receiver.inventory().count(item)));
            }
            walks = 0;
            goal = null;
            retargeting = false;
            lostSince = -1;
            return;
        }
        if (delivered()) {
            over(Status.DONE, "");
            return;
        }
        List<Drop> lying = rv.reservation() == null ? List.of() : site.registry().lying(rv.reservation(), site.drops());
        if (lying.isEmpty()) {
            nothingLies(tick);
            return;
        }
        lostSince = -1;
        // one still in the air lands somewhere else; one floating on water stays where it is, and the receiver wades to it
        List<Drop> settled = lying.stream().filter(Drop::settled).toList();
        if (settled.isEmpty()) return;
        Drop mine = settled.stream().min(Comparator.comparingDouble(this::fromMe).thenComparing(Drop::uuid)).orElseThrow();
        approachStack(mine, tick);
    }

    /** What could be had is enough when the rest is gone. */
    private void nothingLies(long tick) {
        if (received() <= 0) return;
        if (lostSince < 0) lostSince = tick;
        if (tick - lostSince >= GiveStop.LOST_TICKS) over(Status.DONE, "");
    }

    private int received() {
        return baseline.entrySet().stream().mapToInt(e -> Math.max(0, receiver.inventory().count(e.getKey()) - e.getValue())).sum();
    }

    /** The receiver holds all that was asked of every item. */
    private boolean delivered() {
        return rv.items().entrySet().stream()
            .allMatch(e -> receiver.inventory().count(e.getKey()) - baseline.getOrDefault(e.getKey(), 0) >= e.getValue());
    }

    private double fromMe(Drop d) {
        var p = receiver.pose();
        return Math.hypot(d.x() - p.x(), d.z() - p.z()) + Math.abs(d.y() - p.y());
    }

    /** The receiver stands on the stack; a stack that rolled on gets it moving again, a failed walk ends the hand-off. */
    private void approachStack(Drop mine, long tick) {
        if (walk != null && walk.status() == Action.Status.FAILED && !retargeting) {
            fail(walk.reason());
            return;
        }
        if (HandoffSite.within(receiver, mine, HandoffSite.RANGE)) {
            String full = room == null ? null : room.step(receiver, mine, rv.items().keySet(), tick);
            if (full != null) fail(full);
            return;
        }
        Cell at = mine.cell();
        if (receiver.busy()) {
            if (walk != null && !at.equals(goal)) {
                retargeting = true;
                receiver.cancel();
            }
            return;
        }
        retargeting = false;
        if (++walks > MAX_WALKS) {
            fail("no_pickup");
            return;
        }
        goal = at;
        walk = receiver.goTo(Goal.near(at, 0, 1), site.walk());
    }

    /** The items went back to the giver: stand where they had landed, and be ready to be thrown to again. */
    private void reposition() {
        if (!repositionOrdered) {
            stopWalk();
            if (receiver.busy()) return;
            repositionOrdered = true;
            fetching = false;
            Cell spot = rv.landed() != null ? rv.landed() : receiver.pose().cell();
            if (!Goal.near(spot, 0, 1).contains(receiver.pose().cell())) {
                walk = receiver.goTo(Goal.near(spot, 0, 1), site.walk());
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
        if (receiver.busy()) return;
        repositionOrdered = false;
        ready();
    }
}
