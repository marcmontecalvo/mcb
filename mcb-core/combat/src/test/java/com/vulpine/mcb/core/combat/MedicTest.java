package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.combat.UsePicker.Foe;
import com.vulpine.mcb.core.combat.UsePicker.Kind;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.world.Entity;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The medic: the food and potions of a fight, one use at a time, refusals remembered; time is in ticks. */
class MedicTest {
    private static final String M = "minecraft:";
    private static final ItemFacts FACTS = ItemFacts.of(Map.of(), Map.of(M + "bread", 5, M + "cooked_beef", 8));
    private static final Inventory.Stack HEALING = new Inventory.Stack(3, M + "potion", 1, M + "strong_healing",
            List.of(new Vitals.Effect(M + "instant_health", 1, 1)));
    private static final Inventory.Stack HARMING = new Inventory.Stack(4, M + "splash_potion", 1, M + "strong_harming",
            List.of(new Vitals.Effect(M + "instant_damage", 1, 1)));
    private static final Inventory.Stack BREAD = new Inventory.Stack(1, M + "bread", 8);

    private final ScriptedBody body = new ScriptedBody("bot").pose(new Pose(0, 64, 0, 0, 0, true));
    private final Marks marks = new Marks();
    private final Medic medic = new Medic(body, FACTS, marks);

    private void holding(Vitals vitals, Inventory.Stack... stacks) {
        Map<String, Integer> counts = new java.util.HashMap<>();
        for (Inventory.Stack s : stacks) counts.merge(s.item(), s.count(), Integer::sum);
        body.vitals(vitals).inventory(new Inventory(counts, 20, Map.of(), List.of(stacks)));
    }

    private static Vitals vitals(double health, int food) {
        return new Vitals(health, 20, food, 0);
    }

    private static Foe foe(String uuid, double x, double z) {
        return new Foe(uuid, M + "pillager", new Point(x, 64, z), 0, new Point(0, 0, 0));
    }

    private static Entity player(String uuid, String bodyId, double x) {
        // as the live world reads it: a bot is a player entity with a body id, and not a "player" (a real one)
        return new Entity(uuid, M + "player", x, 64, 0, 0.6, 1.8, bodyId, bodyId == null, true);
    }

    // --- consume ----------------------------------------------------------------------

    @Test
    void aHurtBotDrinksAHealingPotionAndTheCallerHoldsTheAction() {
        holding(vitals(4, 10), HEALING);
        Action started = medic.consume(List.of(), List.of(), 0);
        assertNotNull(started);
        assertEquals(1, body.calls().size());
        assertEquals("drink", body.calls().getFirst().op());
        assertEquals(List.of(M + "strong_healing"), body.calls().getFirst().args());
        assertSame(started, body.last());
        assertEquals(Kind.DRINK, medic.use().kind());
    }

    @Test
    void aUseGivenUpLeavesNoMarkNoRefusalAndNothingPending() {
        holding(vitals(4, 10), HEALING);
        Action started = medic.consume(List.of(), List.of(), 0);
        medic.forget();
        assertNull(medic.use());
        assertThrows(IllegalArgumentException.class, () -> medic.settle(started, 1), "it is no longer the pending use");
        assertTrue(marks.active(1).isEmpty(), "a use given up marks nothing");
        // not refused: the same use is started again at once, with no earlier use to settle
        ((ActionHandle) started).fail("cancelled", "the guard took the body");
        assertNotNull(medic.consume(List.of(), List.of(), 1));
        assertEquals(2, body.calls().size());
    }

    @Test
    void aMealGivenUpIsForgottenToo() {
        body.vitals(vitals(20, 12)).inventory(new Inventory(Map.of(M + "bread", 3, M + "cooked_beef", 2), 20));
        Action meal = medic.recover(0);
        assertNotNull(meal);
        medic.forget();
        assertThrows(IllegalArgumentException.class, () -> medic.settle(meal, 1));
        assertNull(medic.use());
    }

    @Test
    void nothingHeldOrNothingSuitingStartsNothing() {
        holding(vitals(4, 10));
        assertNull(medic.consume(List.of(), List.of(), 0));
        holding(vitals(20, 20), HEALING);
        assertNull(medic.consume(List.of(), List.of(), 0));
        assertTrue(body.calls().isEmpty());
        assertNull(medic.use());
    }

    @Test
    void aBusyBodyStartsNothingNewAndAnUnsettledUseBlocksTheNext() {
        holding(vitals(4, 10), HEALING);
        assertNotNull(medic.consume(List.of(), List.of(), 0));
        assertThrows(IllegalStateException.class, () -> medic.consume(List.of(), List.of(), 1));
    }

    @Test
    void aRefusedUseIsNotRetriedForFiveSecondsAndThenIs() {
        holding(vitals(4, 10), HEALING);
        Action first = medic.consume(List.of(), List.of(), 0);
        ((ActionHandle) first).fail("no_potion", "none held");
        Map<String, Object> step = medic.settle(first, 10);
        assertEquals(false, step.get("ok"));
        assertEquals("no_potion", step.get("reason"));
        assertEquals("heal", step.get("purpose"));

        assertNull(medic.consume(List.of(), List.of(), 10));
        assertNull(medic.consume(List.of(), List.of(), 10 + Medic.USE_RETRY_TICKS - 1));
        assertEquals(1, body.calls().size());

        Action again = medic.consume(List.of(), List.of(), 10 + Medic.USE_RETRY_TICKS);
        assertNotNull(again);
        assertEquals(2, body.calls().size());
    }

