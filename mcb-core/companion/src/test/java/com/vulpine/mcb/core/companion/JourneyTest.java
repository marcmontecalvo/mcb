package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.companion.PortalBook.Gate;
import com.vulpine.mcb.core.job.Held;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Through a nether portal to where a job wants the body, and back. */
class JourneyTest {
    private static final Cell NEAR_SILL = new Cell(20, 64, 0);

    private final Rig rig = new Rig();
    private final ScriptedBody bot = rig.body("bot", 0.5);

    private static Map<String, Object> to(Map<String, Object> target) {
        return Map.of("target", target, "radius", 2);
    }

    private Goal goal() {
        return (Goal) bot.calls().getLast().args().getFirst();
    }

    private WalkRules rules() {
        return (WalkRules) bot.calls().getLast().args().get(1);
    }

    private boolean into(Cell portal) {
        return goal() instanceof Goal.StandOn on && on.cells().contains(portal) && rules().portals().contains(portal);
    }

    /** Walks in, is taken to x in the other dimension and steps out of the way there. */
    private void through(String dimension, double x) {
        rig.at(bot, 20.5);
        bot.last().done("");
        rig.ticks(40);
        int asked = bot.calls().size();
        rig.taken(bot, dimension, x);
        rig.ticks((int) Journey.LAND_TICKS - 1);
        assertEquals(asked, bot.calls().size(), "set down a moment ago, it takes no order yet");
        rig.ticks(2);
        assertTrue(goal() instanceof Goal.StandOn, "out of the portal first: " + goal());
        assertFalse(rules().portals().contains(((Goal.StandOn) goal()).cells().first()));
        bot.last().done("");
        rig.tick();
    }

    @Test
    void toAPlaceInTheNetherThroughThePortalInSight() {
        Rig.portal(rig.world, 20);
        Rig.portal(rig.nether, 2);
        rig.places.set("bot", Rig.NETHER, "fortress", new Cell(30, 64, 0), "named");
        rig.start("goto", to(Map.of("place", "fortress"))).tick();
        assertTrue(into(NEAR_SILL), () -> "walks into it: " + goal());
        assertEquals("to fortress, through the portal at 20 64 0 to the nether", rig.state().get("detail"));
        through(Rig.NETHER, 2.5);
        assertEquals(Goal.near(new Cell(30, 64, 0), 2), goal());
        rig.at(bot, 29.5);
        bot.last().done("");
        rig.tick();
        assertEquals("DONE", rig.status());
        assertEquals(List.of(new Gate(Rig.OVERWORLD, NEAR_SILL)),
            rig.portals.from(Rig.NETHER, Rig.OVERWORLD).stream().map(PortalBook.Link::to).toList(), "the way back");
    }

    @Test
    void homeThroughThePortalItCameBy() {
        // Nothing of the portal is in sight: 300 blocks off, where nothing is loaded.
        rig.places.set("bot", Rig.OVERWORLD, "home", new Cell(0, 64, 0), "spawn");
        rig.portals.crossed(new Gate(Rig.OVERWORLD, NEAR_SILL), new Gate(Rig.NETHER, new Cell(300, 64, 0)));
        rig.nether.unload(new Cell(300, 64, 0));
        rig.taken(bot, Rig.NETHER, 0.5);
        rig.start("goto", to(Map.of("place", "home"))).tick();
        assertEquals(new Cell(300, 64, 0), ((Goal.Near) goal()).centre(), "to where it remembers one");
        Rig.portal(rig.nether, 300);
        rig.at(bot, 290.5);
        rig.tick();
        assertTrue(into(new Cell(300, 64, 0)), () -> "it is there: " + goal());
    }

    @Test
    void theDimensionAloneIsTheOtherSideOfThePortal() {
        Rig.portal(rig.world, 20);
        Rig.portal(rig.nether, 2);
        rig.start("goto", to(Map.of("dimension", Rig.NETHER))).tick();
        assertTrue(into(NEAR_SILL));
        through(Rig.NETHER, 2.5);
        assertEquals("DONE", rig.status());
        assertEquals("at the nether", rig.state().get("detail"));
    }

    @Test
    void aPositionMayNameItsDimension() {
        Rig.portal(rig.world, 20);
        rig.start("goto", to(Map.of("pos", List.of(30, 64, 0), "dimension", Rig.NETHER))).tick();
        assertTrue(into(NEAR_SILL));
    }

    /** Eight blocks here are one there: the portal whose other side is nearest the goal wins over the nearest one. */
    @Test
    void thePortalThatLeadsClosestToTheGoal() {
        Rig.portal(rig.world, 10);
        Rig.portal(rig.world, -10);
        rig.portals.crossed(new Gate(Rig.OVERWORLD, new Cell(10, 64, 0)), new Gate(Rig.NETHER, new Cell(-300, 64, 0)));
        rig.start("goto", to(Map.of("pos", List.of(0, 64, 0), "dimension", Rig.NETHER))).tick();
        assertTrue(into(new Cell(-10, 64, 0)), () -> String.valueOf(goal()));
    }

    @Test
    void withNoPortalItSaysSo() {
        rig.start("goto", to(Map.of("dimension", Rig.NETHER))).tick();
        assertEquals("FAILED", rig.status());
        assertEquals("no_portal", rig.state().get("reason"));
        assertTrue(bot.calls().isEmpty());
    }

