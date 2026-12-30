package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.combat.Burrow;
import com.vulpine.mcb.core.combat.DefensePolicy;
import com.vulpine.mcb.core.combat.Guard;
import com.vulpine.mcb.core.combat.Point;
import com.vulpine.mcb.core.combat.TargetPicker.Person;
import com.vulpine.mcb.core.combat.TargetPicker;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.BodyAgenda;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.StopRequest;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.job.StopWork;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.job.Urgency;
import com.vulpine.mcb.core.world.Entity;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The guard layer: who is defended, when, and what the job sees of it. */
class GuardLayerTest {
    private static final String M = "minecraft:";
    private static final String SWORD = M + "iron_sword";

    record Event(String body, String type, Map<String, Object> data) {
    }

    /** A job that fights for its bodies itself, as an arena attack does. */
    static class ArenaJob implements Job {
        @Override public String id() { return "arena"; }
        @Override public String kind() { return "attack"; }
        @Override public void tick(long tick) { }
        @Override public JobStatus status() { return JobStatus.RUNNING; }
        @Override public Map<String, Object> snapshot() { return Map.of(); }
        @Override public void join(Body body) { }
        @Override public void leave(String bodyId) { }
        @Override public void cancel(String why) { }
        @Override public boolean guarded(String bodyId) { return false; }
    }

    private final Rig rig = new Rig();
    private final List<Event> events = new ArrayList<>();
    private final List<Guard.Stocked> stocked = new ArrayList<>();
    private final List<Person> people = new ArrayList<>();
    private int weaponReads;
    private Point base;
    private long night;
    private ScriptedBody bot;
    private GuardLayer layer;

    @BeforeEach
    void setUp() {
        bot = rig.body("bot", 0.5).inventory(new Inventory(Map.of(SWORD, 1), 30));
        killsWhatItFights();
        layer = new GuardLayer(rig.hub, b -> rig, () -> people, ItemFacts.vanilla(), Burrow.Knowledge.vanilla(),
            new GuardLayer.Bases() {
                @Override public Point base(String bodyId) { return base; }
                @Override public List<Guard.Stocked> weapons(String bodyId, Point base) {
                    weaponReads++;
                    return stocked;
                }
            }, body -> night, (id, type, data) -> events.add(new Event(id, type, data)));
    }

    /** The body's fights end at once with a kill, and the zombie is gone. */
    private void killsWhatItFights() {
        bot.onCall(call -> {
            if (!call.op().equals("fight")) return;
            rig.seen.clear();
            call.handle().done("", new FightReport(1, true, null, 3, 1, 12.0, 0, 80, 2.5, ""));
        });
    }

    private void zombie(double x) {
        rig.seen.add(new Entity("z1", M + "zombie", x, 64, 0.5, 0.6, 1.95, null, false, false));
    }

    private void walk() {
        rig.start("goto", Map.of("target", Map.of("pos", List.of(50, 64, 0)), "radius", 2));
    }

    private void tick(int n) {
        for (int i = 0; i < n; i++) {
            layer.tick(rig.now + 1, rig.bodies.values());
            rig.tick();
        }
    }

    private List<String> types() {
        return events.stream().map(Event::type).toList();
    }

    private Event last(String type) {
        return events.stream().filter(e -> e.type().equals(type)).reduce((a, b) -> b).orElseThrow();
    }

    @Test
    void aDefenceThatEndsSaysWhoIsStillAround() {
        walk();
        rig.ticks(2);
        zombie(5.5);
        bot.onCall(call -> {
            if (!call.op().equals("fight")) return;
            rig.seen.clear();
            rig.seen.add(new Entity("v1", M + "vindicator", 21.5, 64, 0.5, 0.6, 1.95, null, false, false));
            rig.seen.add(new Entity("c1", M + "cow", 3.5, 64, 0.5, 0.9, 1.4, null, false, false));
            call.handle().done("", new FightReport(1, true, null, 3, 1, 12.0, 0, 80, 2.5, ""));
        });
        tick(30);
        assertEquals("clear", last("defense_end").data().get("end"));
        assertEquals(List.of(Map.of("type", M + "vindicator", "distance", 21.0, "seen", true, "fought", false)),
            last("defense_end").data().get("left"));
    }

