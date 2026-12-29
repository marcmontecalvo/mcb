package com.vulpine.mcb.core.combat;

import static com.vulpine.mcb.core.combat.TargetPicker.PLAYER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.combat.Directive.Mode;
import com.vulpine.mcb.core.combat.TargetPicker.End;
import com.vulpine.mcb.core.combat.TargetPicker.Found;
import com.vulpine.mcb.core.combat.TargetPicker.Look;
import com.vulpine.mcb.core.combat.TargetPicker.Person;
import com.vulpine.mcb.core.combat.TargetPicker.Pick;
import com.vulpine.mcb.core.combat.TargetPicker.Row;
import com.vulpine.mcb.core.combat.TargetPicker.Sighting;
import com.vulpine.mcb.core.combat.TargetPicker.Target;
import com.vulpine.mcb.core.combat.TargetPicker.Victim;
import com.vulpine.mcb.core.world.Armor;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Which entity an owner-commanded attack aims at and what ends it (pure rules over a look, the roster and a match view). */
class TargetPickerTest {
    private static final String ZOMBIE = "minecraft:zombie";
    private static final String PILLAGER = "minecraft:pillager";
    private static final String WITCH = "minecraft:witch";
    private static final String EVOKER = "minecraft:evoker";
    private static final String BOT = "MCBot";
    private static final String OVERWORLD = "minecraft:overworld";
    private static final Point HOME = new Point(0.5, 64.0, 0.5);

    // --- fixtures -------------------------------------------------------------------

    private static Point at(double x) {
        return new Point(x, 64.0, 0.5);
    }

    private static Sighting sighting(String type, String uuid, double x, String name) {
        return new Sighting(uuid, type, name, at(x));
    }

    private static Look look(Sighting... seen) {
        return new Look(HOME, List.of(seen));
    }

    private static Person person(String name, String mode, String dimension, boolean invulnerable) {
        return new Person(name, dimension, mode, invulnerable, new Point(30.5, 64.0, 0.5));
    }

    private static Person person(String name) {
        return person(name, "survival", OVERWORLD, false);
    }

    private static List<Person> roster(Person... others) {
        List<Person> all = new ArrayList<>();
        all.add(new Person(BOT, OVERWORLD, "survival", false, HOME));
        all.addAll(List.of(others));
        return all;
    }

    private static Pick find(Target target, Look look, List<Person> roster, String chosen) {
        return TargetPicker.find(target, look, roster, BOT, chosen);
    }

    private static Victim victim(Pick pick) {
        return assertInstanceOf(Found.class, pick).victim();
    }

    private static String uuid(Pick pick) {
        return victim(pick).uuid();
    }

    // --- a player -------------------------------------------------------------------

    @Test
    void aVisiblePlayerIsFoundByNameIgnoringCase() {
        Sighting seen = sighting(PLAYER, "u-1", 5.5, "FlamingChicken");
        Pick found = find(new Target.Player("flamingchicken"), look(seen), roster(person("FlamingChicken")), null);
        assertEquals(new Victim("u-1", PLAYER, at(5.5), "FlamingChicken", true), victim(found));
        assertTrue(victim(found).seen());
    }

    @Test
    void aSightingCarriesItsArmorIntoTheVictim() {
        Armor iron = new Armor(15, 0, 4);
        Sighting armored = new Sighting("u-2", ZOMBIE, null, at(3.5), iron);
        Victim found = victim(find(new Target.Mob(ZOMBIE), look(armored), roster(), null));
        assertEquals(iron, found.armor());
        assertEquals(new Foe(ZOMBIE, iron), found.foe());
        // without it, the unarmored foe
        assertEquals(Armor.NONE, new Sighting("u-3", ZOMBIE, null, at(3.5)).armor());
        assertEquals(Foe.of(ZOMBIE), new Sighting("u-3", ZOMBIE, null, at(3.5)).foe());
        assertEquals(Armor.NONE, new Victim("u", ZOMBIE, HOME, null, true).armor());
        assertEquals(Armor.NONE, new Sighting("u-3", ZOMBIE, null, at(3.5), null).armor());
    }

    @Test
    void aPlayerOutOfSightIsFoundWhereTheRosterHasThem() {
        Victim found = victim(find(new Target.Player("Alex"), look(), roster(person("Alex")), null));
        assertFalse(found.seen());
        assertNull(found.uuid());
        assertEquals(new Point(30.5, 64.0, 0.5), found.at());
    }

    @Test
    void aPlayerWhoLoggedOutIsLost() {
        assertEquals(new End(TargetPicker.LOST),
                find(new Target.Player("Alex"), look(), roster(person("Steve")), null));
    }

    @Test
    void aPlayerInAnotherDimensionIsLost() {
        Person nether = person("Alex", "survival", "minecraft:the_nether", false);
        assertEquals(new End(TargetPicker.LOST), find(new Target.Player("Alex"), look(), roster(nether), null));
    }

