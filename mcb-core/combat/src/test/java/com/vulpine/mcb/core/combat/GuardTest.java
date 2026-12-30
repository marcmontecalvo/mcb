package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.FightOrder.Style;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.job.Ward;
import com.vulpine.mcb.core.combat.GuardAction.Kind;
import com.vulpine.mcb.core.combat.Guard.Situation;
import com.vulpine.mcb.core.combat.Guard.Stocked;
import com.vulpine.mcb.core.combat.Guard.Threat;
import com.vulpine.mcb.core.combat.TargetPicker.Sighting;
import com.vulpine.mcb.core.world.Armor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Auto-defence decisions: what the guard does about hostile mobs near it. */
class GuardTest {
    private static final String M = "minecraft:";
    private static final Point HERE = new Point(0.5, 64.0, 0.5);
    private static final DefensePolicy POLICY = DefensePolicy.DEFAULT;
    private static final Point BASE = new Point(20, 64, 0);

    /** A blaze shoots from as far as 48 blocks: once it is after somebody it is a threat, though nothing else would be from there. */
    @Test
    void anArcherThatIsShootingIsAThreatFromAsFarAsAFightReaches() {
        var calm = new Sighting("b", M + "blaze", null, new Point(28.5, 64, 0.5), null, 1, false);
        var shooting = new Sighting("b", M + "blaze", null, new Point(28.5, 64, 0.5), null, 1, true);
        var walking = new Sighting("z", M + "zombie", null, new Point(28.5, 64, 0.5), null, 1, true);
        assertEquals(List.of(), Guard.threats(List.of(calm, walking), HERE, POLICY, kit("iron_sword"), false));
        var threats = Guard.threats(List.of(shooting), HERE, POLICY, kit("iron_sword"), false);
        assertEquals(1, threats.size());
        assertEquals(28, Guard.fightRadius(threats, POLICY));
    }

    private static Sighting mob(String kind, double x, String uuid) {
        return new Sighting(uuid == null ? kind + "-" + x : uuid, M + kind, null, new Point(x, 64.0, 0.5));
    }

    private static Sighting mob() {
        return mob("zombie", 4.5, null);
    }

    private static Sighting mob(String kind) {
        return mob(kind, 4.5, null);
    }

    private static Sighting mob(String kind, double x, double y, double z, String uuid) {
        return new Sighting(uuid, M + kind, null, new Point(x, y, z));
    }

    private static Sighting mobAt(double x, String uuid) {
        return mob("zombie", x, uuid);
    }

    private static Sighting player(String name, double x) {
        return new Sighting(name, TargetPicker.PLAYER, name, new Point(x, 64.0, 0.5));
    }

    private static Sighting player() {
        return player("Marc", 6.5);
    }

    private static Inventory kit(String... items) {
        Map<String, Integer> counts = new HashMap<>();
        for (String item : items) counts.put(M + item, 1);
        return new Inventory(counts, 10);
    }

    private static Inventory bow(String... more) {
        Map<String, Integer> counts = new HashMap<>();
        counts.put(M + "bow", 1);
        counts.put(M + "arrow", 16);
        for (String item : more) counts.put(M + item, 1);
        return new Inventory(counts, 10);
    }

    /** A situation with the test defaults: healthy, at night, a zombie 4 blocks off, nothing held. */
    private static final class Sit {
        double health = 20.0;
        List<Sighting> seen = new ArrayList<>(List.of(mob()));
        Inventory inventory = Inventory.empty(10);
        Point base;
        List<Stocked> weapons = List.of();
        boolean canBurrow = true;
        boolean night = true;
        boolean canHeal = true;
        Set<String> outOfReach = Set.of();
        Set<String> fought = Set.of();
        Set<String> helpless = Set.of();
        Guard.Flight flight = Guard.Flight.NONE;
        boolean loyal;
        Scene scene = Scene.NONE;
        Glides.Setup glide = Glides.Setup.NONE;

        Ward ward;

        Sit ward(double x) { ward = new Ward(x, 64.0, 0.5, "Marc"); return this; }
        Sit glide(Glides.Setup v) { glide = v; return this; }
        Sit scene(Scene v) { scene = v; return this; }
        Sit health(double v) { health = v; return this; }
        Sit seen(Sighting... v) { seen = List.of(v); return this; }
        Sit inventory(Inventory v) { inventory = v; return this; }
        Sit base(Point v) { base = v; return this; }
        Sit weapons(Stocked... v) { weapons = List.of(v); return this; }
        Sit canBurrow(boolean v) { canBurrow = v; return this; }
        Sit night(boolean v) { night = v; return this; }
        Sit canHeal(boolean v) { canHeal = v; return this; }
        Sit outOfReach(String... v) { outOfReach = Set.of(v); return this; }
        Sit fought(String... v) { fought = Set.of(v); return this; }
        Sit loyal(boolean v) { loyal = v; return this; }
        Sit helpless(String... v) { helpless = Set.of(v); return this; }
        Sit walked(String... v) { flight = new Guard.Flight(Set.of(v), flight.run(), flight.back()); return this; }
        Sit ran(String... v) { flight = new Guard.Flight(flight.walk(), Set.of(v), flight.back()); return this; }
        Sit back(String... v) { flight = new Guard.Flight(flight.walk(), flight.run(), Set.of(v)); return this; }

        Situation build() {
            return new Situation(new Vitals(health, 20, 20, 5), HERE, seen, inventory, "MCBot", base, weapons, canBurrow, night,
                    canHeal, outOfReach, loyal, scene, glide, fought, ward, helpless, flight);
        }

        GuardAction decide() {
            return Guard.decide(build(), POLICY);
        }

        GuardAction decide(DefensePolicy policy) {
            return Guard.decide(build(), policy);
        }
    }

    private static Sit sit() {
        return new Sit();
    }

    // --- a guard's ward

    @Test
    void aMobNearTheWardIsFoughtAroundIt() {
        GuardAction a = sit().inventory(kit("iron_sword")).ward(15.5).seen(mobAt(20.5, "z")).decide();
        assertEquals(Kind.FIGHT, a.kind());
        assertEquals("z", a.target());
        assertEquals(new Point(15.5, 64.0, 0.5), a.anchor());
        assertEquals((double) POLICY.threatRadius(), a.leash());
        assertEquals("fighting the zombie to guard Marc", a.reason());
    }

    @Test
    void theMobNearestToTheBotOrItsWardComesFirst() {
        // 9 from the bot and 6 from the ward against 17 from the bot and 2 from the ward
        GuardAction a = sit().inventory(kit("iron_sword")).ward(15.5).seen(mobAt(9.5, "far"), mobAt(17.5, "close")).decide();
        assertEquals("close", a.target());
        a = sit().inventory(kit("iron_sword")).ward(15.5).seen(mobAt(2.0, "onMe"), mobAt(17.5, "close")).decide();
        assertEquals("onMe", a.target());
    }

