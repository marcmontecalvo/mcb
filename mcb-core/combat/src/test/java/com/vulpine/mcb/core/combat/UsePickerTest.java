package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.world.Armor;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ThrowAt;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.combat.UsePicker.Foe;
import com.vulpine.mcb.core.combat.UsePicker.Held;
import com.vulpine.mcb.core.combat.UsePicker.Kind;
import com.vulpine.mcb.core.combat.UsePicker.Self;
import com.vulpine.mcb.core.combat.UsePicker.Use;
import com.vulpine.mcb.core.world.Entity;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Food and potions: which one suits the moment. */
class UsePickerTest {
    private static final String M = "minecraft:";
    private static final Map<String, Integer> FOODS = Map.of(M + "cooked_beef", 8, M + "bread", 5, M + "golden_apple", 4);
    private static final Point HERE = new Point(0, 64, 0);
    private static final Point STILL = new Point(0, 0, 0);

    private static Held potion(int slot, String name, String effect, int amplifier, String item, int duration) {
        return new Held(slot, M + item, 1, M + name, List.of(new Vitals.Effect(M + effect, amplifier, duration)), 0);
    }

    private static final Held HEAL = potion(10, "strong_healing", "instant_health", 1, "potion", 1);
    private static final Held SPLASH_HEAL = potion(11, "strong_healing", "instant_health", 1, "splash_potion", 1);
    private static final Held HARM = potion(12, "strong_harming", "instant_damage", 1, "splash_potion", 1);
    private static final Held WEAK = potion(13, "weakness", "weakness", 0, "splash_potion", 1800);
    private static final Held SLOW = potion(14, "slowness", "slowness", 0, "splash_potion", 1800);
    private static final Held POISON = potion(15, "poison", "poison", 0, "splash_potion", 900);
    private static final Held STRENGTH = potion(16, "strength", "strength", 0, "potion", 3600);
    private static final Held SPEED = potion(17, "swiftness", "speed", 0, "potion", 3600);
    private static final Held FIRE = potion(18, "fire_resistance", "fire_resistance", 0, "potion", 3600);
    private static final Held REGEN = potion(19, "regeneration", "regeneration", 0, "potion", 900);
    private static final Held BEEF = new Held(1, M + "cooked_beef", 16, null, List.of(), 8);
    private static final Held BREAD = new Held(4, M + "bread", 3, null, List.of(), 5);
    private static final Held GAPPLE = new Held(2, M + "golden_apple", 2, null, List.of(), 4);

    private static Self body(double health) {
        return body(health, 20, 0, Map.of());
    }

    private static Self body(double health, int food) {
        return body(health, food, 0, Map.of());
    }

    private static Self body(double health, int food, int fireTicks, Map<String, Vitals.Effect> effects) {
        return new Self(health, HERE, food, 0, 0, fireTicks, effects);
    }

    private static Self body(double health, Map<String, Vitals.Effect> effects) {
        return body(health, 20, 0, effects);
    }

    private static Map<String, Vitals.Effect> running(String id, int amplifier, int ticks) {
        return Map.of(M + id, new Vitals.Effect(M + id, amplifier, ticks));
    }

    private static Foe foe(String kind, double x) {
        return foe(kind, x, 0.0, null, STILL);
    }

    private static Foe foe(String kind, double x, double z) {
        return foe(kind, x, z, null, STILL);
    }

    private static Foe foe(String kind, double x, Point v) {
        return foe(kind, x, 0.0, null, v);
    }

    /** A foe standing still unless {@code v} (blocks/s) says otherwise; null: its course is unknown. */
    private static Foe foe(String kind, double x, double z, String uuid, Point v) {
        return new Foe(uuid != null ? uuid : kind + "-" + x + "-" + z, M + kind, new Point(x, 64, z), 0, v);
    }

    private static Use decide(Self b, List<Held> items, List<Foe> foes, Map<String, Set<String>> marks) {
        return UsePicker.decide(b, items, UsePicker.ranged(foes, b.at()), marks, List.of());
    }

    private static Use decide(Self b, List<Held> items, List<Foe> foes) {
        return decide(b, items, foes, Map.of());
    }

    private static Use decide(Self b, List<Held> items) {
        return decide(b, items, List.of(), Map.of());
    }

    private static Point where(Use use) {
        return new Point(use.at().x(), use.at().y(), use.at().z());
    }

    private static double fromBot(Use use) {
        return where(use).dist(HERE);
    }

    // --- reading the inventory ------------------------------------------------------

    private static final ItemFacts FACTS = ItemFacts.of(Map.of(), Map.of(M + "cooked_beef", 8, M + "bread", 5));

