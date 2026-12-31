package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.Assignment.Want;
import com.vulpine.mcb.core.job.BodyAgenda;
import com.vulpine.mcb.core.job.GiveStop;
import com.vulpine.mcb.core.job.HandoffRendezvous;
import com.vulpine.mcb.core.job.HandoffSite;
import com.vulpine.mcb.core.job.Rendezvous;
import com.vulpine.mcb.core.job.Spare;
import com.vulpine.mcb.core.job.StopRequest;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.job.TakeStop;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.job.Urgency;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * A body with nothing to place takes part of what a teammate carries, as a player on a build asks for a stack of the
 * blocks the other is still holding: a hand-off of two stops through the bodies' agendas ({@code give} on the
 * carrier, {@code take} on the one that asks, {@link HandoffRendezvous} between them), the same as a bite of food.
 *
 * <p>Whether to ask is a matter of when the job ends. The carrier places its queue alone in {@code queue * pace} ticks.
 * Shared, each body that takes a part costs the carrier one walk of the receiver to it and one hand-off, and the queue
 * is levelled out among them; the share is taken only when the job ends sooner by more than the hand-off itself. One
 * level for all (the bodies with shorter queues are lifted to it, the carrier is brought down to it) means a body is
 * never asked to hand back what it took: after a hand-off no body is above the level of another by enough to pay for
 * another one.
 *
 * <p>The plan is chosen by what the crew gains ({@link Plan#crew}), but each hand-off is posted for what it does itself
 * ({@link Plan#gain}): its cells off the carrier's queue less its walk and hand-off must be worth more than a hand-off.
 * A body one cell short of the level does not post a hand-off for that cell because another body, far below the level,
 * will take a share. What the receiver already holds the items of (beyond its own cells) is not thrown: it does those
 * cells with what it carries, as an idle body does another's ({@code Supplies.canTrade}), and they count for its level.
 *
 * <p>The ticks a queue takes are judged from its own cells as well as from what the carrier has placed so far
 * ({@link #pace}): the first cells of a body lie close together and a tail's lie far apart, so a pace measured on the
 * first read a queue at a third of its length and the first body to ask took half, which left the third nothing worth a
 * hand-off. And what is on its way between two bodies counts for a side only until it shows in that side's bag
 * ({@link #pending}); counted on, the receiver looked like a carrier with twice its cells.
 */
final class Shares {
    /** Ticks a hand-off takes the carrier beyond the receiver's walk: it meets, throws and waits for the pickup. */
    static final long HANDOFF_TICKS = 100;
    /**
     * A share must end the job sooner by this fraction of the carrier's queue time, besides the hand-off itself. A
     * queue is not a row of equal cells: cells near each other cost a walk together, and what is handed over is
     * scattered the other way, so a share saves less than its cell count says (bench: shares worth a tenth of the
     * queue lengthened the details phases).
     */
    static final double WORTH = 0.25;
    /** What a cell takes before a body has placed enough to measure it (the good run measured 15 a cell). */
    static final double PACE = 15;
    static final String KIND = "materials";
    /** The giver's and the receiver's walks of a hand-off of materials. */
    static final WalkRules WALK = WalkRules.OPEN.withPurpose(WalkPurpose.SHARE);

    /**
     * What to ask for: {@code cells} of {@code giver}'s queue, as {@code items}. The hand-off ends the job {@code gain} ticks
     * sooner by itself (its cells off the carrier, less its walk and hand-off); {@code crew} is the gain of all the
     * bodies' parts together at the level this part is of, by which the plans are chosen.
     */
    record Plan(String giver, int cells, List<Want> wants, Map<String, Integer> items, long gain, long crew) {}

    /**
     * What {@code self} should ask for, or null when the job ends as soon without.
     *
     * @param at      where each body on site stands
     * @param pending cells on their way between bodies (a hand-off posted and not done), as the change to each queue
     * @param perCell ticks a body takes to place one cell
     * @param fits    whether the receiver can carry the items
     */
    static Plan plan(String self, Assignment a, Map<String, Cell> at, Map<String, Integer> pending, double perCell,
                     Predicate<Map<String, Integer>> fits) {
        return plan(self, a, at, pending, Set.of(), id -> perCell, fits);
    }

    /** As above, with the bodies in {@code unavailable} not asked (busy handing something over already). */
    static Plan plan(String self, Assignment a, Map<String, Cell> at, Map<String, Integer> pending, Set<String> unavailable,
                     ToDoubleFunction<String> pace, Predicate<Map<String, Integer>> fits) {
        Cell here = at.get(self);
        if (here == null) return null;
        Plan best = null;
        for (String giver : at.keySet().stream().sorted().toList()) {
            if (giver.equals(self) || unavailable.contains(giver)) continue;
            Plan p = from(giver, self, here, a, at, pending, pace.applyAsDouble(giver), fits);
            if (p != null && (best == null || p.crew() > best.crew())) best = p;
        }
        return best;
    }

    /** Blocks between two cells that one stand covers: no walk lies between cells this near. */
    static final double STAND_BLOCKS = 2;
    /** What placing a cell takes besides the walk to it (the good run's 15 a cell is this and a short walk). */
    static final double PLACE_TICKS = 8;

    /**
     * What a body takes to place each cell of {@code queue}, from where it stands: at least what it has measured, and at
     * least what the cells themselves say. A body that has placed a few cells close together measures a quick pace, while
     * the cells it has left lie far apart and cost a walk each (the tail of a house: 8 blocks between cells, 40 ticks a
     * cell, judged at 15 from the first three); the walk is the nearest-next tour of the cells, as a body takes them.
     */
    static double pace(double measured, Cell from, List<Cell> queue) {
        return queue.isEmpty() ? measured : Math.max(measured, tour(from, queue));
    }

    /** The ticks a cell of {@code queue} takes on the nearest-next tour from {@code from}: {@link #PLACE_TICKS} and the walk. */
    static double tour(Cell from, List<Cell> queue) {
        Cell[] left = queue.toArray(Cell[]::new);
        int n = left.length;
        Cell at = from;
        double blocks = 0;
        while (n > 0) {
            int best = 0;
            long bestD = left[0].distanceSquared(at);
            for (int i = 1; i < n; i++) {
                long d = left[i].distanceSquared(at);
                if (d < bestD || d == bestD && left[i].compareTo(left[best]) < 0) {
                    best = i;
                    bestD = d;
                }
            }
            blocks += Math.max(0, Math.sqrt(bestD) - STAND_BLOCKS);
            at = left[best];
            left[best] = left[--n];
        }
        return PLACE_TICKS + blocks / Scout.WALK_BLOCKS_PER_TICK / queue.size();
    }

    /** A body's queue and its {@link #tour} pace, kept until the queue changes. */
    private record Tour(List<Cell> queue, double ticks) {}

    /**
     * The tour is quadratic in the queue and {@link #ask} runs whenever a body has nothing to do, so each giver's is
     * worked out once per change of its queue (a placed cell, a hand-off), from where it stood then: the start moves the
     * first leg only.
     */
    private final Map<String, Tour> tours = new HashMap<>();

    private double pace(String id, Cell from, List<Cell> queue) {
        double measured = stats.containsKey(id) ? stats.get(id).ticksPerCell(PACE) : PACE;
        if (queue.isEmpty()) return measured;
        Tour t = tours.get(id);
        if (t == null || !t.queue().equals(queue)) {
            t = new Tour(List.copyOf(queue), tour(from, queue));
            tours.put(id, t);
        }
        return Math.max(measured, t.ticks());
    }

    /** A hand-off in the air, for the queues: whether its cells are still in the giver's bag and not yet in the receiver's. */
    record Flight(String giver, String receiver, int cells, boolean inGiversBag, boolean onItsWay) {}

    /**
     * The change to each queue that a hand-off posted and not done will make, for what has not shown in the bags yet: the
     * throw takes the cells out of the carrier's queue and the pickup puts them into the receiver's, and from then on the
     * queues say it themselves (counted again, a third body saw the receiver with twice its cells and asked it for half).
     */
    static Map<String, Integer> pending(List<Flight> flights) {
        Map<String, Integer> out = new HashMap<>();
        for (Flight f : flights) {
            if (f.inGiversBag()) out.merge(f.giver(), -f.cells(), Integer::sum);
            if (f.onItsWay()) out.merge(f.receiver(), f.cells(), Integer::sum);
        }
        return out;
    }

    private static int queue(Assignment a, Map<String, Integer> pending, String id) {
        return a.queue(id) + pending.getOrDefault(id, 0);
    }

    private static Plan from(String giver, String self, Cell here, Assignment a, Map<String, Cell> at, Map<String, Integer> pending,
                             double perCell, Predicate<Map<String, Integer>> fits) {
        int longest = queue(a, pending, giver);
        int mine = queue(a, pending, self);
        if (mine >= longest) return null;
        List<Want> carried = new ArrayList<>(a.placeable(giver));
        int spare = carried.size() + Math.min(0, pending.getOrDefault(giver, 0));
        if (spare < 1) return null;
        List<String> shorter = at.keySet().stream().filter(id -> !id.equals(giver) && queue(a, pending, id) < longest)
            .sorted(Comparator.<String>comparingInt(id -> queue(a, pending, id)).thenComparing(id -> id)).toList();
        int rank = shorter.indexOf(self);
        if (rank < 0) return null;
        double walk = Math.sqrt(here.distanceSquared(at.get(giver))) / Scout.WALK_BLOCKS_PER_TICK;
        double alone = longest * perCell;
        double handOff = walk + HANDOFF_TICKS;
        Plan best = null;
        long sum = longest;
        for (int m = 1; m <= shorter.size(); m++) {
            sum += queue(a, pending, shorter.get(m - 1));
            if (m <= rank) continue;
            int level = (int) (sum / (m + 1));
            if (level <= queue(a, pending, shorter.get(m - 1))) continue; // the m-th is above the level: fewer share
            int k = Math.min(level - mine, spare);
            Picked picked = nearest(carried, here, k, a.spare(self));
            List<Want> wants = mostThatFit(picked.thrown(), fits);
            Map<String, Integer> items = cost(wants);
            if (wants.isEmpty()) continue;
            long given = 0;
            for (int i = 0; i < m; i++) given += Math.max(0, level - queue(a, pending, shorter.get(i)));
            // the carrier can give no more than it holds the items of, however far the others are below the level
            given = Math.min(given, spare);
            // the receiver does the cells it holds the items of as well as those thrown to it
            double kept = Math.max(longest - given, mine + wants.size() + picked.held());
            double ends = m * handOff + kept * perCell;
            long crew = Math.round(alone - ends);
            if (crew < Math.max(HANDOFF_TICKS, Math.round(alone * WORTH))) continue;
            // the crew's gain counts the other sharers' parts too; a hand-off is posted for what it moves: its cells off the
            // carrier's queue, less its own walk and hand-off (a cell near the level saves a pace and costs a hundred ticks)
            long gain = Math.round(wants.size() * perCell - handOff);
            if (gain < HANDOFF_TICKS) continue;
            if (best == null || crew > best.crew()) best = new Plan(giver, wants.size(), List.copyOf(wants), items, gain, crew);
        }
        return best;
    }

    /** The first of them that go into the bag. Fewer take no more room, so half of what is in question is settled at a look. */
    static List<Want> mostThatFit(List<Want> wants, Predicate<Map<String, Integer>> fits) {
        if (wants.isEmpty() || fits.test(cost(wants))) return wants;
        int some = 0, much = wants.size(); // so many fit, so many do not
        while (much - some > 1) {
            int half = (some + much) / 2;
            if (fits.test(cost(wants.subList(0, half)))) some = half;
            else much = half;
        }
        return wants.subList(0, some);
    }

    /** The cells to throw, and how many others the receiver does with the items it holds already. */
    private record Picked(List<Want> thrown, int held) {}

    /**
     * The {@code k} cells nearest to {@code to}, in build order: what the receiver can place without leaving its place.
     * A cell whose items the receiver holds beyond its own cells' needs ({@code spare}) is its already: it does it as any
     * idle body does another's, so nothing is thrown for it, and it counts as one of its {@code k}.
     */
    private static Picked nearest(List<Want> cells, Cell to, int k, Map<String, Integer> spare) {
        List<Want> sorted = new ArrayList<>(cells);
        sorted.sort(Comparator.<Want>comparingLong(w -> w.cell().distanceSquared(to)).thenComparing(Want::cell));
        List<Want> thrown = new ArrayList<>();
        int held = 0;
        for (Want w : sorted) {
            if (thrown.size() + held >= k) break;
            if (w.cost().entrySet().stream().allMatch(e -> spare.getOrDefault(e.getKey(), 0) >= e.getValue())) {
                w.cost().forEach((item, n) -> spare.merge(item, -n, Integer::sum));
                held++;
            } else {
                thrown.add(w);
            }
        }
        return new Picked(thrown, held);
    }

    private static Map<String, Integer> cost(List<Want> wants) {
        Map<String, Integer> out = new TreeMap<>();
        for (Want w : wants) w.cost().forEach((item, n) -> out.merge(item, n, Integer::sum));
        return out;
    }

    // ---- the crew's hand-offs ----------------------------------------------------------------------------------------

    /** A hand-off posted: both stops, and the cells that go with it. */
    private record Live(String giver, String receiver, int cells, HandoffRendezvous rv, StopTicket give, StopTicket take) {
        boolean over() {
            return give.state().terminal() && take.state().terminal();
        }

        /** What is still to show in the bags: the throw empties the carrier's, the pickup fills the receiver's. */
        Flight flight() {
            Rendezvous.Leg thrower = rv.leg(Rendezvous.Side.GIVER);
            boolean thrown = thrower == Rendezvous.Leg.THROWN || thrower == Rendezvous.Leg.DONE || give.state().terminal();
            boolean received = rv.leg(Rendezvous.Side.RECEIVER) == Rendezvous.Leg.DONE || take.state().terminal();
            return new Flight(giver, receiver, cells, !thrown, !received);
        }

        /** Over, and not with the items handed over: a stop that was dropped, expired or failed. */
        boolean failed() {
            return over() && (give.state() != StopTicket.State.DONE || take.state() != StopTicket.State.DONE);
        }

        /** What ended it: the give's reason, else the take's, else the state that did. */
        String reason() {
            if (give.state() != StopTicket.State.DONE) return give.reason().isEmpty() ? give.state().name().toLowerCase(java.util.Locale.ROOT) : give.reason();
            return take.reason().isEmpty() ? take.state().name().toLowerCase(java.util.Locale.ROOT) : take.reason();
        }
    }

    private final Map<String, WorkerStats> stats = new HashMap<>();
    private final List<Live> live = new ArrayList<>();
    /**
     * Hand-offs that failed, by receiver and giver: what the giver still had to place when it did. The same pair asks
     * again once the giver has placed something, which is what changes what a hand-off is worth; it does not ask again
     * for the same state, which would post the same failing stop every few ticks.
     */
    private final Map<String, Integer> failed = new HashMap<>();
    /** Why a pair's last hand-off failed; a second failure for the same reason ends their hand-offs ({@link #givenUp}). */
    private final Map<String, String> lastReason = new HashMap<>();
    private final Set<String> givenUp = new java.util.HashSet<>();
    private final Crew crew;
    private int posted;

    Shares(Crew crew) {
        this.crew = crew;
    }

    /** The body's counts, to read how fast it places. */
    void track(String id, WorkerStats s) {
        stats.put(id, s);
    }

    private void sweep(Assignment a, long tick) {
        for (Live l : live) {
            if (!l.failed()) continue;
            // what was thrown and not taken lies where it landed: the build picks it up as it does any drop it needs
            if (!l.rv().items().isEmpty()) {
                Cell at = l.rv().landed() != null ? l.rv().landed() : l.rv().point();
                if (at != null) crew.fallen.lying(at, l.rv().items().keySet(), tick);
            }
            String pair = l.receiver() + ">" + l.giver(), why = l.reason();
            failed.put(pair, a.queue(l.giver()));
            // the same failure twice is this pair's answer, not bad luck: the hand-off is not tried between them again
            if (why.equals(lastReason.put(pair, why))) givenUp.add(pair);
            WorkerStats s = stats.get(l.receiver());
            if (s != null) s.failure("share_" + why);
        }
        live.removeIf(Live::over);
    }

    /** The body has a hand-off posted or under way, as the giver or the receiver. */
    boolean busy(String id) {
        return live.stream().anyMatch(l -> !l.over() && (l.giver().equals(id) || l.receiver().equals(id)));
    }

    /** What ends a posted hand-off is what lands: queue changes of the bodies, for those still to come. */
    private Map<String, Integer> pending() {
        return pending(live.stream().map(Live::flight).toList());
    }

    /** Whether {@code body}, with nothing to do, should ask a teammate for part of its stack; null when not. */
    Plan ask(Body body, Assignment a, long tick, Predicate<Map<String, Integer>> fits) {
        sweep(a, tick);
        String self = body.id();
        if (live.stream().anyMatch(l -> l.receiver().equals(self))) return null;
        Map<String, Cell> at = new LinkedHashMap<>();
        crew.members().forEach((id, b) -> {
            if (crew.supplies.onSite(id) && crew.ctx.hub().agendas().of(id).isPresent()) at.put(id, b.pose().cell());
        });
        Set<String> unavailable = new java.util.HashSet<>();
        for (Live l : live) unavailable.add(l.giver());
        failed.forEach((pair, queue) -> {
            if (!pair.startsWith(self + ">")) return;
            String giver = pair.substring(self.length() + 1);
            if (givenUp.contains(pair) || queue == a.queue(giver)) unavailable.add(giver);
        });
        return plan(self, a, at, pending(), unavailable, id -> pace(id, at.get(id), a.placeable(id).stream().map(Want::cell).toList()), fits);
    }

    /** Posts the hand-off for {@code plan}: the carrier gives at its next break, and the body that asks walks to it. */
    void start(Body body, Plan plan, long tick) {
        Optional<BodyAgenda> theirs = crew.ctx.hub().agendas().of(plan.giver());
        Optional<BodyAgenda> mine = crew.ctx.hub().agendas().of(body.id());
        if (theirs.isEmpty() || mine.isEmpty()) return;
        Body giver = crew.members().get(plan.giver());
        HandoffSite site = new HandoffSite(crew.ctx.hub().handoffs(), crew.ctx.drops(), c -> crew.reach().world().standable(c),
            c -> crew.reach().world().liquid(c), WALK);
        // the carrier is busy placing and the body that asks has nothing to do: it walks over
        HandoffRendezvous rv = new HandoffRendezvous("share-" + body.id() + "-" + plan.giver() + "-" + tick + "-" + posted++,
            plan.giver(), body.id(), HandoffRendezvous.meetFor(KIND, false, true));
        Map<String, Integer> items = plan.items();
        // a full bag throws away what the job has no use for to take its stack, and nobody collects that back for the job
        Spare spare = crew.handoffSpare();
        long expect = GiveStop.MEET_TICKS / 3;
        StopTicket give = theirs.get().post(new StopRequest("give", rv.id(), "share", Urgency.AT_BREAK, StopRequest.NO_DEADLINE,
            expect, GiveStop.work(rv, () -> offer(giver, items), site)));
        StopTicket take = mine.get().post(new StopRequest("take", rv.id(), "share", Urgency.AT_BREAK, StopRequest.NO_DEADLINE,
            expect, (b, t) -> new Ask(new TakeStop(b, rv, site, spare), rv, give)));
        live.add(new Live(plan.giver(), body.id(), plan.cells(), rv, give, take));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("body", body.id());
        data.put("giver", plan.giver());
        data.put("cells", plan.cells());
        data.put("gain", plan.gain());
        data.put("crew_gain", plan.crew());
        data.put("items", plan.items());
        crew.ctx.hub().emit(crew.jobId, "job_share", data);    }

    /** What the carrier gives when it comes to throw: the planned items, less what it has placed since. */
    private static Map<String, Integer> offer(Body giver, Map<String, Integer> planned) {
        Map<String, Integer> out = new TreeMap<>();
        planned.forEach((item, n) -> {
            int has = giver.inventory().count(item);
            if (has > 0) out.put(item, Math.min(n, has));
        });
        return out;
    }

    /**
     * The receiver's trip: the take stop, with the give watched on the carrier's agenda so that a give that was dropped,
     * expired or never admitted ends the ask at once, instead of after the take's own wait.
     */
    private static final class Ask implements Task {
        private final TakeStop take;
        private final HandoffRendezvous rv;
        private final StopTicket give;
        private Status status = Status.RUNNING;
        private String reason = "";

        Ask(TakeStop take, HandoffRendezvous rv, StopTicket give) {
            this.take = take;
            this.rv = rv;
            this.give = give;
        }

        @Override public String reason() { return reason; }

        @Override
        public Status tick(long tick) {
            if (status != Status.RUNNING) return status;
            if (give.state().terminal() && give.state() != StopTicket.State.DONE && !rv.ended()) {
                rv.end(give.reason().isEmpty() ? give.state().name().toLowerCase(java.util.Locale.ROOT) : give.reason());
            }
            Status s = take.tick(tick);
            if (s != Status.RUNNING) {
                status = s;
                reason = take.reason();
                if (s != Status.DONE) give.cancel();
            }
            return status;
        }

        @Override
        public void cancel() {
            cancel("cancelled");
        }

        @Override
        public void cancel(String why) {
            if (status != Status.RUNNING) return;
            take.cancel(why);
            status = Status.FAILED;
            reason = why;
            give.cancel();
        }
    }
}