    @Test
    void aMobNearTheWardIsLeftToItByABotThatCannotFightIt() {
        // it reaches only the ward: a hurt or unarmed bot, or one that must not engage it, goes on with its job
        assertEquals(Kind.NONE, sit().ward(15.5).seen(mobAt(20.5, "z")).decide().kind());
        assertEquals(Kind.NONE, sit().night(false).inventory(kit("iron_sword")).health(4).ward(15.5).seen(mobAt(20.5, "z")).decide().kind());
        assertEquals(Kind.NONE, sit().inventory(kit("iron_sword")).ward(15.5).seen(mob("warden", 20.5, "w")).decide().kind());
        // one it found no way to is not fought again until its time is up
        Sit ledge = sit().inventory(kit("iron_sword")).ward(15.5).seen(mobAt(20.5, "z"));
        ledge.outOfReach = Set.of("z");
        assertEquals(Kind.NONE, ledge.decide().kind());
    }

    @Test
    void aMobFarFromBothOrOnAnotherLevelIsNoThreatToTheWard() {
        assertEquals(Kind.NONE, sit().inventory(kit("iron_sword")).ward(15.5).seen(mobAt(28.5, "z")).decide().kind());
        assertEquals(Kind.NONE, sit().inventory(kit("iron_sword")).ward(15.5).seen(mob("zombie", 17.5, 50.0, 0.5, "z")).decide().kind());
    }

    @Test
    void aHurtGuardStillLooksAfterItself() {
        GuardAction a = sit().inventory(kit("iron_sword")).health(4).ward(3.5).seen(mob(), player("Marc", 3.5)).decide();
        assertEquals(Kind.REGROUP, a.kind());
    }

    private static List<String> uuids(List<Threat> found) {
        return found.stream().map(Threat::uuid).toList();
    }

    @Test
    void theGuardWeaponIsChosenAgainstTheThreatsArmor() {
        Inventory swords = kit("iron_sword", "iron_axe");
        Sighting bare = mob("zombie", 4.5, "bare");
        Sighting armored = new Sighting("armored", M + "zombie", null, new Point(4.5, 64.0, 0.5), new Armor(15, 0, 0));
        // unarmored: the axe's two crits; armor 15: the sword's four hits come sooner
        assertEquals(M + "iron_axe", sit().seen(bare).inventory(swords).decide().item());
        assertEquals(M + "iron_sword", sit().seen(armored).inventory(swords).decide().item());
        List<Threat> found = Guard.threats(List.of(armored), HERE, POLICY, swords, false);
        assertEquals(new Armor(15, 0, 0), found.get(0).armor());
        assertEquals(new Foe(M + "zombie", new Armor(15, 0, 0)), found.get(0).foe());
        assertEquals(Armor.NONE, new Threat("a", M + "zombie", HERE, 1.0).armor());
    }

    // --- what counts ----------------------------------------------------------------

    /** Trial 20261230T135000Z: hit-and-run carried the body 14 blocks off a vindicator, and the fight was called over. */
    @Test
    void aMobJustFoughtStaysAThreatALittleFartherOff() {
        Sighting fought = mob("vindicator", 14.7, "fought"), other = mob("vindicator", 14.7, "other");
        Sighting run = mob("vindicator", 18.5, "run"), gone = mob("vindicator", 25.5, "gone");  // 18: a spear's run, logged live
        List<Threat> found = Guard.threats(List.of(fought, other, run, gone), HERE, POLICY, kit("iron_sword"), false,
                Set.of("fought", "run", "gone"));
        assertEquals(List.of("fought", "run"), uuids(found));
        // live: two skeletons on either side, one killed, and the other let go 17 blocks off
        Sighting archer = mob("skeleton", 17.5, "archer"), stranger = mob("skeleton", 17.5, "stranger");
        assertEquals(List.of("archer"), uuids(Guard.threats(List.of(archer, stranger), HERE, POLICY, kit("iron_spear"), false, Set.of("archer"))));
    }

    @Test
    void threatsAreHostilesNearAndLevelSortedByDistance() {
        Sighting far = mobAt(30.5, "far");
        Sighting below = mob("zombie", 2.5, 50.0, 0.5, "below");  // in a cave under us
        Sighting cow = mob("cow", 1.5, 64.0, 0.5, "cow");
        Sighting near = mob("skeleton", 2.5, "near");
        List<Threat> found = Guard.threats(List.of(far, below, cow, mobAt(4.5, "z"), near), HERE, POLICY, Inventory.empty(10), false);
        assertEquals(List.of("near", "z"), uuids(found));
        assertEquals(2.0, found.get(0).distance(), 1e-9);
    }

    @Test
    void anArcherIsAThreatAsFarAsItShoots() {
        // live (group matrix 20261124T002512Z): a bow killed two of three skeletons and the guard called it
        // clear with the third shooting from past 12 blocks
        Sighting at14 = mob("skeleton", 14.5, "s");
        Sighting stray = mob("stray", 0.5, 64.0, 16.0, "t");
        Sighting zombie = mobAt(14.5, "z");
        Sighting out = mob("skeleton", 17.5, "out");
        List<Threat> found = Guard.threats(List.of(at14, stray, zombie, out), HERE, POLICY, Inventory.empty(10), false);
        assertEquals(List.of("s", "t"), uuids(found));
        assertTrue(Guard.ARCHER_RANGE >= 15);  // a skeleton's bow reaches 15 blocks
    }

    @Test
    void aMobTheBotWouldShootIsAThreatAsFarAsItsBowKeeps() {
        // live (group matrix 20261124T011202Z): a sniper backs off to 8-15 blocks, so after one kill the other
        // zombies, still coming, stood past 12 and the guard called it clear
        Sighting zombie = mobAt(14.5, "z");
        Sighting far = mobAt(17.5, "far");
        Inventory bow = bow();
        assertEquals(List.of("z"), uuids(Guard.threats(List.of(zombie, far), HERE, POLICY, bow, false)));
        assertEquals(Kind.FIGHT, sit().seen(zombie).inventory(bow).decide().kind());
        // met in melee, it is not a threat until it is near
        Inventory sword = bow("iron_sword");
        assertEquals(List.of(), Guard.threats(List.of(zombie), HERE, POLICY, sword, false));
        assertEquals(List.of(), Guard.threats(List.of(zombie), HERE, POLICY, Inventory.empty(10), false));  // nothing held: the radius
    }