    @Test
    void aSucceededThrowRecordsItsMarkSoNoSecondPotionFollowsItInFlight() {
        holding(vitals(20, 20), HARMING);
        List<Foe> foes = List.of(foe("a", 6, 0), foe("b", 6.5, 1));
        Action thrown = medic.consume(foes, List.of(), 0);
        assertNotNull(thrown);
        assertEquals("throwPotion", body.calls().getFirst().op());
        ((ActionHandle) thrown).done("thrown");
        Map<String, Object> step = medic.settle(thrown, 12);
        assertEquals(true, step.get("ok"));
        assertEquals("throw", step.get("action"));
        assertEquals(2, step.get("targets"));
        assertEquals(Set.of(Marks.IN_FLIGHT), marks.active(13).get("a"));

        assertNull(medic.consume(foes, List.of(), 13));
        assertEquals(1, body.calls().size());
        // the splash has landed and its mark ran out
        assertNotNull(medic.consume(foes, List.of(), 12 + Marks.FLIGHT_TICKS));
    }

    @Test
    void aFailedUseLeavesNoMark() {
        holding(vitals(4, 10), HEALING);
        Action drink = medic.consume(List.of(), List.of(), 0);
        ((ActionHandle) drink).fail("cancelled", "");
        medic.settle(drink, 5);
        assertTrue(marks.active(6).isEmpty());
    }

    @Test
    void aSucceededHealMarksTheBotsOwnHealInFlight() {
        holding(vitals(4, 10), HEALING);
        Action drink = medic.consume(List.of(), List.of(), 0);
        ((ActionHandle) drink).done("drunk");
        medic.settle(drink, 32);
        assertEquals(Set.of(Marks.IN_FLIGHT), marks.active(33).get(Marks.SELF));
    }

    @Test
    void settlingSomethingElseIsAMistake() {
        holding(vitals(4, 10), HEALING);
        medic.consume(List.of(), List.of(), 0);
        assertThrows(IllegalArgumentException.class, () -> medic.settle(ActionHandle.failed("x", ""), 1));
        assertThrows(IllegalArgumentException.class, () -> medic.settle(body.last(), 1)); // still running
    }

    // --- recover ----------------------------------------------------------------------

    @Test
    void recoverUsesWhatTheMomentCallsForBeforeHunger() {
        holding(vitals(4, 10), HEALING);
        Action started = medic.recover(0);
        assertEquals("drink", body.calls().getFirst().op());
        assertSame(started, body.last());
    }

    @Test
    void recoverEatsAsHungerCallsForWhenNothingElseSuits() {
        // the pack lists food only by count (no slots known), so the picker has nothing; the hunger rule does
        body.vitals(vitals(20, 12)).inventory(new Inventory(Map.of(M + "bread", 3, M + "cooked_beef", 2), 20));
        Action meal = medic.recover(0);
        assertNotNull(meal);
        assertEquals("eat", body.calls().getFirst().op());
        assertEquals(List.of(M + "cooked_beef"), body.calls().getFirst().args());
        assertNull(medic.use());
        ((ActionHandle) meal).done("ate");
        assertNull(medic.settle(meal, 1)); // a meal is no step of the fight
    }

    @Test
    void aMealThatFailedIsNotRetriedAtOnceAndASuccessfulOneClearsIt() {
        body.vitals(vitals(20, 12)).inventory(new Inventory(Map.of(M + "bread", 3), 20));
        Action meal = medic.recover(0);
        ((ActionHandle) meal).fail("interrupted", "");
        assertNull(medic.settle(meal, 5));
        assertNull(medic.recover(6));
        Action again = medic.recover(com.vulpine.mcb.core.consume.Hunger.RETRY_TICKS);
        assertNotNull(again);
        ((ActionHandle) again).done("ate");
        medic.settle(again, 300);
        assertNotNull(medic.recover(301)); // eaten: no waiting out the retry window any more
    }

    @Test
    void recoverDoesNothingForABotThatIsFed() {
        body.vitals(vitals(20, 20)).inventory(new Inventory(Map.of(M + "bread", 3), 20));
        assertNull(medic.recover(0));
        assertTrue(body.calls().isEmpty());
    }

    // --- fight floor ------------------------------------------------------------------

    @Test
    void theFightBreaksOffLowerWhileSomethingHeldHeals() {
        holding(vitals(20, 20), HEALING);
        assertEquals(UsePicker.HEAL_AT, medic.fightFloor(List.of(), 6));
        holding(vitals(20, 20), HARMING, BREAD);
        assertEquals(6, medic.fightFloor(List.of(), 6));
    }

    @Test
    void theFloorStaysUnderTheHealthLeft() {
        holding(vitals(8, 20), HEALING);
        assertEquals(6, medic.fightFloor(List.of(), 4));
    }

    // --- friends ----------------------------------------------------------------------

    @Test
    void friendsAreThePlayersInSightButTheFoeTheEnemiesAndTheBot() {
        List<Entity> seen = List.of(
                player("foe", null, 1), player("enemy", null, 2), player("me", "bot", 3), player("pal", null, 4),
                player("other-bot", "mate", 5),
                new Entity("zombie", M + "zombie", 6, 64, 0, 0.6, 1.8, null, false, false));
        assertEquals(List.of(new Point(4, 64, 0), new Point(5, 64, 0)), Medic.friends(seen, "foe", Set.of("enemy"), "bot"));
    }

    @Test
    void withoutAFoeEveryoneButTheBotCounts() {
        List<Entity> seen = List.of(player("me", "bot", 3), player("pal", null, 4));
        assertEquals(List.of(new Point(4, 64, 0)), Medic.friends(seen, null, Set.of(), "bot"));
    }
}
