package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.FightOrder.Style;
import com.vulpine.mcb.core.body.FightOrder.Tactic;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Inventory.Stack;
import com.vulpine.mcb.core.combat.Tactics.Plan;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Which tactic and weapon for which target. */
class TacticsTest {
    private static final String M = "minecraft:";
    private static final String PLAYER = M + "player";
    private static final Inventory ARENA_KIT = inv(64, "iron_sword", "iron_axe", "iron_spear", "bow", "trident", "shield");

    private static Inventory inv(int arrows, String... items) {
        Map<String, Integer> counts = new HashMap<>();
        for (String item : items) counts.put(M + item, 1);
        if (arrows > 0) counts.put(M + "arrow", arrows);
        return new Inventory(counts, 10);
    }

    private static Inventory inv(String... items) {
        return inv(0, items);
    }

    private static Inventory worn(Inventory base, String item, Integer... uses) {
        return new Inventory(base.counts(), base.freeSlots(), Map.of(M + item, List.of(uses)));
    }

    private static Plan tactic(String target, Inventory inventory) {
        return Tactics.tactic(M + target, inventory, false);
    }

    private static Style style(Plan plan) {
        return plan.tactic().style();
    }

    private static Plan plan(String weapon, Style style, boolean crit, boolean sweep, double keepMin, double keepMax, String melee) {
        return new Plan(weapon == null ? null : M + weapon, new Tactic(style, crit, sweep, keepMin, keepMax, melee == null ? null : M + melee, false));
    }

    // --- profiles in play -----------------------------------------------------------

    @Test
    void bossesAndWardensAreAvoidedWhateverIsHeld() {
        for (String boss : List.of("warden", "ender_dragon", "wither")) {
            assertTrue(tactic(boss, inv(64, "netherite_sword", "bow")).avoids(), boss);
        }
    }

    @Test
    void aRavagerIsShotFromRangeAndNeverMetInMeleeWithoutAShield() {
        Plan t = tactic("ravager", inv(64, "iron_sword", "bow"));
        assertEquals(Style.SNIPE, style(t));
        assertEquals(M + "bow", t.weapon());
        assertEquals(M + "iron_sword", t.tactic().melee());
        assertTrue(tactic("ravager", inv("netherite_sword")).avoids());
    }

    @Test
    void anEvokerIsShotFirstSinceItRunsFromMelee() {
        Plan t = tactic("evoker", inv(64, "iron_sword", "iron_axe", "bow"));
        assertEquals(Style.SNIPE, style(t));
        assertEquals(M + "bow", t.weapon());
        assertEquals(M + "iron_axe", t.tactic().melee());
        assertEquals(Style.MELEE, style(tactic("evoker", inv("iron_sword"))));
    }

    @Test
    void aLoyalTridentIsThrownWhereTheBowWouldShootAndThereIsNoBow() {
        Inventory kit = inv("iron_sword", "trident");
        Plan t = Tactics.tactic(M + "skeleton", kit, true);
        assertEquals(Style.THROW, style(t));
        assertEquals(M + "trident", t.weapon());
        assertEquals(M + "iron_sword", t.tactic().melee());
        assertEquals(Weapons.SNIPE_KEEP[0], t.tactic().keepMin());
        assertEquals(Weapons.SNIPE_KEEP[1], t.tactic().keepMax());
        // without Loyalty it would not come back: swung as before
        assertEquals(Style.MELEE, style(tactic("skeleton", kit)));
        // the bow first while there are arrows
        Plan archer = Tactics.tactic(M + "skeleton", inv(64, "trident", "bow"), true);
        assertEquals(Style.SNIPE, style(archer));
        assertEquals(M + "trident", archer.tactic().melee());
        // alone, nothing to meet it with up close
        assertNull(Tactics.tactic(M + "blaze", inv("trident"), true).tactic().melee());
    }

    /** A bag of stacks as the body's inventory rows report them: slot by slot, with what each is enchanted with. */
    private static Inventory bag(Stack... stacks) {
        Map<String, Integer> counts = new HashMap<>();
        for (Stack s : stacks) counts.merge(s.item(), s.count(), Integer::sum);
        return new Inventory(counts, 10, Map.of(), List.of(stacks));
    }