    @Test
    void aSummonerAlreadyFoughtIsHuntedPastTheThreatRadius() {
        // live (evoker+vindicator 20261223T005632Z): the vindicator dead, the evoker stood 24 blocks off in plain view
        // and the guard called it clear, leaving it to summon again
        Sighting evoker = mob("evoker", 24.5, "e");
        GuardAction action = sit().seen(evoker).inventory(bow("iron_sword")).fought("e").decide();
        assertEquals(Kind.FIGHT, action.kind());
        assertEquals("e", action.target());
        assertEquals(24, Guard.fightRadius(action.threats(), POLICY));  // the fight looks as far as the guard did
        assertEquals(Kind.FIGHT, sit().seen(evoker).inventory(kit("iron_sword")).fought("e").decide().kind());

        assertEquals(Kind.NONE, sit().seen(evoker).inventory(bow()).decide().kind());  // never met: not our fight
        assertEquals(Kind.NONE, sit().seen(mobAt(24.5, "z")).inventory(bow()).fought("z").decide().kind());  // a zombie lost is lost
        assertEquals(Kind.NONE, sit().seen(mob("evoker", 33.5, "e")).inventory(bow()).fought("e").decide().kind());
    }

    @Test
    void aHurtBodyDoesNotRunFromASummonerItAlreadyGotAwayFrom() {
        Sighting evoker = mob("evoker", 24.5, "e");
        assertEquals(Kind.NONE, sit().night(false).health(5).seen(evoker).inventory(bow()).fought("e").decide().kind());
        assertEquals(Kind.BURROW, sit().health(5).seen(mob("evoker", 10.5, "e")).inventory(bow()).fought("e").decide().kind());
    }

    @Test
    void aLoyalTridentIsThrownAndKeepsTheBowsBand() {
        Sighting skeleton = mob("skeleton", 14.5, "s");
        Inventory kit = kit("trident", "iron_sword");
        GuardAction action = sit().seen(skeleton).inventory(kit).loyal(true).decide();
        assertEquals(Kind.FIGHT, action.kind());
        assertEquals(Style.THROW, action.tactic().style());
        Sighting creeper = mob("creeper", 14.5, "c");
        assertEquals(List.of("c"), uuids(Guard.threats(List.of(creeper), HERE, POLICY, kit, true)));
        assertEquals(List.of(), Guard.threats(List.of(creeper), HERE, POLICY, kit, false));  // no Loyalty: swung, near
    }

    @Test
    void theFightLooksAsFarAsTheFarthestThreatSeen() {
        Threat near = new Threat("a", M + "zombie", new Point(4.5, 64.0, 0.5), 4.0);
        Threat archer = new Threat("b", M + "skeleton", new Point(14.7, 64.0, 0.5), 14.2);
        assertEquals(12, Guard.fightRadius(List.of(near), POLICY));
        assertEquals(15, Guard.fightRadius(List.of(near, archer), POLICY));
        assertEquals(12, Guard.fightRadius(List.of(), POLICY));
        Threat distant = new Threat("c", M + "skeleton", new Point(60, 64.0, 0.5), 59.0);
        assertEquals(Guard.FIGHT_RADIUS_MAX, Guard.fightRadius(List.of(distant), POLICY));
    }

    @Test
    void alliesAreOtherPlayersNear() {
        Sighting me = player("MCBot", 0.5);
        Sighting far = player("Far", 80.5);
        List<Guard.Ally> found = Guard.allies(List.of(me, far, player()), "MCBot", HERE, POLICY);
        assertEquals(List.of("Marc"), found.stream().map(Guard.Ally::name).toList());
        assertEquals(6.0, found.get(0).distance(), 1e-9);
    }

    @Test
    void bestWeaponIsTheMostDamagePerSecond() {
        assertNull(Guard.bestWeapon(Inventory.empty(10)));
        assertNull(Guard.bestWeapon(new Inventory(Map.of(M + "stick", 3), 10)));
        assertEquals(M + "stone_axe", Guard.bestWeapon(kit("stone_axe")));
        // iron axe crit 13.5 per 22 ticks beats wooden sword crit 6 per 12.5
        assertEquals(M + "iron_axe", Guard.bestWeapon(kit("iron_axe", "wooden_sword")));
        assertEquals(M + "diamond_sword", Guard.bestWeapon(kit("stone_sword", "diamond_sword")));
        assertNull(Guard.bestWeapon(bow()));  // not for melee
    }

    // --- decisions ------------------------------------------------------------------

    @Test
    void nothingToDoWithoutAThreat() {
        assertEquals(Kind.NONE, sit().seen().decide().kind());
        assertEquals("no threat near", sit().seen().decide().reason());
    }

    @Test
    void armedAndHealthyFightsTheNearest() {
        Sighting near = mobAt(2.5, "near");
        GuardAction action = sit().seen(mob(), near).inventory(kit("stone_sword")).decide();
        assertEquals(Kind.FIGHT, action.kind());
        assertEquals("near", action.target());
        assertEquals(M + "stone_sword", action.item());
        assertNull(action.anchor());
        assertEquals(Style.MELEE, action.tactic().style());
        assertTrue(action.tactic().crit());
    }

    @Test
    void theFightUsesTheTargetsTactic() {
        GuardAction action = sit().seen(mob("skeleton", 4.5, "s")).inventory(bow("iron_sword")).decide();
        assertEquals(Kind.FIGHT, action.kind());
        assertEquals(M + "bow", action.item());
        assertEquals(Style.SNIPE, action.tactic().style());
    }

    @Test
    void anEvokerIsFoughtBeforeNearerMobs() {
        Sighting evoker = mob("evoker", 9.5, "e");
        assertEquals("e", sit().seen(mob(), evoker).inventory(kit("iron_sword")).decide().target());
    }

    /** Live trial 20261222T235206Z: the bow stayed on the evoker while the vindicator beside the bot killed it in 5 seconds. */
    @Test
    void theAxeInItsFaceIsFoughtBeforeTheEvoker() {
        Sighting evoker = mob("evoker", 5.5, "e");
        GuardAction action = sit().seen(mob("vindicator", 2.7, "v"), evoker).inventory(bow("iron_sword")).decide();
        assertEquals("v", action.target());
        assertEquals(Style.MELEE, action.tactic().style());
        assertEquals("v", sit().seen(mob("vindicator", 4.5, "v"), evoker).inventory(bow("iron_sword")).decide().target(),
                "an axe crosses that before a bow is drawn");
        assertEquals("e", sit().seen(mob("vindicator", 7.0, "v"), mob("evoker", 9.5, "e")).inventory(bow("iron_sword")).decide().target(), "not on it yet");
        assertEquals("e", sit().seen(mob("zombie", 4.5, "z"), evoker).inventory(bow("iron_sword")).decide().target(), "a zombie there can wait");
        assertEquals("e", sit().seen(mob("vindicator", 1.7, "v"), mob("evoker", 2.7, "e")).inventory(bow("iron_sword")).decide().target(),
                "the evoker is in reach too");
        assertEquals("e", sit().seen(mob("vex", 1.7, "x"), evoker).inventory(bow("iron_sword")).decide().target(), "its vexes end with it");
        assertEquals("v", sit().seen(mob("vex", 1.7, "x"), mob("vindicator", 4.5, "v"), evoker).inventory(bow("iron_sword")).decide().target(),
                "a vex nearer still does not hide the axe (live trial 20261223T001840Z)");
        assertEquals("v", sit().seen(mob("evoker", 5.0, "e"), mob("vindicator", 5.4, "v")).inventory(bow("iron_sword")).decide().target(),
                "nor does the evoker it walks out from behind");
    }

