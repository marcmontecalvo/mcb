package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.combat.Burrow;
import com.vulpine.mcb.core.combat.Guard;
import com.vulpine.mcb.core.combat.Point;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Nights in a bed: who goes, when, to which bed, and what gets a sleeper up. */
class SleeperTest {
    private static final String M = "minecraft:";

    record Event(String type, Map<String, Object> data) {
    }

    private final Rig rig = new Rig();
    private final List<Event> events = new ArrayList<>();
    private boolean dark = true, personSleeps;
    private ScriptedBody bot;
    private GuardLayer layer;

    @BeforeEach
    void setUp() {
        bot = rig.body("bot", 0.5).inventory(new Inventory(Map.of(M + "iron_sword", 1), 30));
        layer = new GuardLayer(rig.hub, b -> rig, List::of, ItemFacts.vanilla(), Burrow.Knowledge.vanilla(),
            new GuardLayer.Bases() {
                @Override public Point base(String bodyId) { return null; }
                @Override public List<Guard.Stocked> weapons(String bodyId, Point base) { return List.of(); }
            }, body -> dark ? 14000 : 1000, (id, type, data) -> events.add(new Event(type, data)));
        layer.nights(new Sleeper.Nights() {
            @Override public boolean bedtime(com.vulpine.mcb.core.body.Body body) { return dark; }
            @Override public boolean personSleeps(com.vulpine.mcb.core.body.Body body) { return personSleeps; }
        });
    }

    /** A bed lying east from its foot at x to its head at x + 1. */
    private void bed(int x) {
        rig.world.set(new Cell(x, 64, 0), M + "white_bed[facing=east,occupied=false,part=foot]")
            .set(new Cell(x + 1, 64, 0), M + "white_bed[facing=east,occupied=false,part=head]");
    }

    private void tick(int n) {
        for (int i = 0; i < n; i++) {
            layer.tick(rig.now + 1, rig.bodies.values());
            rig.tick();
        }
    }

    private List<String> ops() {
        return bot.calls().stream().map(ScriptedBody.Call::op).toList();
    }

    private ScriptedBody.Call last() {
        return bot.calls().getLast();
    }

    private Event last(String type) {
        return events.stream().filter(e -> e.type().equals(type)).reduce((a, b) -> b).orElseThrow();
    }

    /** An idle bot in bed 6 blocks off. */
    private void asleep() {
        bed(6);
        tick(200);
        assertEquals(List.of("goTo"), ops());
        last().handle().done("");
        tick(1);
        assertEquals(List.of("goTo", "sleep"), ops());
    }

    @Test
    void anIdleBotGoesToTheBedAndSleepsUntilMorning() {
        asleep();
        assertEquals(new Cell(7, 64, 0), last().args().getFirst(), "a bed is named by its head");
        assertEquals("sleep", events.getFirst().type());
        tick(100);
        assertEquals(2, ops().size(), "it stays in bed");
        dark = false;
        last().handle().done("");
        tick(1);
        assertEquals("morning", last("sleep_end").data().get("end"));
        tick(300);
        assertEquals(2, ops().size(), "up for the day");
    }

    @Test
    void byDayItStaysUp() {
        bed(6);
        dark = false;
        tick(300);
        assertEquals(List.of(), ops());
    }

    @Test
    void withNoBedItStaysUp() {
        tick(300);
        assertEquals(List.of(), ops());
        assertEquals(List.of(), events);
    }

    @Test
    void anOccupiedBedIsLeftToItsSleeper() {
        rig.world.set(new Cell(6, 64, 0), M + "white_bed[facing=east,occupied=true,part=foot]")
            .set(new Cell(7, 64, 0), M + "white_bed[facing=east,occupied=true,part=head]");
        tick(300);
        assertEquals(List.of(), ops());
    }

    @Test
    void twoBotsTakeTwoBeds() {
        ScriptedBody other = rig.body("other", 2.5);
        bed(6);
        bed(12);
        tick(200);
        assertEquals(1, ops().size());
        assertEquals(1, other.calls().size());
        assertFalse(bot.calls().getFirst().args().getFirst().equals(other.calls().getFirst().args().getFirst()));
    }

    @Test
    void aWorkingBotSleepsOnlyWhenAPersonDoes() {
        bed(6);
        rig.steve(3.5).start("follow", Map.of("player", "Steve", "distance", 4));
        tick(300);
        assertEquals(List.of(), ops(), "it goes on with its job");
        personSleeps = true;
        tick(40);
        assertEquals(List.of("goTo"), ops());
        assertTrue(rig.hub.away("bot").isPresent());
        last().handle().done("");
        tick(1);
        dark = false;
        last().handle().done("");
        tick(2);
        assertFalse(rig.hub.away("bot").isPresent(), "back to work");
        assertEquals("RUNNING", rig.status());
        assertEquals("j", last("sleep_end").data().get("job"));
    }