    private static Inventory.Stack heal(int slot) {
        return new Inventory.Stack(slot, M + "splash_potion", 2, M + "strong_healing",
                List.of(new Vitals.Effect(M + "instant_health", 1, 1)));
    }

    @Test
    void heldReadsPotionsWithTheirEffectsAndFoodsFromTheBodysSlots() {
        Inventory inventory = new Inventory(Map.of(M + "cooked_beef", 16, M + "stone", 5, M + "splash_potion", 2), 7,
                Map.of(), List.of(new Inventory.Stack(4, M + "stone", 5), new Inventory.Stack(9, M + "cooked_beef", 16),
                        heal(2)));
        List<Held> got = Held.of(inventory, FACTS);
        assertEquals(2, got.size());
        assertEquals(List.of(2, 9), got.stream().map(Held::slot).toList());
        Held heal = got.get(0);
        assertEquals(M + "strong_healing", heal.potion());
        assertEquals(2, heal.count());
        assertEquals(1, heal.effect(M + "instant_health").amplifier());
        Held food = got.get(1);
        assertEquals(M + "cooked_beef", food.item());
        assertEquals(8, food.nutrition());
        assertEquals(16, food.count());
    }

    @Test
    void aPotionWithoutContentsIsNotHeldAsAConsumable() {
        Inventory inventory = new Inventory(Map.of(M + "potion", 1), 10, Map.of(),
                List.of(new Inventory.Stack(3, M + "potion", 1)));
        assertTrue(Held.of(inventory, FACTS).isEmpty());
    }

    @Test
    void goldenApplesAreHeldWhetherOrNotThePackNamesThem() {
        Inventory inventory = new Inventory(Map.of(M + "enchanted_golden_apple", 1), 10, Map.of(),
                List.of(new Inventory.Stack(0, M + "enchanted_golden_apple", 1)));
        List<Held> got = Held.of(inventory, FACTS);
        assertEquals(List.of(M + "enchanted_golden_apple"), got.stream().map(Held::item).toList());
        assertEquals(4, got.get(0).nutrition());
    }

    @Test
    void selfReadsHealthFoodAbsorptionFireAndEffectsFromTheBody() {
        Vitals vitals = new Vitals(12.5, 20, 17, 2.0, List.of(new Vitals.Effect(M + "strength", 0, 300)), 3.0, 80);
        Self b = Self.of(vitals, new Pose(1, 2, 3, 0, 0, true));
        assertEquals(12.5, b.health());
        assertEquals(17, b.food());
        assertEquals(3.0, b.absorption());
        assertEquals(80, b.fireTicks());
        assertEquals(new Point(1, 2, 3), b.at());
        assertTrue(b.active(M + "strength", 200));
        assertFalse(b.active(M + "strength", 400));
        assertFalse(b.active(M + "speed", 0));
        Self never = body(20, running("strength", 0, -1));
        assertTrue(never.active(M + "strength", 100000));
    }

    @Test
    void aBurningBodyFromItsVitalsDrinksFireResistance() {
        Vitals burning = new Vitals(20, 20, 20, 5, List.of(), 0, 60);
        Self b = Self.of(burning, new Pose(0, 64, 0, 0, 0, true));
        Held fireRes = new Held(1, M + "potion", 1, M + "fire_resistance",
                List.of(new Vitals.Effect(M + "fire_resistance", 0, 3600)), 0);
        Use use = UsePicker.decide(b, List.of(fireRes), List.of(), Map.of(), List.of());
        assertNotNull(use);
        assertEquals("fire", use.reason());
    }

    @Test
    void rangedSortsFoesNearestFirstWithTheirDistance() {
        List<Foe> got = UsePicker.ranged(List.of(foe("zombie", 9), foe("husk", 3)), HERE);
        assertEquals(List.of(M + "husk", M + "zombie"), got.stream().map(Foe::type).toList());
        assertEquals(3.0, got.get(0).distance(), 1e-9);
    }

    @Test
    void aFoeReadFromAnEntityCarriesItsPositionAndAVelocityWhenKnown() {
        Entity e = new Entity("v1", M + "vindicator", 5, 64, 0, 0.6, 1.9, null, false, false);
        Foe unknown = Foe.of(e);
        assertEquals(new Point(5, 64, 0), unknown.at());
        assertNull(unknown.velocity());
        Entity running = new Entity("v2", M + "vindicator", 5, 64, 0, 0.6, 1.9, null, false, false, java.util.Set.of(),
                new Entity.Velocity(-4, 0, 0.5));
        assertEquals(new Point(-4, 0, 0.5), Foe.of(running).velocity());
        Foe moving = Foe.of(e, new Point(-4, 0, 0.5));
        assertEquals(new Point(-4, 0, 0.5), moving.velocity());
        assertEquals("v1", moving.uuid());
    }