    @Test
    void aPlayerWhoCannotBeHurtEndsTheAttack() {
        Sighting seen = sighting(PLAYER, "u-1", 5.5, "Alex");
        for (Person other : List.of(person("Alex", "creative", OVERWORLD, false),
                person("Alex", "spectator", OVERWORLD, false), person("Alex", "survival", OVERWORLD, true))) {
            assertEquals(new End(TargetPicker.INVULNERABLE),
                    find(new Target.Player("Alex"), look(seen), roster(other), null));
        }
        assertTrue(person("Alex").hurtable());
        assertFalse(person("Alex", "creative", OVERWORLD, false).hurtable());
    }

    @Test
    void withoutARosterASeenPlayerIsFoughtAndAnUnseenOneIsLost() {
        Sighting seen = sighting(PLAYER, "u-1", 5.5, "Alex");
        assertInstanceOf(Found.class, find(new Target.Player("Alex"), look(seen), null, null));
        assertEquals(new End(TargetPicker.LOST), find(new Target.Player("Alex"), look(), null, null));
    }

    @Test
    void theBotIsNeverItsOwnTarget() {
        Sighting me = sighting(PLAYER, "u-0", 0.5, BOT);
        assertEquals(new End(TargetPicker.LOST), find(new Target.Player(BOT.toLowerCase()), look(me), roster(), null));
    }

    // --- a mob and the nearest hostile ---------------------------------------------------

    @Test
    void aMobIsTheNearestOfItsType() {
        Look seen = look(sighting(ZOMBIE, "z-far", 20.5, null), sighting(ZOMBIE, "z-near", 4.5, null),
                sighting("minecraft:cow", "c", 1.5, null));
        Victim found = victim(find(new Target.Mob(ZOMBIE), seen, null, null));
        assertEquals("z-near", found.uuid());
        assertEquals(ZOMBIE, found.type());
    }

    @Test
    void noMobOfTheTypeInSightIsLost() {
        assertEquals(new End(TargetPicker.LOST),
                find(new Target.Mob(ZOMBIE), look(sighting("minecraft:cow", "c", 1.5, null)), null, null));
    }

    @Test
    void theNearestHostileSkipsAnimalsPlayersAndWhatIsNeverEngaged() {
        Sighting cow = sighting("minecraft:cow", "c", 1.0, null);
        Sighting friend = sighting(PLAYER, "p", 2.0, "Alex");
        Sighting warden = sighting("minecraft:warden", "w", 3.0, null);
        Sighting zombie = sighting(ZOMBIE, "z", 9.5, null);
        assertEquals("z", uuid(find(new Target.NearestHostile(), look(cow, friend, warden, zombie), null, null)));
        assertEquals(new End(TargetPicker.LOST), find(new Target.NearestHostile(), look(cow, friend), null, null));
    }

    @Test
    void aChosenTargetIsFollowedByItsUuid() {
        Sighting near = sighting(ZOMBIE, "z-near", 4.5, null);
        Sighting far = sighting(ZOMBIE, "z-far", 20.5, null);
        assertEquals("z-far", uuid(find(new Target.Mob(ZOMBIE), look(near, far), null, "z-far")));
        assertEquals(new End(TargetPicker.LOST), find(new Target.Mob(ZOMBIE), look(near), null, "z-far"));
    }

    @Test
    void aVictimLabelIsItsNameElseItsTypeWithoutThePrefix() {
        assertEquals("Bob", new Victim("u", PLAYER, HOME, "Bob", true).label());
        assertEquals("zombie", new Victim("u", ZOMBIE, HOME, null, true).label());
        assertEquals("zombie", new Victim("u", ZOMBIE, HOME, "", true).label());
    }

    // --- an arena hunt: every wave mob, wherever it is in the bounds --------------------------

    /** A match view over plain lists; the fields the picker reads. */
    private record Match(String mode, String state, List<MatchView.Mob> waveMobs,
            List<MatchView.Participant> participants, List<MatchView.TeamMob> teamMobs) implements MatchView {
        @Override
        public int waveIndex() {
            return 0;
        }

        @Override
        public int waves() {
            return 3;
        }
    }

    private static MatchView.Mob mob(String uuid, double x, String type) {
        return new MatchView.Mob(uuid, type, null, at(x), 100.0);
    }

    private static MatchView.Mob ravager(String uuid, double x) {
        return mob(uuid, x, "minecraft:ravager");
    }

    private static Match match(MatchView.Mob... mobs) {
        return new Match("waves", "running", List.of(mobs), List.of(), List.of());
    }

    private static Pick hunt(MatchView match, Look look, String chosen) {
        return TargetPicker.hunt(match, look, chosen, null, null, Set.of(), null, null, FoeWeights.NONE);
    }

    private static Pick hunt(MatchView match, String chosen) {
        return hunt(match, look(), chosen);
    }

    @Test
    void aHuntTakesTheNearestWaveMobHoweverFarItIs() {
        Victim found = victim(hunt(match(ravager("r1", 60.5), ravager("r2", 40.5)), null));
        assertEquals("r2", found.uuid());
        assertEquals("minecraft:ravager", found.type());
        assertEquals(at(40.5), found.at());
        assertFalse(found.seen()); // 40 blocks off: out of sight, so the job walks to it
    }

