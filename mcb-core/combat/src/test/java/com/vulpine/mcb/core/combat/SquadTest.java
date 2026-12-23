package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SquadTest {
    private static final String M = "minecraft:";

    private record Status(String mode, List<Mob> waveMobs, List<Participant> participants, List<TeamMob> teamMobs)
            implements MatchView {
        @Override public String state() { return "running"; }
        @Override public int waveIndex() { return 0; }
        @Override public int waves() { return 1; }
    }

    private static Point at(double x) {
        return new Point(x, 64, 0);
    }

    private static MatchView.Participant one(String name, String team, double x, double health) {
        return new MatchView.Participant("u-" + name, name, team, true, at(x), health);
    }

    private static MatchView.Mob mob(String type, double x) {
        return new MatchView.Mob(type, M + type, null, at(x), 20);
    }

    private static Status duel(MatchView.Participant... who) {
        return new Status("teams", List.of(), List.of(who), List.of());
    }

    private static Status raid(List<MatchView.Mob> mobs, MatchView.Participant... who) {
        return new Status("waves", mobs, List.of(who), List.of());
    }

    private static Squad.Brief brief(Map<String, String> roles, String mode, String focus, String leader, Map<String, String> claims) {
        return new Squad.Brief(roles, mode, focus, leader, claims);
    }

    private static final Squad.Brief PLAIN = new Squad.Brief(Map.of(), null, null, null, Map.of());

    // --- no squad ---------------------------------------------------------------------

    @Test
    void aBotWithNoTeamOrNoMatchOrNoPlaceInItFightsForItself() {
        Status match = duel(one("a", "red", 0, 20), one("b", "red", 2, 20), one("x", "blue", 9, 20));
        assertSame(Squad.Plan.NONE, Squad.plan(match, "a", null, null, null));
        assertSame(Squad.Plan.NONE, Squad.plan(null, "a", PLAIN, null, null));
        assertSame(Squad.Plan.NONE, Squad.plan(match, "stranger", PLAIN, null, null));
        assertSame(Squad.Plan.NONE, Squad.plan(match, null, PLAIN, null, null));
        MatchView.Participant dead = new MatchView.Participant("u-a", "a", "red", false, at(0));
        assertSame(Squad.Plan.NONE, Squad.plan(duel(dead, one("b", "red", 2, 20)), "a", PLAIN, null, null));
        assertEquals(1.0, Squad.Plan.NONE.of("anyone"));
    }

    @Test
    void aBotAloneOnItsSideHasNobodyToAgreeWith() {
        Status match = duel(one("a", "red", 0, 20), one("x", "blue", 9, 20));
        assertSame(Squad.Plan.NONE, Squad.plan(match, "a", PLAIN, null, null));
        assertSame(Squad.Plan.NONE, Squad.plan(duel(one("a", null, 0, 20), one("b", null, 1, 20)), "a", PLAIN, null, null));
    }

    // --- the call ---------------------------------------------------------------------

    @Test
    void aTeamCallsOneEnemyTheNearestToThemAllAndEveryMemberHearsTheSame() {
        Status match = duel(one("a", "red", 0, 20), one("b", "red", 10, 20), one("x", "blue", 12, 20), one("y", "blue", -9, 20));
        // x: 12 and 2, mean 7; y: 9 and 19, mean 14
        Squad.Plan a = Squad.plan(match, "a", PLAIN, null, null);
        assertEquals("u-x", a.call());
        assertEquals("u-x", Squad.plan(match, "B", PLAIN, null, null).call());
        assertEquals(Squad.FOCUS_WEIGHT, a.of("u-x"));
        assertEquals(1.0, a.of("u-y"));
    }

    @Test
    void aHurtEnemyIsCalledBeforeAHealthyOneAsFar() {
        Status match = duel(one("a", "red", 0, 20), one("b", "red", 0, 20), one("x", "blue", 8, 20), one("y", "blue", -10, 4));
        assertEquals("u-y", Squad.plan(match, "a", PLAIN, null, null).call());
    }

    @Test
    void theCallHoldsUntilAnotherEnemyIsClearlyBetter() {
        MatchView.Participant a = one("a", "red", 0, 20);
        MatchView.Participant b = one("b", "red", 0, 20);
        assertEquals("u-y", Squad.plan(duel(a, b, one("x", "blue", 8, 20), one("y", "blue", -10, 20)), "a", PLAIN, "u-y", null).call());
        assertEquals("u-x", Squad.plan(duel(a, b, one("x", "blue", 5, 20), one("y", "blue", -10, 20)), "a", PLAIN, "u-y", null).call());
        assertEquals("u-x", Squad.plan(duel(a, b, one("x", "blue", 8, 20)), "a", PLAIN, "u-gone", null).call());
    }

    // --- the peel ---------------------------------------------------------------------

    @Test
    void theNearestHealthyMatePeelsTheFoesOffAHurtOne() {
        List<MatchView.Mob> mobs = List.of(mob("zombie", 11), mob("husk", 30));
        Status match = raid(mobs, one("a", null, 5, 20), one("b", null, 0, 20), one("hurt", null, 9, 6));
        Squad.Plan a = Squad.plan(match, "a", PLAIN, null, null);
        assertEquals("hurt", a.peel());
        assertEquals(Squad.PEEL_WEIGHT, a.of("zombie"));
        assertEquals(1.0, a.of("husk"));
        Squad.Plan b = Squad.plan(match, "b", PLAIN, null, null);
        assertNull(b.peel(), "one peeler is enough");
        assertEquals(1.0, b.of("zombie"));
        assertNull(Squad.plan(match, "hurt", PLAIN, null, null).peel(), "the hurt one looks after itself");
    }

    @Test
    void nobodyPeelsForAHurtMateWithNothingOnIt() {
        Status match = raid(List.of(mob("zombie", 30)), one("a", null, 5, 20), one("hurt", null, 9, 6));
        assertNull(Squad.plan(match, "a", PLAIN, null, null).peel());
    }

    @Test
    void theOtherTeamsMobsArePeeledButNotOurs() {
        Status match = new Status("teams", List.of(), List.of(one("a", "red", 0, 20), one("hurt", "red", 6, 5), one("x", "blue", 40, 20)),
                List.of(new MatchView.TeamMob("theirs", "blue", M + "wolf", null, at(7), 8, true),
                        new MatchView.TeamMob("corpse", "blue", M + "wolf", null, at(7), 0, false),
                        new MatchView.TeamMob("ours", "red", M + "wolf", null, at(7), 8, true)));
        Squad.Plan plan = Squad.plan(match, "a", PLAIN, null, null);
        assertEquals(Squad.PEEL_WEIGHT, plan.of("theirs"));
        assertEquals(1.0, plan.of("ours"));
        assertEquals(1.0, plan.of("corpse"));
    }

    // --- a raid -----------------------------------------------------------------------

    private static final Map<String, String> ROLES = Map.of("van", "vanguard", "bow", "striker", "med", "medic");

    @Test
    void eachRoleGoesForTheFoesItsKitIsFor() {
        List<MatchView.Mob> mobs = List.of(mob("vindicator", 40), mob("pillager", 41), mob("vex", 42));
        Status match = raid(mobs, one("Van", null, 0, 20), one("bow", null, 1, 20), one("med", null, 2, 20));
        Squad.Brief brief = brief(ROLES, null, null, null, Map.of());
        Squad.Plan van = Squad.plan(match, "Van", brief, null, null);
        assertEquals(2.0, van.of("vindicator"));
        assertEquals(1.5, van.of("vex"));
        assertEquals(1.0, van.of("pillager"));
        assertEquals(1.5, Squad.plan(match, "bow", brief, null, null).of("pillager"));
        assertEquals(1.5, Squad.plan(match, "med", brief, null, null).of("vindicator"));
    }

    @Test
    void theVanguardGuardsItsMates() {
        Status match = raid(List.of(mob("zombie", 12), mob("husk", 40)), one("van", null, 0, 20), one("bow", null, 10, 20));
        Squad.Plan van = Squad.plan(match, "van", brief(ROLES, null, null, null, Map.of()), null, null);
        assertEquals(Squad.GUARD_WEIGHT, van.of("zombie"));
        assertEquals(1.0, van.of("husk"));
    }

    @Test
    void theStrikersShareOneCaster() {
        List<MatchView.Mob> mobs = List.of(mob("evoker", 20), mob("witch", 18));
        Status match = raid(mobs, one("bow", null, 0, 20), one("van", null, 2, 20));
        Squad.Plan bow = Squad.plan(match, "bow", brief(ROLES, null, null, null, Map.of()), null, null);
        assertEquals("evoker", bow.call());
        assertEquals(1.5 * Squad.FOCUS_WEIGHT, bow.of("evoker"));
        assertEquals(1.5, bow.of("witch"));
        assertEquals("witch", Squad.plan(match, "bow", brief(ROLES, null, null, null, Map.of()), "witch", null).call(), "kept: not clearly worse");
        assertEquals(1.0, Squad.plan(match, "van", brief(ROLES, null, null, null, Map.of()), null, null).of("evoker"));
    }

    @Test
    void aFoeAMateHasTakenCountsAsFartherButNotTheOneAlreadyBeingFought() {
        Status match = raid(List.of(mob("zombie", 9), mob("husk", 10)), one("a", null, 0, 20), one("b", null, 1, 20));
        Squad.Brief brief = brief(Map.of(), null, null, null, Map.of("b", "zombie"));
        assertEquals(1 / Squad.SPLIT_PENALTY, Squad.plan(match, "a", brief, null, null).of("zombie"), 1e-9);
        assertEquals(1.0, Squad.plan(match, "a", brief, null, "zombie").of("zombie"), "both would leave it for the other");
        assertEquals(1.0, Squad.plan(match, "a", brief(Map.of(), "stack", null, null, Map.of("b", "zombie")), null, null).of("zombie"));
    }

    @Test
    void theStrategysMobTypeIsEveryonesFirst() {
        Status match = raid(List.of(mob("zombie", 9), mob("husk", 10)), one("a", null, 0, 20), one("b", null, 1, 20));
        assertEquals(Squad.FOCUS_WEIGHT, Squad.plan(match, "a", brief(Map.of(), null, M + "husk", null, Map.of()), null, null).of("husk"));
    }

    @Test
    void aStackedSquadLeavesFoesFarFromItsLeaderForLater() {
        List<MatchView.Mob> mobs = List.of(mob("zombie", 5), mob("husk", 30));
        Status match = raid(mobs, one("a", null, 28, 20), one("van", null, 0, 20), one("c", null, 14, 20));
        assertEquals(Squad.FAR_WEIGHT, Squad.plan(match, "a", brief(ROLES, "stack", null, null, Map.of()), null, null).of("husk"),
                "far from the vanguard, who leads");
        assertEquals(1.0, Squad.plan(match, "a", brief(ROLES, "stack", null, "C", Map.of()), null, null).of("husk"), "the named leader");
        assertEquals(Squad.GUARD_WEIGHT, Squad.plan(match, "van", brief(ROLES, "kite", null, null, Map.of()), null, null).of("husk"),
                "the leader measures from the middle of the squad (and guards the mate the husk is on)");
        assertEquals(1.0, Squad.plan(match, "a", brief(ROLES, "spread", null, null, Map.of()), null, null).of("husk"));
    }

    @Test
    void theMedicHealsTheWorstHurtMateInReachAndRunsToOneOutOfIt() {
        List<MatchView.Mob> mobs = List.of(mob("zombie", 40));
        Squad.Brief brief = brief(ROLES, null, null, null, Map.of());
        Squad.Plan near = Squad.plan(raid(mobs, one("med", null, 0, 20), one("van", null, 4, 11), one("bow", null, 3, 15)), "med", brief, null, null);
        assertEquals(new Squad.Heal("u-van", at(4), true), near.heal());
        assertNull(near.runTo());
        Squad.Plan sore = Squad.plan(raid(mobs, one("med", null, 0, 20), one("van", null, 9, 15), one("bow", null, 3, 16)), "med", brief, null, null);
        assertEquals(new Squad.Heal("u-bow", at(3), false), sore.heal(), "a sore mate out of reach is not run to");
        Squad.Plan far = Squad.plan(raid(mobs, one("med", null, 0, 20), one("van", null, 9, 11), one("bow", null, 3, 16)), "med", brief, null, null);
        assertEquals(at(9), far.runTo());
        assertNull(far.heal());
        Squad.Plan gone = Squad.plan(raid(mobs, one("med", null, 0, 20), one("van", null, 30, 5)), "med", brief, null, null);
        assertNull(gone.runTo());
        assertNull(Squad.plan(raid(mobs, one("med", null, 0, 5), one("van", null, 4, 20)), "van", brief, null, null).heal(), "only the medic");
    }

    @Test
    void healthNobodyReportedCountsAsUnhurt() {
        MatchView.Participant quiet = new MatchView.Participant("u-b", "b", null, true, at(1));
        assertEquals(Squad.PLAYER_HEALTH, quiet.health());
        assertNull(Squad.plan(raid(List.of(mob("zombie", 2)), one("a", null, 0, 20), quiet), "a", PLAIN, null, null).peel());
    }
}