    @Test
    void aMobItCannotFightWithWhatItHoldsCountsAsUnarmed() {
        GuardAction action = sit().seen(mob("phantom", 4.5, "p")).inventory(kit("iron_sword")).decide();
        assertEquals(Kind.BURROW, action.kind());  // at night, nothing to shoot it with
        assertTrue(action.reason().contains("no weapon for it"), action.reason());
    }

    @Test
    void aMobItsMeleeCouldNotReachIsNotFoughtHandToHandAgain() {
        Sighting up = mob("skeleton", 4.5, "s1");  // on a ledge the fight found no way up to
        Inventory sword = kit("iron_sword");
        GuardAction action = sit().seen(up).inventory(sword).night(false).outOfReach("s1").decide();
        assertEquals(Kind.ESCAPE, action.kind());  // by day, a skeleton shooting: get out of its sight
        assertTrue(action.reason().contains("out of reach"), action.reason());
        GuardAction shot = sit().seen(up).inventory(bow("iron_sword")).night(false).outOfReach("s1").decide();
        assertEquals(Kind.FIGHT, shot.kind());
        assertEquals(Style.SNIPE, shot.tactic().style());  // arrows reach it
        Sighting other = mobAt(3.5, "z1");
        GuardAction both = sit().seen(up, other).inventory(sword).outOfReach("s1").decide();
        assertEquals(Kind.FIGHT, both.kind());
        assertEquals("z1", both.target());  // the one it can reach
    }

    @Test
    void anAxeIsAWeapon() {
        assertEquals(Kind.FIGHT, sit().inventory(kit("wooden_axe")).decide().kind());
    }

    @Test
    void withAnAllyTheFightStaysBesideThem() {
        GuardAction action = sit().seen(mob(), player()).inventory(kit("iron_sword")).decide();
        assertEquals(Kind.FIGHT, action.kind());
        assertEquals(new Point(6.5, 64.0, 0.5), action.anchor());
        assertEquals((Double) Guard.ALLY_LEASH, action.leash());
        assertEquals("fighting the zombie beside Marc", action.reason());
        assertNull(sit().inventory(kit("iron_sword")).decide().leash());
        assertEquals("fighting the zombie", sit().inventory(kit("iron_sword")).decide().reason());
    }

    @Test
    void unarmedFetchesAWeaponFromTheBase() {
        GuardAction action = sit().base(BASE).weapons(new Stocked(new Point(21, 64, 0), M + "iron_axe")).decide();
        assertEquals(Kind.ARM, action.kind());
        assertEquals(new Point(21, 64, 0), action.where());
        assertEquals(M + "iron_axe", action.item());
        assertEquals("a zombie near: fetching the iron axe from the base", action.reason());
    }

    @Test
    void theBestStockedWeaponIsFetchedThenTheNearest() {
        GuardAction action = sit().base(BASE).weapons(
                new Stocked(new Point(21, 64, 0), M + "wooden_sword"),
                new Stocked(new Point(30, 64, 0), M + "diamond_sword"),
                new Stocked(new Point(25, 64, 0), M + "diamond_sword")).decide();
        assertEquals(M + "diamond_sword", action.item());
        assertEquals(new Point(25, 64, 0), action.where());
    }

    @Test
    void unarmedWithAnAllyRegroups() {
        GuardAction action = sit().seen(mob(), player()).decide();
        assertEquals(Kind.REGROUP, action.kind());
        assertEquals(new Point(6.5, 64.0, 0.5), action.where());
        assertEquals("a zombie near and no weapon: staying with Marc", action.reason());
    }

    /** Live: two unarmed bots stayed with each other through the night until a creeper and a spider had killed both. */
    @Test
    void anAllyThatCannotFightEitherIsNoShelter() {
        assertEquals(Kind.BURROW, sit().seen(mob(), player("MCBot2", 6.5)).helpless("MCBot2").decide().kind());
        assertEquals(Kind.BURROW, sit().health(4).inventory(kit("iron_sword")).seen(mobAt(12.5, null), player("MCBot2", 6.5))
                .helpless("MCBot2").decide().kind());
        GuardAction action = sit().seen(mob(), player("MCBot2", 2.5), player("Marc", 6.5)).helpless("MCBot2").decide();
        assertEquals("a zombie near and no weapon: staying with Marc", action.reason());
    }

    @Test
    void unarmedAloneGoesHomeElseBurrows() {
        assertEquals(Kind.SHELTER, sit().base(BASE).decide().kind());
        assertEquals(BASE, sit().base(BASE).decide().where());
        assertEquals(Kind.BURROW, sit().decide().kind());
    }

    @Test
    void aBaseTooFarAwayIsNotNearby() {
        Point far = new Point(500, 64, 0);
        assertEquals(Kind.BURROW, sit().base(far).decide().kind());
        assertEquals(Kind.BURROW, sit().base(far).weapons(new Stocked(new Point(501, 64, 0), M + "iron_axe")).decide().kind());
    }

    @ParameterizedTest
    @ValueSource(doubles = {6.0, 4.0})
    void atTheFloorItNeverFights(double health) {
        Inventory armed = kit("diamond_sword");
        assertEquals(Kind.BURROW, sit().health(health).inventory(armed).seen(mobAt(12.5, null)).decide().kind());
        assertEquals(Kind.SHELTER, sit().health(health).inventory(armed).base(BASE).decide().kind());
        assertEquals(Kind.REGROUP, sit().health(health).inventory(armed).seen(mob(), player()).decide().kind());
        // the owner: "if there's another player or bot, stay with them during combat"
        assertEquals(Kind.REGROUP, sit().health(health).inventory(armed).seen(mob(), player()).base(BASE).decide().kind());
    }