    @Test
    void aPiglinIsAThreatOnceItIsAfterSomebody() {
        walk();
        rig.ticks(2);
        rig.seen.add(new Entity("p1", M + "piglin", 5.5, 64, 0.5, 0.6, 1.95, null, false, false));
        tick(2);
        assertTrue(events.isEmpty(), "it is left be");
        rig.seen.clear();
        rig.seen.add(new Entity("p1", M + "piglin", 5.5, 64, 0.5, 0.6, 1.95, null, false, false, java.util.Set.of(Entity.ANGRY)));
        tick(1);
        assertEquals("fight", last("defense").data().get("action"));
    }

    @Test
    void aThreatTakesTheBodyFromItsJobAndGivesItBack() {
        walk();
        rig.ticks(2);
        zombie(5.5);
        tick(1);
        assertTrue(rig.hub.away("bot").isPresent(), "the job is told to let go");
        assertEquals(List.of("defense"), types());
        assertEquals("fight", last("defense").data().get("action"));
        assertEquals("j", last("defense").data().get("job"));
        tick(30);
        assertEquals(List.of("defense", "defense_step", "defense_end"), types());
        assertEquals("fight", last("defense_step").data().get("action"));
        assertEquals("j", last("defense_step").data().get("job"));
        assertEquals("clear", last("defense_end").data().get("end"));
        assertEquals(1, last("defense_end").data().get("steps"));
        assertEquals("j", last("defense_end").data().get("job"));
        assertFalse(rig.hub.away("bot").isPresent(), "the job has its body back");
        assertEquals("RUNNING", rig.status());
    }

    /** The zombie is 18 blocks from the bot, out of its own threat radius, and 3 from the player it guards. */
    @Test
    void aThreatInMidAirIsMetOnLanding() {
        walk();
        rig.ticks(2);
        zombie(5.5);
        bot.aloft(true);
        tick(5);
        assertFalse(rig.hub.away("bot").isPresent());
        assertTrue(types().isEmpty(), types().toString());
        bot.aloft(false);
        tick(1);
        assertTrue(rig.hub.away("bot").isPresent());
    }

    @Test
    void aGuardFightsWhatThreatensItsWard() {
        rig.steve(15.5).start("guard", Map.of("target", Map.of("player", "Steve"), "distance", 3));
        rig.ticks(2);
        zombie(18.5);
        tick(1);
        assertEquals("fight", last("defense").data().get("action"));
        assertEquals(new com.vulpine.mcb.core.world.Cell(15, 64, 0), orders().getFirst().anchor(), "it fights around its ward");
        assertEquals(12, orders().getFirst().leash());
    }

    /** The other bot's bag is known: with nothing in it to fight with it is no one to stay with. */
    @Test
    void anUnarmedBodyDoesNotStayWithAnUnarmedOne() {
        unarmedBeside(Map.of());
        assertFalse("regroup".equals(first("bot").get("action")), first("bot").toString());
    }

    @Test
    void anUnarmedBodyStaysWithAnArmedOne() {
        unarmedBeside(Map.of(SWORD, 1));
        assertEquals("regroup", first("bot").get("action"));
    }

    /** Live: hurt, one ran for help to another at 4 health, and died beside it. */
    @Test
    void aHurtBodyDoesNotStayWithOneAsHurt() {
        bot.vitals(new Vitals(4, 20, 20, 5));
        ScriptedBody mate = rig.body("mate", 3.5).inventory(new Inventory(Map.of(SWORD, 1), 30));
        mate.vitals(new Vitals(4, 20, 20, 5));
        beside();
        assertFalse("regroup".equals(first("bot").get("action")), first("bot").toString());
    }

    // --- meals: the old session's _recover, for a job that does not feed its bodies

    private static final String BEEF = M + "cooked_beef";

    @Test
    void aHurtWalkerEatsUntilItHealsAndWalksOn() {
        bot.inventory(new Inventory(Map.of(BEEF, 3), 30)).vitals(new Vitals(9, 20, 16, 0));
        walk();
        tick(2);
        assertEquals("eat", bot.calls().getLast().op());
        assertEquals(List.of(BEEF), bot.calls().getLast().args());
        assertTrue(rig.hub.away("bot").isPresent());
        bot.vitals(new Vitals(9, 20, 20, 5));
        bot.calls().getLast().handle().done("");
        tick(2);
        assertFalse(rig.hub.away("bot").isPresent());
        assertEquals("goTo", bot.calls().getLast().op());
    }

    @Test
    void aFedOrHealthyBodyDoesNotEat() {
        bot.inventory(new Inventory(Map.of(BEEF, 3), 30)).vitals(new Vitals(9, 20, 18, 0));
        tick(2);
        bot.vitals(new Vitals(20, 20, 15, 0));
        tick(2);
        assertTrue(bot.calls().isEmpty());
        bot.vitals(new Vitals(20, 20, 14, 0));
        tick(1);
        assertEquals("eat", bot.calls().getLast().op());
    }