    @Test
    void aHuntSeesAWaveMobTheBodySees() {
        Look seen = look(sighting("minecraft:ravager", "r1", 6.4, null));
        Victim found = victim(hunt(match(ravager("r1", 6.5)), seen, null));
        assertTrue(found.seen());
        assertEquals(at(6.4), found.at()); // the body's own sight
    }

    @Test
    void aHuntKeepsItsMobWhileItLivesThenTakesTheNextNearest() {
        MatchView.Mob a = ravager("a", 5.5);
        MatchView.Mob b = ravager("b", 9.5);
        assertEquals("b", uuid(hunt(match(a, b), "b")));
        assertEquals("a", uuid(hunt(match(a), "b")));
    }

    @Test
    void aHuntGoesForTheCastersFirst() {
        // Vault raid 20261124T044539Z: sniping the nearest pillager while the witches' splashes went on.
        MatchView.Mob pillager = mob("p", 8.5, PILLAGER);
        assertEquals("w", uuid(hunt(match(pillager, mob("w", 12.5, WITCH)), null)));
        assertEquals("e", uuid(hunt(match(pillager, mob("e", -15.5, EVOKER)), null)));
    }

    @Test
    void aBruteAlreadyOnTheBotComesBeforeAFarCaster() {
        assertEquals("v", uuid(hunt(match(mob("v", 2.5, "minecraft:vindicator"), mob("e", -15.5, EVOKER)), null)));
    }

    @Test
    void aChosenMobGivesWayOnlyToAWorseThreatNearerByItsWeight() {
        MatchView.Mob witch = mob("w", 12.5, WITCH);
        assertEquals("w", uuid(hunt(match(mob("p", 8.5, PILLAGER), witch), "p")));
        assertEquals("w", uuid(hunt(match(mob("p2", 4.5, PILLAGER), witch), "w"))); // kept
    }

    @Test
    void aBruteInTheBotsFaceTakesTheFightFromTheCasterBeingShot() {
        // Raid series 20261128T214146Z: a bot shooting an evoker with a vindicator hitting it from a block away.
        MatchView.Mob evoker = mob("e", 5.5, EVOKER);
        MatchView.Mob brute = mob("v", 2.0, "minecraft:vindicator");
        assertEquals("v", uuid(hunt(match(evoker, brute), "e")));
        MatchView.Mob ravager = ravager("r", -2.0);
        assertEquals("r", uuid(hunt(match(evoker, ravager), "e")));
        assertEquals("v", uuid(hunt(match(evoker, ravager, brute), "e"))); // the nearest of two in its face
    }

    @Test
    void theEvokerComesBeforeTheVexesItKeepsSending() {
        // Raid ladder 20261229T175728Z: the evokers died last, with up to 22 of their vexes about.
        MatchView.Mob evoker = mob("e", 18.5, EVOKER);
        MatchView.Mob vex = mob("x", 3.5, "minecraft:vex");
        assertEquals("e", uuid(hunt(match(vex, evoker), "x")));
        assertEquals("x", uuid(hunt(match(vex, mob("p", 8.5, PILLAGER)), "x"))); // no evoker left: a mob like any other
        MatchView.Mob brute = mob("v", 6.5, "minecraft:vindicator");
        assertEquals("v", uuid(hunt(match(mob("x", 4.5, "minecraft:vex"), brute, mob("e", 30.5, EVOKER)), null)));
        assertEquals("x", uuid(hunt(match(vex, brute, mob("e", 30.5, EVOKER)), null))); // in its face, a vex is still struck first
    }

    @Test
    void aMobThatIsNotYetInTheBotsFaceLeavesTheCasterToBeShot() {
        assertEquals("e", uuid(hunt(match(mob("e", 5.5, EVOKER), mob("z", 4.5, "minecraft:zombie")), "e")));
        assertEquals("e", uuid(hunt(match(mob("e", 9.5, EVOKER), mob("v", 7.0, "minecraft:vindicator")), "e")));
    }

    @Test
    void anAxeAboutToLandIsMetBeforeTheCasterIsShot() {
        assertEquals("v", uuid(hunt(match(mob("e", 5.5, EVOKER), mob("v", 4.5, "minecraft:vindicator")), "e")));
        assertEquals("v", uuid(hunt(match(mob("v", 4.0, "minecraft:vindicator"), mob("w", 5.0, "minecraft:vindicator")), "v")), "the nearer axe keeps the fight");
    }

    @Test
    void anArcherBesideTheBotDoesNotTakeTheFightFromTheCaster() {
        assertEquals("e", uuid(hunt(match(mob("e", 5.5, EVOKER), mob("p", 2.0, PILLAGER)), "e")));
    }

    @Test
    void theMobBeingFoughtInReachIsNotLeftForAnotherAsNear() {
        MatchView.Mob first = mob("v1", 2.5, "minecraft:vindicator");
        MatchView.Mob second = mob("v2", -1.5, "minecraft:vindicator");
        assertEquals("v1", uuid(hunt(match(first, second), "v1")));
    }