    /** Live: two bots at 5 health dug in before a skeleton and were shot dead in the three seconds it takes. */
    @Test
    void aHurtBotRunsOutOfAnArchersSightBeforeItDigs() {
        Inventory armed = kit("iron_sword");
        assertEquals(Kind.ESCAPE, sit().health(5).inventory(armed).seen(mob("skeleton", 11.5, null)).decide().kind());
        assertEquals(Kind.ESCAPE, sit().health(5).inventory(armed).seen(mobAt(12.4, null), mob("pillager", 9.5, null)).decide().kind());
    }

    /** Live: at 0.7 health, just away from a zombie, it took up its walk through the night again. */
    @Test
    void aHurtBotWithNothingNearHealsInAHoleAtNight() {
        GuardAction action = sit().health(5).inventory(kit("iron_sword")).seen().decide();
        assertEquals(Kind.BURROW, action.kind());
        assertEquals("hurt at night: healing in a hole", action.reason());
        assertEquals(Kind.NONE, sit().health(5).seen().night(false).decide().kind(), "by day it goes on");
        assertEquals(Kind.NONE, sit().health(5).seen().canHeal(false).decide().kind(), "waiting gets it nothing");
        assertEquals(Kind.NONE, sit().health(5).seen().canBurrow(false).decide().kind());
        assertEquals(Kind.NONE, sit().health(7).seen().decide().kind());
        assertEquals(Kind.NONE, sit().health(5).seen(player()).decide().kind(), "with somebody to stay with it stays");
    }

    @Test
    void theFloorIsAdjustable() {
        Inventory armed = kit("iron_sword");
        DefensePolicy careful = POLICY.with(Map.of("floor_health", 14));
        assertEquals(Kind.BURROW, sit().health(12.0).inventory(armed).seen(mobAt(12.5, null)).decide(careful).kind());
        assertEquals(Kind.FIGHT, sit().health(12.0).inventory(armed).decide().kind());
    }

    @Test
    void aHurtBodyRunsClearBeforeItDigs() {
        // live: a vindicator 1.4 blocks off killed the body 24 ticks into its hole
        GuardAction action = sit().health(4.6).seen(mob("vindicator", 1.9, "v")).decide();
        assertEquals(Kind.ESCAPE, action.kind());
        assertEquals("hurt, a vindicator too close to dig in: running", action.reason());
        assertEquals(Kind.ESCAPE, sit().health(4.6).seen(mob("vindicator", 12.5, "v")).decide().kind());
        assertEquals(Kind.BURROW, sit().health(4.6).seen(mob("zombie", 9.5, "z")).decide().kind(), "slow enough to dig before it comes");
        assertEquals(Kind.ESCAPE, sit().health(4.6).seen(mob("zombie", 7.5, "z")).decide().kind());
        Threat enderman = new Threat("e", M + "enderman", new Point(4.5, 64.0, 0.5), 4.0, null);
        assertFalse(Guard.spoilsDigging(enderman), "faster than a sprint: running gains nothing");
        assertEquals(Kind.ESCAPE, sit().health(4.6).seen(mob("vex", 9.5, "x")).decide().kind(), "flies through blocks");
    }

    @Test
    void anEscapeAlwaysEndsFarEnoughOffToDig() {
        // an escape stops 16 blocks clear: a longer dig room would have the body run for ever
        for (String type : Profiles.MELEE) {
            if (Profiles.pace(type) < Pursuit.SPRINT_SPEED / 20.0) assertTrue(Guard.digRoom(type) <= 16.0, type);
        }
        assertTrue(Guard.digRoom(Guard.CREEPER) <= 16.0);
    }

    @Test
    void lowWithNowhereToDigEscapes() {
        GuardAction action = sit().health(4.0).canBurrow(false).decide();
        assertEquals(Kind.ESCAPE, action.kind());
        assertEquals("hurt, a zombie near and nowhere to hide: running", action.reason());
    }

    @Test
    void byDayAnUnarmedBotWalksAwayInsteadOfDiggingIn() {
        // by day a healthy bot may leave its hole at once, the mob is still there, and it would dig in three
        // blocks deeper every round
        GuardAction action = sit().seen(mobAt(8.5, null)).night(false).decide();
        assertEquals(Kind.WALK_AWAY, action.kind());
        assertEquals("a zombie near and no weapon: walking away", action.reason());
    }

    @Test
    void byDayItEscapesInsteadOfWalkingWhenItIsPressed() {
        Map<String, List<Sighting>> cases = Map.of(
                "a mob within 6 blocks", List.of(mobAt(4.5, null)),
                "two mobs", List.of(mobAt(8.5, null), mob("zombie", 0.5, 64.0, 9.5, "b")),
                "an archer in view", List.of(mob("skeleton", 11.5, null)),
                "a creeper inside its 7 blocks", List.of(mob("creeper", 6.8, null)));
        cases.forEach((why, entities) ->
                assertEquals(Kind.ESCAPE, sit().seen(entities.toArray(Sighting[]::new)).night(false).decide().kind(), why));
        assertEquals(6.0, Guard.ESCAPE_NEAR);
        assertEquals(7.0, Guard.CREEPER_SWELL);
    }

    @Test
    void hurtByDayItHidesOnlyWhileItCanHeal() {
        assertEquals(Kind.BURROW, sit().health(4.0).seen(mobAt(12.5, null)).night(false).decide().kind());
        assertEquals(Kind.ESCAPE, sit().health(4.0).night(false).canHeal(false).decide().kind());
        // at night the hole waits for day, healing or not
        assertEquals(Kind.BURROW, sit().health(4.0).seen(mobAt(12.5, null)).canHeal(false).decide().kind());
    }

    @Test
    void aCreeperIsHitAndLeftWithASword() {
        GuardAction action = sit().seen(mob("creeper", 3.5, "c")).inventory(kit("netherite_sword")).decide();
        assertEquals(Kind.FIGHT, action.kind());
        assertEquals("c", action.target());
        assertEquals(Style.HIT_AND_BACK, action.tactic().style());
    }

    /**
     * Live: the bow was drawn on a creeper two blocks off, the fight ended at once ("avoid") and was ordered again, ten
     * times a second, while the zombies beside it struck.
     */
    @Test
    void aCreeperOnTheBotIsHitAndLeftEvenWithABowInTheBag() {
        GuardAction close = sit().seen(mob("creeper", 3.5, "c")).inventory(bow("iron_sword")).decide();
        assertEquals(Style.HIT_AND_BACK, close.tactic().style());
        assertEquals(M + "iron_sword", close.item());
        GuardAction off = sit().seen(mob("creeper", 8.5, "c")).inventory(bow("iron_sword")).decide();
        assertEquals(Style.SNIPE, off.tactic().style());
    }