    @Test
    void aThreatEndsTheMeal() {
        bot.inventory(new Inventory(Map.of(BEEF, 3, SWORD, 1), 30)).vitals(new Vitals(9, 20, 16, 0));
        walk();
        tick(2);
        assertEquals("eat", bot.calls().getLast().op());
        zombie(6.5);
        tick(1);
        assertEquals("fight", last("defense").data().get("action"));
        tick(5);
        assertEquals("clear", last("defense_end").data().get("end"));
    }

    @Test
    void aJobThatFeedsItsBodiesIsNotInterrupted() {
        bot.inventory(new Inventory(Map.of(BEEF, 3), 30)).vitals(new Vitals(9, 20, 10, 0));
        rig.hub.start(new ArenaJob() {
            @Override public boolean guarded(String bodyId) { return true; }
            @Override public boolean feeds(String bodyId) { return true; }
        }, Rig.OVERWORLD, List.of(bot));
        tick(3);
        assertTrue(bot.calls().isEmpty());
    }
    private void unarmedBeside(Map<String, Integer> matesBag) {
        bot.inventory(new Inventory(Map.of(), 30));
        rig.body("mate", 3.5).inventory(new Inventory(matesBag, 30));
        beside();
    }

    private void beside() {
        rig.seen.add(new Entity("u-mate", M + "player", 3.5, 64, 0.5, 0.6, 1.8, "mate", false, false));
        people.add(new Person("Mate", Rig.OVERWORLD, "survival", false, new Point(3.5, 64, 0.5)));
        zombie(8.5);
        night = 14000;
        tick(1);
    }
    private Map<String, Object> first(String bodyId) {
        return events.stream().filter(e -> e.body().equals(bodyId) && e.type().equals("defense")).findFirst().orElseThrow().data();
    }
    @Test
    void aFollowerLeavesWhatIsFarFromItself() {
        rig.steve(15.5).start("follow", Map.of("player", "Steve", "distance", 3));
        rig.ticks(2);
        zombie(18.5);
        tick(5);
        assertEquals(List.of(), types());
    }

    private void evoker(double x) {
        rig.seen.add(new Entity("e1", M + "evoker", x, 64, 0.5, 0.6, 1.95, null, false, false));
    }

    /**
     * A summoner the body has fought backs off past sixteen blocks, farther than an archer's threat reaches. It is still
     * the fight's business: left alone it comes back with more vexes.
     */
    @Test
    void aFoughtSummonerThatBacksOffPastAnArchersRangeIsStillHunted() {
        walk();
        rig.ticks(2);
        evoker(8.5);
        List<Integer> fights = new ArrayList<>();
        bot.onCall(call -> {
            if (!call.op().equals("fight")) return;
            fights.add(1);
            rig.seen.clear();
            if (fights.size() == 1) evoker(22.5);
            call.handle().done("", new FightReport(1, true, null, 3, 1, 12.0, 0, 80, 2.5, ""));
        });
        tick(60);
        assertEquals(2, fights.size(), "it goes after the evoker it was fighting");
        assertEquals("clear", last("defense_end").data().get("end"));
    }

    @Test
    void aSummonerNeverFoughtIsLeftAloneAtThatDistance() {
        walk();
        rig.ticks(2);
        evoker(22.5);
        tick(40);
        assertEquals(List.of(), types());
    }

    /**
     * Run 20261218T133059180398Z: a cave spider in a cave under a tree took an unarmed gatherer off its job 42 times and
     * never touched it. The Python guard read the observation's visible entities; a player reacts to what they see.
     */
    @Test
    void aMobInACaveUnderTheFloorIsNoThreat() {
        walk();
        rig.ticks(2);
        rig.seen.add(new Entity("s1", M + "cave_spider", 3.5, 60, 0.5, 0.7, 0.5, null, false, false));
        tick(40);
        assertEquals(List.of(), types(), "the floor is between them");
        assertFalse(rig.hub.away("bot").isPresent());
        assertEquals("RUNNING", rig.status());
    }