    @Test
    void aHuntWaitsBetweenWavesAndEndsWithTheMatch() {
        assertEquals(new TargetPicker.Waiting(), hunt(match(), null));
        for (String over : List.of("won", "lost", "stopped")) {
            assertEquals(new End(over), hunt(new Match("waves", over, List.of(), List.of(), List.of()), null));
        }
        assertEquals(new TargetPicker.NoMatch(), hunt(null, null));
        assertEquals(new TargetPicker.NoMatch(),
                hunt(new Match("tag", "running", List.of(), List.of(), List.of()), null));
        assertEquals(new TargetPicker.NoMatch(),
                hunt(new Match("waves", "building", List.of(), List.of(), List.of()), null));
    }

    @Test
    void waveMobsWithoutAPositionAreNotFoes() {
        MatchView.Mob lost = new MatchView.Mob("z0", ZOMBIE, null, null, 20.0);
        assertEquals(List.of("z"),
                TargetPicker.foes(match(lost, mob("z", 5.5, ZOMBIE)), BOT).stream().map(Row::uuid).toList());
    }

    // --- teams ------------------------------------------------------------------------

    private static MatchView.Participant fighter(String name, String team, double x, boolean alive) {
        return new MatchView.Participant("u-" + name, name, team, alive, at(x));
    }

    private static MatchView.Participant fighter(String name, String team, double x) {
        return fighter(name, team, x, true);
    }

    private static Match contest(String mode, List<MatchView.Mob> mobs, MatchView.Participant... people) {
        return new Match(mode, "running", mobs, List.of(people), List.of());
    }

    private static Match contest(MatchView.Participant... people) {
        return contest("teams", List.of(), people);
    }

    private static Pick huntAs(MatchView status, Look look, String chosen, String bot) {
        return TargetPicker.hunt(status, look, chosen, bot, null, Set.of(), null, null, FoeWeights.NONE);
    }

    @Test
    void aTeamMatchHuntsTheNearestLiveEnemyNeverATeammate() {
        Match status = contest(fighter(BOT, "red", 0.5), fighter("Ann", "red", 2.5), fighter("Bob", "blue", 30.5),
                fighter("Cat", "blue", 10.5), fighter("Dan", "blue", 3.5, false));
        Victim found = victim(huntAs(status, look(), null, BOT));
        assertEquals("u-Cat", found.uuid());
        assertEquals(PLAYER, found.type());
        assertEquals("Cat", found.name());
        assertFalse(found.seen());
    }

    @Test
    void aTeamMatchWithWavesWeighsEnemiesAndMobsTogether() {
        MatchView.Participant me = fighter("mcbot", "red", 0.5); // names match in any case
        MatchView.Participant enemy = fighter("Bob", "blue", 20.5);
        assertEquals("z", uuid(huntAs(contest("teams", List.of(mob("z", 5.5, ZOMBIE)), me, enemy), look(), null, BOT)));
        Look seen = look(sighting(PLAYER, "u-Bob", 19.5, "Bob"));
        Victim found = victim(huntAs(contest(me, enemy), seen, null, BOT));
        assertTrue(found.seen());
        assertEquals(at(19.5), found.at());
    }

    @Test
    void aRaceOrABotOutsideTheTeamsHuntsOnlyWaveMobs() {
        MatchView.Participant me = fighter(BOT, "red", 0.5);
        MatchView.Participant rival = fighter("Bob", "blue", 2.5);
        List<MatchView.Mob> mobs = List.of(mob("z", 30.5, ZOMBIE));
        assertEquals("z", uuid(huntAs(contest("race", mobs, me, rival), look(), null, BOT)));
        assertEquals("z", uuid(huntAs(contest("teams", mobs, rival), look(), null, BOT)));
        assertEquals(new TargetPicker.Waiting(), huntAs(contest(me, fighter("Ann", "red", 1.5)), look(), null, BOT));
    }

    @Test
    void theFoesOfAMatchAreItsWaveMobsAndLiveEnemies() {
        MatchView.Participant offline = new MatchView.Participant("x", "Eve", "blue", true, null);
        Match status = contest("teams", List.of(mob("z", 5.5, ZOMBIE)), fighter(BOT, "red", 0.5),
                fighter("Bob", "blue", 9.5), offline);
        List<Row> rows = TargetPicker.foes(status, BOT);
        assertEquals(List.of("z", "u-Bob"), rows.stream().map(Row::uuid).toList());
        assertEquals(PLAYER, rows.get(1).type());
        assertEquals("Bob", rows.get(1).name());
        assertEquals(List.of("z"),
                TargetPicker.foes(match(mob("z", 5.5, ZOMBIE)), BOT).stream().map(Row::uuid).toList());
    }

    @Test
    void anotherBotIsAFoeOnTheOtherTeamAndNeverOnMine() {
        // Several bots play one match: each reads the same roster with its own name.
        Match status = contest(fighter("MCBot", "red", 0.5), fighter("MCBot2", "red", 1.5),
                fighter("MCBot3", "blue", 12.5));
        assertEquals(List.of("MCBot3"), TargetPicker.foes(status, "MCBot").stream().map(Row::name).toList());
        assertEquals(List.of("MCBot3"), TargetPicker.foes(status, "MCBot2").stream().map(Row::name).toList());
        assertEquals(List.of("MCBot", "MCBot2"),
                TargetPicker.foes(status, "MCBot3").stream().map(Row::name).sorted().toList());
        Victim found = victim(huntAs(status, look(), null, "mcbot2"));
        assertEquals("u-MCBot3", found.uuid());
        assertEquals("MCBot3", found.name());
    }

