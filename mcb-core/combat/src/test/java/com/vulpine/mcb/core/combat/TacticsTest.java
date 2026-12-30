package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.body.WindLift;
import com.vulpine.mcb.core.body.FightOrder.Lift;
import com.vulpine.mcb.core.body.FightOrder.Style;
import com.vulpine.mcb.core.body.FightOrder.Tactic;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Inventory.Stack;
import com.vulpine.mcb.core.combat.Tactics.Plan;
import com.vulpine.mcb.core.world.Armor;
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
        assertNull(Tactics.tactic(M + "phantom", inv("trident"), true).tactic().melee());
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
    void aRavagerIsMetBehindTheShieldAlreadyOnTheArm() {
        // a dressed bot wears its shield in the off hand, so none is left in the bag
        Inventory bag = inv("iron_sword");
        Inventory held = new Inventory(bag.counts(), bag.freeSlots(), bag.uses(), bag.stacks(),
            new Stack(Inventory.OFFHAND_SLOT, M + "shield", 1));
        Plan t = tactic("ravager", held);
        assertFalse(t.avoids());
        assertEquals(Style.MELEE, style(t));
        assertEquals(M + "iron_sword", t.weapon());
        Inventory torch = new Inventory(bag.counts(), bag.freeSlots(), bag.uses(), bag.stacks(),
            new Stack(Inventory.OFFHAND_SLOT, M + "torch", 1));
        assertTrue(tactic("ravager", torch).avoids());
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

    private static final Map<String, Integer> SHARP_V = Map.of(M + "sharpness", 5);

    private static Foe armoredZombie(double points, double toughness) {
        return new Foe(M + "zombie", new Armor(points, toughness, 0));
    }

    @Test
    void aSharpnessFiveSwordOutranksAPlainAxe() {
        // a zombie (20): the plain axe's two crits (13.5) beat the plain sword's three (9)...
        Inventory plain = bag(stack(0, "iron_sword", Map.of()), stack(1, "iron_axe", Map.of()));
        assertEquals(M + "iron_axe", tactic("zombie", plain).weapon());
        // ...but with Sharpness V the sword's crit is 12: two hits, one 12.5-tick cycle against the axe's 22.2
        Inventory sharp = bag(stack(0, "iron_sword", SHARP_V), stack(1, "iron_axe", Map.of()));
        Plan t = tactic("zombie", sharp);
        assertEquals(M + "iron_sword", t.weapon());
        assertEquals(Style.MELEE, style(t));
        assertTrue(t.tactic().crit());
    }

    @Test
    void smiteTakesAZombieInOneHitAndDoesNothingToACreeper() {
        Inventory kit = bag(stack(0, "iron_sword", Map.of(M + "smite", 5)), stack(1, "iron_axe", Map.of()));
        assertEquals(M + "iron_sword", tactic("zombie", kit).weapon());  // 9 + 12.5 = 21.5 >= 20
        assertEquals(M + "iron_axe", tactic("husk", bag(stack(0, "iron_sword", Map.of()), stack(1, "iron_axe", Map.of()))).weapon());
        // not undead: Smite adds nothing, so a creeper (hit and back, fewest plain hits) still takes the axe
        assertEquals(M + "iron_axe", tactic("creeper", kit).weapon());
    }

    @Test
    void baneOfArthropodsKillsASpiderInOneHitButDoesNothingToAZombie() {
        Weapons.Weapon sword = Weapons.of(M + "iron_sword").orElseThrow();
        Map<String, Integer> bane = Map.of(M + "bane_of_arthropods", 5);
        assertEquals(0.0, Tactics.killTicks(sword, bane, Foe.of(M + "spider"), 16), 1e-9);  // 9 + 12.5 >= 16
        assertEquals(12.5, Tactics.killTicks(sword, Map.of(), Foe.of(M + "spider"), 16), 1e-9);  // two crits
        assertEquals(25.0, Tactics.killTicks(sword, bane, Foe.of(M + "zombie"), 20), 1e-9);
    }

    @Test
    void anArmoredTargetFlipsAPlainAxeToAPlainSword() {
        Inventory kit = inv("iron_sword", "iron_axe");
        // unarmored zombie: the axe (two hits of 13.5)
        assertEquals(M + "iron_axe", Tactics.tactic(Foe.of(M + "zombie"), kit, false).weapon());
        // armor 15: the sword's 9 -> 5.22 (four hits, 37.5 ticks) beats the axe's 13.5 -> 9.045 (three hits, 44.4 ticks)
        assertEquals(M + "iron_sword", Tactics.tactic(armoredZombie(15, 0), kit, false).weapon());
        // the guard's default: no armor known
        assertEquals(M + "iron_axe", tactic("zombie", kit).weapon());
    }

    @Test
    void killTicksCountTheEnchantedArmoredHits() {
        Weapons.Weapon sword = Weapons.of(M + "iron_sword").orElseThrow();
        Weapons.Weapon axe = Weapons.of(M + "iron_axe").orElseThrow();
        Foe zombie = Foe.of(M + "zombie");
        assertEquals(25.0, Tactics.killTicks(sword, Map.of(), zombie, 20), 1e-9);
        assertEquals(12.5, Tactics.killTicks(sword, SHARP_V, zombie, 20), 1e-9);
        assertEquals(37.5, Tactics.killTicks(sword, Map.of(), armoredZombie(15, 0), 20), 1e-9);  // four hits of 5.22
        assertEquals(2 * 20 / 0.9, Tactics.killTicks(axe, Map.of(), armoredZombie(15, 0), 20), 1e-9);  // three hits of 9.045
    }

    @Test
    void aChargeBeforeTheSwingNeedsTheSwingToBeTheSlowerKill() {
        Weapons.Weapon spear = Weapons.of(M + "netherite_spear").orElseThrow();  // a 7 charge
        Weapons.Weapon wooden = Weapons.of(M + "wooden_sword").orElseThrow();  // 6 a crit
        Foe none = Foe.of(M + "zombie");
        assertTrue(Tactics.chargeFirst(spear, Map.of(), wooden, Map.of(), none, 19.0));
        // Sharpness V on the wooden sword makes it 9: two hits either way, the charge saves nothing
        assertFalse(Tactics.chargeFirst(spear, Map.of(), wooden, SHARP_V, none, 19.0));
    }

    @Test
    void hitAndBackTakesTheEnchantedSwordWithTheFewestPlainHits() {
        // a creeper (20): the plain sword needs four hits of 6, the axe three; Sharpness V makes the sword's 9 a tie on
        // three and the shorter cooldown wins
        assertEquals(M + "iron_axe", tactic("creeper", bag(stack(0, "iron_sword", Map.of()), stack(1, "iron_axe", Map.of()))).weapon());
        Plan sharp = tactic("creeper", bag(stack(0, "iron_sword", SHARP_V), stack(1, "iron_axe", Map.of())));
        assertEquals(Style.HIT_AND_BACK, style(sharp));
        assertEquals(M + "iron_sword", sharp.weapon());
    }

    @Test
    void aSnipersHandOffIsTheEnchantedSwordWhenItKillsQuickest() {
        Inventory kit = new Inventory(Map.of(M + "bow", 1, M + "arrow", 8, M + "iron_sword", 1, M + "iron_axe", 1), 10, Map.of(),
                List.of(stack(0, "bow", Map.of()), stack(1, "iron_sword", SHARP_V), stack(2, "iron_axe", Map.of())));
        assertEquals(M + "iron_sword", tactic("pillager", kit).tactic().melee());  // 12.5 ticks against the axe's 22.2
    }

    @Test
    void ofTwoStacksOfOneItemTheBetterEnchantedOneCounts() {
        Inventory two = bag(stack(0, "iron_sword", Map.of()), stack(1, "iron_sword", SHARP_V), stack(2, "iron_axe", Map.of()));
        assertEquals(M + "iron_sword", tactic("zombie", two).weapon());
    }

    @Test
    void anOrderedFightAndARangedTacticSeeTheTargetsArmorToo() {
        Inventory kit = inv(64, "iron_sword", "iron_axe", "bow");
        assertEquals(M + "iron_sword", Tactics.orderedTactic(armoredZombie(15, 0), inv("iron_sword", "iron_axe"), false, false).weapon());
        // the bow's hand-off is the sword here as well: a skeleton (20) with armor 15 falls sooner to four sword hits
        Plan ranged = Tactics.rangedTactic(new Foe(M + "skeleton", new Armor(15, 0, 0)), kit, false).orElseThrow();
        assertEquals(Style.SNIPE, style(ranged));
        assertEquals(M + "iron_sword", ranged.tactic().melee());
    }

    @Test
    void theStringOverloadsAreTheUnarmoredFoe() {
        Inventory kit = inv("iron_sword", "iron_axe");
        assertEquals(Tactics.tactic(Foe.of(M + "zombie"), kit, false), Tactics.tactic(M + "zombie", kit, false));
        assertEquals(Tactics.orderedTactic(Foe.of(M + "warden"), kit, false, false), Tactics.orderedTactic(M + "warden", kit, false, false));
        assertEquals(Tactics.rangedTactic(Foe.of(M + "skeleton"), inv(8, "bow"), false), Tactics.rangedTactic(M + "skeleton", inv(8, "bow"), false));
        assertEquals(Tactics.forcedTactic(M + "iron_axe", Foe.of(M + "zombie"), kit, false), Tactics.forcedTactic(M + "iron_axe", M + "zombie", kit, false));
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
    void aLungeSpearOpensOnAPlayerAndHandsOverToTheSword() {
        Map<String, Integer> lunge = Map.of(M + "lunge", 3);
        // a player keeps its distance: the push that closes the gap is worth the swap
        assertEquals(plan("diamond_spear", Style.LANCE, true, true, 0, 0, "iron_sword"), tactic("player", lancer(lunge)));
        // without the enchantment the jab pushes nowhere, and the sword is the quicker kill
        assertEquals(plan("iron_sword", Style.MELEE, true, true, 0, 0, null), tactic("player", lancer(Map.of())));
    }

    @Test
    void aLungeSpearOpensOnAMobOnlyWhenItCostsNoSwing() {
        Map<String, Integer> lunge = Map.of(M + "lunge", 3);
        var spear = Weapons.of(M + "diamond_spear").orElseThrow();
        var sword = Weapons.of(M + "iron_sword").orElseThrow();  // 9 a crit
        Foe husk = Foe.of(M + "husk");
        double jab = Weapons.plainHit(spear, lunge, husk), swing = Weapons.hit(sword, Map.of(), husk);
        assertTrue(Tactics.lungeFirst(spear, lunge, sword, Map.of(), husk, 2 * swing + jab));
        assertFalse(Tactics.lungeFirst(spear, lunge, sword, Map.of(), husk, 2 * swing));
        assertFalse(Tactics.lungeFirst(spear, Map.of(), sword, Map.of(), husk, 2 * swing + jab));
    }

    @Test
    void aFoeOneSwingWouldKillIsNotLungedAt() {
        var spear = Weapons.of(M + "diamond_spear").orElseThrow();
        var sword = Weapons.of(M + "iron_sword").orElseThrow();
        assertFalse(Tactics.lungeFirst(spear, Map.of(M + "lunge", 3), sword, Map.of(), Foe.of(PLAYER), 2.0));
    }

    private static Inventory lancer(Map<String, Integer> enchantments) {
        return new Inventory(Map.of(M + "diamond_spear", 1, M + "iron_sword", 1), 10, Map.of(),
                List.of(stack(0, "diamond_spear", enchantments)));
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
    void fliersAreShot() {
        for (String kind : List.of("phantom", "blaze", "ghast")) assertEquals(Style.SNIPE, style(tactic(kind, inv(8, "bow"))));
        assertTrue(tactic("phantom", inv("diamond_sword")).avoids());
        // it comes down to a body that stands under it
        assertEquals(Style.MELEE, style(tactic("blaze", inv("diamond_sword"))));
    }

    @Test
    void aGhastIsShotFromAsFarAsTheFightReachesOrKilledWithItsOwnFireball() {
        assertEquals(Weapons.SKY_KEEP[1], tactic("ghast", inv(8, "bow")).tactic().keepMax());
        for (Inventory bag : List.of(inv("diamond_sword"), inv())) {
            Plan t = tactic("ghast", bag);
            assertEquals(Style.DEFLECT, style(t));
            assertEquals(Weapons.SKY_KEEP[1], t.tactic().keepMax());
        }
        assertEquals(M + "diamond_sword", tactic("ghast", inv("diamond_sword")).weapon());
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


    // --- the mace as an opener on a wind-charge launch (COMBAT_ABILITIES §3.2, decided Dec 18) ---------------------------

    private static final Point AT = new Point(0.5, 64, 0.5);

    /** A body with room to rise {@code peak} blocks on a wind charge, a target beside it, no teammate near. */
    /** How high a wind charge lifts a jumping body, as measured on play (knowledge/measured/wind_lift-26.4.1.json). */
    private static final double WIND_PEAK = WindLift.vanilla().peak(Lift.WIND);

    private static Scene lifted(double peak) {
        return liftedWith(peak, FallDamage.Body.HEALTHY, List.of());
    }

    private static Scene.Launch high(double peak) {
        return new Scene.Launch(Lift.WIND, peak);
    }

    /** Room for both launches: 12 blocks with a jump, 6 from standing. */
    private static final List<Scene.Launch> BOTH = List.of(high(12), new Scene.Launch(Lift.WIND_STAND, 6));

    private static Scene over(List<Scene.Launch> launches, FallDamage.Body body, double targetY) {
        return new Scene(launches, body, FallDamage.HEALTH_FLOOR, AT, new Point(AT.x(), targetY, AT.z()), List.of());
    }

    private static Scene liftedWith(double peak, FallDamage.Body body, List<Point> teammates) {
        return new Scene(List.of(high(peak)), body, FallDamage.HEALTH_FLOOR, AT, AT, teammates);
    }

    private static Plan smashOf(String target, Inventory inventory, Scene scene) {
        return Tactics.tactic(Foe.of(M + target), inventory, false, scene);
    }

    @Test
    void aMaceAndASwordOnFlatGroundWithNoRoomTakeTheSword() {
        Inventory kit = inv("mace", "iron_sword", "wind_charge");
        assertEquals(M + "iron_sword", smashOf("zombie", kit, Scene.NONE).weapon());
        assertEquals(Style.MELEE, style(smashOf("zombie", kit, Scene.NONE)));
        assertEquals(M + "iron_sword", tactic("zombie", kit).weapon());  // the guard's default has no scene either
        Scene capped = new Scene(List.of(), FallDamage.Body.HEALTHY, FallDamage.HEALTH_FLOOR, AT, AT, List.of());
        assertEquals(M + "iron_sword", smashOf("zombie", kit, capped).weapon());  // a ceiling over the body
    }

    @Test
    void aMaceAloneOnTheFlatIsAClubThatCrits() {
        Plan t = smashOf("zombie", inv("mace"), Scene.NONE);
        assertEquals(M + "mace", t.weapon());
        assertEquals(Style.MELEE, style(t));
        assertTrue(t.tactic().crit());
        assertNull(t.tactic().lift());
    }

    @Test
    void aMaceAndAChargeOnFlatGroundAreAWindSmash() {
        Plan t = smashOf("zombie", inv("mace", "wind_charge"), lifted(7));
        assertEquals(Style.SMASH, style(t));
        assertEquals(M + "mace", t.weapon());
        assertEquals(Lift.WIND, t.tactic().lift());
        assertFalse(t.tactic().crit());
        assertEquals(M + "mace", t.tactic().melee(), "the mace is all it holds");
    }

    @Test
    void noChargeIsNoSmashWhateverTheRoom() {
        Plan t = smashOf("zombie", inv("mace"), lifted(7));
        assertEquals(Style.MELEE, style(t));
        assertEquals(M + "mace", t.weapon());
        assertEquals(Style.MELEE, style(smashOf("zombie", inv("mace", "iron_sword"), lifted(7))));
    }

    /** A scene whose only launch is a dive or Riptide of {@code peak} blocks, the water bucket the scene vouched for. */
    private static Scene cushioned(Lift lift, double peak, FallDamage.Body body) {
        return over(List.of(new Scene.Launch(lift, peak)), body, 64);
    }

    @Test
    void aDiveOrARiptideNeedsNoChargeJustTheMace() {
        for (Lift lift : List.of(Lift.DIVE, Lift.RIPTIDE)) {
            Plan t = smashOf("ravager", inv("mace", "shield"), cushioned(lift, 30, FallDamage.Body.HEALTHY));
            assertEquals(Style.SMASH, style(t), lift.name());
            assertEquals(lift, t.tactic().lift());
            assertEquals(M + "mace", t.weapon());
        }
    }

    @Test
    void aRiptideRisesWhereTheBodyStandsSoItNeedsTheTargetUnderIt() {
        var near = new Scene(List.of(new Scene.Launch(Lift.RIPTIDE, 30)), FallDamage.Body.HEALTHY, FallDamage.HEALTH_FLOOR, AT,
                new Point(AT.x() + Weapons.RIPTIDE_GAP - 0.5, AT.y(), AT.z()), List.of());
        var far = new Scene(List.of(new Scene.Launch(Lift.RIPTIDE, 30)), FallDamage.Body.HEALTHY, FallDamage.HEALTH_FLOOR, AT,
                new Point(AT.x() + Weapons.RIPTIDE_GAP + 8, AT.y(), AT.z()), List.of());
        assertEquals(Style.SMASH, style(smashOf("ravager", inv("mace", "shield"), near)));
        assertNotSmash(smashOf("ravager", inv("mace", "shield"), far));
        // a dive steers to the target, whatever the gap
        var dive = new Scene(List.of(new Scene.Launch(Lift.DIVE, 30)), FallDamage.Body.HEALTHY, FallDamage.HEALTH_FLOOR, AT,
                new Point(AT.x() + 40, AT.y(), AT.z()), List.of());
        assertEquals(Style.SMASH, style(smashOf("ravager", inv("mace", "shield"), dive)));
    }

    @Test
    void aWindLaunchStillNeedsItsCharge() {
        assertNotSmash(smashOf("ravager", inv("mace", "shield"), over(List.of(new Scene.Launch(Lift.WIND, 7)), FallDamage.Body.HEALTHY, 64)));
    }

    /** A ravager is not met with a mace alone, so a plan that is no smash may be no tactic at all. */
    private static void assertNotSmash(Plan plan) {
        assertTrue(plan.tactic() == null || plan.tactic().style() != Style.SMASH, "no smash: " + plan);
    }

    @Test
    void theBucketCushionsAMissSoAFrailBodyMayStillDiveButNotWindLift() {
        FallDamage.Body frail = FallDamage.Body.HEALTHY.withHealth(7);
        // the target 24 blocks below: a miss would fall that far
        assertEquals(Style.SMASH, style(smashOf("ravager", inv("mace", "shield"), over(List.of(new Scene.Launch(Lift.DIVE, 30)), frail, 40))));
        assertNotSmash(smashOf("ravager", inv("mace", "shield", "wind_charge"), over(List.of(new Scene.Launch(Lift.WIND, 30)), frail, 40)));
    }

    @Test
    void theBodyNeverWalksToALedgeOrBuildsAPillar() {
        assertEquals(List.of(Lift.WIND, Lift.WIND_STAND, Lift.DIVE, Lift.RIPTIDE), List.of(Lift.values()));
        for (var component : Tactic.class.getRecordComponents()) assertNotEquals("perch", component.getName());
        assertNull(Tactic.MELEE.lift());
    }

    @Test
    void theQuickestSwordOrAxeFinishesWhatTheBlowLeaves() {
        // a ravager (100 health) outlives the one blow; a stone sword's hits then finish it sooner than the mace's
        Plan t = smashOf("ravager", inv("mace", "shield", "stone_sword", "wind_charge"), lifted(WIND_PEAK));
        assertEquals(Style.SMASH, style(t));
        assertEquals(M + "mace", t.weapon());
        assertEquals(M + "stone_sword", t.tactic().melee());
    }

    /** The blow leaves a ravager more than half its health, and the body beside it. */
    @Test
    void aRavagerThatOutlivesTheSmashIsNotSmashedWithoutAShield() {
        assertNotSmash(smashOf("ravager", inv("mace", "stone_sword", "wind_charge"), lifted(WIND_PEAK)));
        assertEquals(Style.SNIPE, style(smashOf("ravager", inv(64, "mace", "bow", "stone_sword", "wind_charge"), lifted(WIND_PEAK))));
        assertEquals(Style.SMASH, style(smashOf("vindicator", inv("mace", "stone_sword", "wind_charge"), lifted(WIND_PEAK))), "one it meets in the open");
    }

    @Test
    void aWindBurstMaceIsWorthItsNextBlowsToo() {
        // a ravager (100 health): a low launch's one blow and a Sharpness V netherite sword's hits are slower than the sword alone, and a
        // ravager is not met with a sword alone; a mace that throws the body up again strikes on, and wins
        Map<String, Integer> dense = Map.of(M + "density", 5), burst = Map.of(M + "wind_burst", 3, M + "density", 5);
        assertNull(smashOf("ravager", maceKit(dense, "netherite_sword"), lifted(5)).tactic(), "no shield: left alone");
        assertEquals(Style.SMASH, style(smashOf("ravager", maceKit(burst, "netherite_sword"), lifted(5))));
        assertEquals(Style.MELEE, style(smashOf("zombie", maceKit(burst, "diamond_sword"), lifted(7))), "a fight too short for it stays one");
    }

    private static Inventory maceKit(Map<String, Integer> enchantments, String sword) {
        return bag(stack(0, "mace", enchantments), stack(1, sword, Map.of(M + "sharpness", 5)), stack(2, "wind_charge", Map.of()));
    }

    @Test
    void anOpenerThatDoesNotBeatTheGroundKillIsNotTaken() {
        // a diamond sword's two crits kill a zombie in 12.5 ticks: the lift alone takes longer
        Plan t = smashOf("zombie", inv("mace", "diamond_sword", "wind_charge"), lifted(7));
        assertEquals(Style.MELEE, style(t));
        assertEquals(M + "diamond_sword", t.weapon());
    }

    @Test
    void theGroundKillPaysForTheStepsAndTheJumpBeforeItsFirstHit() {
        // measured on play: 7 ticks from the launch's range to the first crit, so a stone sword's four hits on a
        // vindicator take 7 + 37.5, and the high launch's one blow 6 + 34
        Inventory kit = inv("mace", "stone_sword", "wind_charge");
        assertEquals(Style.SMASH, style(smashOf("vindicator", kit, lifted(WIND_PEAK))));
        // three hits of an iron sword take 7 + 25
        assertEquals(Style.MELEE, style(smashOf("vindicator", inv("mace", "iron_sword", "wind_charge"), lifted(WIND_PEAK))));
    }

    @Test
    void aLaunchTooLowForASmashIsNoSmash() {
        // fallDistance must exceed 1.5 where the blow lands: the peak less the strike slack
        Inventory kit = inv("mace", "wind_charge");
        assertEquals(Style.MELEE, style(smashOf("zombie", kit, lifted(1))));
        assertEquals(Style.MELEE, style(smashOf("zombie", kit, lifted(4))));  // 4 - 2.5 = 1.5
        assertEquals(Style.SMASH, style(smashOf("zombie", kit, lifted(5))));
    }

    @Test
    void aHurtBodyStillSmashesOnTheLevelBecauseAMissThereCostsNothing() {
        Inventory kit = inv("mace", "stone_sword", "wind_charge");
        FallDamage.Body hurt = FallDamage.Body.HEALTHY.withHealth(7);
        assertEquals(Style.SMASH, style(smashOf("vindicator", kit, over(List.of(high(WIND_PEAK)), hurt, 64))));
        assertEquals(Style.SMASH, style(smashOf("vindicator", kit, over(List.of(high(WIND_PEAK)), hurt, 65))));  // the target a block up
    }

    @Test
    void aSmashWhoseMissWouldDropTheBodyBelowTheFloorIsNotTaken() {
        // the target stands 8 blocks down: past the launch point the fall counts, 5 points of it
        Inventory kit = inv("mace", "stone_sword", "wind_charge");
        FallDamage.Body hurt = FallDamage.Body.HEALTHY.withHealth(10);
        assertEquals(Style.MELEE, style(smashOf("vindicator", kit, over(List.of(high(8)), hurt, 56))));
        assertEquals(Style.SMASH, style(smashOf("vindicator", kit, over(List.of(high(8)), FallDamage.Body.HEALTHY, 56))));
        // feather falling takes the points back
        FallDamage.Body padded = new FallDamage.Body(10, 0, FallDamage.SAFE_FALL, 1, 12, 0, false);
        assertEquals(Style.SMASH, style(smashOf("vindicator", kit, over(List.of(high(8)), padded, 56))));
    }

    @Test
    void theLaunchThatEndsTheFightSoonestIsTaken() {
        Inventory kit = inv("mace", "stone_sword", "wind_charge");
        // a spider (16): the low launch's blow is enough, and it is down again sooner
        Inventory mace = inv("mace", "wind_charge");
        assertEquals(Lift.WIND_STAND, smashOf("spider", mace, over(BOTH, FallDamage.Body.HEALTHY, 64)).tactic().lift());
        // a zombie (20) outlives that, struck at its head and not at its feet (17.8 dealt on play); the high launch's blow ends it
        assertEquals(Lift.WIND, smashOf("zombie", mace, over(BOTH, FallDamage.Body.HEALTHY, 64)).tactic().lift());
        // and so a vindicator (24)
        assertEquals(Lift.WIND, smashOf("vindicator", kit, over(BOTH, FallDamage.Body.HEALTHY, 64)).tactic().lift());
    }

    @Test
    void underALowCeilingTheStandingLaunchIsTheOneThereIsRoomFor() {
        // in the open a vindicator is taken from the high launch; the low one's blow leaves 5 of its 24 for the mace to finish
        Plan t = smashOf("vindicator", inv("mace", "wind_charge"), over(BOTH.subList(1, 2), FallDamage.Body.HEALTHY, 64));
        assertEquals(Style.SMASH, style(t));
        assertEquals(Lift.WIND_STAND, t.tactic().lift());
    }

    @Test
    void aTargetAlmostAsHighAsTheLaunchLeavesNoFallToSmashWith() {
        Inventory kit = inv("mace", "wind_charge");
        assertEquals(Style.MELEE, style(smashOf("zombie", kit, over(List.of(high(6)), FallDamage.Body.HEALTHY, 68))));  // 6 - 4 - 2.5
        assertEquals(Style.SMASH, style(smashOf("zombie", kit, over(List.of(high(6)), FallDamage.Body.HEALTHY, 65))));
    }

    @Test
    void aTeammateWithinTheSmashSplashOfTheTargetStopsTheSmash() {
        Inventory kit = inv("mace", "wind_charge");
        assertEquals(Style.MELEE, style(Tactics.tactic(Foe.of(M + "zombie"), kit, false,
                liftedWith(7, FallDamage.Body.HEALTHY, List.of(new Point(3.9, 64, 0.5))))));  // 3.4 away
        assertEquals(Style.SMASH, style(Tactics.tactic(Foe.of(M + "zombie"), kit, false,
                liftedWith(7, FallDamage.Body.HEALTHY, List.of(new Point(4.2, 64, 0.5))))));  // 3.7 away
    }

    @Test
    void anArmoredPlayerIsSmashedWhenTheSwordIsHopelessAgainstTheArmor() {
        Foe diamond = new Foe(PLAYER, new Armor(20, 8, 0));
        Stack charges = new Stack(2, M + "wind_charge", 4);
        Inventory breach = bag(stack(0, "mace", Map.of(M + "breach", 4)), stack(1, "netherite_sword", Map.of()), charges);
        Inventory plain = bag(stack(0, "mace", Map.of()), stack(1, "netherite_sword", Map.of()), charges);
        Scene scene = lifted(WIND_PEAK);
        Plan smash = Tactics.tactic(diamond, breach, false, scene);
        assertEquals(Style.SMASH, style(smash));  // all 21 through: a 20-health player in one blow
        assertEquals(M + "netherite_sword", smash.tactic().melee());
        assertEquals(M + "mace", smash.weapon());
        // a plain mace's blow is cut by the armor, but the netherite sword's swings are cut as much: the opener still beats them
        Plan plainSmash = Tactics.tactic(diamond, plain, false, scene);
        assertEquals(Style.SMASH, style(plainSmash));
        assertEquals(M + "netherite_sword", plainSmash.tactic().melee());
        // and with no charge to rise on, the armored player is swung at
        Inventory grounded = bag(stack(0, "mace", Map.of()), stack(1, "netherite_sword", Map.of()));
        assertNotEquals(Style.SMASH, style(Tactics.tactic(diamond, grounded, false, scene)));
    }

    @Test
    void aPlayerTargetIsSmashedAsAMobIs() {
        assertEquals(Style.SMASH, style(smashOf("player", inv("mace", "wind_charge"), lifted(7))));
    }

    @Test
    void mobsThatKeepTheirDistanceOrBlowUpAreNeverSmashed() {
        Scene scene = lifted(7);
        for (String type : List.of("skeleton", "stray", "pillager", "creeper", "ghast", "blaze")) {
            Plan t = Tactics.tactic(Foe.of(M + type), inv(16, "mace", "bow", "iron_sword", "wind_charge"), false, scene);
            assertTrue(t.avoids() || style(t) != Style.SMASH, type);
        }
        // a skeleton met with only a mace is clubbed, not dropped on
        assertNotEquals(Style.SMASH, style(smashOf("skeleton", inv("mace", "wind_charge"), scene)));
    }

    @Test
    void aRavagerAndAVindicatorAreSmashedBeforeAnythingElse() {
        Scene scene = lifted(WIND_PEAK);
        // fall 9.6: 6 + 12 + 10 + 1.6 = 29.6: a vindicator (24) in one blow, sooner than a stone sword's crits
        assertEquals(Style.SMASH, style(smashOf("vindicator", inv("mace", "stone_sword", "wind_charge"), scene)));
        // an iron sword's two crit intervals kill it sooner than the lift and the fall take
        assertEquals(Style.MELEE, style(smashOf("vindicator", inv("mace", "iron_sword", "wind_charge"), scene)));
        // a ravager (100): the smash opens, even with a shield and a bow in the bag
        Plan ravager = Tactics.tactic(Foe.of(M + "ravager"), inv(16, "mace", "bow", "shield", "stone_sword", "wind_charge"), false, scene);
        assertEquals(Style.SMASH, style(ravager));
    }

    @Test
    void aBowStillShootsAMobTheMaceCouldOnlyClubWithoutALift() {
        Plan t = smashOf("zombie", inv(16, "mace", "bow"), Scene.NONE);
        assertEquals(M + "mace", t.weapon());  // melee first: a zombie closes in
        assertEquals(Style.MELEE, style(t));
    }

    @Test
    void anOrderedFightWithAMaceSmashesAWardenAndAnythingItWouldAvoid() {
        Inventory kit = inv("mace", "wooden_sword", "wind_charge");
        // (Profiles.health knows no warden: the default 20, so the one blow is priced as a kill)
        Plan p = Tactics.orderedTactic(Foe.of(M + "warden"), kit, false, false, lifted(8));
        assertEquals(Style.SMASH, style(p));
        // without a lift it is the ordinary ordered melee
        assertEquals(Style.MELEE, style(Tactics.orderedTactic(Foe.of(M + "warden"), kit, false, false, Scene.NONE)));
        assertEquals(Style.MELEE, style(Tactics.orderedTactic(Foe.of(M + "warden"), kit, false, false)));
    }

    @Test
    void anOrderedMaceIsSmashedWhenItBeatsTheSwingAndOtherwiseSwung() {
        Inventory kit = inv("mace", "iron_sword", "wind_charge");
        Plan smash = Tactics.forcedTactic(M + "mace", Foe.of(M + "vindicator"), kit, false, lifted(8)).orElseThrow();
        assertEquals(Style.SMASH, style(smash));
        assertEquals(M + "iron_sword", smash.tactic().melee());
        Plan club = Tactics.forcedTactic(M + "mace", Foe.of(M + "zombie"), kit, false, Scene.NONE).orElseThrow();
        assertEquals(plan("mace", Style.MELEE, true, true, 0, 0, null), club);
        // another named weapon is not a smash
        assertEquals(Style.MELEE, style(Tactics.forcedTactic(M + "iron_sword", Foe.of(M + "zombie"), kit, false, lifted(8)).orElseThrow()));
    }

    @Test
    void aSceneKnowsWhoStandsInTheSplash() {
        Scene crowded = liftedWith(7, FallDamage.Body.HEALTHY, List.of(new Point(3.0, 64, 0.5)));
        assertTrue(crowded.crowded());
        assertFalse(lifted(7).crowded());
        assertFalse(Scene.NONE.crowded());
        assertTrue(Scene.NONE.launches().isEmpty());
    }

    @Test
    void theSmashStepNeedsAMaceInTheBag() {
        assertEquals(Style.MELEE, style(smashOf("zombie", inv("iron_sword", "wind_charge"), lifted(7))));
        assertEquals(Style.MELEE, style(smashOf("zombie", inv("iron_sword", "iron_axe", "wind_charge"), lifted(7))));
    }
}
