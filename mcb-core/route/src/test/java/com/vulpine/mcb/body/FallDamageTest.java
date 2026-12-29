package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Vanilla 26.3 fall damage, as read from LivingEntity / Block.fallOn / CombatRules bytecode. */
class FallDamageTest {
    private static final FallDamage.Body FULL = FallDamage.Body.HEALTHY;
    private static final String STONE = "minecraft:stone";

    @Test
    void threeBlocksAreFreeAndEachBlockPastThreeCostsOnePoint() {
        assertEquals(0, FallDamage.damage(3, STONE, FULL));
        assertEquals(0, FallDamage.damage(3.9, STONE, FULL));
        assertEquals(1, FallDamage.damage(4, STONE, FULL));
        assertEquals(3, FallDamage.damage(6, STONE, FULL));
        assertEquals(27, FallDamage.damage(30, STONE, FULL));
    }

    @Test
    void floatDriftUnderAWholeBlockStillCountsTheBlock() {
        // Vanilla adds 1e-6 before flooring: a 4-block walk-off summed as 3.9999999 still hurts 1.
        assertEquals(1, FallDamage.damage(3.9999999, STONE, FULL));
    }

    @Test
    void unknownLandingIsAPlainBlock() {
        assertEquals(3, FallDamage.damage(6, null, FULL));
    }

    @Test
    void softLandings() {
        assertEquals(0, FallDamage.damage(30, "minecraft:slime_block", FULL));
        assertEquals(0, FallDamage.damage(30, "minecraft:powder_snow", FULL));
        assertEquals(1, FallDamage.damage(8, "minecraft:hay_block", FULL));      // floor(5 * 0.2)
        assertEquals(5, FallDamage.damage(30, "minecraft:honey_block", FULL));   // floor(27 * 0.2)
        assertEquals(2, FallDamage.damage(10, "minecraft:red_bed", FULL));       // floor(10 * 0.5 - 3)
    }

    @Test
    void aDripstoneTipIsWorseThanStone() {
        // Unknown tip direction: assume the tip points up (D + 2.5, multiplier 2).
        assertEquals(5, FallDamage.damage(3, "minecraft:pointed_dripstone", FULL));
    }

    @Test
    void anIcicleHurtsLikeADripstoneTip() {
        assertEquals(5, FallDamage.damage(3, "minecraft:icicle", FULL));
    }

    private static final String M = "minecraft:";

    private static java.util.Map<String, Integer> piece(String enchantment, int level) {
        return java.util.Map.of(M + enchantment, level);
    }

    @Test
    void featherFallingIsThreePointsALevelAndProtectionOneOnTheWornArmor() {
        // feather_falling.json / protection.json: damage_protection add linear, 3.0 and 1.0 a level; summed over the pieces
        assertEquals(0, FallDamage.protection(java.util.List.of()));
        assertEquals(12, FallDamage.protection(java.util.List.of(piece("feather_falling", 4))));
        assertEquals(4, FallDamage.protection(java.util.List.of(piece("protection", 4))));
        assertEquals(12 + 4 + 4, FallDamage.protection(java.util.List.of(piece("feather_falling", 4), piece("protection", 4),
                piece("protection", 4), java.util.Map.of())));
        // an enchantment that is not for falls adds nothing
        assertEquals(0, FallDamage.protection(java.util.List.of(piece("blast_protection", 4), piece("thorns", 3), piece("fire_protection", 4))));
        assertEquals(3, FallDamage.protection(java.util.List.of(java.util.Map.of(M + "feather_falling", 1, M + "unbreaking", 3))));
    }

    @Test
    void featherFallingFourWithProtectionCutsAFallByTheirSummedPoints() {
        // boots Feather Falling IV (12) + Protection IV helmet and leggings (8) = 20 points: 7 x (1 - 20/25) = 1.4
        var worn = java.util.List.of(piece("feather_falling", 4), piece("protection", 4), piece("protection", 4));
        FallDamage.Body body = FULL.withArmor(worn);
        assertEquals(20, body.protection());
        assertEquals(7f * (1 - 20 / 25f), FallDamage.damage(10, STONE, body), 1e-9);
        // Feather Falling IV alone: 12 points -> 7 x 0.52
        assertEquals(7f * (1 - 12 / 25f), FallDamage.damage(10, STONE, FULL.withArmor(java.util.List.of(piece("feather_falling", 4)))), 1e-9);
        // a full Protection IV set and the boots' Feather Falling IV is 28: capped at 20 -> the same 1.4
        var all = java.util.List.of(piece("feather_falling", 4), piece("protection", 4), piece("protection", 4),
                piece("protection", 4));
        assertEquals(7f * (1 - 20 / 25f), FallDamage.damage(10, STONE, FULL.withArmor(all)), 1e-9);
        assertEquals(0, FallDamage.damage(3, STONE, FULL.withArmor(all)));
    }