    @Test
    void aMobBehindAWallIsMetWhenItComesIntoView() {
        rig.world.set(new com.vulpine.mcb.core.world.Cell(3, 64, 0), "minecraft:stone")
            .set(new com.vulpine.mcb.core.world.Cell(3, 65, 0), "minecraft:stone");
        zombie(5.5);
        tick(5);
        assertEquals(List.of(), types(), "unseen behind the wall");
        rig.world.set(new com.vulpine.mcb.core.world.Cell(3, 64, 0), "minecraft:air")
            .set(new com.vulpine.mcb.core.world.Cell(3, 65, 0), "minecraft:air");
        tick(1);
        assertEquals(List.of("defense"), types(), "in view now");
        assertEquals("fight", last("defense").data().get("action"));
        assertEquals(Map.of("type", M + "zombie", "at", List.of(5.5, 64.0, 0.5), "distance", 5.0), last("defense").data().get("threat"),
            "the log says what it reacts to and where");
        assertEquals(1, last("defense").data().get("threats"));
        assertEquals(List.of(0.5, 64.0, 0.5), last("defense").data().get("at"));
    }

    private static final String TRIDENT = M + "trident";

    /** A sword and a trident in the bag, the trident with the given enchantments, as the body's inventory rows report them. */
    private void carries(Map<String, Integer> tridentEnchantments) {
        bot.inventory(new Inventory(Map.of(SWORD, 1, TRIDENT, 1), 30, Map.of(), List.of(new Inventory.Stack(0, SWORD, 1),
            new Inventory.Stack(1, TRIDENT, 1, null, List.of(), tridentEnchantments))));
    }

    private List<FightOrder> orders() {
        return bot.calls().stream().filter(c -> c.op().equals("fight")).map(c -> (FightOrder) c.args().getFirst()).toList();
    }

    private void skeleton(double x) {
        rig.seen.add(new Entity("s1", M + "skeleton", x, 64, 0.5, 0.6, 1.99, null, false, false));
    }

    @Test
    void aLoyaltyTridentInTheBagIsThrownAtASkeletonTheGuardMeets() {
        carries(Map.of(M + "loyalty", 3));
        skeleton(8.5);
        tick(1);
        assertEquals("fight", last("defense").data().get("action"));
        assertEquals(FightOrder.Style.THROW, orders().getFirst().tactic().style());
        assertEquals(TRIDENT, orders().getFirst().weapon());
        assertEquals(SWORD, orders().getFirst().tactic().melee(), "the sword meets one that closes in");
    }

    @Test
    void aPlainTridentInTheBagIsSwungAtASkeletonTheGuardMeets() {
        carries(Map.of());
        skeleton(8.5);
        tick(1);
        assertEquals("fight", last("defense").data().get("action"));
        assertEquals(FightOrder.Style.MELEE, orders().getFirst().tactic().style());
    }

    private static final String MACE = M + "mace", CHARGE = M + "wind_charge";

    /** A mace and, when asked, wind charges in the bag. */
    private void carriesMace(int charges) {
        List<Inventory.Stack> rows = charges > 0
            ? List.of(new Inventory.Stack(0, MACE, 1), new Inventory.Stack(1, CHARGE, charges))
            : List.of(new Inventory.Stack(0, MACE, 1));
        bot.inventory(new Inventory(charges > 0 ? Map.of(MACE, 1, CHARGE, charges) : Map.of(MACE, 1), 30, Map.of(), rows));
    }

    @Test
    void aMaceAndAChargeOnOpenGroundAreAWindSmashTheGuardOpensWith() {
        carriesMace(4);
        zombie(5.5);
        tick(1);
        assertEquals("fight", last("defense").data().get("action"));
        FightOrder order = orders().getFirst();
        assertEquals(FightOrder.Style.SMASH, order.tactic().style());
        assertEquals(FightOrder.Lift.WIND, order.tactic().lift(), "the blow of the high launch kills a zombie, that of the lower one does not");
        assertEquals(MACE, order.weapon());
    }

    @Test
    void aMaceWithNoChargeIsClubbedByTheGuard() {
        carriesMace(0);
        zombie(5.5);
        tick(1);
        FightOrder order = orders().getFirst();
        assertEquals(FightOrder.Style.MELEE, order.tactic().style());
        assertNull(order.tactic().lift());
    }

    @Test
    void aCeilingOverTheGuardedBodyIsNoRoomToRiseAndTheMaceIsClubbed() {
        carriesMace(4);
        rig.world.set(new com.vulpine.mcb.core.world.Cell(0, 66, 0), "minecraft:stone");
        zombie(5.5);
        tick(1);
        assertEquals(FightOrder.Style.MELEE, orders().getFirst().tactic().style());
    }