    // --- healing --------------------------------------------------------------------

    @Test
    void hurtInMeleeSplashesHealingOnItselfItCannotStandAndDrink() {
        Use use = decide(body(8), List.of(HEAL, SPLASH_HEAL, GAPPLE), List.of(foe("vindicator", 2)));
        assertEquals(Kind.THROW, use.kind());
        assertEquals(M + "strong_healing", use.potion());
        assertEquals(ThrowAt.SELF, use.at());
        assertEquals("heal", use.reason());
    }

    @Test
    void aMateGetsAHealingSplashAtItsChestWhileTheBotsOwnAreLeft() {
        Held three = new Held(11, M + "splash_potion", 3, SPLASH_HEAL.potion(), SPLASH_HEAL.effects(), 0);
        Point feet = new Point(4, 64, 0);
        Use use = UsePicker.mateHeal(List.of(three), true, "mate", feet, Map.of());
        assertEquals("support", use.reason());
        assertEquals(com.vulpine.mcb.core.body.ThrowAt.point(4, 65, 0), use.at());
        assertEquals(List.of("mate"), use.targets());
        assertNull(UsePicker.mateHeal(List.of(SPLASH_HEAL), true, "mate", feet, Map.of()), "the last ones are its own");
        assertNull(UsePicker.mateHeal(List.of(three), true, "mate", feet, Map.of("mate", Set.of(Marks.SUPPORTED))));
        assertNull(UsePicker.mateHeal(List.of(three), true, "mate", feet, Map.of("mate", Set.of(Marks.IN_FLIGHT))));
        assertNull(UsePicker.mateHeal(List.of(three), false, "mate", feet, Map.of()), "no regeneration held");
        Held regen = potion(12, "regeneration", "regeneration", 0, "splash_potion", 900);
        Use sore = UsePicker.mateHeal(List.of(regen), false, "mate", feet, Map.of());
        assertEquals(900, sore.duration());
        assertNull(UsePicker.mateHeal(List.of(regen), false, "mate", feet, Map.of("mate", Set.of(sore.effect()))), "still working");
    }

    @Test
    void hurtInMeleeWithoutASplashEatsAGoldenApple() {
        Use use = decide(body(8), List.of(HEAL, GAPPLE), List.of(foe("zombie", 2)));
        assertEquals(Kind.EAT, use.kind());
        assertEquals(M + "golden_apple", use.item());
    }

    private static List<Foe> crowd(double nearest) {
        return java.util.stream.IntStream.range(0, UsePicker.CROWD).mapToObj(i -> foe("vindicator", nearest + i)).toList();
    }

    @Test
    void aGoldenAppleIsEatenBeforeACrowdArrives() {
        Held stack = new Held(2, M + "golden_apple", 16, null, List.of(), 4);
        Use use = decide(body(20), List.of(BEEF, stack), crowd(12));
        assertEquals(M + "golden_apple", use.item());
        assertEquals("buff", use.reason());
        assertNull(decide(body(20), List.of(BEEF, stack), crowd(5))); // on it already
        assertNull(decide(body(20), List.of(BEEF, stack), List.of(foe("vindicator", 12)))); // one is no crowd
        assertNull(decide(body(20), List.of(BEEF, GAPPLE), crowd(12))); // the last few are for healing
        Self shielded = new Self(20, HERE, 20, 5, 4, 0, Map.of());
        assertNull(decide(shielded, List.of(BEEF, stack), crowd(12))); // the last one still works
    }

    @Test
    void withApplesToSpareItHealsSoonerInALull() {
        Held stack = new Held(2, M + "golden_apple", 16, null, List.of(), 4);
        Use use = decide(body(13), List.of(BEEF, stack), List.of(foe("vindicator", 12)));
        assertEquals(M + "golden_apple", use.item());
        assertNull(decide(body(13), List.of(BEEF, stack), List.of(foe("vindicator", 3))));
        assertNull(decide(body(13), List.of(BEEF, GAPPLE), List.of(foe("vindicator", 12))));
        assertNull(decide(body(16), List.of(BEEF, stack), List.of(foe("vindicator", 12))));
    }

    @Test
    void aGoldenAppleIsNotEatenAgainWhileItsRegenerationRuns() {
        Self b = body(8, running("regeneration", 1, 60));
        Use use = decide(b, List.of(HEAL, GAPPLE), List.of(foe("zombie", 2)));
        assertEquals(Kind.DRINK, use.kind());
        assertEquals(M + "strong_healing", use.potion());
    }

