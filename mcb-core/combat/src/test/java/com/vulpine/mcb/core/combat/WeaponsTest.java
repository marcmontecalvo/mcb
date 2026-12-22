package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.combat.Weapons.Kind;
import com.vulpine.mcb.core.combat.Weapons.Weapon;
import com.vulpine.mcb.core.world.Armor;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Weapon numbers (COMBAT_MECHANICS_26.3.md) and the per-weapon arithmetic. */
class WeaponsTest {
    private static final String M = "minecraft:";

    private static Weapon weapon(String item) {
        return Weapons.of(M + item).orElseThrow();
    }

    @Test
    void weaponStatsComeFromTheGame() {
        record Row(String item, Kind kind, double damage, double cooldown) {
        }
        for (Row r : List.of(new Row("wooden_sword", Kind.SWORD, 4, 12.5), new Row("netherite_sword", Kind.SWORD, 8, 12.5),
                new Row("stone_axe", Kind.AXE, 9, 25.0), new Row("iron_axe", Kind.AXE, 9, 20 / 0.9),
                new Row("netherite_axe", Kind.AXE, 10, 20.0), new Row("iron_spear", Kind.SPEAR, 3, 19.0),
                new Row("trident", Kind.TRIDENT, 9, 20 / 1.1), new Row("bow", Kind.BOW, 6, 20.0))) {
            Weapon w = weapon(r.item());
            assertEquals(r.kind(), w.kind(), r.item());
            assertEquals(r.damage(), w.damage(), r.item());
            assertEquals(r.cooldown(), w.cooldown(), 1e-9, r.item());
        }
    }

    @Test
    void everyTierTheCombatTrialUsesIsKnown() {
        for (String tier : List.of("wooden", "stone", "copper", "iron", "golden", "diamond", "netherite")) {
            for (String kind : List.of("sword", "axe", "spear")) {
                assertTrue(Weapons.of(M + tier + "_" + kind).isPresent(), tier + "_" + kind);
            }
        }
    }

    @Test
    void unknownItemsAreNotWeapons() {
        assertTrue(Weapons.of(M + "stick").isEmpty());
        assertTrue(Weapons.of(M + "diamond_pickaxe").isEmpty());
    }

    @Test
    void onlySwingWeaponsCrit() {
        assertTrue(weapon("iron_sword").crits());
        assertTrue(weapon("iron_axe").crits());
        assertTrue(weapon("trident").crits());
        assertFalse(weapon("iron_spear").crits());
        assertFalse(weapon("bow").crits());
    }

    @Test
    void aSpearChargeIsModelledBySpeedNotItsJab() {
        // 1 + floor(5.6 b/s sprint x the tier's multiplier) once a pass; the jab's 3 is the item's attack damage
        Weapon iron = weapon("iron_spear");
        assertEquals(3, iron.damage());
        assertEquals(6, iron.hit());
        assertEquals(Weapons.CHARGE_CYCLE, iron.cycle());
        assertEquals(7, weapon("netherite_spear").hit());
        assertEquals(4, weapon("wooden_spear").hit());
    }

    @Test
    void aSwingCritsAndWaitsForItsJump() {
        assertEquals(13.5, weapon("iron_axe").hit(), 1e-9);
        assertEquals(9.0, weapon("iron_sword").hit(), 1e-9);
        assertEquals(12.5, weapon("iron_sword").cycle(), 1e-9);  // the cooldown, not the 12-tick jump
        assertEquals(20 / 0.9, weapon("iron_axe").cycle(), 1e-9);
        assertEquals(6.0, weapon("bow").hit(), 1e-9);  // a bow does not crit
        assertEquals(20.0, weapon("bow").cycle(), 1e-9);
    }

    @Test
    void anAxeWearsTwoUsesAHitAndTheRestOne() {
        assertEquals(2, weapon("iron_axe").wear());
        assertEquals(1, weapon("iron_sword").wear());
        assertEquals(1, weapon("iron_spear").wear());
    }