    /** Any other fight ends while a creeper is that near, so it comes before a zombie nearer still. */
    @Test
    void aCreeperOnTheBotComesBeforeANearerZombie() {
        GuardAction action = sit().seen(mobAt(1.5, "z"), mob("creeper", 3.5, "c")).inventory(bow("iron_sword")).decide();
        assertEquals("c", action.target());
        assertEquals("z", sit().seen(mobAt(1.5, "z"), mob("creeper", 8.5, "c")).inventory(bow("iron_sword")).decide().target());
        assertEquals("c", sit().ward(1.5).seen(mobAt(1.5, "z"), mob("creeper", 3.5, "c")).inventory(kit("iron_sword")).decide().target());
    }

    @Test
    void aBotWithOnlyABowRunsFromACreeperOnIt() {
        assertEquals(Kind.ESCAPE, sit().seen(mob("creeper", 3.5, "c")).inventory(bow()).decide().kind());
        assertEquals(Kind.ESCAPE, sit().seen(mobAt(1.5, "z"), mob("creeper", 3.5, "c")).inventory(bow()).decide().kind());
    }

    @Test
    void aCreeperIsChargedFromPastItsFuseWithASpear() {
        GuardAction action = sit().seen(mob("creeper", 8.5, "c")).inventory(kit("iron_spear", "iron_sword")).decide();
        assertEquals(Kind.FIGHT, action.kind());
        assertEquals("c", action.target());
        assertEquals(M + "iron_spear", action.item());
        assertEquals(Style.LANCE, action.tactic().style());
        assertNull(action.tactic().melee());
    }

    @Test
    void anUnarmedBotEscapesACreeperRatherThanDiggingBesideIt() {
        GuardAction action = sit().seen(mob("creeper", 3.5, "c")).decide();
        assertEquals(Kind.ESCAPE, action.kind());
        assertEquals(List.of("c"), uuids(action.threats()));
    }

    @Test
    void anEscapeFromAChaserThatKeepsUpThrowsAPearlWhenOneIsHeld() {
        Sighting chaser = mob("zombie", 4.5, "z");
        GuardAction plain = sit().seen(chaser).night(false).decide();
        assertEquals(Kind.ESCAPE, plain.kind());
        assertFalse(plain.pearl(), "no pearl held");
        GuardAction pearled = sit().seen(chaser).night(false).inventory(kit("ender_pearl")).decide();
        assertEquals(Kind.ESCAPE, pearled.kind());
        assertTrue(pearled.pearl());
        assertTrue(pearled.reason().contains("pearl"), pearled.reason());
        // a pearl costs 5 health: too hurt to spend it, the run goes on without
        GuardAction hurt = sit().seen(chaser).night(false).health(8.0).canHeal(false).canBurrow(false)
                .inventory(kit("ender_pearl")).decide();
        assertEquals(Kind.ESCAPE, hurt.kind());
        assertFalse(hurt.pearl());
    }

    private static Inventory glider(int pearls) {
        Map<String, Integer> counts = new HashMap<>();
        counts.put(M + "wind_charge", 3);
        counts.put(M + "firework_rocket", 3);
        if (pearls > 0) counts.put(M + "ender_pearl", pearls);
        return new Inventory(counts, 10);
    }

    private static final Glides.Setup OPEN_SKY = new Glides.Setup(true, Glides.SKY_ROOM);

    @Test
    void aHurtBotPressedInMeleeTakesOffWhenItHasWingsChargesAndOpenSky() {
        GuardAction action = sit().seen(mob("zombie", 2.5, "z")).health(4.0).canBurrow(false).canHeal(false)
                .inventory(glider(0)).glide(OPEN_SKY).decide();
        assertEquals(Kind.ESCAPE, action.kind());
        assertTrue(action.glide());
        assertFalse(action.pearl());
        assertTrue(action.reason().contains("glid"), action.reason());
    }

    @Test
    void aGlideIsPreferredToAPearlWhenBothAreHeldBecauseAHurtBotCannotPayThePearl() {
        GuardAction action = sit().seen(mob("zombie", 2.5, "z")).health(4.0).canBurrow(false).canHeal(false)
                .inventory(glider(2)).glide(OPEN_SKY).decide();
        assertTrue(action.glide());
        assertFalse(action.pearl(), "a pearl costs 5 health: not at 4");
    }

    @Test
    void theGlideIsLeftOutWhenOneOfItsConditionsFails() {
        Sit base = sit().seen(mob("zombie", 2.5, "z")).health(4.0).canBurrow(false).canHeal(false).inventory(glider(0));
        assertFalse(base.glide(OPEN_SKY).seen(mob("zombie", 4.5, "z")).decide().glide(), "not yet in melee");
        assertFalse(base.glide(OPEN_SKY).seen(mob("zombie", 2.5, "z")).health(10.0).decide().glide(), "not hurt");
        assertFalse(base.glide(new Glides.Setup(true, 3)).seen(mob("zombie", 2.5, "z")).health(4.0).decide().glide(), "roofed");
        assertFalse(base.glide(new Glides.Setup(false, Glides.SKY_ROOM)).health(4.0).decide().glide(), "no wings");
        assertFalse(base.glide(OPEN_SKY).inventory(kit("ender_pearl")).decide().glide(), "no wind charges");
    }

    @Test
    void aHealthyBotWithBothKeepsThePearlRuleItHad() {
        GuardAction action = sit().seen(mob("zombie", 2.5, "z")).night(false).health(20.0)
                .inventory(glider(1)).glide(OPEN_SKY).decide();
        assertEquals(Kind.ESCAPE, action.kind());
        assertFalse(action.glide(), "the glide is for a hurt bot only");
    }

    @Test
    void aWalkAwayIsNeverAPearl() {
        GuardAction action = sit().seen(mob("zombie", 12.5, "z")).night(false).inventory(kit("ender_pearl")).decide();
        assertEquals(Kind.WALK_AWAY, action.kind());
        assertFalse(action.pearl());
    }

    @Test
    void aWardenOrBossInViewMeansEscapeWhateverItHolds() {
        GuardAction action = sit().seen(mob(), mob("warden", 10.5, "w")).inventory(kit("netherite_sword")).decide();
        assertEquals(Kind.ESCAPE, action.kind());
        assertTrue(action.reason().contains("warden"), action.reason());
        assertEquals("getting away from a warden", action.reason());
    }

    @Test
    void theFightTakesTheNearestTargetItCanFight() {
        Sighting phantom = mob("phantom", 2.5, "p");  // needs a bow
        Sighting zombie = mobAt(5.5, "z");
        GuardAction action = sit().seen(phantom, zombie).inventory(kit("iron_sword")).decide();
        assertEquals(Kind.FIGHT, action.kind());
        assertEquals("z", action.target());
    }