    private static Stack stack(int slot, String item, Map<String, Integer> enchantments) {
        return new Stack(slot, M + item, 1, null, List.of(), enchantments);
    }

    @Test
    void aTridentIsLoyalWhenACarriedOneHasLoyalty() {
        Stack plain = stack(0, "trident", Map.of());
        Stack loyal = stack(1, "trident", Map.of(M + "loyalty", 3));
        Stack sword = stack(2, "iron_sword", Map.of(M + "loyalty", 1));
        assertTrue(Tactics.loyal(bag(plain, loyal)));
        assertFalse(Tactics.loyal(bag(plain, sword)), "Loyalty on a sword is no Loyalty trident");
        assertFalse(Tactics.loyal(bag(stack(0, "trident", Map.of(M + "unbreaking", 3)))), "another enchantment is not Loyalty");
        assertFalse(Tactics.loyal(bag(stack(0, "trident", Map.of(M + "loyalty", 0)))), "level 0 is none");
        assertFalse(Tactics.loyal(bag()));
        assertFalse(Tactics.loyal(inv("trident")), "an inventory that reports no slots has no Loyalty to read");
    }

    /** Port of {@code test_a_loyal_trident_in_the_inventory_is_thrown_at_a_skeleton} (FIX_PARITY_MATRIX A9). */
    @Test
    void aLoyalTridentInTheInventoryIsThrownAtASkeleton() {
        Inventory kit = bag(stack(0, "iron_sword", Map.of()), stack(1, "trident", Map.of(M + "loyalty", 3)));
        Plan t = Tactics.tactic(M + "skeleton", kit, Tactics.loyal(kit));
        assertEquals(Style.THROW, style(t));
        assertEquals(M + "trident", t.weapon());
        assertEquals(M + "iron_sword", t.tactic().melee(), "the sword meets what closes in while the trident flies home");

        Inventory plain = bag(stack(0, "iron_sword", Map.of()), stack(1, "trident", Map.of()));
        assertNotEquals(Style.THROW, style(Tactics.tactic(M + "skeleton", plain, Tactics.loyal(plain))),
            "a trident that would not come back is not thrown");
    }

    @Test
    void aCreeperTakesTheThrowOrChargeThenTheSwing() {
        String creeper = M + "creeper";
        Inventory kit = inv("iron_sword", "trident");
        assertEquals(Style.THROW, style(Tactics.tactic(creeper, kit, true)));
        assertEquals(Style.LANCE, style(Tactics.tactic(creeper, inv("iron_spear", "trident"), true)));
        assertEquals(Style.HIT_AND_BACK, style(Tactics.tactic(creeper, kit, false)));
    }

    @Test
    void aRavagerIsMetBehindAShieldWhenTheBotCarriesOne() {
        Plan t = tactic("ravager", inv(64, "iron_sword", "iron_axe", "bow", "shield"));
        assertEquals(Style.MELEE, style(t));
        assertEquals(M + "iron_axe", t.weapon());
        Plan noBow = tactic("ravager", inv("iron_sword", "shield"));
        assertEquals(Style.MELEE, style(noBow));
        assertEquals(M + "iron_sword", noBow.weapon());
        // a shield and nothing to swing: the bow as before, and with nothing, run
        assertEquals(Style.SNIPE, style(tactic("ravager", inv(64, "shield", "bow"))));
        assertTrue(tactic("ravager", inv("shield")).avoids());
    }

    @Test
    void raidersThatShootAreShotBack() {
        for (String kind : List.of("pillager", "illusioner")) {
            Plan t = tactic(kind, inv(64, "iron_sword", "bow"));
            assertEquals(Style.SNIPE, style(t));
            assertEquals(M + "bow", t.weapon());
        }
    }

    // --- tactic and weapon choice ---------------------------------------------------