    @Test
    void hitsToKillRoundsUpAndTakesAtLeastOne() {
        assertEquals(3, weapon("iron_sword").hitsToKill(20));  // 9 a crit
        assertEquals(2, weapon("iron_axe").hitsToKill(20));
        assertEquals(1, weapon("iron_axe").hitsToKill(13.5));  // exact: no float spill into a second hit
        assertEquals(1, weapon("iron_axe").hitsToKill(0));
    }

    // --- enchantments and armor (26.3: enchantment/*.json, CombatRules.getDamageAfterAbsorb) ------------------------

    private static final Foe ZOMBIE = Foe.of(M + "zombie");
    private static final Foe CREEPER = Foe.of(M + "creeper");

    private static Map<String, Integer> enchanted(String id, int level) {
        return Map.of(M + id, level);
    }

    private static Foe armored(double points, double toughness, double protection) {
        return new Foe(M + "player", new Armor(points, toughness, protection));
    }

    @Test
    void noEnchantmentAndNoArmorIsTheBareHit() {
        assertEquals(9.0, Weapons.hit(weapon("iron_sword"), Map.of(), ZOMBIE), 1e-9);
        assertEquals(weapon("iron_axe").hit(), Weapons.hit(weapon("iron_axe"), Map.of(), CREEPER), 1e-9);
        assertEquals(6.0, Weapons.hit(weapon("iron_spear"), Map.of(), ZOMBIE), 1e-9);  // a charge
    }

    @Test
    void sharpnessAddsHalfALevelPlusHalfAfterTheCrit() {
        // sharpness.json: add linear base 1.0, +0.5 a level above the first; the crit multiplies the base only
        assertEquals(9 + 1.0, Weapons.hit(weapon("iron_sword"), enchanted("sharpness", 1), ZOMBIE), 1e-9);
        assertEquals(9 + 2.0, Weapons.hit(weapon("iron_sword"), enchanted("sharpness", 3), ZOMBIE), 1e-9);
        assertEquals(9 + 3.0, Weapons.hit(weapon("iron_sword"), enchanted("sharpness", 5), ZOMBIE), 1e-9);
        assertEquals(13.5 + 3.0, Weapons.hit(weapon("iron_axe"), enchanted("sharpness", 5), CREEPER), 1e-9);
        assertEquals(6 + 3.0, Weapons.hit(weapon("iron_spear"), enchanted("sharpness", 5), ZOMBIE), 1e-9);  // stabAttack too
    }

    @Test
    void smiteIsTwoAndAHalfALevelAgainstTheUndeadOnly() {
        assertEquals(9 + 12.5, Weapons.hit(weapon("iron_sword"), enchanted("smite", 5), ZOMBIE), 1e-9);
        assertEquals(9 + 2.5, Weapons.hit(weapon("iron_sword"), enchanted("smite", 1), Foe.of(M + "skeleton")), 1e-9);
        for (String undead : List.of("wither", "phantom", "zombified_piglin", "zoglin", "skeleton_horse", "bogged", "parched",
                "camel_husk", "zombie_nautilus", "wither_skeleton", "drowned", "husk", "stray", "zombie_villager", "zombie_horse")) {
            assertEquals(9 + 5.0, Weapons.hit(weapon("iron_sword"), enchanted("smite", 2), Foe.of(M + undead)), 1e-9, undead);
        }
        assertEquals(9.0, Weapons.hit(weapon("iron_sword"), enchanted("smite", 5), CREEPER), 1e-9);
        assertEquals(9.0, Weapons.hit(weapon("iron_sword"), enchanted("smite", 5), Foe.of(M + "spider")), 1e-9);
    }