    @Test
    void aWorkingBotGetsUpWithThePersonItSleptFor() {
        aPersonAsleepAndTheBotToo();
        personSleeps = false;
        tick(2);
        assertEquals("person_up", last("sleep_end").data().get("end"));
        assertFalse(rig.hub.away("bot").isPresent());
    }

    private void aPersonAsleepAndTheBotToo() {
        bed(6);
        rig.steve(3.5).start("follow", Map.of("player", "Steve", "distance", 4));
        personSleeps = true;
        tick(40);
        last().handle().done("");
        tick(1);
        assertEquals("sleep", last().op());
    }

    @Test
    void aThreatGetsItUpToFight() {
        asleep();
        rig.seen.add(new Entity("z1", M + "zombie", 5.5, 64, 0.5, 0.6, 1.95, null, false, false));
        tick(1);
        assertEquals("fight", last().op());
        assertEquals("threat", last("sleep_end").data().get("end"));
        assertEquals("fight", last("defense").data().get("action"));
    }

    @Test
    void aThreatTakesASleepingWorkerFromItsBedAndItsJobIsStillHeld() {
        aPersonAsleepAndTheBotToo();
        rig.seen.add(new Entity("z1", M + "zombie", 5.5, 64, 0.5, 0.6, 1.95, null, false, false));
        tick(1);
        assertEquals("fight", last().op());
        assertTrue(rig.hub.away("bot").isPresent());
        assertEquals("j", last("defense").data().get("job"));
    }

    @Test
    void monstersNearTheBedKeepItUp() {
        bed(20);
        // out of the bot's own threat radius and near the bed
        rig.seen.add(new Entity("z1", M + "zombie", 22.5, 64, 0.5, 0.6, 1.95, null, false, false));
        tick(200);
        assertEquals(List.of(), ops());
    }

    @Test
    void aNewJobGetsItUp() {
        asleep();
        rig.start("goto", Map.of("target", Map.of("pos", List.of(50, 64, 0)), "radius", 2));
        tick(1);
        assertEquals("new_order", last("sleep_end").data().get("end"));
        assertEquals("goTo", last().op());
        assertFalse(rig.hub.away("bot").isPresent());
    }

    @Test
    void aStopKeepsItUpForTheNight() {
        asleep();
        layer.stop("bot", rig.now);
        assertEquals("stopped", last("sleep_end").data().get("end"));
        tick(2000);
        assertEquals(2, ops().size(), "up until the next night");
        dark = false;
        tick(1);
        dark = true;
        tick(200);
        assertEquals(3, ops().size());
    }

    @Test
    void aCarriedBedIsPutDownSleptInAndPickedUp() {
        bot.inventory(new Inventory(Map.of(M + "red_bed", 1), 30));
        tick(200);
        assertEquals(List.of("placeBlock"), ops());
        assertEquals(List.of(new Cell(1, 64, 0), M + "red_bed[facing=east,part=foot]"), last().args().subList(0, 2));
        last().handle().done("");
        bot.inventory(new Inventory(Map.of(), 30));
        tick(1);
        assertEquals("sleep", last().op());
        assertEquals(new Cell(2, 64, 0), last().args().getFirst());
        dark = false;
        last().handle().done("");
        tick(1);
        assertEquals("breakBlock", last().op());
        last().handle().done("");
        tick(5);
        assertEquals("breakBlock", last().op(), "the bed is not lying there yet");
        rig.lying.add(new com.vulpine.mcb.core.world.Drop("d", M + "red_bed", 1, 2.5, 64, 0.5, true, 6000, false));
        tick(1);
        assertEquals("goTo", last().op());
        assertTrue(last().args().getFirst().toString().contains("2"), "to where it lies");
        last().handle().done("");
        tick(5);
        assertTrue(rig.hub.jobOf("bot").isEmpty() && layer.sleeping("bot"), "beside it, the pick-up takes a moment");
        rig.lying.clear();
        bot.inventory(new Inventory(Map.of(M + "red_bed", 1), 30));
        tick(1);
        assertEquals("morning", last("sleep_end").data().get("end"));
        assertFalse(layer.sleeping("bot"));
    }

    /** Live: at x 1.71 its shoulder is in the cell east of it, where the game then puts no bed. */
    @Test
    void aBedIsNotPutWhereTheBodyStandsInTheWay() {
        bot.inventory(new Inventory(Map.of(M + "red_bed", 1), 30));
        rig.at(bot, 1.71);
        tick(200);
        assertEquals(List.of(new Cell(0, 64, 0), M + "red_bed[facing=west,part=foot]"), last().args().subList(0, 2));
    }

    /** Live: with the other bot in the cell east of it the game put no bed there. */
    @Test
    void aBedIsNotPutOnSomebody() {
        bot.inventory(new Inventory(Map.of(M + "red_bed", 1), 30));
        rig.seen.add(new Entity("p", M + "player", 2.51, 64, 0.5, 0.6, 1.8, "other", true, false));
        tick(200);
        assertEquals(new Cell(-1, 64, 0), last().args().getFirst());
    }