    /** Raid ladder 20261229T1843: 130 seconds at 2 to 12 health with apples in the pack, after a totem's 45 seconds of regeneration. */
    @Test
    void aTotemsRegenerationDoesNotKeepItFromAnApple() {
        var totem = running("regeneration", 1, 800);
        Use use = decide(body(8, totem), List.of(GAPPLE), List.of(foe("zombie", 2)));
        assertEquals(M + "golden_apple", use.item());
        Self covered = new Self(8, HERE, 20, 5, 4, 0, totem);
        assertNull(decide(covered, List.of(GAPPLE), List.of(foe("zombie", 2))), "its absorption hearts still hold");
    }

    /** The same raids: over 1053 fights a swarm of vexes cost a bot 1.2 health in the time an apple takes, nine times in ten. */
    @Test
    void aVexIsSlowToHitAgain() {
        Armor netherite = new Armor(20, 12, 16);
        List<Foe> swarm = List.of(foe("vex", 1), foe("vex", -1), foe("vex", 2));
        assertTrue(UsePicker.outlasts(4, swarm, netherite));
        assertFalse(UsePicker.outlasts(2.5, swarm, netherite));
        assertFalse(UsePicker.outlasts(4, List.of(foe("vindicator", 1), foe("vindicator", 2)), netherite));
    }

    @Test
    void hurtWithTheFoesAtADistanceDrinksAndKeepsTheSplash() {
        Use use = decide(body(8), List.of(HEAL, SPLASH_HEAL), List.of(foe("pillager", 12)));
        assertEquals(Kind.DRINK, use.kind());
        assertEquals(M + "strong_healing", use.potion());
        assertEquals("heal", use.reason());
    }

    @Test
    void hurtWithNoFoeEatsToRegenerateRatherThanSpendAPotion() {
        Use use = decide(body(8, 15), List.of(HEAL, BEEF));
        assertEquals(Kind.EAT, use.kind());
        assertEquals(M + "cooked_beef", use.item());
        assertEquals("feed", use.reason());
    }

    @Test
    void hurtWithNoFoeAndAFullBarWaitsForHealthToComeBack() {
        assertNull(decide(body(8, 20), List.of(HEAL, BEEF)));
    }

    @Test
    void hurtWithNoFoeAndNoWayToRegenerateDrinksAPotion() {
        Use use = decide(body(8, 10), List.of(REGEN));
        assertEquals(Kind.DRINK, use.kind());
        assertEquals(M + "regeneration", use.potion());
    }

    @Test
    void healthyEnoughToFightOnDoesNotHeal() {
        assertNull(decide(body(14), List.of(HEAL, SPLASH_HEAL), List.of(foe("vindicator", 2))));
    }

    @Test
    void nothingToHealWithReturnsNothing() {
        assertNull(decide(body(4), List.of(BEEF), List.of(foe("vindicator", 2))));
    }

    // --- fire -----------------------------------------------------------------------

    @Test
    void burningDrinksFireResistance() {
        Use use = decide(body(16, 20, 60, Map.of()), List.of(FIRE, HEAL));
        assertEquals(Kind.DRINK, use.kind());
        assertEquals(M + "fire_resistance", use.potion());
        assertEquals("fire", use.reason());
    }

    @Test
    void fireResistanceAlreadyRunningIsNotDrunkAgain() {
        assertNull(decide(body(16, 20, 60, running("fire_resistance", 0, 2000)), List.of(FIRE)));
    }

    // --- throwing at foes -----------------------------------------------------------

    @Test
    void aGroupOfLivingMobsGetsAHarmingSplashOutOfTheBotsReach() {
        List<Foe> foes = List.of(foe("pillager", 6), foe("vindicator", 6.5, 1));
        Use use = decide(body(20), List.of(HARM), foes);
        assertEquals(Kind.THROW, use.kind());
        assertEquals(M + "strong_harming", use.potion());
        assertEquals("harm", use.reason());
        assertEquals(Set.of(foes.get(0).uuid(), foes.get(1).uuid()), Set.copyOf(use.targets()));
        // a thrown potion reaches about 5.5 blocks; its splash reaches 4
        assertTrue(UsePicker.THROW_SAFE - 1e-9 <= fromBot(use) && fromBot(use) <= UsePicker.THROW_REACH + 1e-9);
        assertEquals(ThrowAt.Kind.POINT, use.at().kind());
    }