    @Test
    void baneOfArthropodsIsTwoAndAHalfALevelAgainstTheArthropodsOnly() {
        for (String bug : List.of("spider", "cave_spider", "silverfish", "endermite", "bee")) {
            assertEquals(9 + 7.5, Weapons.hit(weapon("iron_sword"), enchanted("bane_of_arthropods", 3), Foe.of(M + bug)), 1e-9, bug);
        }
        assertEquals(9.0, Weapons.hit(weapon("iron_sword"), enchanted("bane_of_arthropods", 5), ZOMBIE), 1e-9);
    }

    @Test
    void theDamageEnchantmentsOnlyCountOnAMeleeWeapon() {
        // a bow's arrow does not take Sharpness: the 6 of a full draw
        assertEquals(6.0, Weapons.hit(weapon("bow"), enchanted("sharpness", 5), ZOMBIE), 1e-9);
    }

    @Test
    void armorTakesFourPercentAPointAndMoreWhenTheBlowIsSmall() {
        // armor 10, toughness 0, damage 9: g = clamp(10 - 9/2, 10/5, 20) = 5.5 -> 9 x (1 - 5.5/25) = 7.02
        assertEquals(7.02, Weapons.hit(weapon("iron_sword"), Map.of(), armored(10, 0, 0)), 1e-9);
        // a diamond set (20 armor, 8 toughness): g = 20 - 9/4 = 17.75 -> 9 x 0.29 = 2.61
        assertEquals(2.61, Weapons.hit(weapon("iron_sword"), Map.of(), armored(20, 8, 0)), 1e-9);
        // a small blow: 2 on armor 20, toughness 0: g = 20 - 2/2 = 19 -> 2 x 0.24
        assertEquals(0.48, Weapons.reduceByArmor(2, new Armor(20, 0, 0), 0), 1e-9);
    }

    @Test
    void armorNeverBlocksMoreThanEightyPercentOrLessThanAFifth() {
        // a huge blow: g floors at armor / 5 = 2 -> 8% off
        assertEquals(92.0, Weapons.reduceByArmor(100, new Armor(10, 0, 0), 0), 1e-9);
        // armor past 20 counts as 20: 80% off however much
        assertEquals(2.0, Weapons.reduceByArmor(10, new Armor(30, 0, 0), 0), 1e-9);
    }

    @Test
    void sharpnessIsAddedBeforeArmorSoItIsReducedToo() {
        // 12 (sharp V crit) on armor 10: g = clamp(10 - 12/2 = 4, 2, 20) = 4 -> 12 x 0.84 = 10.08
        assertEquals(10.08, Weapons.hit(weapon("iron_sword"), enchanted("sharpness", 5), armored(10, 0, 0)), 1e-9);
    }

    @Test
    void breachTakesFifteenPointsOfTheBlockedShareAPerLevel() {
        // CombatRules: modifyArmorEffectiveness adds -0.15 a level to the armor fraction g/25, clamped to 0..1
        Armor diamond = new Armor(20, 8, 0);  // fraction 17.75/25 = 0.71 on a 9 blow
        assertEquals(9 * (1 - 0.56), Weapons.reduceByArmor(9, diamond, 1), 1e-9);
        assertEquals(9 * (1 - 0.41), Weapons.reduceByArmor(9, diamond, 2), 1e-9);
        assertEquals(9.0, Weapons.reduceByArmor(9, new Armor(10, 0, 0), 4), 1e-9);  // 0.22 - 0.6 -> clamped to nothing
    }

    @Test
    void breachCountsOnAMaceOnly() {
        // the mace (slice 2 gives it its own numbers): a 9 blow on a diamond set, Breach II
        Weapon mace = new Weapon(M + "mace", Kind.SWORD, 6, 12.5);
        assertEquals(9 * (1 - 0.41), Weapons.hit(mace, enchanted("breach", 2), armored(20, 8, 0)), 1e-9);
        assertEquals(9 * (1 - 0.71), Weapons.hit(mace, Map.of(), armored(20, 8, 0)), 1e-9);
        // a sword carrying it (a /give) is not a mace: the armor blocks as before
        assertEquals(9 * (1 - 0.71), Weapons.hit(weapon("iron_sword"), enchanted("breach", 2), armored(20, 8, 0)), 1e-9);
    }

