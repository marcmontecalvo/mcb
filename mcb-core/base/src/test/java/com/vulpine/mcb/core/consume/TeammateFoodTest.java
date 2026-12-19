package com.vulpine.mcb.core.consume;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.BodyAgenda;
import com.vulpine.mcb.core.job.BodyAgendas;
import com.vulpine.mcb.core.job.HandoffSite;
import com.vulpine.mcb.core.job.Handoffs;
import com.vulpine.mcb.core.job.Spare;
import com.vulpine.mcb.core.job.StopRequest;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.job.Urgency;
import com.vulpine.mcb.core.world.Drop;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/**
 * Food from a teammate is a pair of stops: the hungry body's own trip is the take, and a give is posted into the
 * teammate's agenda, which hands the teammate over at a break. The hungry body never walks to a teammate who is mid-action.
 */
class TeammateFoodTest {
    private static final String BREAD = "minecraft:bread";
    private final ItemFacts items = ItemFacts.vanilla();
    private final List<Drop> ground = new ArrayList<>();
    private final Handoffs registry = new Handoffs();
    private final List<StopRequest> posted = new ArrayList<>();
    private final List<StopTicket> tickets = new ArrayList<>();
    private final Set<String> attached = new java.util.HashSet<>();

    private final ScriptedBody hungry = new ScriptedBody("a").inventory(new Inventory(Map.of(), 30))
        .pose(new Pose(0.5, 64, 0.5, 0, 0, true));
    private final ScriptedBody mate = new ScriptedBody("b").inventory(new Inventory(Map.of(BREAD, 6), 30))
        .pose(new Pose(9.5, 64, 0.5, 0, 0, true));
    private int drops;

    /** A ticket that records what happened to it. */
    private static final class Ticket implements StopTicket {
        final StopRequest request;
        State state = State.PENDING;
        String reason = "";

        Ticket(StopRequest request) { this.request = request; }

        @Override public String id() { return "t"; }
        @Override public String bodyId() { return "b"; }
        @Override public StopRequest request() { return request; }
        @Override public State state() { return state; }
        @Override public String reason() { return reason; }
        @Override public long startedAt() { return -1; }
        @Override public long endedAt() { return -1; }
        @Override public void cancel() { if (!state.terminal()) state = State.CANCELLED; }
        @Override public void escalate(Urgency urgency) { }
    }