    @Test
    void meleeTakesTheWeaponThatKillsThisMobSoonest() {
        // The first crit lands on arrival, so a kill takes (hits - 1) cycles: a zombie (20) falls to the
        // axe's two crits in one 22.2-tick cycle, the sword's three need two 12.5-tick ones.
        Plan t = tactic("zombie", inv("iron_axe", "iron_sword"));
        assertEquals(Style.MELEE, style(t));
        assertEquals(M + "iron_axe", t.weapon());
        assertTrue(t.tactic().crit());
        assertEquals(20 / 0.9, Tactics.killTicks(Weapons.of(M + "iron_axe").orElseThrow(), 20), 1e-9);
        assertEquals(25.0, Tactics.killTicks(Weapons.of(M + "iron_sword").orElseThrow(), 20), 1e-9);
        // a vex (14): two sword crits (18) in one cycle; the axe's two (27) take longer
        assertEquals(M + "iron_sword", tactic("vex", inv("iron_axe", "iron_sword")).weapon());
        // a tie goes to the higher damage per second (the next mob comes sooner)
        assertEquals(M + "iron_sword", tactic("silverfish", inv("iron_axe", "iron_sword")).weapon());
    }

    @Test
    void hitAndBackTakesTheWeaponWithTheFewestHits() {
        Plan t = tactic("creeper", inv("iron_axe", "iron_sword"));
        assertEquals(Style.HIT_AND_BACK, style(t));
        assertEquals(M + "iron_axe", t.weapon());  // 3 hits, not 4
    }

    @Test
    void aSnipersHandOffIsTheQuickestSwingWeapon() {
        Plan t = tactic("pillager", inv(8, "bow", "iron_sword", "iron_axe"));
        assertEquals(Style.SNIPE, style(t));
        assertEquals(M + "iron_axe", t.tactic().melee());  // two crits, not three
        // a spear is the hand-off only with no swing weapon
        assertEquals(M + "iron_spear", tactic("pillager", inv(8, "bow", "iron_spear")).tactic().melee());
    }

    @Test
    void aLoneSpearCharges() {
        Plan t = tactic("zombie", inv("iron_spear"));
        assertEquals(Style.LANCE, style(t));
        assertEquals(M + "iron_spear", t.weapon());
        assertNull(t.tactic().melee());
        assertEquals(Tactic.LANCE, t.tactic());  // no crit, sweep on
    }

    @Test
    void aSwingWeaponCarriedWithASpearFightsAlone() {
        Plan t = tactic("skeleton", inv("iron_spear", "iron_axe", "iron_sword"));
        assertEquals(Style.MELEE, style(t));
        assertEquals(M + "iron_axe", t.weapon());
        assertNull(t.tactic().melee());
        // a netherite charge (7) saves one swing on a zombie (20): a tie with the wooden sword alone
        assertEquals(plan("wooden_sword", Style.MELEE, true, true, 0, 0, null), tactic("zombie", inv("netherite_spear", "wooden_sword")));
        var netherite = Weapons.of(M + "netherite_spear").orElseThrow();
        var wooden = Weapons.of(M + "wooden_sword").orElseThrow();
        assertFalse(Tactics.chargeFirst(netherite, wooden, 20.0));
        // the rule itself: a charge that saves two swings opens the fight
        var big = new Weapons.Weapon(M + "x_spear", Weapons.Kind.SPEAR, 3, 19, 2.2);  // 1 + floor(12.3)
        assertTrue(Tactics.chargeFirst(big, wooden, 20.0));
    }

    @Test
    void archersAreShotBackWithABowAndArrows() {
        Plan t = tactic("skeleton", inv(16, "bow", "iron_sword"));
        assertEquals(plan("bow", Style.SNIPE, false, true, 8.0, 15.0, "iron_sword"), t);
        // no arrows: the bow is useless, close in with the sword
        Plan close = tactic("skeleton", inv("bow", "iron_sword"));
        assertEquals(Style.MELEE, style(close));
        assertEquals(M + "iron_sword", close.weapon());
    }

