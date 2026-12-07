package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.combat.Weapons.Kind;
import com.vulpine.mcb.core.combat.Weapons.Weapon;
import java.util.List;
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