    private BodyAgendas agendas() {
        BodyAgenda agenda = (BodyAgenda) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {BodyAgenda.class},
            (proxy, method, args) -> {
                if (method.getName().equals("post")) {
                    StopRequest request = (StopRequest) args[0];
                    posted.add(request);
                    Ticket t = new Ticket(request);
                    tickets.add(t);
                    return t;
                }
                throw new UnsupportedOperationException(method.getName());
            });
        return (BodyAgendas) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {BodyAgendas.class},
            (proxy, method, args) -> {
                if (method.getName().equals("of")) {
                    return attached.contains((String) args[0]) ? Optional.of(agenda) : Optional.empty();
                }
                throw new UnsupportedOperationException(method.getName());
            });
    }

    private HandoffSite site() {
        return new HandoffSite(registry, (x, y, z, r) -> List.copyOf(ground), c -> true, WalkRules.OPEN);
    }

    private TeammateFood food(Body... peers) {
        attached.add("b");
        return new TeammateFood(items, () -> List.of(peers), this::site, agendas(), spare());
    }

    /** What the job has no use for: told to the food hand-off by the job, as the receiver's bag is full. */
    private Map<String, Integer> junk = Map.of();
    private final List<Map<String, Integer>> tossed = new ArrayList<>();
    private final List<String> told = new ArrayList<>();

    private Spare spare() {
        return new Spare(items, b -> junk, (at, thrown, now) -> told.add(at + " " + List.copyOf(thrown) + " @" + now));
    }

    private static Consumer<ScriptedBody.Call> walks(ScriptedBody b) {
        return call -> {
            if (!call.op().equals("goTo")) return;
            if (call.args().getFirst() instanceof Goal.Near n) {
                b.pose(new Pose(n.centre().x() + .5, n.centre().y(), n.centre().z() + .5, 0, 0, true));
            }
            call.handle().done("arrived");
        };
    }

    /** The mate's side: the stop's work started on the mate, the way the agenda would. */
    private Task giveTask(Ticket t) {
        return t.request.work().start(mate, 0);
    }

    private void playBoth() {
        hungry.onCall(walks(hungry));
        mate.onCall(call -> {
            if (call.op().equals("drop")) {
                @SuppressWarnings("unchecked") Map<String, Integer> given = (Map<String, Integer>) call.args().getFirst();
                mate.inventory(new Inventory(Map.of(BREAD, mate.inventory().count(BREAD) - given.get(BREAD)), 30));
                ground.add(new Drop("d" + ++drops, BREAD, given.get(BREAD), 0.5, 64, 0.5, true));
                call.handle().done("threw");
            }
            walks(mate).accept(call);
        });
    }

    private void take() {
        for (Drop d : List.copyOf(ground)) {
            if (Math.hypot(d.x() - hungry.pose().x(), d.z() - hungry.pose().z()) > 1.3) continue;
            ground.remove(d);
            hungry.inventory(new Inventory(Map.of(BREAD, hungry.inventory().count(BREAD) + d.count()), 30));
        }
    }

    @Test
    void noTeammateAtAllIsNoFoodSource() {
        assertNull(food(hungry).bring(hungry, 0));
        assertTrue(posted.isEmpty());
    }

    @Test
    void aTeammateWithoutFoodIsNoSource() {
        mate.inventory(new Inventory(Map.of("minecraft:stone", 3), 30));
        assertNull(food(hungry, mate).bring(hungry, 0));
        assertTrue(posted.isEmpty());
    }

    @Test
    void aTeammateWithoutAnAgendaCannotBeAsked() {
        TeammateFood f = food(hungry, mate);
        attached.clear();
        assertNull(f.bring(hungry, 0));
        assertTrue(posted.isEmpty());
    }

    @Test
    void theNearestTeammateWithFoodIsAsked() {
        ScriptedBody far = new ScriptedBody("c").inventory(new Inventory(Map.of(BREAD, 9), 30))
            .pose(new Pose(40.5, 64, 0.5, 0, 0, true));
        attached.add("c");
        attached.add("b");
        TeammateFood f = new TeammateFood(items, () -> List.of(hungry, far, mate), this::site, agendas(), spare());
        assertNotNull(f.bring(hungry, 0));
        assertEquals(1, posted.size());
        assertTrue(posted.getFirst().key().contains("-b-"), "the near mate, b, was asked: " + posted.getFirst().key());
    }

    @Test
    void theAskIsAGiveStopPostedAtABreakForNeedsAndShortEnoughToKeepClaims() {
        assertNotNull(food(hungry, mate).bring(hungry, 7));
        StopRequest r = posted.getFirst();
        assertEquals("give", r.kind());
        assertEquals("needs", r.from());
        assertEquals(Urgency.AT_BREAK, r.urgency());
        assertEquals(StopRequest.NO_DEADLINE, r.deadline());
        assertTrue(r.isShort());
    }

    @Test
    void theMateGivesHalfOfItsBestFoodAndTheHungryBodyTakesIt() {
        playBoth();
        Task ask = food(hungry, mate).bring(hungry, 0);
        Task give = giveTask((Ticket) tickets.getFirst());
        Task.Status last = Task.Status.RUNNING;
        for (long t = 1; t < 200 && last == Task.Status.RUNNING; t++) {
            give.tick(t);
            take();
            last = ask.tick(t);
        }
        assertEquals(Task.Status.DONE, last);
        assertEquals(3, hungry.inventory().count(BREAD), "half of six");
        assertEquals(3, mate.inventory().count(BREAD));
    }

    /** Picks up one item of the nearest stack in reach, the rest stays lying (a pickup that took part of a stack). */
    private void takeOne() {
        for (Drop d : List.copyOf(ground)) {
            if (Math.hypot(d.x() - hungry.pose().x(), d.z() - hungry.pose().z()) > 1.3) continue;
            ground.remove(d);
            if (d.count() > 1) ground.add(new Drop(d.uuid(), d.item(), d.count() - 1, d.x(), d.y(), d.z(), d.onGround()));
            hungry.inventory(new Inventory(Map.of(BREAD, hungry.inventory().count(BREAD) + 1), 30));
            return;
        }
    }

    @Test
    void aFirstItemPickedUpDoesNotEndTheHandOffBeforeTheRestIsTakenAndTheGiveEndsDoneOnItsOwn() {
        playBoth();
        Task ask = food(hungry, mate).bring(hungry, 0);
        Ticket ticket = (Ticket) tickets.getFirst();
        Task give = giveTask(ticket);
        Task.Status asked = Task.Status.RUNNING;
        Task.Status gave = Task.Status.RUNNING;
        for (long t = 1; t < 300 && (asked == Task.Status.RUNNING || gave == Task.Status.RUNNING); t++) {
            if (gave == Task.Status.RUNNING) gave = give.tick(t);
            takeOne();
            if (asked == Task.Status.RUNNING) asked = ask.tick(t);
        }
        assertEquals(Task.Status.DONE, asked);
        assertEquals(3, hungry.inventory().count(BREAD), "every thrown item, not the first one");
        assertTrue(ground.isEmpty(), "nothing thrown is left lying for someone else");
        assertEquals(Task.Status.DONE, gave, "the giver saw the take finish");
        assertEquals(StopTicket.State.PENDING, ticket.state(), "a give that worked is not cancelled by the ask");
    }

    @Test
    void anOddCountGivesTheLargerHalf() {
        mate.inventory(new Inventory(Map.of(BREAD, 5), 30));
        playBoth();
        Task ask = food(hungry, mate).bring(hungry, 0);
        Task give = giveTask((Ticket) tickets.getFirst());
        for (long t = 1; t < 200 && ask.tick(t) == Task.Status.RUNNING; t++) {
            give.tick(t);
            take();
        }
        assertEquals(3, hungry.inventory().count(BREAD));
    }

    @Test
    void aMateWhoRanOutOfFoodBeforeItsStopRanEndsTheAskNamingIt() {
        playBoth();
        Task ask = food(hungry, mate).bring(hungry, 0);
        Task give = giveTask((Ticket) tickets.getFirst());
        mate.inventory(new Inventory(Map.of(), 30));
        Task.Status last = Task.Status.RUNNING;
        for (long t = 1; t < 50 && last == Task.Status.RUNNING; t++) {
            give.tick(t);
            last = ask.tick(t);
        }
        assertEquals(Task.Status.FAILED, last);
        assertEquals("teammate_out_of_food", ask.reason());
    }

    @Test
    void aGiveThatWasPreemptedEndsTheAskNamingThePreemptor() {
        playBoth();
        Task ask = food(hungry, mate).bring(hungry, 0);
        Task give = giveTask((Ticket) tickets.getFirst());
        give.tick(1);
        give.cancel("preempted:defend");
        assertEquals(Task.Status.FAILED, give.tick(2));
        Task.Status s = ask.tick(2);
        for (long t = 3; t < 10 && s == Task.Status.RUNNING; t++) s = ask.tick(t);
        assertEquals(Task.Status.FAILED, s);
        assertEquals("partner:preempted:defend", ask.reason());
    }

    @Test
    void aGiveThatNeverGetsTheBodyEndsTheAskWhenItsTicketEnds() {
        playBoth();
        Task ask = food(hungry, mate).bring(hungry, 0);
        Ticket t = (Ticket) tickets.getFirst();
        t.state = StopTicket.State.EXPIRED;
        t.reason = "expired";
        Task.Status s = ask.tick(1);
        for (long i = 2; i < 10 && s == Task.Status.RUNNING; i++) s = ask.tick(i);
        assertEquals(Task.Status.FAILED, s);
        assertEquals("partner:expired", ask.reason());
    }

    @Test
    void aTicketCancelledWithNoReasonIsStillNamed() {
        playBoth();
        Task ask = food(hungry, mate).bring(hungry, 0);
        ((Ticket) tickets.getFirst()).cancel();
        Task.Status s = ask.tick(1);
        for (long i = 2; i < 10 && s == Task.Status.RUNNING; i++) s = ask.tick(i);
        assertEquals("partner:cancelled", ask.reason());
    }

    @Test
    void cancellingTheAskTakesTheGiveOffTheAgendaAndEndsAtOnce() {
        playBoth();
        Task ask = food(hungry, mate).bring(hungry, 0);
        ask.cancel();
        assertEquals(StopTicket.State.CANCELLED, tickets.getFirst().state());
        assertEquals(Task.Status.FAILED, ask.tick(1));
        assertEquals("cancelled", ask.reason());
        ask.cancel();
    }

    @Test
    void anAskThatEndsLetsGoOfTheGiveToo() {
        playBoth();
        hungry.onCall(call -> call.handle().fail("no_path", "x"));
        mate.onCall(call -> { });
        Task ask = food(hungry, mate).bring(hungry, 0);
        Task give = giveTask((Ticket) tickets.getFirst());
        give.tick(1);
        Task.Status s = Task.Status.RUNNING;
        for (long t = 1; t < 10 && s == Task.Status.RUNNING; t++) s = ask.tick(t);
        assertEquals(Task.Status.FAILED, s);
        assertEquals("no_path", ask.reason());
        assertEquals(StopTicket.State.CANCELLED, tickets.getFirst().state());
    }

    // ---- a hungry body whose bag is full ----

    private static final String STICK = "minecraft:stick", SAPLING = "minecraft:oak_sapling";

    /** The hungry body's bag is full of {@code held} (free slots counted by the test). */
    private void fullBag(Map<String, Integer> held, int free) {
        hungry.inventory(new Inventory(held, free));
        junk = held;
    }

    /** The game lets the hungry body take a stack in reach only when a slot is free or one of that item has room. */
    private void takeWhereThereIsRoom() {
        for (Drop d : List.copyOf(ground)) {
            if (Math.hypot(d.x() - hungry.pose().x(), d.z() - hungry.pose().z()) > 1.3) continue;
            int size = items.stackSize(d.item());
            int held = hungry.inventory().count(d.item());
            int room = hungry.inventory().freeSlots() * size + (held % size == 0 ? 0 : size - held % size);
            if (d.count() > room) continue;
            ground.remove(d);
            Map<String, Integer> now = new java.util.LinkedHashMap<>(hungry.inventory().counts());
            now.merge(d.item(), d.count(), Integer::sum);
            int used = Math.ceilDiv(held + d.count(), size) - Math.ceilDiv(held, size);
            hungry.inventory(new Inventory(now, hungry.inventory().freeSlots() - used));
        }
    }

    private void throwsOut(ScriptedBody.Call call) {
        @SuppressWarnings("unchecked") Map<String, Integer> out = (Map<String, Integer>) call.args().getFirst();
        com.vulpine.mcb.core.world.Cell toward = (com.vulpine.mcb.core.world.Cell) call.args().get(1);
        tossed.add(out);
        Map<String, Integer> now = new java.util.LinkedHashMap<>(hungry.inventory().counts());
        out.forEach((item, n) -> {
            now.merge(item, -n, Integer::sum);
            junk = Map.of();
            ground.add(new Drop("j" + ++drops, item, n, toward.x() + .5, 64, toward.z() + .5, true));
        });
        hungry.inventory(new Inventory(now, hungry.inventory().freeSlots() + out.size()));
        call.handle().done("threw");
    }

    private Task.Status feedUntilOver(Task ask, Task give) {
        Task.Status last = Task.Status.RUNNING;
        for (long t = 1; t < 300 && last == Task.Status.RUNNING; t++) {
            give.tick(t);
            takeWhereThereIsRoom();
            last = ask.tick(t);
        }
        return last;
    }

    @Test
    void aHungryBodyWithAFullBagThrowsAStackTheJobHasNoUseForAndTakesTheFood() {
        playBoth();
        hungry.onCall(call -> {
            if (call.op().equals("drop")) throwsOut(call);
            else walks(hungry).accept(call);
        });
        fullBag(Map.of(SAPLING, 9, STICK, 7), 0);
        Task ask = food(hungry, mate).bring(hungry, 0);
        Task give = giveTask((Ticket) tickets.getFirst());
        assertEquals(Task.Status.DONE, feedUntilOver(ask, give), "ended " + ask.reason());
        assertEquals(3, hungry.inventory().count(BREAD), "half of six, once there was room");
        assertEquals(List.of(Map.of(STICK, 7)), tossed, "the one stack that costs the fewest items to throw away");
        assertEquals(1, told.size(), "the job is told what lies thrown away: " + told);
        assertTrue(told.getFirst().contains(STICK), told.getFirst());
    }

    @Test
    void aHungryBodyWhoseBagIsFullOfWhatTheJobNeedsEndsNamingTheLackOfRoom() {
        playBoth();
        hungry.onCall(call -> {
            if (call.op().equals("drop")) throwsOut(call);
            else walks(hungry).accept(call);
        });
        fullBag(Map.of(SAPLING, 9, STICK, 7), 0);
        junk = Map.of();
        Task ask = food(hungry, mate).bring(hungry, 0);
        Task give = giveTask((Ticket) tickets.getFirst());
        assertEquals(Task.Status.FAILED, feedUntilOver(ask, give));
        assertEquals("no_room", ask.reason());
        assertEquals(List.of(), tossed, "nothing is thrown that the job needs");
    }

    @Test
    void aHungryBodyWithRoomThrowsNothing() {
        playBoth();
        hungry.onCall(call -> {
            if (call.op().equals("drop")) throwsOut(call);
            else walks(hungry).accept(call);
        });
        fullBag(Map.of(SAPLING, 9), 5);
        Task ask = food(hungry, mate).bring(hungry, 0);
        Task give = giveTask((Ticket) tickets.getFirst());
        assertEquals(Task.Status.DONE, feedUntilOver(ask, give));
        assertEquals(3, hungry.inventory().count(BREAD));
        assertEquals(List.of(), tossed);
        assertEquals(List.of(), told);
    }

    @Test
    void aBodyThatHoldsFoodAlreadyNeedsNoGive() {
        playBoth();
        Task ask = food(hungry, mate).bring(hungry, 0);
        hungry.inventory(new Inventory(Map.of(BREAD, 2), 30));
        assertEquals(Task.Status.DONE, ask.tick(1));
        assertEquals(StopTicket.State.CANCELLED, tickets.getFirst().state());
        assertEquals("", ask.reason());
        assertEquals(Task.Status.DONE, ask.tick(2));
    }
}