    @Test
    void aCreeperIsShotElseChargedElseHitAndLeftElseAvoided() {
        assertEquals(Style.SNIPE, style(tactic("creeper", inv(5, "bow", "iron_spear"))));
        Plan t = tactic("creeper", inv("iron_spear", "stone_sword"));
        // never handed to the sword: the mod outruns it after each charge hit
        assertEquals(Style.LANCE, style(t));
        assertEquals(M + "iron_spear", t.weapon());
        assertNull(t.tactic().melee());
        assertEquals(t, tactic("creeper", inv("iron_spear")));
        Plan hit = tactic("creeper", inv("stone_sword"));
        assertEquals(Style.HIT_AND_BACK, style(hit));
        assertEquals(M + "stone_sword", hit.weapon());
        assertFalse(hit.tactic().crit());  // the sprint hit's knockback is the point
        assertTrue(tactic("creeper", inv()).avoids());
    }

    @Test
    void fliersAndGhastsNeedABow() {
        for (String kind : List.of("phantom", "blaze", "ghast")) {
            assertEquals(Style.SNIPE, style(tactic(kind, inv(8, "bow"))));
            assertTrue(tactic(kind, inv("diamond_sword")).avoids());
        }
    }

    @Test
    void aBowAloneShootsAMeleeMobRatherThanRunning() {
        Plan t = tactic("zombie", inv(16, "bow"));
        assertEquals(Style.SNIPE, style(t));
        assertEquals(M + "bow", t.weapon());
        assertNull(t.tactic().melee());
        for (String kind : List.of("spider", "witch", "vindicator", "slime")) {
            assertEquals(Style.SNIPE, style(tactic(kind, inv(16, "bow"))), kind);
        }
        // a melee weapon held: melee stays first
        assertEquals(Style.MELEE, style(tactic("zombie", inv(16, "bow", "iron_sword"))));
    }

    @Test
    void arrowsNeverGoAtABreezeOrAnEnderman() {
        for (String kind : List.of("breeze", "enderman")) assertTrue(tactic(kind, inv(16, "bow")).avoids(), kind);
    }

    @Test
    void aBreezeDeflectsArrowsSoItIsFoughtInMelee() {
        Plan t = tactic("breeze", inv(8, "bow", "stone_axe"));
        assertEquals(Style.MELEE, style(t));
        assertEquals(M + "stone_axe", t.weapon());
    }

    @Test
    void anEndermanIsFoughtInMeleeAndNeverStaredAt() {
        Plan t = tactic("enderman", inv("iron_sword"));
        assertEquals(Style.MELEE, style(t));
        assertTrue(t.tactic().noGaze());
        assertFalse(tactic("zombie", inv("iron_sword")).tactic().noGaze());
    }

    // --- hunting -------------------------------------------------------------------

    @Test
    void animalsAreHuntedWithTheBowWhenItHasArrows() {
        // shot, never swung: a pig that wanders in close is still shot (no melee backup)
        Plan t = tactic("cow", inv(8, "iron_sword", "iron_axe", "bow"));
        assertEquals(plan("bow", Style.SNIPE, false, true, 0.0, 8.0, null), t);
    }

    @Test
    void aBowWithoutArrowsIsNeverSwungAtAnAnimal() {
        Plan t = tactic("pig", inv("bow"));
        assertEquals(plan(null, Style.HUNT, true, false, 0, 0, null), t);  // punch it
        assertEquals(t, tactic("pig", inv()));  // bare hands still hunt
    }

    @Test
    void animalsAreHuntedWithTheQuickestKill() {
        // an iron axe crit (13.5) one-shots a cow (10 HP); the sword's (9) does not
        Plan t = tactic("cow", inv("iron_sword", "iron_axe"));
        assertEquals(plan("iron_axe", Style.HUNT, true, false, 0, 0, null), t);
        // both one-shot: the sword wears one use a hit, the axe two
        assertEquals(M + "diamond_sword", tactic("cow", inv("diamond_sword", "iron_axe")).weapon());
        // a chicken (4 HP) dies to any crit: the cheapest wear wins
        assertEquals(M + "wooden_sword", tactic("chicken", inv("wooden_sword", "iron_axe")).weapon());
    }