    @Test
    void everyReasonNamesTheNearestMob() {
        // live, Nov 23: "No weapon: walking away." left the owner asking from what
        List<Sit> cases = List.of(
                sit(),
                sit().night(false),
                sit().night(false).seen(mobAt(9.5, null)),
                sit().health(4.0),
                sit().health(4.0).canBurrow(false),
                sit().canBurrow(false),
                sit().base(BASE),
                sit().health(4.0).base(BASE),
                sit().seen(mob(), player()),
                sit().health(4.0).seen(mob(), player()),
                sit().base(BASE).weapons(new Stocked(new Point(21, 64, 0), M + "iron_axe")));
        for (Sit s : cases) assertTrue(s.decide().reason().contains("a zombie"), s.decide().reason());
        assertTrue(sit().seen(mob("evoker")).decide().reason().contains("an evoker"));
    }

    @Test
    void everyActionSaysWhy() {
        for (Sit s : List.of(sit(), sit().inventory(kit("iron_sword")), sit().base(BASE), sit().health(2.0).canBurrow(false))) {
            assertFalse(s.decide().reason().isEmpty());
        }
    }

    @Test
    void autoDefenceNeverFightsAPlayer() {
        // only an owner's attack command may hit a player: the guard sees hostile types only, whoever stands
        // near and whatever the bot holds
        Inventory sword = kit("iron_sword");
        for (double health : new double[] {20.0, 3.0}) {
            assertEquals(Kind.NONE, sit().seen(player("Marc", 2.5)).inventory(sword).health(health).decide().kind());
        }
        GuardAction fight = sit().seen(player(), mob()).inventory(sword).decide();
        assertEquals(Kind.FIGHT, fight.kind());
        assertEquals(mob().uuid(), fight.target());  // the zombie, not Marc
    }

    // --- the mace opener on the guard's own path -----------------------------------------

    private static final Scene ROOM = new Scene(List.of(new Scene.Launch(com.vulpine.mcb.core.body.FightOrder.Lift.WIND, 12.09)),
            com.vulpine.mcb.body.FallDamage.Body.HEALTHY, com.vulpine.mcb.body.FallDamage.HEALTH_FLOOR, null, null, List.of());

    @Test
    void theGuardOpensOnAVindicatorWithAWindSmashWhenTheBodyHasRoom() {
        Inventory kit = kit("mace", "stone_sword", "wind_charge");
        GuardAction fight = sit().seen(mob("vindicator")).inventory(kit).scene(ROOM).decide();
        assertEquals(Kind.FIGHT, fight.kind());
        assertEquals(M + "mace", fight.item());
        assertEquals(Style.SMASH, fight.tactic().style());
        assertEquals(com.vulpine.mcb.core.body.FightOrder.Lift.WIND, fight.tactic().lift());
        assertEquals(M + "stone_sword", fight.tactic().melee());
    }

    @Test
    void theGuardSwingsTheMaceWithNoRoomNoChargeOrNoScene() {
        Inventory kit = kit("mace", "stone_sword", "wind_charge");
        assertNotEquals(Style.SMASH, sit().seen(mob("vindicator")).inventory(kit).scene(Scene.NONE).decide().tactic().style());
        assertNotEquals(Style.SMASH, sit().seen(mob("vindicator")).inventory(kit).decide().tactic().style());
        Inventory noCharge = kit("mace", "stone_sword");
        assertNotEquals(Style.SMASH, sit().seen(mob("vindicator")).inventory(noCharge).scene(ROOM).decide().tactic().style());
    }

    @Test
    void anAllyBesideTheThreatKeepsTheGuardFromSmashingAndOneFarOffDoesNot() {
        Inventory kit = kit("mace", "stone_sword", "wind_charge");
        Sighting foe = mob("vindicator", 4.5, "v");
        GuardAction near = sit().seen(foe, player("Marc", 5.5)).inventory(kit).scene(ROOM).decide();
        assertEquals(Kind.FIGHT, near.kind());
        assertNotEquals(Style.SMASH, near.tactic().style());
        GuardAction far = sit().seen(foe, player("Marc", -3.5)).inventory(kit).scene(ROOM).decide();
        assertEquals(Style.SMASH, far.tactic().style());
    }

    @Test
    void theSceneTakesEachThreatsOwnPlace() {
        // two vindicators: the smash is planned per threat, so the scene's target follows the one being weighed
        Inventory kit = kit("mace", "stone_sword", "wind_charge");
        GuardAction fight = sit().seen(mob("vindicator", 4.5, "a"), mob("vindicator", 6.5, "b")).inventory(kit).scene(ROOM).decide();
        assertEquals(Style.SMASH, fight.tactic().style());
    }

    @Test
    void theActionCarriesWhatItSaw() {
        GuardAction action = sit().seen(mob(), mobAt(2.5, "near")).inventory(kit("iron_sword")).decide();
        assertEquals(List.of("near", mob().uuid()), uuids(action.threats()));
    }

    @Test
    void aRavagerIsFoughtWithTheShieldAlreadyOnTheArm() {
        Map<String, Integer> bag = Map.of(M + "iron_sword", 1);
        Inventory bare = new Inventory(bag, 10);
        Inventory armed = new Inventory(bag, 10, Map.of(), List.of(), new Inventory.Stack(Inventory.OFFHAND_SLOT, M + "shield", 1));
        assertNotEquals(Kind.FIGHT, sit().seen(mob("ravager")).inventory(bare).decide().kind());
        GuardAction action = sit().seen(mob("ravager")).inventory(armed).decide();
        assertEquals(Kind.FIGHT, action.kind());
        assertEquals(Style.MELEE, action.tactic().style());
    }

    // --- cornered: running got no farther from it (issue 147, live run 20261224T000124577636Z)

    private static Sighting spider() {
        return mob("cave_spider", 5.0, "s");
    }

    @Test
    void anUnarmedBotRunsOnceAndThenFightsWithTheToolItHolds() {
        Sit day = sit().night(false).seen(spider()).inventory(kit("iron_pickaxe", "diamond"));
        assertEquals(Kind.ESCAPE, day.decide().kind());
        GuardAction a = day.ran("s").decide();
        assertEquals(Kind.FIGHT, a.kind());
        assertEquals("s", a.target());
        assertEquals(M + "iron_pickaxe", a.item());
        assertEquals(Style.MELEE, a.tactic().style());
        assertEquals("cornered by a cave spider: fighting it with the iron pickaxe", a.reason());
    }

    @Test
    void withNoToolAtAllItUsesItsHands() {
        GuardAction a = sit().night(false).seen(spider()).ran("s").decide();
        assertEquals(Kind.FIGHT, a.kind());
        assertNull(a.item());
        assertEquals("cornered by a cave spider: fighting it with bare hands", a.reason());
    }