    @Test
    void noHarmfulSplashAtAGroupAlreadyInsideTheBotsOwnSplash() {
        // The lowest arc flies 1-1.6 blocks up all the way: a foe on the line catches it, and at 3-4 blocks its
        // splash takes the bot too (vault raid 20261124T043026Z: the bot's own harming took 4 and 3).
        assertNull(decide(body(20), List.of(HARM), List.of(foe("pillager", 3), foe("vindicator", 4, 0.5))));
        assertNull(decide(body(20), List.of(HARM), List.of(foe("vindicator", 3.5))));
    }

    @Test
    void noThrowOverAFoeRightInFrontItWouldBreakOn() {
        assertNull(decide(body(20), List.of(HARM), List.of(foe("vindicator", 1.5), foe("pillager", 6), foe("pillager", 6.5, 1))));
        // another way round is clear
        Use use = decide(body(20), List.of(HARM), List.of(foe("vindicator", 1.5), foe("pillager", -6), foe("pillager", -6.5, 1)));
        assertNotNull(use);
        assertTrue(use.at().x() < 0);
    }

    @Test
    void aChargingBruteWouldMeetThePotionBesideTheBotSoNoneIsThrown() {
        Foe charging = foe("vindicator", 6.5, new Point(-5, 0, 0)); // 3.5 off when it lands
        assertNull(decide(body(20), List.of(HARM), List.of(charging)));
        Use use = decide(body(20), List.of(HARM), List.of(foe("vindicator", 6.5)));
        assertNotNull(use);
        assertEquals("harm", use.reason());
    }

    @Test
    void aMeleeMobOfUnknownCourseIsTakenToBeCharging() {
        assertNull(decide(body(20), List.of(HARM), List.of(foe("vindicator", 6.5, (Point) null))));
        List<Foe> archers = List.of(foe("pillager", 6, 0.0, null, null), foe("pillager", 6.5, 1.0, null, null));
        assertNotNull(decide(body(20), List.of(HARM), archers)); // they keep their distance
    }

    @Test
    void aBruteBackingOffIsLedToWhereItWillBe() {
        Use use = decide(body(20), List.of(HARM), List.of(foe("vindicator", 5.0, new Point(3, 0, 0))));
        assertNotNull(use);
        assertTrue(use.at().x() > 0);
        assertTrue(UsePicker.THROW_SAFE - 1e-9 <= fromBot(use) && fromBot(use) <= UsePicker.THROW_REACH + 1e-9);
    }

    @Test
    void noHarmfulSplashWhileAVexFliesNear() {
        // vexes dart about faster than any lead: one caught the bot's own harming
        Foe a = foe("pillager", 6), b = foe("pillager", 6.5, 1);
        assertNull(decide(body(20), List.of(HARM), List.of(a, b, foe("vex", -3, 2))));
        assertNotNull(decide(body(20), List.of(HARM), List.of(a, b, foe("vex", -12, 2))));
    }

    @Test
    void aGroupOutOfReachOfAnySplashIsLeftForLater() {
        assertNull(decide(body(20), List.of(HARM), List.of(foe("pillager", 10), foe("vindicator", 10.5))));
    }

    @Test
    void noHarmfulSplashBreaksBesideAFriend() {
        List<Foe> foes = List.of(foe("pillager", 6), foe("vindicator", 6.5, 1));
        Self b = body(20);
        Use got = UsePicker.decide(b, List.of(HARM), UsePicker.ranged(foes, b.at()), Map.of(), List.of(new Point(6, 64, 2)));
        assertNull(got);
    }

    @Test
    void harmingIsNotThrownAtUndeadItHeals() {
        assertNull(decide(body(20), List.of(HARM), List.of(foe("zombie", 6), foe("skeleton", 6.5))));
    }

    @Test
    void undeadGetAHealingSplashWhileOneIsKeptForTheBot() {
        Held two = new Held(SPLASH_HEAL.slot(), SPLASH_HEAL.item(), 2, SPLASH_HEAL.potion(), SPLASH_HEAL.effects(), 0);
        Use use = decide(body(20), List.of(two), List.of(foe("zombie", 6), foe("husk", 6.5)));
        assertEquals(Kind.THROW, use.kind());
        assertEquals(M + "strong_healing", use.potion());
        assertEquals("harm", use.reason());
        assertNull(decide(body(20), List.of(SPLASH_HEAL), List.of(foe("zombie", 6), foe("husk", 6.5))));
    }

    @Test
    void aWitchShrugsOffHarmingSoItIsNotCounted() {
        assertNull(decide(body(20), List.of(HARM), List.of(foe("witch", 6), foe("witch", 6.5))));
    }