    @Test
    void breachDoesNothingToAnUnarmoredTarget() {
        Weapon mace = new Weapon(M + "mace", Kind.SWORD, 6, 12.5);
        assertEquals(9.0, Weapons.hit(mace, enchanted("breach", 4), ZOMBIE), 1e-9);
    }

    @Test
    void aPlainHitIsTheUncrittedBlowWithTheSameEnchantsAndArmor() {
        // 6 + Sharpness V 3 = 9 on a zombie; on armor 10: g = clamp(10 - 4.5, 2, 20) = 5.5 -> x 0.78
        assertEquals(9.0, Weapons.plainHit(weapon("iron_sword"), enchanted("sharpness", 5), ZOMBIE), 1e-9);
        assertEquals(9 * 0.78, Weapons.plainHit(weapon("iron_sword"), enchanted("sharpness", 5), armored(10, 0, 0)), 1e-9);
        assertEquals(3, Weapons.plainHitsToKill(weapon("iron_sword"), enchanted("sharpness", 5), ZOMBIE, 20));
        assertEquals(4, Weapons.plainHitsToKill(weapon("iron_sword"), Map.of(), ZOMBIE, 20));
    }

    @Test
    void fireAspectBurnsOneAHitSecondAndSkipsArmorAndTheFireproof() {
        // a burn is 1 a second for 4 s a level; one sword hit (12.5 ticks) earns the 0.625 s between blows
        Weapon sword = weapon("iron_sword");
        double plain = Weapons.plainHit(sword, Map.of(), ZOMBIE);
        assertEquals(plain + 12.5 / 20, Weapons.plainHit(sword, enchanted("fire_aspect", 2), ZOMBIE), 1e-9);
        // the burn is not softened by armor
        double armoredPlain = Weapons.plainHit(sword, Map.of(), armored(10, 0, 0));
        assertEquals(armoredPlain + 12.5 / 20, Weapons.plainHit(sword, enchanted("fire_aspect", 1), armored(10, 0, 0)), 1e-9);
        // fireproof mobs take nothing extra
        Foe blaze = Foe.of(M + "blaze");
        assertEquals(Weapons.plainHit(sword, Map.of(), blaze), Weapons.plainHit(sword, enchanted("fire_aspect", 2), blaze), 1e-9);
        // a slow axe is capped by the burn the level gives: 4 s at I
        Weapon axe = weapon("stone_axe");
        assertEquals(Weapons.plainHit(axe, Map.of(), ZOMBIE) + 25.0 / 20, Weapons.plainHit(axe, enchanted("fire_aspect", 1), ZOMBIE), 1e-9);
        assertEquals(0.0, Weapons.fireBonus(0, 12.5, M + "zombie"), 1e-9);
        assertEquals(4.0, Weapons.fireBonus(1, 400, M + "zombie"), 1e-9);
    }

    @Test
    void powerRaisesAnArrowsBaseAndFlameBurnsThroughArmor() {
        Weapon bow = weapon("bow");
        assertEquals(6.0, Weapons.plainHit(bow, Map.of(), ZOMBIE), 1e-9);
        // arrow damage is ceil(speed 3 * (2 + 0.5 a level + 0.5)): Power I 9, Power V 15
        assertEquals(9.0, Weapons.plainHit(bow, enchanted("power", 1), ZOMBIE), 1e-9);
        assertEquals(15.0, Weapons.plainHit(bow, enchanted("power", 5), ZOMBIE), 1e-9);
        // armor softens a Power arrow like any other
        assertEquals(Weapons.reduceByArmor(15.0, armored(10, 0, 0).armor(), 0),
                Weapons.plainHit(bow, enchanted("power", 5), armored(10, 0, 0)), 1e-9);
        // Flame burns 1 a second for 5 s; a bow shot a second apart earns one second of it, unsoftened by armor
        double plain = Weapons.plainHit(bow, Map.of(), armored(10, 0, 0));
        assertEquals(plain + 1.0, Weapons.plainHit(bow, enchanted("flame", 1), armored(10, 0, 0)), 1e-9);
        Foe blaze = Foe.of(M + "blaze");
        assertEquals(Weapons.plainHit(bow, Map.of(), blaze), Weapons.plainHit(bow, enchanted("flame", 1), blaze), 1e-9);
        // Sharpness does nothing for an arrow
        assertEquals(6.0, Weapons.plainHit(bow, enchanted("sharpness", 5), ZOMBIE), 1e-9);
    }

