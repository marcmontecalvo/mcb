package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.FightOrder.Style;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.combat.BossPlan.Phase;
import com.vulpine.mcb.core.combat.Tactics.Plan;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The ordered boss fight: which phase a boss is in and what is wielded against it. */
class BossPlanTest {
    private static final String M = "minecraft:";
    private static final Foe WITHER = Foe.of(M + "wither");
    private static final Foe DRAGON = Foe.of(M + "ender_dragon");

    private static Inventory inv(int arrows, String... items) {
        Map<String, Integer> counts = new HashMap<>();
        for (String item : items) counts.put(M + item, 1);
        if (arrows > 0) counts.put(M + "arrow", arrows);
        return new Inventory(counts, 10);
    }

    @Test
    void onlyPlannedBossesHaveAPlan() {
        assertTrue(BossPlan.has(M + "wither"));
        assertTrue(BossPlan.has(M + "ender_dragon"));
        assertFalse(BossPlan.has(M + "warden"));
        assertFalse(BossPlan.has(M + "zombie"));
    }

    @Test
    void witherIsShotUntilHalfHealthThenMet() {
        assertEquals(Phase.RANGED, BossPlan.phase(M + "wither", 1.0));
        assertEquals(Phase.RANGED, BossPlan.phase(M + "wither", 0.51));
        assertEquals(Phase.MELEE, BossPlan.phase(M + "wither", 0.5));
        assertEquals(Phase.MELEE, BossPlan.phase(M + "wither", 0.1));
    }

    @Test
    void witherWithUnknownHealthIsShotFirst() {
        assertEquals(Phase.RANGED, BossPlan.phase(M + "wither", BossPlan.UNKNOWN));
    }

    @Test
    void dragonIsAlwaysRanged() {
        assertEquals(Phase.RANGED, BossPlan.phase(M + "ender_dragon", 0.2));
    }

    @Test
    void witherPhaseOneSnipesWithTheBow() {
        Plan plan = Tactics.bossTactic(WITHER, 0.9, inv(64, "bow", "iron_sword"), false);
        assertFalse(plan.avoids());
        assertEquals(Style.SNIPE, plan.tactic().style());
    }

    @Test
    void witherPhaseTwoSwingsTheSwordEvenWithABow() {
        Plan plan = Tactics.bossTactic(WITHER, 0.4, inv(64, "bow", "iron_sword"), false);
        assertFalse(plan.avoids());
        assertEquals(M + "iron_sword", plan.weapon());
        assertFalse(plan.tactic().style() == Style.SNIPE);
    }

    @Test
    void witherWithNoBowIsMetAtOnce() {
        Plan plan = Tactics.bossTactic(WITHER, 1.0, inv(0, "iron_sword"), false);
        assertEquals(M + "iron_sword", plan.weapon());
    }

    @Test
    void anUnplannedBossIsAvoided() {
        assertTrue(Tactics.bossTactic(Foe.of(M + "warden"), 1.0, inv(64, "bow", "iron_sword"), false).avoids());
    }

    @Test
    void dragonWithABowSnipes() {
        assertEquals(Style.SNIPE, Tactics.bossTactic(DRAGON, 1.0, inv(64, "bow"), false).tactic().style());
    }

    @Test
    void aWitherIsWaitedOutWhileItBuildsAndTheDragonIsNot() {
        assertTrue(BossPlan.holding(M + "wither", 0));
        assertTrue(BossPlan.holding(M + "wither", BossPlan.HOLD_TICKS - 1));
        assertFalse(BossPlan.holding(M + "wither", BossPlan.HOLD_TICKS));
        assertFalse(BossPlan.holding(M + "ender_dragon", 0));
        assertFalse(BossPlan.holding(M + "wither", -1));
    }

    @Test
    void theHoldOutlastsTheBuildAndKeepsClearOfItsBlast() {
        assertTrue(BossPlan.HOLD_TICKS > BossPlan.BUILD_TICKS);
        assertTrue(BossPlan.SAFE_DISTANCE >= 14);
        assertTrue(BossPlan.tooClose(M + "wither", 10));
        assertFalse(BossPlan.tooClose(M + "wither", BossPlan.SAFE_DISTANCE));
        assertFalse(BossPlan.tooClose(M + "ender_dragon", 1));
    }

    @Test
    void theDragonIsSeenAcrossTheWholeIslandAndShotFromWhereTheBodyStands() {
        assertEquals(BossPlan.SIGHT, BossPlan.sight(M + "wither"));
        assertTrue(BossPlan.sight(M + "ender_dragon") >= 150);
        assertTrue(BossPlan.standsGround(M + "ender_dragon"));
        assertFalse(BossPlan.standsGround(M + "wither"));
        assertTrue(BossPlan.inRange(M + "ender_dragon", BossPlan.DRAGON_BOW_RANGE));
        assertFalse(BossPlan.inRange(M + "ender_dragon", BossPlan.DRAGON_BOW_RANGE + 1));
    }

    @Test
    void aPerchedDragonShrugsOffArrowsSoItIsWalkedToAndMetWithTheSword() {
        assertEquals(BossPlan.Phase.MELEE, BossPlan.phase(M + "ender_dragon", 1.0, true));
        assertEquals(BossPlan.Phase.RANGED, BossPlan.phase(M + "ender_dragon", 1.0, false));
        assertEquals(BossPlan.Phase.RANGED, BossPlan.phase(M + "wither", 1.0, true));
        assertFalse(BossPlan.standsGround(M + "ender_dragon", true));
        assertTrue(BossPlan.standsGround(M + "ender_dragon", false));
        Foe dragon = Foe.of(M + "ender_dragon");
        assertEquals(Style.MELEE, Tactics.bossTactic(dragon, 1.0, inv(64, "bow", "iron_sword"), false, true).tactic().style());
        assertEquals(Style.SNIPE, Tactics.bossTactic(dragon, 1.0, inv(64, "bow", "iron_sword"), false, false).tactic().style());
    }

    @Test
    void aCrystalsStandIsInBowRangeWellBackFromThePillarAndOverTheIsland() {
        for (int height : new int[] {76, 85, 94, 103}) {
            for (double[] at : new double[][] {{42, 0}, {-34, 24}, {13, -40}}) {
                double[] stand = BossPlan.crystalStand(at[0], height, at[1], 62);
                double back = Math.hypot(stand[0] - at[0], stand[1] - at[1]);
                assertTrue(Math.hypot(back, height - 62) <= BossPlan.DRAGON_BOW_RANGE - 2, "in range with a step to spare");
                assertTrue(back >= 38, "far enough back for the arrow to clear the pillar's edge: " + back);
                assertTrue(Math.hypot(stand[0], stand[1]) <= 12, "near the island's middle");
            }
        }
    }

    @Test
    void aCrystalOverTheMiddleStillHasAStand() {
        double[] stand = BossPlan.crystalStand(0, 200, 0, 62);
        assertEquals(20, stand[0]);
        assertEquals(0, stand[1]);
    }

    @Test
    void anEndCrystalIsShotFromWhereTheBodyStandsAndIsNoBoss() {
        assertTrue(BossPlan.standsGround(BossPlan.END_CRYSTAL));
        assertFalse(BossPlan.has(BossPlan.END_CRYSTAL));
    }
}