    @Test
    void aNewNightIsNotHeldUpByTheLastOne() {
        asleep();
        dark = false;
        last().handle().done("");
        tick(110);
        dark = true;
        tick(40);
        assertEquals(3, ops().size());
    }

    @Test
    void aBedNobodyCanFindAgainIsGivenUp() {
        bot.inventory(new Inventory(Map.of(M + "red_bed", 1), 30));
        tick(200);
        last().handle().done("");
        bot.inventory(new Inventory(Map.of(), 30));
        tick(1);
        dark = false;
        last().handle().done("");
        tick(1);
        last().handle().done("");
        tick(250);
        assertEquals("bed_lost", last("sleep_end").data().get("end"));
    }

    /** The game takes a straw bed away as its sleeper gets up. */
    @Test
    void aStrawBedIsSleptInOnceAndARealOneIsPreferred() {
        bot.inventory(new Inventory(Map.of(M + "straw_bed", 2, M + "white_bed", 1), 30));
        tick(200);
        assertTrue(last().args().get(1).toString().startsWith(M + "white_bed"));
        rig.bodies.clear();
        tick(1);
        bot = rig.body("bot", 0.5).inventory(new Inventory(Map.of(M + "straw_bed", 2), 30));
        tick(200);
        assertTrue(last().args().get(1).toString().startsWith(M + "straw_bed"));
        last().handle().done("");
        tick(1);
        dark = false;
        last().handle().done("");
        tick(1);
        assertEquals(List.of("placeBlock", "sleep"), ops(), "nothing to pick up");
        assertEquals("morning", last("sleep_end").data().get("end"));
    }

    @Test
    void aBedLeftForAFightIsFetchedAfterIt() {
        bot.inventory(new Inventory(Map.of(M + "red_bed", 1, M + "iron_sword", 1), 30));
        tick(200);
        last().handle().done("");
        bot.inventory(new Inventory(Map.of(M + "iron_sword", 1), 30));
        tick(1);
        assertEquals("sleep", last().op());
        rig.seen.add(new Entity("z1", M + "zombie", 5.5, 64, 0.5, 0.6, 1.95, null, false, false));
        tick(1);
        assertEquals("fight", last().op());
        rig.seen.clear();
        last().handle().done("", new com.vulpine.mcb.core.body.FightReport(1, true, null, 3, 1, 12.0, 0, 80, 2.5, ""));
        tick(3);
        assertEquals("breakBlock", last().op());
    }

    /** Live: the fight ended 10 blocks off, the bed was out of reach and given up. */
    @Test
    void aBedLeftFarBehindIsWalkedBackTo() {
        bot.inventory(new Inventory(Map.of(M + "red_bed", 1, M + "iron_sword", 1), 30));
        tick(200);
        last().handle().done("");
        bot.inventory(new Inventory(Map.of(M + "iron_sword", 1), 30));
        tick(1);
        rig.seen.add(new Entity("z1", M + "zombie", 5.5, 64, 0.5, 0.6, 1.95, null, false, false));
        tick(1);
        assertEquals("fight", last().op());
        rig.seen.clear();
        bot.pose(new com.vulpine.mcb.core.body.Pose(12.5, 64, 0.5, 0, 0, true));
        last().handle().done("", new com.vulpine.mcb.core.body.FightReport(1, true, null, 3, 1, 12.0, 0, 80, 2.5, ""));
        tick(3);
        assertEquals("goTo", last().op());
        last().handle().done("");
        tick(1);
        assertEquals("breakBlock", last().op());
    }

    @Test
    void withNoRoomToPutItDownItStaysUp() {
        bot.inventory(new Inventory(Map.of(M + "red_bed", 1), 30));
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) rig.world.set(new Cell(d[0], 64, d[1]), M + "stone");
        tick(200);
        assertEquals(List.of(), ops());
    }

    @Test
    void aBedItCannotReachIsTriedAgainLater() {
        bed(6);
        tick(200);
        last().handle().fail("no_path", "");
        tick(1);
        assertEquals("no_path", last("sleep_end").data().get("end"));
        tick(300);
        assertEquals(1, ops().size());
        tick(400);
        assertEquals(2, ops().size());
    }

    @Test
    void elsewhereThanTheOverworldABedIsLeftAlone() {
        rig.dimension = Rig.NETHER;
        bed(6);
        tick(300);
        assertEquals(List.of(), ops());
    }

    @Test
    void aSleeperThatDiesIsForgotten() {
        asleep();
        rig.bodies.clear();
        tick(1);
        assertEquals("died", last("sleep_end").data().get("end"));
        bot = rig.body("bot", 0.5);
        tick(200);
        assertEquals(List.of("goTo"), ops());
    }
}