    @Test
    void aNewMobIsRunFromEvenWhenAnotherCorneredTheBot() {
        assertEquals(Kind.ESCAPE, sit().night(false).seen(mobAt(3.5, "new"), spider()).ran("s").decide().kind());
    }

    @Test
    void atNightAHoleComesBeforeTheFight() {
        assertEquals(Kind.BURROW, sit().seen(spider()).ran("s").decide().kind());
        assertEquals(Kind.FIGHT, sit().canBurrow(false).seen(spider()).ran("s").decide().kind());
    }

    @Test
    void whatNeitherReachesTheOtherIsLeftBeAndTheJobGoesOn() {
        assertEquals(Kind.NONE, sit().night(false).seen(spider()).ran("s").outOfReach("s").decide().kind());
        // a sword that found no way to it is no better off
        assertEquals(Kind.NONE, sit().night(false).inventory(kit("iron_sword")).seen(spider()).ran("s").outOfReach("s").decide().kind());
        // another mob still counts
        assertEquals("z", sit().night(false).inventory(kit("iron_sword")).seen(spider(), mobAt(8.5, "z")).ran("s").outOfReach("s").decide().target());
    }

    @Test
    void aMobNeverEngagedThatCannotBeRunFromIsLeftBe() {
        assertEquals(Kind.ESCAPE, sit().seen(mob("guardian", 8.5, "g")).decide().kind());
        assertEquals(Kind.NONE, sit().seen(mob("guardian", 8.5, "g")).ran("g").decide().kind());
    }

    @Test
    void aHurtCorneredBotDigsInAndElseMakesItsLastStand() {
        Sit hurt = sit().night(false).health(4).seen(spider()).inventory(kit("iron_sword"));
        assertEquals(Kind.ESCAPE, hurt.decide().kind());  // too close to dig in
        assertEquals(Kind.BURROW, hurt.ran("s").decide().kind());
        GuardAction stand = hurt.canBurrow(false).decide();
        assertEquals(Kind.FIGHT, stand.kind());
        assertEquals(M + "iron_sword", stand.item());
    }

    @Test
    void aWalkThatGotNowhereIsNotTriedAgain() {
        Sighting far = mobAt(9.5, "z");
        assertEquals(Kind.WALK_AWAY, sit().night(false).seen(far).decide().kind());
        assertEquals(Kind.ESCAPE, sit().night(false).seen(far).walked("z").decide().kind());
        assertEquals(Kind.REGROUP, sit().seen(far, player()).decide().kind());
        assertEquals(Kind.ESCAPE, sit().canBurrow(false).seen(far, player()).walked("z").decide().kind());
        assertEquals(Kind.SHELTER, sit().seen(far).base(BASE).decide().kind());
        assertEquals(Kind.ESCAPE, sit().canBurrow(false).seen(far).base(BASE).walked("z").decide().kind());
        assertEquals(Kind.ESCAPE, sit().canBurrow(false).health(4).seen(far).base(BASE).walked("z").decide().kind());
    }

    /** Live (20261224T031254758428Z): it dug itself out, walked back to its job and ran from the same spider, for good. */
    @Test
    void aMobThatIsInTheWayAgainIsFoughtNotRunFromForEver() {
        Sit met = sit().night(false).inventory(kit("iron_pickaxe")).seen(spider()).back("s");
        assertEquals(Kind.FIGHT, met.decide().kind());
        assertEquals("a cave spider in the way again: fighting it with the iron pickaxe", met.decide().reason());
        assertEquals(Kind.NONE, met.outOfReach("s").decide().kind());
        assertEquals(Kind.ESCAPE, sit().night(false).canHeal(false).health(4).seen(spider()).back("s").decide().kind(), "hurt, it still runs");
        assertEquals(Kind.ESCAPE, sit().seen(mob("warden", 8.5, "w")).back("w").decide().kind(), "and always from a warden");
    }

    @Test
    void aCornerCreeperIsHitAndBackedOffFrom() {
        GuardAction a = sit().night(false).seen(mob("creeper", 5.0, "c")).inventory(kit("stone_shovel")).ran("c").decide();
        assertEquals(Style.HIT_AND_BACK, a.tactic().style());
        assertEquals(M + "stone_shovel", a.item());
    }

    @Test
    void anEndermanIsNotLookedInTheEyesFromACorner() {
        assertTrue(Tactics.cornered(Foe.of(M + "enderman"), kit("iron_pickaxe"), false, Scene.NONE).tactic().noGaze());
    }

    @Test
    void theToolThatHitsHardestIsTheOneSwung() {
        assertEquals(M + "diamond_pickaxe", Weapons.improvised(kit("wooden_shovel", "diamond_pickaxe", "stone_pickaxe")));
        assertEquals(M + "netherite_shovel", Weapons.improvised(kit("netherite_shovel", "iron_pickaxe", "netherite_hoe")));
        assertNull(Weapons.improvised(kit("cobblestone")));
    }

    private static Sighting angry(String kind, double x) {
        return new Sighting(kind + "-" + x, M + kind, null, new Point(x, 64.0, 0.5), null, 1.0, true);
    }

    @Test
    void piglinsAreLeftBeUntilOneIsAfterTheBody() {
        for (String kind : List.of("piglin", "zombified_piglin", "enderman")) {
            Sit calm = new Sit().seen(mob(kind)).inventory(kit("iron_sword"));
            assertEquals(Kind.NONE, calm.decide().kind(), kind);
            GuardAction action = new Sit().seen(mob(kind, 3.5, null), angry(kind, 5.5)).inventory(kit("iron_sword")).decide();
            assertEquals(Kind.FIGHT, action.kind(), kind);
            assertEquals(kind + "-5.5", action.target(), "the one that is angry, not the nearer one");
        }
        assertEquals(Kind.NONE, new Sit().seen(angry("wolf", 5.5)).inventory(kit("iron_sword")).decide().kind());
    }

    @Test
    void aGhastOverheadIsShotAndOneOutOfReachLeftToItsFireballs() {
        Sighting high = mob("ghast", 15, 80, 0.5, "g");
        GuardAction action = new Sit().seen(high).inventory(bow("iron_sword")).decide();
        assertEquals(Kind.FIGHT, action.kind());
        assertEquals(Style.SNIPE, action.tactic().style());
        assertEquals(Kind.NONE, new Sit().seen(high).inventory(bow()).outOfReach("g").decide().kind());
        assertEquals(Kind.NONE, new Sit().seen(high).inventory(kit("iron_sword")).decide().kind(), "too far to stand and wait for");
        assertEquals(Style.DEFLECT, new Sit().seen(mob("ghast", 6, 66, 0.5, "g")).inventory(kit("iron_sword")).decide().tactic().style());
    }
}