    @Test
    void impalingHitsTheWaterBornHarder() {
        Weapon trident = weapon("trident");
        Foe guardian = Foe.of(M + "guardian");
        assertEquals(Weapons.plainHit(trident, Map.of(), guardian) + 2.5 * 3,
                Weapons.plainHit(trident, enchanted("impaling", 3), guardian), 1e-9);
        assertEquals(Weapons.plainHit(trident, Map.of(), ZOMBIE), Weapons.plainHit(trident, enchanted("impaling", 3), ZOMBIE), 1e-9);
    }

    @Test
    void aHitThatDoesNothingNeverKills() {
        Weapon nothing = new Weapon(M + "stick", Kind.SWORD, 0, 12.5);
        assertEquals(Integer.MAX_VALUE, Weapons.hitsToKill(nothing, Map.of(), ZOMBIE, 20));
    }

    @Test
    void enchantmentProtectionComesOffAfterTheArmorCappedAtTwentyPoints() {
        // armor 10 -> 7.02; four Protection IV pieces = 16 points: x (1 - 16/25) = 2.5272
        assertEquals(7.02 * 0.36, Weapons.hit(weapon("iron_sword"), Map.of(), armored(10, 0, 16)), 1e-9);
        assertEquals(9 * 0.2, Weapons.hit(weapon("iron_sword"), Map.of(), armored(0, 0, 40)), 1e-9);  // 20 at most
    }

    @Test
    void hitsToKillCountsTheEnchantedArmoredHit() {
        // plain: 9 a hit, 3 hits for a zombie's 20; Sharpness V: 12, two
        assertEquals(3, Weapons.hitsToKill(weapon("iron_sword"), Map.of(), ZOMBIE, 20));
        assertEquals(2, Weapons.hitsToKill(weapon("iron_sword"), enchanted("sharpness", 5), ZOMBIE, 20));
        // armor 15: g = clamp(15 - 4.5, 3, 20) = 10.5 -> 9 x 0.58 = 5.22: four hits
        assertEquals(4, Weapons.hitsToKill(weapon("iron_sword"), Map.of(), armored(15, 0, 0), 20));
        assertEquals(1, Weapons.hitsToKill(weapon("iron_sword"), Map.of(), ZOMBIE, 0));
    }

    @Test
    void densityIsHalfAPointPerFallenBlockPerLevel() {
        // density.json: add linear base 0.5, +0.5 a level above the first, per fallen block (the smash itself is slice 2)
        assertEquals(0.0, Weapons.densityBonus(0, 10), 1e-9);
        assertEquals(5.0, Weapons.densityBonus(1, 10), 1e-9);
        assertEquals(25.0, Weapons.densityBonus(5, 10), 1e-9);
        assertEquals(0.0, Weapons.densityBonus(5, 0), 1e-9);
    }

    @Test
    void noArmorIsNoReduction() {
        assertEquals(9.0, Weapons.reduceByArmor(9, Armor.NONE, 0), 1e-9);
        assertTrue(Armor.NONE.none());
        assertFalse(new Armor(1, 0, 0).none());
        assertFalse(new Armor(0, 0, 2).none());
    }

    // --- the mace and its smash (MaceItem.getAttackDamageBonus, canSmashAttack; COMBAT_ABILITIES §1) ------------------