    @Test
    void anIdleBodyIsGuardedWithNoJob() {
        zombie(5.5);
        tick(30);
        assertEquals(List.of("defense", "defense_step", "defense_end"), types());
        for (Event e : events) {
            assertEquals("bot", e.body());
            assertTrue(e.data().containsKey("job"));
            assertNull(e.data().get("job"));
        }
    }

    /** Stop work that never ends by itself. */
    private static StopWork endless() {
        return (body, at) -> new Task() {
            private Status status = Status.RUNNING;
            @Override public Status tick(long t) { return status; }
            @Override public String reason() { return status == Status.FAILED ? "cancelled" : ""; }
            @Override public void cancel() { status = Status.FAILED; }
        };
    }

    @Test
    void aThreatTakesTheBodyFromAnUrgentStopAndTheNextOneWaitsUntilTheDefenceEnds() {
        BodyAgenda agenda = rig.hub.agendas().attach(bot);
        StopTicket running = agenda.post(StopRequest.of("give", "k1", "mate", Urgency.NOW, endless()));
        rig.ticks(1);
        assertEquals(Optional.of(running), agenda.current());

        bot.onCall(call -> { }); // the fight goes on
        zombie(5.5);
        tick(1);
        assertEquals(StopTicket.State.FAILED, running.state());
        assertEquals("preempted:defend", running.reason());
        StopTicket waiting = agenda.post(StopRequest.of("take", "k2", "mate", Urgency.NOW, endless()));
        rig.ticks(1);
        assertEquals(Optional.of("defend"), rig.hub.away("bot"));

        rig.seen.clear();
        bot.last().done("", new FightReport(1, true, null, 3, 1, 12.0, 0, 80, 2.5, ""));
        tick(2);
        assertEquals("clear", last("defense_end").data().get("end"));
        assertEquals(Optional.of(waiting), agenda.current(), "the defence is over: the waiting stop starts");
    }

    @Test
    void aBodyThatDiesInItsDefenceIsNotGivenBackToItsJob() {
        walk();
        rig.ticks(2);
        bot.onCall(call -> { }); // the fight goes on
        zombie(5.5);
        tick(2);
        int asked = bot.calls().size();
        bot.vitals(new Vitals(0, 20, 20, 5));
        tick(5);
        assertEquals("died", last("defense_end").data().get("end"));
        assertEquals(1, types().stream().filter("defense_end"::equals).count());
        assertEquals(Optional.of("defend"), rig.hub.away("bot"), "the stop keeps it until it leaves the hub");
        assertEquals(asked, bot.calls().size(), "its job asks nothing of a dead body");
        rig.hub.died("bot", M + "zombie");
        assertEquals(Optional.empty(), rig.hub.away("bot"));
        assertEquals(1, types().stream().filter("defense_end"::equals).count(), "told once");
    }

    @Test
    void aJobThatFightsItselfIsLeftAlone() {
        rig.hub.start(new ArenaJob(), Rig.OVERWORLD, rig.bodies.values());
        zombie(5.5);
        tick(10);
        assertEquals(List.of(), types());
        assertFalse(rig.hub.away("bot").isPresent());
        assertTrue(bot.calls().isEmpty());
    }

    @Test
    void nothingToFearIsNoDefence() {
        tick(10);
        assertEquals(List.of(), types());
        assertNull(layer.snapshot("bot").get("defending"));
        assertEquals(0L, ((Number) layer.snapshot("bot").get("resting_ticks")).longValue());
        assertEquals(DefensePolicy.DEFAULT.toMap(), layer.snapshot("bot").get("policy"));
    }

    @Test
    void stopEndsTheDefenceAndRestsTwoHundredTicks() {
        walk();
        zombie(5.5);
        bot.onCall(call -> { });
        tick(1);
        assertTrue(rig.hub.away("bot").isPresent());
        long at = rig.now;
        layer.stop("bot", at);
        assertEquals("stopped", last("defense_end").data().get("end"));
        assertEquals("j", last("defense_end").data().get("job"));
        assertEquals(0, last("defense_end").data().get("steps"));
        assertTrue(rig.hub.away("bot").isEmpty(), "its job has it back, if the stop left it one");
        assertEquals(200L, ((Number) layer.snapshot("bot").get("resting_ticks")).longValue());
        int before = events.size();
        tick(50);
        assertEquals(before, events.size(), "the body rests, the threat is not met");
        assertEquals(150L, ((Number) layer.snapshot("bot").get("resting_ticks")).longValue());
        tick(200);
        assertTrue(types().contains("defense"), "after the rest it defends again");
    }