    @Test
    void withArmorKeepsTheRestOfTheBodyAndReplacesTheProtection() {
        var base = new FallDamage.Body(14, 2, 5, 1.5, 9, 1, false);
        var worn = base.withArmor(java.util.List.of(piece("feather_falling", 2)));
        assertEquals(new FallDamage.Body(14, 2, 5, 1.5, 6, 1, false), worn);
    }

    @Test
    void aWornPairOfBootsLetsADeeperDropBeTaken() {
        // a 14-block drop is 11 raw: bare, 11 of 20 hp leaves 9 (above the floor of 6); with FF IV + Prot x3 (capped) it is 2.2
        var kit = FULL.withArmor(java.util.List.of(piece("feather_falling", 4), piece("protection", 4), piece("protection", 4)));
        assertTrue(FallDamage.damage(14, STONE, kit) < FallDamage.damage(14, STONE, FULL));
        assertTrue(FallDamage.deepestDrop(kit, false, 40) > FallDamage.deepestDrop(FULL, false, 40));
    }

    @Test
    void bodyModifiers() {
        var boost = new FallDamage.Body(20, 0, 5, 1, 0, 0, false);             // jump boost II
        assertEquals(1, FallDamage.damage(6, STONE, boost));
        var feather = new FallDamage.Body(20, 0, 3, 1, 12, 0, false);          // feather falling IV
        assertEquals(7f * (1 - 12 / 25f), FallDamage.damage(10, STONE, feather), 1e-9);
        var capped = new FallDamage.Body(20, 0, 3, 1, 40, 0, false);           // 20 points at most
        assertEquals(7f * (1 - 20 / 25f), FallDamage.damage(10, STONE, capped), 1e-9);
        var resistance = new FallDamage.Body(20, 0, 3, 1, 0, 1, false);        // resistance I
        assertEquals(7f * 20 / 25f, FallDamage.damage(10, STONE, resistance), 1e-9);
        var immune = new FallDamage.Body(20, 0, 3, 1, 0, 5, false);
        assertEquals(0, FallDamage.damage(10, STONE, immune));
        var slow = new FallDamage.Body(20, 0, 3, 1, 0, 0, true);
        assertEquals(0, FallDamage.damage(40, STONE, slow));
        var light = new FallDamage.Body(20, 0, 3, 0.5, 0, 0, false);
        assertEquals(3, FallDamage.damage(10, STONE, light));                   // floor(7 * 0.5)
    }

    @Test
    void theFloorIsKeptInHand() {
        assertTrue(FallDamage.leaves(FULL, 14));
        assertFalse(FallDamage.leaves(FULL, 14.5));
        var low = FULL.withHealth(7);
        assertTrue(FallDamage.leaves(low, 1));
        assertFalse(FallDamage.leaves(low, 2));
        var absorbing = new FallDamage.Body(7, 4, 3, 1, 0, 0, false);
        assertTrue(FallDamage.leaves(absorbing, 5));
        // A harmless fall is always fine, even below the floor.
        assertTrue(FallDamage.leaves(FULL.withHealth(2), 0));
    }

    @Test
    void deepestDropFollowsHealth() {
        assertEquals(17, FallDamage.deepestDrop(FULL, false, 20));
        assertEquals(4, FallDamage.deepestDrop(FULL.withHealth(7), false, 20));
        assertEquals(3, FallDamage.deepestDrop(FULL.withHealth(3), false, 20));
        assertEquals(3, FallDamage.deepestDrop(FULL, true, 20));
        assertEquals(12, FallDamage.deepestDrop(FULL, false, 12));
        assertEquals(20, FallDamage.deepestDrop(new FallDamage.Body(20, 0, 3, 1, 0, 0, true), false, 20));
    }
}