    // --- allied team mobs (test_arena_allied_mobs.py) ----------------------------------------

    private static MatchView.TeamMob teamMob(String uuid, String team, String type, String name, double x,
            boolean alive) {
        return new MatchView.TeamMob(uuid, team, type, name, at(x), 20.0, alive);
    }

    private static Match withTeamMobs(Match base, List<MatchView.TeamMob> team) {
        return new Match(base.mode(), base.state(), base.waveMobs(), base.participants(), team);
    }

    @Test
    void alliedTeamMobsAreExcludedWhileEnemyTeamMobsAndWaveMobsAreFoes() {
        Match status = withTeamMobs(contest("teams", List.of(mob("wave-1", 15.5, PILLAGER)), fighter(BOT, "red", 0.5)),
                List.of(teamMob("ally-1", "red", "minecraft:skeleton", null, 1.5, true),
                        teamMob("enemy-1", "blue", ZOMBIE, null, 6.5, true)));
        assertEquals(List.of("wave-1", "enemy-1"), TargetPicker.foes(status, BOT).stream().map(Row::uuid).toList());
        Victim found = victim(huntAs(status, look(), null, BOT));
        assertEquals("enemy-1", found.uuid());
        assertEquals(ZOMBIE, found.type());
    }

    @Test
    void enemyTeamWitchesWeighLikeCasters() {
        MatchView.Participant me = fighter(BOT, "red", 0.5);
        MatchView.Participant bob = new MatchView.Participant("u-enemy", "Bob", "blue", true, at(15.5));
        Match status = withTeamMobs(contest("teams", List.of(mob("w-1", 20.5, PILLAGER)), me, bob),
                List.of(teamMob("m-ally", "red", "minecraft:skeleton", "Red Archer", 1.5, true),
                        teamMob("m-enemy-z", "blue", ZOMBIE, null, 8.5, true),
                        teamMob("m-enemy-w", "blue", WITCH, "Blue Hex", 12.5, true)));
        assertEquals(List.of("w-1", "u-enemy", "m-enemy-z", "m-enemy-w"),
                TargetPicker.foes(status, BOT).stream().map(Row::uuid).toList());
        // 12 / 2.5 = 4.8 < 8
        Victim found = victim(huntAs(status, look(), null, BOT));
        assertEquals("m-enemy-w", found.uuid());
        assertEquals("Blue Hex", found.name());
    }

    @Test
    void teamMobsAreIgnoredOutsideTeamsModeOrWithoutPositionTeamOrLife() {
        List<MatchView.Participant> people = List.of(fighter(BOT, "red", 0));
        List<MatchView.Mob> waves = List.of(mob("w-1", 5, ZOMBIE));
        Match race = new Match("race", "running", waves, people,
                List.of(teamMob("m-1", "blue", "minecraft:skeleton", null, 2, true)));
        assertEquals(List.of("w-1"), TargetPicker.foes(race, BOT).stream().map(Row::uuid).toList());
        List<MatchView.TeamMob> team = List.of(
                new MatchView.TeamMob("m-no-team", null, ZOMBIE, null, at(2), 20.0, true),
                teamMob("m-dead", "blue", ZOMBIE, null, 2, false),
                new MatchView.TeamMob("m-no-pos", "blue", ZOMBIE, null, null, 20.0, true),
                teamMob("m-ok", "blue", "minecraft:skeleton", null, 3, true));
        Match teams = new Match("teams", "running", waves, people, team);
        assertEquals(List.of("w-1", "m-ok"), TargetPicker.foes(teams, BOT).stream().map(Row::uuid).toList());
    }

    // --- two enemy players: commit to one, leave it only for a clear reason ---------------------
    // Live series 20261124T164259Z: the bot held the farther of two players for a whole match while the other did the damage.

    /** The bot on blue and Ann and Bob on red, {@code ann} and {@code bob} blocks off along the x axis. */
    private static String duo(double ann, double bob, String chosen, Integer held, Set<String> stuck) {
        Match status = contest(fighter(BOT, "blue", 0.5), fighter("Ann", "red", 0.5 + ann),
                fighter("Bob", "red", 0.5 - bob));
        return uuid(TargetPicker.hunt(status, look(), chosen, BOT, held, stuck, null, null, FoeWeights.NONE));
    }

    private static String duo(double ann, double bob, String chosen, Integer held) {
        return duo(ann, bob, chosen, held, Set.of());
    }

    @Test
    void withNothingChosenTheNearerEnemyIsPicked() {
        assertEquals("u-Ann", duo(10, 14, null, null));
        assertEquals("u-Bob", duo(14, 10, null, null));
    }

    @Test
    void aSlightlyNearerEnemyDoesNotTakeTheTarget() {
        assertEquals("u-Ann", duo(12, 10, "u-Ann", 200));
        assertEquals("u-Bob", duo(10, 12, "u-Bob", 200));
    }