    @Test
    void theMaceIsASixDamageCritClubWithAThirtyThreeTickCooldown() {
        Weapon mace = weapon("mace");
        assertEquals(Kind.MACE, mace.kind());
        assertEquals(6.0, mace.damage());
        assertEquals(20 / 0.6, mace.cooldown(), 1e-9);
        assertTrue(mace.crits());
        assertEquals(9.0, mace.hit(), 1e-9);  // a crit of the base 6, as on the flat
        assertTrue(Weapons.MELEE_KINDS.contains(Kind.MACE));
        assertEquals(1, mace.wear());
    }

    @Test
    void windBurstThrowsTheAttackerUpByItsLevel() {
        // wind_burst.json: knockback multiplier 1.2, 1.75, 2.2, then 1.5 + 0.35 a level, straight up from its own feet
        assertEquals(0, Weapons.bounce(Map.of()), 1e-9);
        // the body moves by its speed first and only then loses 0.08 and 2% of it
        assertEquals(8.19, Weapons.bounce(enchanted("wind_burst", 1)), 0.01);
        assertEquals(15.89, Weapons.bounce(enchanted("wind_burst", 2)), 0.01);
        assertEquals(23.57, Weapons.bounce(enchanted("wind_burst", 3)), 0.01);
        assertTrue(Weapons.bounce(enchanted("wind_burst", 4)) > Weapons.bounce(enchanted("wind_burst", 3)));
    }

    @Test
    void theSmashBonusIsFourADropToThreeThenTwoThenOne() {
        // fall d <= 3: 4d; 3 < d <= 8: 12 + 2(d - 3); d > 8: 22 + (d - 8)
        assertEquals(8.0, Weapons.smash(2, 0), 1e-9);
        assertEquals(12.0, Weapons.smash(3, 0), 1e-9);
        assertEquals(16.0, Weapons.smash(5, 0), 1e-9);
        assertEquals(22.0, Weapons.smash(8, 0), 1e-9);
        assertEquals(24.0, Weapons.smash(10, 0), 1e-9);
        assertEquals(14.0, Weapons.smash(4, 0), 1e-9);
        assertEquals(12 + 2 * 1.5, Weapons.smash(4.5, 0), 1e-9);
    }

    @Test
    void densityAddsHalfAPointALevelForEveryBlockFallen() {
        assertEquals(8.0 + 5.0, Weapons.smash(2, 5), 1e-9);
        assertEquals(12.0 + 7.5, Weapons.smash(3, 5), 1e-9);
        assertEquals(16.0 + 12.5, Weapons.smash(5, 5), 1e-9);
        assertEquals(22.0 + 20.0, Weapons.smash(8, 5), 1e-9);
        assertEquals(24.0 + 25.0, Weapons.smash(10, 5), 1e-9);
    }

    @Test
    void aFallOfOneAndAHalfBlocksOrLessIsNoSmash() {
        // canSmashAttack: fallDistance > 1.5
        assertEquals(0.0, Weapons.smash(1.5, 0), 1e-9);
        assertEquals(0.0, Weapons.smash(1.25, 5), 1e-9);
        assertEquals(0.0, Weapons.smash(0, 0), 1e-9);
        assertTrue(Weapons.smash(1.6, 0) > 0);
    }

    @Test
    void aSmashHitIsTheMacesBaseWithNoCritPlusTheFallsBonus() {
        Weapon mace = weapon("mace");
        // "one smash from 5 blocks does 6 + 16 = 22"
        assertEquals(22.0, Weapons.smashHit(mace, Map.of(), ZOMBIE, 5), 1e-9);
        assertEquals(6.0, Weapons.smashHit(mace, Map.of(), ZOMBIE, 1.0), 1e-9);  // no fall to speak of: the plain base
        assertEquals(6.0 + 16 + 12.5, Weapons.smashHit(mace, enchanted("density", 5), ZOMBIE, 5), 1e-9);
    }