    @Test
    void aLoneBruteIsWorthAHarmingSplash() {
        assertEquals("harm", decide(body(20), List.of(HARM), List.of(foe("vindicator", 5.5))).reason());
    }

    @Test
    void aLoneOrdinaryMobIsNotWorthOne() {
        assertNull(decide(body(20), List.of(HARM), List.of(foe("pillager", 5.5))));
    }

    @Test
    void meleeBrutesComingGetWeaknessUnlessTheyHaveIt() {
        Foe v = foe("vindicator", 5.5);
        Use use = decide(body(20), List.of(WEAK), List.of(v));
        assertEquals(M + "weakness", use.effect());
        assertEquals("weaken", use.reason());
        assertNull(decide(body(20), List.of(WEAK), List.of(v), Map.of(v.uuid(), Set.of(M + "weakness"))));
    }

    @Test
    void weaknessIsWastedOnArchers() {
        assertNull(decide(body(20), List.of(WEAK), List.of(foe("pillager", 6), foe("skeleton", 6.5))));
    }

    @Test
    void aMeleePackGetsSlownessAndLivingPacksPoison() {
        assertEquals("slow", decide(body(20), List.of(SLOW), List.of(foe("zombie", 6), foe("vindicator", 6.5))).reason());
        assertEquals("poison", decide(body(20), List.of(POISON), List.of(foe("pillager", 6), foe("vindicator", 6.5))).reason());
        assertNull(decide(body(20), List.of(POISON), List.of(foe("zombie", 6), foe("husk", 6.5))));
        assertNull(decide(body(20), List.of(POISON), List.of(foe("spider", 6), foe("cave_spider", 6.5))));
    }

    @Test
    void harmingComesBeforeWeakness() {
        List<Foe> foes = List.of(foe("vindicator", 6), foe("vindicator", 6.5, 1));
        assertEquals("harm", decide(body(20), List.of(WEAK, HARM), foes).reason());
    }

    // --- buffs ----------------------------------------------------------------------

    @Test
    void aGroupComingGetsStrengthDrunkBeforeItArrives() {
        Use use = decide(body(20), List.of(STRENGTH), List.of(foe("pillager", 12), foe("vindicator", 13)));
        assertEquals(Kind.DRINK, use.kind());
        assertEquals(M + "strength", use.potion());
        assertEquals("buff", use.reason());
    }

    @Test
    void aRunningBuffIsNotDrunkAgain() {
        Self b = body(20, running("strength", 0, 2000));
        assertNull(decide(b, List.of(STRENGTH), List.of(foe("pillager", 12), foe("vindicator", 13))));
    }

    @Test
    void noBuffIsDrunkWithAFoeTooCloseToStandStill() {
        assertNull(decide(body(20), List.of(STRENGTH), List.of(foe("vindicator", 3), foe("pillager", 12))));
    }

    @Test
    void archersInTheGroupGetSwiftnessToCloseTheGap() {
        assertEquals(M + "swiftness", decide(body(20), List.of(SPEED), List.of(foe("pillager", 12), foe("pillager", 13, 2))).potion());
    }

    @Test
    void aSingleWeakMobIsNoReasonToDrink() {
        assertNull(decide(body(20), List.of(STRENGTH), List.of(foe("zombie", 12))));
    }

    @Test
    void aBuffTooCloseToDrinkIsSplashedOnItselfWhileNoFoeIsWithinItsSplash() {
        Held splashStrength = potion(20, "strength", "strength", 0, "splash_potion", 3600);
        Use use = decide(body(20), List.of(splashStrength), List.of(foe("vindicator", 6), foe("pillager", 12)));
        assertEquals(Kind.THROW, use.kind());
        assertEquals(ThrowAt.SELF, use.at());
        assertEquals("buff", use.reason());
        assertNull(decide(body(20), List.of(splashStrength), List.of(foe("vindicator", 4), foe("pillager", 12))));
    }

    @Test
    void fireMobsComingGetFireResistanceDrunkWhileTheyAreClear() {
        Use use = decide(body(20), List.of(FIRE), List.of(foe("blaze", 12)));
        assertEquals(M + "fire_resistance", use.effect());
        assertEquals("buff", use.reason());
    }

    // --- food -----------------------------------------------------------------------

    @Test
    void withNoFoeAHungryBotEatsItsBestPlainFoodNeverAGoldenApple() {
        Use use = decide(body(20, 10), List.of(GAPPLE, BEEF, BREAD));
        assertEquals(Kind.EAT, use.kind());
        assertEquals(M + "cooked_beef", use.item());
        assertNull(decide(body(20, 10), List.of(GAPPLE)));
    }