    @Test
    void thePickDoesNotFlipFlopAsTheNearerEnemyChangesEveryLook() {
        String chosen = "u-Ann";
        for (int look = 0; look < 40; look++) {
            boolean odd = look % 2 == 1;
            chosen = duo(odd ? 9.0 : 11.0, odd ? 11.0 : 9.0, chosen, look * 60);
        }
        assertEquals("u-Ann", chosen);
    }

    @Test
    void anEnemyPressingInComesBeforeAChosenOneFurtherThanKeepFar() {
        assertEquals("u-Bob", duo(14, 3.5, "u-Ann", 0));
        assertEquals("u-Ann", duo(14, 5.5, "u-Ann", 0)); // near, not yet pressing
        assertEquals("u-Ann", duo(5.0, 3.5, "u-Ann", 0)); // the chosen one is close too
    }

    @Test
    void aMuchNearerEnemyTakesTheTargetAfterTheHold() {
        assertEquals("u-Bob", duo(20, 8, "u-Ann", TargetPicker.HOLD_TICKS));
        assertEquals("u-Ann", duo(20, 11, "u-Ann", TargetPicker.HOLD_TICKS)); // not twice as near
    }

    @Test
    void aTargetJustPickedIsHeldForAWhile() {
        assertEquals("u-Ann", duo(20, 8, "u-Ann", TargetPicker.HOLD_TICKS - 1));
        assertEquals("u-Bob", duo(20, 8, "u-Ann", null)); // no record of the pick: free
    }

    @Test
    void aChosenEnemyTheBotCannotGetAtIsLeftForTheOther() {
        assertEquals("u-Bob", duo(20, 40, "u-Ann", 0, Set.of("u-Ann")));
        // both out of reach: stay with the one it has rather than swap between them
        assertEquals("u-Ann", duo(20, 40, "u-Ann", 0, Set.of("u-Ann", "u-Bob")));
    }

    @Test
    void aBlockedEnemyIsNotTakenForBeingMuchNearer() {
        assertEquals("u-Ann", duo(20, 8, "u-Ann", TargetPicker.HOLD_TICKS, Set.of("u-Bob")));
    }

    @Test
    void theChosenEnemyDyingHandsOverToTheOtherAtOnce() {
        Match status = contest(fighter(BOT, "blue", 0.5), fighter("Ann", "red", 9.5, false),
                fighter("Bob", "red", -30.5));
        assertEquals("u-Bob",
                uuid(TargetPicker.hunt(status, look(), "u-Ann", BOT, 0, Set.of(), null, null, FoeWeights.NONE)));
    }

    @Test
    void waveMobsKeepTheOldRuleOnlyAWorseThreatDisplacesTheChosen() {
        Match status = match(mob("z1", 20.5, ZOMBIE), mob("z2", 6.5, ZOMBIE));
        Pick kept = TargetPicker.hunt(status, look(), "z1", null, TargetPicker.HOLD_TICKS, Set.of(), null, null,
                FoeWeights.NONE);
        assertEquals("z1", uuid(kept));
    }

    // --- team-aware tactical directives ---------------------------------------------------------
    // A called target weighs like a caster: its distance is divided by FOCUS_WEIGHT. It is never a hard override.

    private static Directive order(Mode mode, String target, String ally, Cell position) {
        return new Directive(mode, target, ally, position, null, null, null, 0, Directive.NEVER);
    }

    private static Directive focusOn(String target) {
        return order(Mode.FOCUS, target, null, null);
    }

    /** The bot on red against Bob and Carl on blue, {@code bob} and {@code carl} blocks off on either side of it. */
    private static String trio(double bob, double carl, String chosen, Integer held, Set<String> stuck,
            Directive directive) {
        Match status = contest(fighter(BOT, "red", 0.5), fighter("Bob", "blue", 0.5 + bob),
                fighter("Carl", "blue", 0.5 - carl));
        return uuid(TargetPicker.hunt(status, look(), chosen, BOT, held, stuck, directive, null, FoeWeights.NONE));
    }

    private static String trio(double bob, double carl, String chosen, Integer held, Directive directive) {
        return trio(bob, carl, chosen, held, Set.of(), directive);
    }

    @Test
    void aCalledTargetIsTakenFromFurtherOffThanTheNearerEnemy() {
        Directive carl = focusOn("carl");
        assertEquals("u-Carl", trio(8, 16, null, null, carl));
        assertEquals("u-Carl", trio(8, 16, "u-Bob", 0, carl)); // the call displaces the foe already chosen, at once
        assertEquals("u-Bob", trio(8, 16, null, null, null)); // no call: the nearer
    }

    @Test
    void aCallIsAWeightNotAnOrderToCrossTheArena() {
        assertEquals("u-Bob", trio(7, 30, null, null, focusOn("carl")));
        assertEquals("u-Carl", trio(7, 30, "u-Carl", 200, focusOn("carl"))); // the called one being fought is kept
    }

    @Test
    void aCallNeverTurnsTheBotsBackOnAnEnemyInItsFace() {
        Directive carl = focusOn("carl");
        assertEquals("u-Bob", trio(3.5, 14, null, null, carl));
        assertEquals("u-Bob", trio(3.5, 14, "u-Carl", 0, carl));
        assertEquals("u-Carl", trio(3.5, 5.5, null, null, carl)); // a brawl, the called one in reach too: the call holds
    }