    @Test
    void stopWithNoDefenceIsNothing() {
        layer.stop("bot", 5);
        assertEquals(List.of(), types());
        assertEquals(0L, ((Number) layer.snapshot("bot").get("resting_ticks")).longValue());
        zombie(5.5);
        tick(1);
        assertEquals("defense", types().getFirst(), "no rest was set");
    }

    @Test
    void aBodyThatDiesEndsItsDefenceWithoutResuming() {
        walk();
        zombie(5.5);
        bot.onCall(call -> { });
        tick(1);
        bot.vitals(new Vitals(0, 20, 20, 0));
        tick(1);
        assertEquals("died", last("defense_end").data().get("end"));
        assertEquals("j", last("defense_end").data().get("job"));
        assertTrue(rig.hub.away("bot").isPresent(), "a dead body is not given back");
        int before = events.size();
        tick(5);
        assertEquals(before, events.size());
    }

    /** A pearl has just put it down somewhere else: it stands still for a moment before it takes orders again. */
    @Test
    void aBodySettlingAfterItsPearlIsNoDeathAndActsAgainOnceItHasSettled() {
        walk();
        rig.ticks(2);
        List<ScriptedBody.Call> fights = new ArrayList<>();
        bot.onCall(call -> { if (call.op().equals("fight")) fights.add(call); });
        zombie(5.5);
        tick(1);
        assertEquals(1, fights.size());
        settling(3);
        assertEquals(List.of("defense"), types(), "still the same defence");
        fights.get(0).handle().done("", new FightReport(1, true, null, 3, 1, 12.0, 0, 80, 2.5, ""));
        settling(3);
        assertEquals(List.of("defense", "defense_step"), types());
        assertEquals(1, fights.size(), "nothing new is asked of a body that would refuse it");
        assertEquals(Optional.of("defend"), rig.hub.away("bot"), "nor does its job get it back yet");
        rig.seen.clear();
        tick(2);
        assertEquals("clear", last("defense_end").data().get("end"));
        assertFalse(rig.hub.away("bot").isPresent());
    }

    @Test
    void aBodyThatIsStillSettlingBeginsNoDefence() {
        zombie(5.5);
        settling(3);
        assertEquals(List.of(), types());
        tick(1);
        assertEquals(List.of("defense"), types());
    }

    private void settling(int n) {
        for (int i = 0; i < n; i++) {
            layer.tick(rig.now + 1, rig.bodies.values(), Set.of("bot"));
            rig.tick();
        }
    }

    @Test
    void aBodyThatIsGoneEndsItsDefenceAsADeath() {
        walk();
        zombie(5.5);
        bot.onCall(call -> { });
        tick(1);
        assertTrue(rig.hub.away("bot").isPresent());
        layer.tick(rig.now + 1, List.of());
        assertEquals("died", last("defense_end").data().get("end"));
        assertEquals("j", last("defense_end").data().get("job"));
        assertTrue(rig.hub.away("bot").isPresent(), "a gone body is not given back");
        int before = events.size();
        layer.tick(rig.now + 2, List.of());
        assertEquals(before, events.size(), "ended once");
    }

    @Test
    void aRespawnedBodyStartsAfreshWithANewDefender() {
        zombie(5.5);
        bot.onCall(call -> { });
        tick(1);
        assertEquals(List.of("defense"), types());
        ScriptedBody again = new ScriptedBody("bot").pose(bot.pose()).inventory(bot.inventory());
        again.onCall(call -> {
            if (!call.op().equals("fight")) return;
            rig.seen.clear();
            call.handle().done("", new FightReport(1, true, null, 3, 1, 12.0, 0, 80, 2.5, ""));
        });
        layer.tick(rig.now + 1, List.of(again));
        rig.tick();
        assertEquals("died", events.get(1).data().get("end"), "the old body's defence ended with it");
        assertEquals("defense", events.get(2).type(), "the new body is defended at once");
        for (int i = 2; i < 40 && !types().contains("defense_step"); i++) {
            layer.tick(rig.now + 1, List.of(again));
            rig.tick();
        }
        assertEquals("clear", last("defense_end").data().get("end"));
        assertTrue(again.calls().stream().anyMatch(c -> c.op().equals("fight")), "the new body fights, not the old one");
    }