    @Test
    void aFullHealthyBotDoesNotEat() {
        assertNull(decide(body(20, 20), List.of(BEEF)));
    }

    @Test
    void tooHungryToSprintItEatsEvenWithFoesAtADistance() {
        Use use = decide(body(20, 6), List.of(BEEF), List.of(foe("pillager", 12)));
        assertEquals(Kind.EAT, use.kind());
        assertEquals("hungry", use.reason());
        assertNull(decide(body(20, 6), List.of(BEEF), List.of(foe("vindicator", 3))));
    }

    // --- a slow heal the foes would hit through ------------------------------------

    @Test
    void nothingIsEatenOrDrunkWhileAHardHitterCouldKillItMeanwhile() {
        assertNull(decide(body(8), List.of(HEAL, GAPPLE), List.of(foe("vindicator", 2))));
        assertNull(decide(body(3), List.of(GAPPLE), List.of(foe("vex", 1))));
        assertNull(decide(body(8), List.of(HEAL, GAPPLE), List.of(foe("vindicator", 7))), "it is here before the drink is down");
    }

    @Test
    void theHealIsTakenOnceTheHardHitterCannotGetThereInTime() {
        assertEquals("heal", decide(body(8), List.of(HEAL, GAPPLE), List.of(foe("vindicator", 12))).reason());
    }

    @Test
    void absorptionCountsAsHealthForASlowHeal() {
        Foe zombie = foe("zombie", 1);
        assertFalse(UsePicker.outlasts(4, List.of(zombie)));
        assertTrue(UsePicker.outlasts(8, List.of(zombie)));
    }

    @Test
    void onlyTheTwoHardestHittersCountSinceAHitShieldsFromTheNext() {
        List<Foe> three = List.of(foe("zombie", 1), foe("zombie", 1), foe("zombie", 1));
        assertTrue(UsePicker.outlasts(10.5, three));
        assertFalse(UsePicker.outlasts(10, three));
    }

    @Test
    void aFoeThatShootsDoesNotStopASlowHeal() {
        assertTrue(UsePicker.outlasts(3, List.of(foe("pillager", 1), foe("player", 1))));
    }

    @Test
    void goodArmorMakesTimeToEatAmongVexes() {
        // Raid ladder on hard, 20261229T18: a vex took 1.5 a hit and a vindicator 2.5 through netherite with Protection IV,
        // and the bots died with most of their golden apples uneaten.
        Armor netherite = new Armor(20, 12, 16);
        assertEquals(1.5, Profiles.blow("minecraft:vex", netherite), 0.1);
        assertEquals(2.5, Profiles.blow("minecraft:vindicator", netherite), 0.1);
        assertEquals(Profiles.blow("minecraft:vex"), Profiles.blow("minecraft:vex", Armor.NONE));
        List<Foe> swarm = List.of(foe("vex", 1), foe("vex", -1), foe("vex", 2));
        assertFalse(UsePicker.outlasts(8, swarm));
        assertTrue(UsePicker.outlasts(8, swarm, netherite));
        Held stack = new Held(2, M + "golden_apple", 16, null, List.of(), 4);
        assertNull(decide(body(8), List.of(stack), swarm));
        assertEquals("heal", decide(body(8).wearing(netherite), List.of(stack), swarm).reason());
        assertEquals(UsePicker.HEAL_AT, UsePicker.fightFloor(body(20).wearing(netherite), List.of(stack), swarm, 0));
        assertEquals(0, UsePicker.fightFloor(body(20), List.of(stack), swarm, 0));
    }

    // --- the fight floor ------------------------------------------------------------

    @Test
    void theFightBreaksOffToHealWhileAHealIsHeld() {
        assertEquals(UsePicker.HEAL_AT, UsePicker.fightFloor(body(20), List.of(SPLASH_HEAL), List.of(), 0));
        assertEquals(UsePicker.HEAL_AT, UsePicker.fightFloor(body(20), List.of(GAPPLE), List.of(), 0));
        assertTrue(UsePicker.canHeal(List.of(REGEN)));
        assertFalse(UsePicker.canHeal(List.of(HARM, BEEF)));
    }

    @Test
    void theFloorStaysUnderTheHealthLeftSoAFightStillRuns() {
        assertEquals(5, UsePicker.fightFloor(body(7), List.of(GAPPLE), List.of(), 0));
    }