    @Test
    void aHuntSparesAWeaponTheKillWouldBreak() {
        // the axe has one use left and spends two a hit
        Inventory worn = worn(inv("iron_axe", "iron_sword"), "iron_axe", 1);
        assertEquals(M + "iron_sword", tactic("pig", worn).weapon());
        // a piece with uses left is enough
        Inventory fresh = new Inventory(Map.of(M + "iron_axe", 2, M + "iron_sword", 1), 10, Map.of(M + "iron_axe", List.of(1, 200)));
        assertEquals(M + "iron_axe", tactic("pig", fresh).weapon());
        // nothing that survives the kill: punch it
        assertNull(tactic("pig", worn(inv("iron_sword"), "iron_sword", 1)).weapon());
    }

    @Test
    void aSpearAloneHuntsWithItsCharge() {
        assertEquals(plan("iron_spear", Style.LANCE, false, true, 0, 0, null), tactic("pig", inv("iron_spear")));
        // a sword crit (9) kills a pig in as many hits, and sooner (12.5 ticks, not 20)
        Plan t = tactic("pig", inv("iron_spear", "iron_sword"));
        assertEquals(Style.HUNT, style(t));
        assertEquals(M + "iron_sword", t.weapon());
    }

    @Test
    void aHuntWeaponIsPickedForAGenericAnimal() {
        assertEquals(M + "iron_axe", Tactics.huntWeapon(null, inv("iron_sword", "iron_axe")).orElseThrow().item());
        assertEquals(M + "bow", Tactics.huntWeapon(null, inv(1, "bow", "iron_axe")).orElseThrow().item());
        assertTrue(Tactics.huntWeapon(null, inv("bow")).isEmpty());
    }

    @Test
    void unarmedAgainstAMobHasNoTactic() {
        assertTrue(tactic("zombie", inv()).avoids());
        assertTrue(tactic("skeleton", inv("bow")).avoids());  // no arrows
        assertSame(Tactics.AVOID, tactic("zombie", inv()));
    }

    // --- a commanded attack on a player ---------------------------------------------

    @Test
    void aPlayerIsFoughtLikeATwentyHealthMeleeMob() {
        Plan swung = Tactics.tactic(PLAYER, inv("iron_sword"), false);
        assertEquals(Style.MELEE, style(swung));
        assertEquals(M + "iron_sword", swung.weapon());
        assertTrue(swung.tactic().crit());
        assertEquals(Style.SNIPE, style(Tactics.tactic(PLAYER, inv(8, "bow"), false)));  // a bow alone
        assertSame(Tactics.AVOID, Tactics.tactic(PLAYER, inv(), false));  // bare hands: the caller decides
    }

    @Test
    void aPlayerIsNeverHuntedLikeAnAnimal() {
        assertNotEquals(Style.HUNT, style(Tactics.tactic(PLAYER, inv("iron_sword"), false)));
    }

    @Test
    void aNamedWeaponDecidesTheStyle() {
        Plan sword = Tactics.forcedTactic(M + "iron_sword", M + "zombie", inv("iron_sword"), false).orElseThrow();
        assertEquals(plan("iron_sword", Style.MELEE, true, true, 0, 0, null), sword);
        Plan axe = Tactics.forcedTactic(M + "iron_axe", PLAYER, inv("iron_axe", "iron_sword"), false).orElseThrow();
        assertEquals(Style.MELEE, style(axe));
        assertEquals(M + "iron_axe", axe.weapon());
        Plan spear = Tactics.forcedTactic(M + "iron_spear", M + "zombie", inv("iron_spear"), false).orElseThrow();
        assertEquals(Style.LANCE, style(spear));
        assertEquals(M + "iron_spear", spear.weapon());
        Plan bow = Tactics.forcedTactic(M + "bow", M + "zombie", inv(4, "bow", "iron_sword"), false).orElseThrow();
        assertEquals(plan("bow", Style.SNIPE, false, true, 8.0, 15.0, "iron_sword"), bow);
    }

    @Test
    void aNamedTridentIsThrownOnlyWhenItHasLoyalty() {
        Inventory held = inv("trident", "iron_sword");
        Plan thrown = Tactics.forcedTactic(M + "trident", M + "zombie", held, true).orElseThrow();
        assertEquals(plan("trident", Style.THROW, false, true, 8.0, 15.0, "iron_sword"), thrown);
        Plan swung = Tactics.forcedTactic(M + "trident", M + "zombie", held, false).orElseThrow();
        assertEquals(Style.MELEE, style(swung));
        assertEquals(M + "trident", swung.weapon());
        assertTrue(swung.tactic().crit());
    }