    @Test
    void theBurrowIsPlannedOnlyWhenItIsTheChoice() {
        int[] worldReads = {0};
        layer = new GuardLayer(rig.hub, b -> countingWorld(worldReads), List::of, ItemFacts.vanilla(), Burrow.Knowledge.vanilla(),
            new GuardLayer.Bases() {
                @Override public Point base(String bodyId) { return null; }
                @Override public List<Guard.Stocked> weapons(String bodyId, Point base) { return List.of(); }
            }, body -> night, (id, type, data) -> events.add(new Event(id, type, data)));
        zombie(5.5);
        tick(1);
        assertEquals("fight", last("defense").data().get("action"));
        assertEquals(1, worldReads[0], "armed, the guard fights: the world is read to see the zombie, and no burrow is planned");
    }

    @Test
    void aBurrowThatCannotBePlannedIsDecidedAgainWithoutIt() {
        bot.inventory(Inventory.empty(36)); // nothing to seal a hole with
        bot.onCall(call -> { });
        night = 18000;
        zombie(5.5);
        tick(1);
        String action = (String) last("defense").data().get("action");
        assertFalse("burrow".equals(action), "an unplannable burrow is not chosen: " + action);
    }

    private com.vulpine.mcb.core.world.WorldFeed countingWorld(int[] reads) {
        return new com.vulpine.mcb.core.world.WorldFeed() {
            @Override public String dimension() { return rig.dimension(); }
            @Override public com.vulpine.mcb.core.world.WorldView world() {
                reads[0]++;
                return rig.world();
            }
            @Override public com.vulpine.mcb.core.world.EntityView entities() { return rig.entities(); }
            @Override public com.vulpine.mcb.core.world.DropView drops() { return rig.drops(); }
            @Override public com.vulpine.mcb.core.world.WorldScan scan() { return rig.scan(); }
            @Override public Watch watch(com.vulpine.mcb.core.world.Box box, com.vulpine.mcb.core.world.WorldChanges changes) {
                return rig.watch(box, changes);
            }
        };
    }

    @Test
    void defenseIsAnnouncedAgainOnlyWhenTheKindChanges() {
        bot.onCall(call -> {
            if (call.op().equals("fight")) call.handle().done("", new FightReport(0, false, null, 3, 1, 12.0, 0, 80, 2.5, ""));
        });
        zombie(5.5);
        tick(3);
        assertEquals(List.of("defense"), types().stream().filter(t -> t.equals("defense")).toList());
        assertTrue(types().stream().filter(t -> t.equals("defense_step")).count() >= 2, "several fights, one announcement");
        bot.vitals(new Vitals(2, 20, 20, 0));
        tick(2);
        List<Event> announced = events.stream().filter(e -> e.type().equals("defense")).toList();
        assertEquals(2, announced.size());
        assertFalse("fight".equals(announced.get(1).data().get("action")));
    }

    @Test
    void aDisabledBodyIsLeftAlone() {
        assertTrue(layer.enabled("bot"));
        layer.enabled("bot", false);
        assertFalse(layer.enabled("bot"));
        zombie(5.5);
        tick(10);
        assertEquals(List.of(), types());
        assertTrue(bot.calls().isEmpty());
        layer.enabled("bot", true);
        tick(1);
        assertEquals(List.of("defense"), types());
    }

    @Test
    void thePolicyIsPerBodyAndShownInTheSnapshot() {
        assertEquals(DefensePolicy.DEFAULT, layer.policy("bot"));
        DefensePolicy wary = DefensePolicy.DEFAULT.with(Map.of("threat_radius", 3));
        layer.policy("bot", wary);
        assertEquals(wary, layer.policy("bot"));
        assertEquals(wary.toMap(), layer.snapshot("bot").get("policy"));
        zombie(5.5);
        tick(5);
        assertEquals(List.of(), types(), "5.5 blocks off is beyond a threat radius of 3");
    }

    @Test
    void theBaseWeaponsAreReadOnlyWhenSomethingIsInSight() {
        base = new Point(0.5, 64, 0.5);
        bot.inventory(Inventory.empty(36));
        stocked.add(new Guard.Stocked(new Point(2.5, 64, 0.5), SWORD));
        tick(3);
        assertEquals(0, weaponReads, "nothing in sight");
        zombie(10.5);
        tick(1);
        assertTrue(weaponReads > 0);
        assertEquals("arm", last("defense").data().get("action"));
    }

    @Test
    void weaponsFarFromTheBaseAreNotCounted() {
        base = new Point(0.5, 64, 0.5);
        bot.inventory(Inventory.empty(36));
        stocked.add(new Guard.Stocked(new Point(40.5, 64, 0.5), SWORD));
        zombie(10.5);
        tick(1);
        assertTrue(weaponReads > 0);
        assertFalse("arm".equals(last("defense").data().get("action")));
    }