    @Test
    void aHealThatCouldNotBeUsedThereDoesNotBreakTheFightOff() {
        List<Foe> vindicator = List.of(foe("vindicator", 12));
        assertEquals(6, UsePicker.fightFloor(body(20), List.of(GAPPLE), vindicator, 6));
        assertEquals(6, UsePicker.fightFloor(body(20), List.of(HEAL), vindicator, 6));
        assertEquals(UsePicker.HEAL_AT, UsePicker.fightFloor(body(20), List.of(GAPPLE, SPLASH_HEAL), vindicator, 6));
        assertEquals(UsePicker.HEAL_AT, UsePicker.fightFloor(body(20), List.of(GAPPLE), List.of(foe("zombie", 12)), 6));
    }

    @Test
    void withNoHealTheFightKeepsTheCallersFloor() {
        assertEquals(0, UsePicker.fightFloor(body(20), List.of(BEEF), List.of(), 0));
        assertEquals(6, UsePicker.fightFloor(body(20), List.of(BEEF), List.of(), 6));
    }

    // --- the wither effect --------------------------------------------------------------

    private static final Held MILK = new Held(5, M + "milk_bucket", 1, "milk", List.of(), 0);

    @Test
    void aBucketOfMilkIsHeldAsADrink() {
        Inventory inventory = new Inventory(Map.of(M + "milk_bucket", 1), 10, Map.of(),
            List.of(new Inventory.Stack(5, M + "milk_bucket", 1)));
        assertEquals(List.of(MILK), Held.of(inventory, FACTS));
    }

    @Test
    void aWitheredBodyOutOfTheFightDrinksItsMilk() {
        Use use = decide(body(18, running("wither", 1, 800)), List.of(BEEF, GAPPLE, MILK));
        assertEquals(Kind.DRINK, use.kind());
        assertEquals("milk", use.potion());
        assertEquals("cure", use.reason());
    }

    @Test
    void milkIsKeptWhenTheWitheringLeftIsSlight() {
        assertNull(decide(body(20, running("wither", 0, 100)), List.of(MILK)));
        assertNull(decide(body(20), List.of(MILK)));
    }

    @Test
    void aWitheringThatWouldKillAWeakBodyIsCuredThoughShort() {
        assertEquals("cure", decide(body(4, running("wither", 1, 80)), List.of(BEEF, MILK)).reason());
    }

    @Test
    void aWitheredBodyWithoutMilkTakesTheAppleThoughItIsFed() {
        Use use = decide(body(8, running("wither", 1, 600)), List.of(BEEF, GAPPLE));
        assertEquals(M + "golden_apple", use.item());
        assertEquals("heal", use.reason());
        assertNull(decide(body(8), List.of(BEEF, GAPPLE)), "a fed body with nothing eating at it heals by itself");
    }

    @Test
    void aWitheredHungryBodyHealsBeforeItEats() {
        assertEquals(M + "golden_apple", decide(body(8, 12, 0, running("wither", 1, 600)), List.of(BEEF, GAPPLE)).item());
    }

    @Test
    void inTheFightMilkWaitsForTheHealsToRunOut() {
        Self hurt = body(8, running("wither", 1, 600));
        assertEquals("heal", decide(hurt, List.of(GAPPLE, MILK), List.of(foe("wither", 12))).reason());
        assertEquals("cure", decide(hurt, List.of(BEEF, MILK), List.of(foe("wither", 12))).reason());
        Use close = decide(hurt, List.of(MILK), List.of(foe("wither", 1)));
        assertTrue(close == null || !"cure".equals(close.reason()), "no standing still to drink beside the foe");
    }

    @Test
    void milkIsNeitherFoodNorAHeal() {
        assertNull(decide(body(20, 5), List.of(MILK)));
        assertFalse(UsePicker.canHeal(List.of(MILK)));
    }

    // --- what a use does --------------------------------------------------------------

    @Test
    void aUseSummarisesItselfForAJobStep() {
        Use throwAtMob = new Use(Kind.THROW, M + "splash_potion", "harm", M + "harming", ThrowAt.entity("u1"), null, List.of("u1"), 0);
        Map<String, Object> s = throwAtMob.summary();
        assertEquals("throw", s.get("action"));
        assertEquals("harm", s.get("purpose"));
        assertEquals("u1", s.get("at"));
        assertEquals(1, s.get("targets"));
        Use eat = new Use(Kind.EAT, M + "bread", "feed", null, null, null, List.of(), 0);
        assertEquals(Map.of("action", "eat", "purpose", "feed", "item", M + "bread"), eat.summary());
        Use point = new Use(Kind.THROW, M + "splash_potion", "harm", M + "harming", ThrowAt.point(5, 64, 0), null, List.of(), 0);
        assertEquals("point", point.summary().get("at"));
    }
}