    @Test
    void aCalledTargetTheBotCannotGetAtIsWeighedLikeAnyOther() {
        assertEquals("u-Bob", trio(8, 12, null, null, Set.of("u-Carl"), focusOn("carl")));
    }

    @Test
    void aCallForAMobTypeWeighsEveryMobOfIt() {
        MatchView.Mob z = mob("z1", 8.5, ZOMBIE);
        MatchView.Mob nearZ = mob("z1", 4.5, ZOMBIE);
        MatchView.Mob p = mob("p1", 16.5, PILLAGER);
        MatchView.Mob p2 = mob("p2", 26.5, PILLAGER);
        Directive pillager = focusOn("pillager");
        assertEquals("p1", uuid(TargetPicker.hunt(match(z, p2, p), look(), "z1", null, null, Set.of(), pillager, null,
                FoeWeights.NONE)));
        assertEquals("z1", uuid(TargetPicker.hunt(match(nearZ, p), look(), null, null, null, Set.of(), pillager, null,
                FoeWeights.NONE)));
    }

    @Test
    void aCallForNobodyAliveChangesNothing() {
        assertEquals("u-Bob", trio(4, 22, null, null, focusOn("Nobody")));
    }

    private static Pick huntOrdered(Match status, String chosen, Directive directive, Map<String, String> claims) {
        return TargetPicker.hunt(status, look(), chosen, BOT, null, Set.of(), directive, claims, FoeWeights.NONE);
    }

    @Test
    void protectTargetsTheFoeNearestToTheAlly() {
        Match status = contest(fighter(BOT, "red", 0.5), fighter("Ann", "red", 20.5), fighter("Bob", "blue", 8.5),
                fighter("Carl", "blue", 21.5));
        assertEquals("u-Carl", uuid(huntOrdered(status, "u-Bob", order(Mode.PROTECT, null, "Ann", null), null)));
    }

    @Test
    void noOrderTurnsTheBotsBackOnAnEnemyInItsFace() {
        Match status = contest(fighter(BOT, "red", 0.5), fighter("Ann", "red", 20.5), fighter("Bob", "blue", 3.5),
                fighter("Carl", "blue", 21.5));
        for (Directive order : List.of(order(Mode.PROTECT, null, "Ann", null),
                order(Mode.HOLD, null, null, new Cell(24, 64, 0)), order(Mode.FLANK, "Carl", null, null),
                order(Mode.SPLIT, null, null, null))) {
            assertEquals("u-Bob", uuid(huntOrdered(status, null, order, Map.of("X", "u-Bob"))), order.mode().wire());
        }
    }

    @Test
    void splitSpreadsBotsAcrossUnclaimedFoes() {
        Match status = contest(fighter(BOT, "red", 0.5), fighter("Bob", "blue", 8.5), fighter("Carl", "blue", 11.5));
        Directive split = order(Mode.SPLIT, null, null, null);
        // Without claims, nearest (Bob) wins; when MCBot2 claims Bob, MCBot switches to Carl
        assertEquals("u-Bob", uuid(huntOrdered(status, null, split, null)));
        assertEquals("u-Carl", uuid(huntOrdered(status, "u-Bob", split, Map.of("MCBot2", "u-Bob"))));
    }

    @Test
    void holdPrefersFoesNearTheAnchor() {
        Match status = contest(fighter(BOT, "red", 0.5), fighter("Bob", "blue", 8.5), fighter("Carl", "blue", 25.5));
        assertEquals("u-Carl", uuid(huntOrdered(status, null, order(Mode.HOLD, null, null, new Cell(24, 64, 0)), null)));
    }

    @Test
    void holdFallsBackToTheAlliesPositionAsAnchor() {
        Match status = contest(fighter(BOT, "red", 0.5), fighter("Ann", "red", 25.0), fighter("Bob", "blue", 8.5),
                fighter("Carl", "blue", 27.5));
        assertEquals("u-Carl", uuid(huntOrdered(status, null, order(Mode.HOLD, null, "ann", null), null)));
    }

    @Test
    void protectWithoutALiveAllyFallsThroughToTheOrdinaryPick() {
        Match status = contest(fighter(BOT, "red", 0.5), fighter("Ann", "red", 20.5, false),
                fighter("Bob", "blue", 8.5), fighter("Carl", "blue", 21.5));
        assertEquals("u-Bob", uuid(huntOrdered(status, null, order(Mode.PROTECT, null, "Ann", null), null)));
    }

    @Test
    void anAllyIsFoundByNameAmongTheLiveParticipants() {
        Match status = contest(fighter(BOT, "red", 0.5), fighter("Ann", "red", 20.5), fighter("Dead", "red", 5.5, false));
        assertEquals(at(20.5), TargetPicker.allyPosition(status, "ann"));
        assertNull(TargetPicker.allyPosition(status, "Dead"));
        assertNull(TargetPicker.allyPosition(status, null));
        assertNull(TargetPicker.allyPosition(null, "Ann"));
    }