    @Test
    void aSmashSoonAfterTheMaceIsDrawnLosesPartOfItsBaseAndNoneOfTheFallsBonus() {
        // the swap back from the wind charge starts the mace's swing afresh: s = (12 + 0.5) / 33.3 = 0.375 of it is back,
        // the base counts 0.2 + 0.8 s^2 = 0.3125 of its 6, the fall's 16 counts whole
        Weapon mace = weapon("mace");
        assertEquals(6 * 0.3125 + 16, Weapons.smashHit(mace, Map.of(), ZOMBIE, 5, 12), 1e-6);
        assertEquals(22.0, Weapons.smashHit(mace, Map.of(), ZOMBIE, 5, 33), 1e-9);  // the whole swing back
        // Smite is scaled by the strength itself: 2.5 a level x 0.375
        assertEquals(6 * 0.3125 + 16 + 5 * 0.375, Weapons.smashHit(mace, enchanted("smite", 2), ZOMBIE, 5, 12), 1e-6);
    }

    @Test
    void breachKeepsAnArmoredPlayerFromBlockingAShare() {
        Weapon mace = weapon("mace");
        Foe diamond = armored(20, 8, 0);
        // 22 on armor 20 / toughness 8: g = clamp(20 - 22/4, 4, 20) = 14.5 -> 22 x (1 - 0.58) = 9.24
        assertEquals(9.24, Weapons.smashHit(mace, Map.of(), diamond, 5), 1e-9);
        // Breach IV takes 0.6 off the 0.58 blocked: all 22 gets through
        assertEquals(22.0, Weapons.smashHit(mace, enchanted("breach", 4), diamond, 5), 1e-9);
        assertEquals(22.0 * (1 - (0.58 - 0.30)), Weapons.smashHit(mace, enchanted("breach", 2), diamond, 5), 1e-9);
    }

    @Test
    void aFallTakesAboutTenTicksFromFourBlocksAndMoreFromHigher() {
        // v = (v + 0.08) x 0.98 a tick, the fall summed: 4 blocks take 10 ticks, 8 take 15, 20 take 24
        assertEquals(10, Weapons.fallTicks(4));
        assertEquals(15, Weapons.fallTicks(8));
        assertEquals(24, Weapons.fallTicks(20));
        assertEquals(0, Weapons.fallTicks(0));
    }

    @Test
    void aRiseTakesALittleLessTimeThanTheFallBack() {
        // measured on the play server, launch to landing: 24 ticks for a 6.07 rise, 35 for a 12.09 one
        assertEquals(12, Weapons.riseTicks(6.07));
        assertEquals(17, Weapons.riseTicks(12.09));
        assertEquals(24, Weapons.riseTicks(6.07) + Weapons.fallTicks(6.07), 1);
        assertEquals(35, Weapons.riseTicks(12.09) + Weapons.fallTicks(12.09), 1);
        assertEquals(0, Weapons.riseTicks(0));
    }

    @Test
    void theMaceRanksLastOnTheFlat() {
        List<String> ranked = Weapons.MELEE_RANKED;
        assertEquals(M + "mace", ranked.getLast());
        assertTrue(ranked.indexOf(M + "wooden_spear") < ranked.indexOf(M + "mace"));
    }

    @Test
    void meleeWeaponsRankBestFirst() {
        List<String> ranked = Weapons.MELEE_RANKED;
        assertEquals(M + "netherite_sword", ranked.getFirst());
        // by damage per second with crits: netherite axe 15/20 ticks beats a wood sword 6/12.5
        assertTrue(ranked.indexOf(M + "netherite_axe") < ranked.indexOf(M + "wooden_sword"));
        assertTrue(ranked.indexOf(M + "iron_sword") < ranked.indexOf(M + "iron_axe"));
        assertTrue(ranked.indexOf(M + "wooden_axe") < ranked.indexOf(M + "netherite_spear"));
        assertFalse(ranked.contains(M + "bow"));
        assertTrue(ranked.contains(M + "trident"));
    }
}