    @Test
    void aPortalThatIsGoneIsForgotten() {
        rig.portals.crossed(new Gate(Rig.OVERWORLD, NEAR_SILL), new Gate(Rig.NETHER, new Cell(2, 64, 0)));
        rig.start("goto", to(Map.of("dimension", Rig.NETHER))).ticks(3);
        assertEquals("no_portal", rig.state().get("reason"));
        assertTrue(rig.portals.from(Rig.OVERWORLD, Rig.NETHER).isEmpty());
    }

    @Test
    void noPortalLeadsToTheEnd() {
        Rig.portal(rig.world, 20);
        rig.start("goto", to(Map.of("dimension", "minecraft:the_end"))).tick();
        assertEquals("no_way_to_dimension", rig.state().get("reason"));
    }

    @Test
    void whoDiesOnTheWayCameThroughNothing() {
        Rig.portal(rig.nether, 20);
        rig.taken(bot, Rig.NETHER, 0.5);
        rig.start("goto", to(Map.of("dimension", Rig.OVERWORLD))).tick();
        rig.taken(bot, Rig.OVERWORLD, 5.5);
        rig.ticks(Journey.LAND_TICKS + 2);
        assertTrue(rig.portals.from(Rig.NETHER, Rig.OVERWORLD).isEmpty());
        assertEquals("DONE", rig.status());
    }

    /** One it has just come through takes nobody until they have been out of it. */
    @Test
    void whatDoesNotTakeItIsLeftAndEnteredOnceMore() {
        Rig.portal(rig.world, 20);
        rig.start("goto", to(Map.of("dimension", Rig.NETHER))).tick();
        rig.at(bot, 20.5);
        bot.last().done("");
        rig.ticks((int) Journey.WAIT_TICKS + 2);
        assertFalse(into(NEAR_SILL), "out of it");
        rig.at(bot, 18.5);
        bot.last().done("");
        rig.ticks((int) Journey.COOL_TICKS + 2);
        assertTrue(into(NEAR_SILL), "and in again");
        rig.at(bot, 20.5);
        bot.last().done("");
        rig.ticks((int) Journey.WAIT_TICKS + 2);
        assertEquals("FAILED", rig.status());
        assertEquals("portal_did_nothing", rig.state().get("reason"));
    }

    @Test
    void aFollowerGoesThroughAfterThePlayer() {
        Rig.portal(rig.world, 20);
        Rig.portal(rig.nether, 2);
        rig.steve(18.5).start("follow", Map.of("player", "steve", "distance", 3)).tick();
        rig.steve(6.5, 64, true, Rig.NETHER).tick();
        assertTrue(into(NEAR_SILL), () -> String.valueOf(goal()));
        through(Rig.NETHER, 2.5);
        rig.steve(30.5, 64, true, Rig.NETHER).ticks(2);
        assertEquals("RUNNING", rig.status());
        assertEquals(true, rig.state().get("seen"));
        assertEquals(new Cell(30, 64, 0), ((Goal.Near) goal()).centre());
    }

    @Test
    void theFollowerLooksForThePortalWhereThePlayerWasLastSeen() {
        Rig.portal(rig.world, 100);
        rig.steve(50.5).start("follow", Map.of("player", "steve", "distance", 3)).tick();
        rig.steve(6.5, 64, true, Rig.NETHER).ticks(2);
        assertEquals(new Cell(50, 64, 0), ((Goal.Near) goal()).centre());
        rig.at(bot, 48.5);
        bot.last().done("");
        rig.ticks(2);
        assertTrue(into(new Cell(100, 64, 0)), () -> String.valueOf(goal()));
    }

    @Test
    void whoCallsFromTheNetherIsGoneToWhereTheyStoodThere() {
        Rig.portal(rig.world, 20);
        Rig.portal(rig.nether, 2);
        rig.steve(30.5, 64, true, Rig.NETHER);
        rig.start("goto", Map.of("target", Map.of("player", "steve"), "radius", 2, "hint", List.of(30, 64, 0))).tick();
        assertTrue(into(NEAR_SILL), () -> String.valueOf(goal()));
        through(Rig.NETHER, 2.5);
        assertEquals(new Cell(30, 64, 0), ((Goal.Near) goal()).centre());
    }

    @Test
    void somebodyOutOfSightOnTheOtherSideIsNotFound() {
        Rig.portal(rig.world, 20);
        Rig.portal(rig.nether, 2);
        rig.steve(18.5).start("goto", to(Map.of("player", "steve"))).tick();
        rig.steve(500.5, 64, true, Rig.NETHER).tick();
        through(Rig.NETHER, 2.5);
        rig.ticks(30);
        assertEquals("FAILED", rig.status());
        assertEquals("not_seen", rig.state().get("reason"));
    }

    @Test
    void theGuardTakesABodyOnItsWayAndItGoesOnAfter() {
        Rig.portal(rig.world, 20);
        rig.start("goto", to(Map.of("dimension", Rig.NETHER))).tick();
        int before = bot.calls().size();
        var guard = Held.by(rig.hub, "defend", "bot");
        rig.ticks(5);
        assertEquals(before, bot.calls().size());
        guard.cancel();
        rig.tick();
        assertTrue(into(NEAR_SILL));
        assertEquals(before + 1, bot.calls().size());
    }
}
