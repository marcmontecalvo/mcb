package com.vulpine.mcb.core.consume;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.BodyAgenda;
import com.vulpine.mcb.core.job.BodyAgendas;
import com.vulpine.mcb.core.job.GiveStop;
import com.vulpine.mcb.core.job.HandoffRendezvous;
import com.vulpine.mcb.core.job.HandoffSite;
import com.vulpine.mcb.core.job.Rendezvous.Meet;
import com.vulpine.mcb.core.job.StopRequest;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.job.TakeStop;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.job.Urgency;
import java.util.Collection;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Food from a teammate who carries some, as a hand-off of two stops: a {@code give} is posted into the teammate's agenda
 * (at its next break, as it is not urgent: a bite is not a fight), and the hungry body's own trip is the matching
 * {@link TakeStop}. The giver finishes its unit, meets the receiver where the giver stands (food comes to the body that
 * has it, A3), throws half of its best food, and the receiver picks it up. Neither ever moves the other's body.
 */
public final class TeammateFood implements FoodSource {
    /** Roughly the longest a food hand-off takes: short, so the teammate's job keeps its claims through it. */
    static final long EXPECT_TICKS = 400;
    /** The walks of a food hand-off, on both sides. */
    public static final WalkRules WALK = WalkRules.OPEN.withPurpose(WalkPurpose.FEED);
    static final String OUT_OF_FOOD = "teammate_out_of_food";
    private static final String GIVER_OUT = "thrower_missing_items";

    private final ItemFacts items;
    private final Supplier<Collection<Body>> peers;
    private final Supplier<HandoffSite> site;
    private final BodyAgendas agendas;

    public TeammateFood(ItemFacts items, Supplier<Collection<Body>> peers, Supplier<HandoffSite> site, BodyAgendas agendas) {
        this.items = items;
        this.peers = peers;
        this.site = site;
        this.agendas = agendas;
    }

    @Override public Task bring(Body body, long tick) {
        Body mate = null;
        BodyAgenda agenda = null;
        double best = Double.MAX_VALUE;
        for (Body p : peers.get()) {
            if (p.id().equals(body.id()) || foodOf(p) == null) continue;
            Optional<BodyAgenda> theirs = agendas.of(p.id());
            double d = p.pose().distanceTo(body.pose().cell());
            if (theirs.isEmpty() || d >= best) continue;
            mate = p;
            agenda = theirs.get();
            best = d;
        }
        if (mate == null) return null;
        Body giver = mate;
        HandoffSite where = site.get();
        HandoffRendezvous rv = new HandoffRendezvous("food-" + body.id() + "-" + giver.id() + "-" + tick, giver.id(), body.id(),
            Meet.AT_GIVER);
        StopTicket give = agenda.post(new StopRequest("give", rv.id(), "needs", Urgency.AT_BREAK, StopRequest.NO_DEADLINE,
            EXPECT_TICKS, GiveStop.work(rv, () -> half(giver), where)));
        return new Ask(body, items, new TakeStop(body, rv, where), rv, give);
    }

    /** Half of the food a body carries the most of by points (the larger half of an odd count); nothing when it has none. */
    private Map<String, Integer> half(Body b) {
        String food = foodOf(b);
        return food == null ? Map.of() : Map.of(food, Math.ceilDiv(b.inventory().count(food), 2));
    }

    /** The food a body carries the most of by points, or null. */
    private String foodOf(Body b) {
        return b.inventory().counts().entrySet().stream().filter(e -> items.isFood(e.getKey()) && e.getValue() > 0)
            .max(Comparator.comparingInt(e -> items.nutrition(e.getKey()) * 1000 + e.getValue()))
            .map(Map.Entry::getKey).orElse(null);
    }

    /**
     * The hungry body's trip: the take stop run in its own job's turn, with the give watched on the teammate's agenda
     * so a give that was dropped, expired or never admitted ends the ask at once instead of after the take's own wait.
     */
    private static final class Ask implements Task {
        private final Body hungry;
        private final ItemFacts items;
        private final TakeStop take;
        private final HandoffRendezvous rv;
        private final StopTicket give;
        private Status status = Status.RUNNING;
        private String reason = "";

        Ask(Body hungry, ItemFacts items, TakeStop take, HandoffRendezvous rv, StopTicket give) {
            this.hungry = hungry;
            this.items = items;
            this.take = take;
            this.rv = rv;
            this.give = give;
        }

        @Override public String reason() { return reason; }

        @Override
        public Status tick(long tick) {
            if (status != Status.RUNNING) return status;
            if (hungry.inventory().counts().keySet().stream().anyMatch(items::isFood)) {
                rv.end(""); // food came another way (or the first toss arrived): the giver's work is done too
                take.cancel();
                over(Status.DONE, "");
                return status;
            }
            if (give.state().terminal() && give.state() != StopTicket.State.DONE && !rv.ended()) {
                rv.end(give.reason().isEmpty() ? give.state().name().toLowerCase(java.util.Locale.ROOT) : give.reason());
            }
            Status s = take.tick(tick);
            if (s != Status.RUNNING) over(s, take.reason());
            return status;
        }

        private void over(Status s, String why) {
            status = s;
            reason = outOfFood(why) ? OUT_OF_FOOD : why;
            give.cancel();
        }

        private static boolean outOfFood(String why) {
            return GIVER_OUT.equals(why) || ("partner:" + GIVER_OUT).equals(why);
        }

        @Override
        public void cancel() {
            cancel("cancelled");
        }

        @Override
        public void cancel(String why) {
            if (status != Status.RUNNING) return;
            take.cancel(why);
            over(Status.FAILED, why);
        }
    }
}