    @Test
    void aPackIsTheLiveBotsAfterTheSameTargetAndRivalsAreTheOtherSides() {
        Match teams = contest(fighter(BOT, "red", 0.5), fighter("Ann", "red", 2.5), fighter("Eve", "red", 3.5), fighter("Dead", "red", 4.5, false),
                fighter("Bob", "blue", 8.5), fighter("Gone", "blue", 9.5, false));
        Map<String, String> claims = Map.of("ann", "u-Bob", "Eve", "u-Carl", "Dead", "u-Bob");
        assertEquals(List.of(BOT, "Ann"), TargetPicker.pack(teams, BOT, claims, "u-Bob").stream().map(MatchView.Participant::name).toList());
        assertEquals(List.of(), TargetPicker.pack(null, BOT, claims, "u-Bob"));
        assertEquals(List.of(), TargetPicker.pack(teams, BOT, claims, null));
        assertEquals(List.of("u-Bob"), TargetPicker.rivals(teams, BOT));
        assertEquals(List.of(), TargetPicker.rivals(contest("race", List.of(), fighter(BOT, "red", 0.5), fighter("Bob", "blue", 3.5)), BOT));
        assertEquals(List.of(), TargetPicker.rivals(null, BOT));
    }

    @Test
    void aSideCallsItsLiveFoesNearestFirstEachOnce() {
        Match teams = contest(fighter(BOT, "red", 0.5), fighter("Ann", "red", 2.5), fighter("Carl", "blue", 20.5), fighter("Bob", "blue", 8.5),
                fighter("Gone", "blue", 9.5, false));
        assertEquals(List.of("Bob", "Carl"), TargetPicker.callable(teams, BOT, at(0.5)));
        assertEquals(List.of("Carl", "Bob"), TargetPicker.callable(teams, BOT, null));
    }

    @Test
    void teammatePositionsAreTheLiveOnesOnTheBotsSideNeverItsOwn() {
        Match teams = contest(fighter(BOT, "red", 0.5), fighter("Ann", "red", 2.5), fighter("Bob", "blue", 3.5),
                fighter("Dead", "red", 4.5, false));
        assertEquals(List.of(at(2.5)), TargetPicker.teammatePositions(teams, "mcbot"));
        Match race = contest("race", List.of(), fighter(BOT, "red", 0.5), fighter("Bob", "blue", 3.5));
        assertEquals(List.of(at(3.5)), TargetPicker.teammatePositions(race, BOT)); // a race has no sides
        assertEquals(List.of(), TargetPicker.teammatePositions(null, BOT));
        assertEquals(List.of(), TargetPicker.teammatePositions(teams, null));
        assertEquals(List.of(), TargetPicker.teammatePositions(teams, "Nobody")); // on no side: no teammates in teams
    }

    @Test
    void flankGoalPositionsOffAngleFromTeammates() {
        Cell goal = TargetPicker.flankGoal(new Point(10.5, 64.0, 0.5), new Point(0.5, 64.0, 2.5), List.of(at(4.5)), 5.0);
        assertNotNull(goal);
        assertTrue(goal.x() >= 10); // the ally is west of the target; the goal is east of it
        assertEquals(new Cell(15, 64, 0), goal);
    }

    @Test
    void flankGoalStepsPerpendicularWhenTeammatesAreOnTheTarget() {
        Point target = new Point(10.5, 64.0, 0.5);
        // teammates on the target: step off at right angles to the line from the target to the bot
        Cell goal = TargetPicker.flankGoal(target, new Point(0.5, 64.0, 0.5), List.of(target), 5.0);
        assertEquals(new Cell(10, 64, -5), goal);
        // nowhere to step when the bot is on the target as well
        assertNull(TargetPicker.flankGoal(target, target, List.of(target), 5.0));
        assertNull(TargetPicker.flankGoal(target, HOME, List.of(), 5.0));
    }

    // --- the weighting seam (the squad hook of #77 plugs in here) ------------------------------------

    @Test
    void foeWeightsScaleAFoesPullAndNoneChangesNothing() {
        Match status = match(mob("near", 8.5, ZOMBIE), mob("far", 20.5, ZOMBIE));
        assertEquals("near",
                uuid(TargetPicker.hunt(status, look(), null, null, null, Set.of(), null, null, FoeWeights.NONE)));
        FoeWeights pulled = foe -> foe.equals("far") ? 4.0 : 1.0;
        assertEquals("far", uuid(TargetPicker.hunt(status, look(), null, null, null, Set.of(), null, null, pulled)));
        assertEquals(1.0, FoeWeights.NONE.of("anyone"));
    }

    @Test
    void aSightingAndItsVictimCarryHowHurtTheFoeIs() {
        assertEquals(com.vulpine.mcb.core.world.Entity.HEALTH_UNKNOWN, new Sighting("u", ZOMBIE, null, at(3.5)).health());
        assertEquals(0.4, new Sighting("u", ZOMBIE, null, at(3.5), Armor.NONE, 0.4).health());
        assertEquals(0.4, new Victim("u", ZOMBIE, HOME, null, true, Armor.NONE, 0.4).health());
        assertEquals(com.vulpine.mcb.core.world.Entity.HEALTH_UNKNOWN, new Victim("u", ZOMBIE, HOME, null, true).health());
    }
}