    @Test
    void aNamedBowNeedsArrowsAndANamedItemMustBeHeld() {
        assertTrue(Tactics.forcedTactic(M + "bow", M + "zombie", inv("bow"), false).isEmpty());
        assertTrue(Tactics.forcedTactic(M + "iron_sword", M + "zombie", inv(), false).isEmpty());
        assertTrue(Tactics.forcedTactic(M + "iron_sword", M + "zombie", inv("diamond_sword"), false).isEmpty());
    }

    @Test
    void aNamedNonWeaponIsSwungAsAPlainHit() {
        assertEquals(plan("stick", Style.MELEE, false, false, 0, 0, null),
                Tactics.forcedTactic(M + "stick", M + "zombie", inv("stick"), false).orElseThrow());
    }

    @Test
    void bareHandsAreAFistTactic() {
        assertEquals(new Plan(null, new Tactic(Style.MELEE, false, false, 0, 0, null, false)), Tactics.fists());
    }

    @Test
    void anOrderedFightWithAMobTheGuardAvoidsSwingsTheBestWeaponHeld() {
        Inventory held = inv("iron_sword", "wooden_sword");
        assertTrue(tactic("ravager", held).avoids());
        Plan ordered = Tactics.orderedTactic(M + "ravager", held, false, false);
        assertEquals(Style.MELEE, style(ordered));
        assertEquals(M + "iron_sword", ordered.weapon());
        assertEquals(Tactics.fists(), Tactics.orderedTactic(M + "ravager", inv(), false, false));
        Inventory kit = inv(64, "iron_sword", "bow", "shield");
        assertEquals(tactic("pillager", kit), Tactics.orderedTactic(M + "pillager", kit, false, false));
    }

    // --- a target the bot cannot close on (a kiting player) -------------------------

    @Test
    void aPlayerIsMetInMeleeWhileTheBotCanReachThem() {
        Plan p = Tactics.orderedTactic(PLAYER, ARENA_KIT, true, false);
        assertEquals(Style.MELEE, style(p));
        assertEquals(M + "trident", p.weapon());
    }

    @Test
    void aPlayerTheBotCannotCloseOnIsShotWithTheBow() {
        Plan p = Tactics.orderedTactic(PLAYER, ARENA_KIT, true, true);
        assertEquals(Style.SNIPE, style(p));
        assertEquals(M + "bow", p.weapon());
        assertEquals(8.0, p.tactic().keepMin());
        assertEquals(15.0, p.tactic().keepMax());
        assertEquals(M + "trident", p.tactic().melee());  // what meets one that closes in
    }

    @Test
    void withoutArrowsAKitedBotThrowsItsLoyaltyTrident() {
        Plan p = Tactics.orderedTactic(PLAYER, inv("iron_sword", "trident", "shield"), true, true);
        assertEquals(plan("trident", Style.THROW, false, true, 8.0, 15.0, "iron_sword"), p);
    }

    @Test
    void aTridentWithoutLoyaltyIsNeverThrownSoTheKitedBotSwingsOn() {
        assertEquals(Style.MELEE, style(Tactics.orderedTactic(PLAYER, inv("iron_sword", "trident"), false, true)));
    }

    @Test
    void aKitedBotWithNothingToShootOrThrowSwingsOn() {
        Plan p = Tactics.orderedTactic(PLAYER, inv("iron_sword"), false, true);
        assertEquals(Style.MELEE, style(p));
        assertEquals(M + "iron_sword", p.weapon());
        assertEquals(Tactics.fists(), Tactics.orderedTactic(PLAYER, inv(), false, true));
    }

    @Test
    void kitingNeverMakesTheBotEngageWhatItNeverEngages() {
        Plan p = Tactics.orderedTactic(M + "warden", ARENA_KIT, true, true);
        assertEquals(Style.MELEE, style(p));  // the ordered fallback, not a shot at a warden
        assertTrue(Tactics.rangedTactic(M + "warden", ARENA_KIT, true).isEmpty());
    }
}