    @Test
    void aBodyDyingMidFightFlushesItsDeathStepWhenHealthReachesZero() {
        zombie(5.5);
        bot.onCall(call -> { });
        tick(1);
        FightReport.Details diedDetails = new FightReport.Details(0.0, "", 0, 0, 0, Map.of(),
                Map.of(M + "zombie", 20.0), M + "zombie", Map.of(), List.of());
        bot.last().fail("died", "", new FightReport(0, false, null, 2, 0, 9.0, 0, 14, 1.8, "died", diedDetails));
        bot.vitals(new Vitals(0, 20, 20, 0));
        tick(1);
        assertEquals(List.of("defense", "defense_step", "defense_end"), types());
        Map<String, Object> step = last("defense_step").data();
        assertEquals(false, step.get("ok"));
        assertEquals("died", step.get("reason"));
        assertEquals(M + "zombie", step.get("killed_by"));
        assertEquals(Map.of(M + "zombie", 20.0), step.get("hurt_by"));
        assertEquals(0.0, step.get("health"));
        assertEquals("died", last("defense_end").data().get("end"));
        assertEquals(1, last("defense_end").data().get("steps"));
    }

    @Test
    void aBodyDyingMidFightAndVanishingFlushesItsDeathStepBeforeEnding() {
        zombie(5.5);
        bot.onCall(call -> { });
        tick(1);
        FightReport.Details diedDetails = new FightReport.Details(0.0, "", 0, 0, 0, Map.of(),
                Map.of(M + "creeper", 20.0), M + "creeper", Map.of(), List.of());
        bot.last().fail("died", "", new FightReport(0, false, null, 1, 0, 4.5, 0, 7, 2.0, "died", diedDetails));
        layer.tick(rig.now + 1, List.of());
        assertEquals(List.of("defense", "defense_step", "defense_end"), types());
        Map<String, Object> step = last("defense_step").data();
        assertEquals(false, step.get("ok"));
        assertEquals("died", step.get("reason"));
        assertEquals(M + "creeper", step.get("killed_by"));
        assertEquals(Map.of(M + "creeper", 20.0), step.get("hurt_by"));
        assertEquals(0.0, step.get("health"));
        assertEquals("died", last("defense_end").data().get("end"));
        assertEquals(1, last("defense_end").data().get("steps"));
    }

    // --- the stand-off of issue 147 (live run 20261224T000124577636Z)

    private static final String PICKAXE = M + "iron_pickaxe";

    /** An unarmed miner in a dead end: it runs nowhere, and {@code fight} is how its fight ends. */
    private void cornered(java.util.function.Consumer<ScriptedBody.Call> fight) {
        bot = rig.body("bot", 0.5).inventory(new Inventory(Map.of(PICKAXE, 1), 30));
        bot.onCall(call -> {
            if (call.op().equals("escape")) {
                call.handle().done("", new com.vulpine.mcb.core.body.EscapeReport("timeout", 200, 0, 0.04, 4.5, 20));
            }
            if (call.op().equals("fight")) fight.accept(call);
        });
        walk();
        rig.ticks(2);
        rig.seen.add(new Entity("s1", M + "cave_spider", 5.0, 64, 0.5, 0.7, 0.5, null, false, false));
    }

    private long count(String op) {
        return bot.calls().stream().filter(c -> c.op().equals(op)).count();
    }

    @Test
    void aCorneredMinerHitsTheSpiderWithItsPickaxeAndGoesBackToWork() {
        cornered(call -> {
            rig.seen.clear();
            call.handle().done("", new FightReport(1, true, null, 3, 0, 12.0, 0, 80, 2.5, ""));
        });
        tick(30);
        assertEquals(1, count("escape"), "it runs once");
        assertEquals(PICKAXE, orders().getFirst().weapon());
        assertEquals("clear", last("defense_end").data().get("end"));
        assertFalse(rig.hub.away("bot").isPresent());
    }

    @Test
    void aSpiderThatCannotBeReachedDoesNotHoldTheJobUp() {
        cornered(call -> call.handle().fail("unreachable", "", new FightReport(0, false, null, 0, 0, 0, 0, 40, FightReport.NONE, "unreachable")));
        tick(200);
        assertEquals(1, count("escape"));
        assertEquals(1, count("fight"));
        assertEquals("clear", last("defense_end").data().get("end"));
        assertFalse(rig.hub.away("bot").isPresent(), "the job goes on with the spider in view");
    }
}
