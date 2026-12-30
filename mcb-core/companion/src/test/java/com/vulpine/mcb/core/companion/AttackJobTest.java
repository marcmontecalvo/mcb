package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.FightOrder.Style;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.combat.BossPlan;
import com.vulpine.mcb.core.combat.DefensePolicy;
import com.vulpine.mcb.core.combat.Directive.Mode;
import com.vulpine.mcb.core.combat.Directive;
import com.vulpine.mcb.core.combat.MatchView;
import com.vulpine.mcb.core.combat.Point;
import com.vulpine.mcb.core.combat.TargetPicker.Person;
import com.vulpine.mcb.core.combat.TeamBook;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.Held;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.world.Armor;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.Entity;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The attack job on a scripted body: what it looks at, what it asks the body to do, and how each fight ends it. */
class AttackJobTest {
    private static final String M = "minecraft:";
    private static final String ZOMBIE = M + "zombie", RAVAGER = M + "ravager", PLAYER = M + "player", PILLAGER = M + "pillager";
    private static final String SWORD = M + "iron_sword", BOW = M + "bow", ARROW = M + "arrow";

    /** One fight the body is scripted to end: ok or not, with its report. */
    private record Fight(boolean ok, String reason, FightReport report) {}

    /** A match the arena lookup hands out. */
    private static final class Match implements MatchView {
        final String state;
        final int index;
        final List<Mob> mobs;
        List<Participant> people = List.of();

        Match(String state, int index, Mob... mobs) {
            this.state = state;
            this.index = index;
            this.mobs = List.of(mobs);
        }

        /** The same match with these bodies in it. */
        Match with(Participant... who) {
            people = List.of(who);
            return this;
        }

        @Override public String mode() { return "waves"; }
        @Override public String state() { return state; }
        @Override public int waveIndex() { return index; }
        @Override public int waves() { return 2; }
        @Override public List<Mob> waveMobs() { return mobs; }
        @Override public List<Participant> participants() { return people; }
        @Override public List<TeamMob> teamMobs() { return List.of(); }
    }

    /** A teams match: who is in it, nothing else. */
    private static final class Contest implements MatchView {
        final List<Participant> people;

        Contest(Participant... people) {
            this.people = List.of(people);
        }

        @Override public String mode() { return "teams"; }
        @Override public String state() { return "running"; }
        @Override public int waveIndex() { return 0; }
        @Override public int waves() { return 0; }
        @Override public List<Mob> waveMobs() { return List.of(); }
        @Override public List<Participant> participants() { return people; }
        @Override public List<TeamMob> teamMobs() { return List.of(); }
    }

    private Rig rig;
    private ScriptedBody bot;
    private long ms;
    private TeamBook team;
    private final List<Person> roster = new ArrayList<>();
    private final Deque<MatchView> views = new ArrayDeque<>();
    private final Deque<Fight> fights = new ArrayDeque<>();
    private final Deque<Boolean> walks = new ArrayDeque<>();
    private String arenaHere;
    private boolean arenaKnown = true;
    private DefensePolicy policy = DefensePolicy.DEFAULT;
    private final Map<String, DefensePolicy> policies = new HashMap<>();
    private long cursor;

    @BeforeEach
    void setUp() {
        rig = new Rig();
        team = new TeamBook(() -> ms);
        AttackJob.Arenas arenas = new AttackJob.Arenas() {
            @Override public boolean known(String name) { return arenaKnown; }
            @Override public String at(String bodyId) { return arenaHere; }
            @Override public MatchView match(String name) {
                return views.size() > 1 ? views.poll() : views.peek();
            }
        };
        rig.hub.register(AttackJob.KIND, AttackJob.factory(rig, team, arenas, () -> new ArrayList<>(roster), ItemFacts.vanilla(),
            id -> policies.getOrDefault(id, policy)));
        bot = rig.body("bot", 0.5);
        bot.vitals(Vitals.FULL).inventory(held(SWORD));
        bot.onCall(call -> {
            ActionHandle h = call.handle();
            switch (call.op()) {
                case "fight" -> {
                    Fight f = fights.poll();
                    if (f == null) return;
                    if (f.ok()) h.done("", f.report());
                    else h.fail(f.reason(), "", f.report());
                }
                case "goTo" -> {
                    Boolean ok = walks.poll();
                    if (ok == null || ok) h.done("arrived");
                    else h.fail("no_path", "no way");
                }
                case "eat", "drink", "throwPotion" -> h.done("");
                default -> { }
            }
        });
        cursor = rig.hub.cursor();
    }

    // --- helpers --------------------------------------------------------------------

    private static Inventory held(String... items) {
        Map<String, Integer> counts = new HashMap<>();
        for (String i : items) counts.put(i, 1);
        return new Inventory(counts, 20);
    }

    private static Inventory held(Map<String, Integer> counts) {
        return new Inventory(counts, 20);
    }

    private static FightReport report(int kills, int hits, int crits, double damage, int ticks, double closest) {
        return new FightReport(kills, kills > 0, null, hits, crits, damage, 0, ticks, closest, "");
    }

    private static Fight kill(int hits) {
        return new Fight(true, "", report(1, hits, 0, hits * 4.5, 40, 1));
    }

    private static Fight kill() {
        return kill(4);
    }

    private static Fight fail(String reason, int hits, int ticks) {
        return new Fight(false, reason, new FightReport(0, false, null, hits, 0, hits * 4.5, 0, ticks, 1, reason));
    }

    private static Entity foe(String uuid, String type, double x) {
        return new Entity(uuid, type, x, 64, 0.5, 0.6, 1.8, null, PLAYER.equals(type), PLAYER.equals(type));
    }

    private static Entity foe(String uuid, String type, double x, Entity.Velocity v) {
        return new Entity(uuid, type, x, 64, 0.5, 0.6, 1.8, null, false, false, Set.of(), v);
    }

    private static Match.Mob mob(String uuid, String type, double x) {
        return new MatchView.Mob(uuid, type, null, new Point(x, 64, 0.5), 20);
    }

    private static Person person(String name, double x) {
        return new Person(name, Rig.OVERWORLD, "survival", false, new Point(x, 64, 0.5));
    }

    private static Map<String, Object> target(String key, Object value) {
        return Map.of("target", Map.of(key, value));
    }

    private void seeAlex(double x) {
        rig.seen.add(foe("u-Alex", PLAYER, x));
        roster.add(person("Alex", x));
    }

    /** Runs the job until it ends (or fails the test), returning its final state. */
    private Map<String, Object> run(Map<String, Object> payload) {
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 2000 && "RUNNING".equals(rig.status()); i++) rig.tick();
        assertFalse("RUNNING".equals(rig.status()), "the job never ended: " + rig.state());
        return rig.state();
    }

    private List<FightOrder> orders() {
        return bot.calls().stream().filter(c -> c.op().equals("fight")).map(c -> (FightOrder) c.args().getFirst()).toList();
    }

    private List<Goal.Near> walked() {
        return bot.calls().stream().filter(c -> c.op().equals("goTo")).map(c -> (Goal.Near) c.args().getFirst()).toList();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> steps() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (JobEvent e : rig.hub.events(cursor)) {
            if (e.type().equals("job_step")) out.add((Map<String, Object>) e.data().get("step"));
        }
        return out;
    }

    private static void assertTally(Map<String, Object> state, String outcome, String target, int kills, int hits, int fights) {
        assertEquals(outcome, state.get("outcome"));
        assertEquals(target, state.get("target"));
        assertEquals(kills, state.get("kills"));
        assertEquals(hits, state.get("hits"));
        assertEquals(fights, state.get("fights"));
    }

    // --- a player ---------------------------------------------------------------------

    @Test
    void attackingAPlayerFightsThemWithTheSwordAndSaysSoInItsResult() {
        seeAlex(3.5);
        fights.add(new Fight(true, "", report(1, 4, 2, 18.0, 50, 1)));

        Map<String, Object> state = run(target("player", "Alex"));

        assertEquals("DONE", rig.status());
        assertEquals(Map.of("outcome", "killed", "target", "Alex", "kills", 1, "hits", 4, "damage", 18.0, "crits", 2, "fights", 1),
            Map.of("outcome", state.get("outcome"), "target", state.get("target"), "kills", state.get("kills"),
                "hits", state.get("hits"), "damage", state.get("damage"), "crits", state.get("crits"), "fights", state.get("fights")));
        FightOrder order = orders().getFirst();
        assertEquals("u-Alex", order.entity());
        assertTrue(order.allowPlayer());
        assertEquals(SWORD, order.weapon());
        assertEquals(Style.MELEE, order.tactic().style());
        assertEquals(policy.floorHealth(), order.floor());
        assertEquals(60, order.maxTicks());
        assertNull(order.anchor());
        assertTrue(order.radius() >= 8);
    }

    @Test
    void eachBodyFightsToItsOwnFloor() {
        policies.put("scout", DefensePolicy.DEFAULT.with(Map.of("floor_health", 12)));
        ScriptedBody scout = rig.body("scout", 0.5);
        scout.vitals(Vitals.FULL).inventory(held(SWORD));
        seeAlex(3.5);
        rig.hub.start(new com.vulpine.mcb.core.job.JobRequest("j-bot", AttackJob.KIND, target("player", "Alex")), rig, List.of(bot));
        rig.hub.start(new com.vulpine.mcb.core.job.JobRequest("j-scout", AttackJob.KIND, target("player", "Alex")), rig, List.of(scout));
        rig.ticks(30);

        FightOrder botOrder = orders().getFirst();
        FightOrder scoutOrder = (FightOrder) scout.calls().stream().filter(c -> c.op().equals("fight")).findFirst().orElseThrow()
            .args().getFirst();
        assertEquals(DefensePolicy.DEFAULT.floorHealth(), botOrder.floor());
        assertEquals(12, scoutOrder.floor());
    }

    @Test
    void aMobTargetNeverAllowsAPlayerButANearestHostileOneFollowsTheSameMob() {
        rig.seen.add(foe("z1", ZOMBIE, 3.5));
        fights.add(kill());
        run(target("mob", ZOMBIE));
        assertFalse(orders().getFirst().allowPlayer());
        assertEquals("z1", orders().getFirst().entity());
        assertEquals(200, orders().getFirst().maxTicks());
    }

    @Test
    void theNearestHostileIsFollowedUntilItDiesNotWhicheverIsNearestNow() {
        rig.seen.add(foe("near", ZOMBIE, 3.5));
        rig.seen.add(foe("far", ZOMBIE, 6.5));
        fights.add(fail("timeout", 1, 200));
        fights.add(kill());
        // the other one now stands nearer: the job keeps to the first
        bot.onCall(call -> {
            if (call.op().equals("fight") && orders().size() == 1) rig.seen.add(foe("closer", ZOMBIE, 1.5));
            ActionHandle h = call.handle();
            Fight f = fights.poll();
            if (f.ok()) h.done("", f.report());
            else h.fail(f.reason(), "", f.report());
        });
        run(Map.of());
        assertEquals(List.of("near", "near"), orders().stream().map(FightOrder::entity).toList());
    }

    @Test
    void aPlayerOutOfSightIsWalkedToByTheRosterThenClosedInOn() {
        roster.add(person("Alex", 40.5));
        fights.add(kill());
        // by the time the walk is over the player is in sight
        bot.onCall(call -> {
            ActionHandle h = call.handle();
            if (call.op().equals("goTo")) {
                rig.seen.add(foe("u-Alex", PLAYER, 3.5));
                roster.clear();
                roster.add(person("Alex", 3.5));
                h.done("arrived");
            } else {
                h.done("", fights.poll().report());
            }
        });
        run(target("player", "Alex"));
        assertEquals(1, walked().size());
        assertEquals(new Cell(40, 64, 0), walked().getFirst().centre());
        assertEquals(6, walked().getFirst().radius());
        assertEquals(1, orders().size());
    }

    @Test
    void aTargetThatDiesAsTheFightRunsOutOfTimeIsKilledNotLost() {
        seeAlex(3.5);
        fights.add(new Fight(false, "timeout", new FightReport(1, true, null, 0, 0, 8.0, 8, 201, 14, "timeout")));
        Map<String, Object> state = run(target("player", "Alex"));
        assertEquals("DONE", rig.status());
        assertEquals("killed", state.get("outcome"));
        assertEquals(1, orders().size(), "nothing is shot at the dying body");
    }

    @Test
    void aPlayerWhoLoggedOutEndsTheJobLostAndACreativeOneInvulnerableWithoutAFight() {
        seeAlex(3.5);
        roster.clear();
        Map<String, Object> state = run(target("player", "Alex"));
        assertEquals("DONE", rig.status());
        assertEquals("lost", state.get("outcome"));
        assertTrue(orders().isEmpty());
    }

    @Test
    void aCreativePlayerEndsTheJobInvulnerable() {
        rig.seen.add(foe("u-Alex", PLAYER, 3.5));
        roster.add(new Person("Alex", Rig.OVERWORLD, "creative", false, new Point(3.5, 64, 0.5)));
        Map<String, Object> state = run(target("player", "Alex"));
        assertEquals("invulnerable", state.get("outcome"));
        assertTrue(orders().isEmpty());
    }

    @Test
    void aBodyThatReportsInvulnerableEndsTheJobInvulnerableAfterCountingTheFight() {
        seeAlex(3.5);
        fights.add(fail("invulnerable", 1, 10));
        assertTally(run(target("player", "Alex")), "invulnerable", "Alex", 0, 1, 1);
    }

    @Test
    void aMobOutOfSightEndsLostWhetherNamedOrNot() {
        assertEquals("lost", run(target("mob", ZOMBIE)).get("outcome"));
        rig.job = "j2";
        assertEquals("lost", run(Map.of()).get("outcome"));
        assertTrue(orders().isEmpty());
    }

    /** Told to attack a mob it sees across a field, a bot goes there. */
    @Test
    void aMobAcrossTheFieldIsWalkedToAndFought() {
        rig.seen.add(foe("z1", ZOMBIE, 30.5));
        rig.start("attack", target("mob", ZOMBIE)).ticks(3);
        assertEquals("RUNNING", rig.status(), () -> rig.state().toString());
        assertEquals("zombie, 30 blocks away", rig.state().get("detail"));
        assertTrue(bot.calls().stream().anyMatch(c -> c.op().equals("goTo")), () -> bot.calls().toString());
    }

    @Test
    void aMobFurtherOffThanOneSeesIsLost() {
        rig.seen.add(foe("z2", ZOMBIE, 90.5));
        assertEquals("lost", run(target("mob", ZOMBIE)).get("outcome"));
    }

    // --- how a fight ends -------------------------------------------------------------

    @Test
    void aTargetThatLivesIsFoughtAgainAndTheTallyAddsUp() {
        seeAlex(3.5);
        fights.add(fail("timeout", 2, 60));
        fights.add(new Fight(true, "", report(0, 3, 0, 9.0, 60, 1)));
        fights.add(new Fight(true, "", report(1, 1, 0, 4.5, 20, 1)));
        // a "done" fight with the target alive is just another look
        Map<String, Object> state = run(target("player", "Alex"));
        assertEquals(3, orders().size());
        assertEquals("killed", state.get("outcome"));
        assertEquals(6, state.get("hits"));
        assertEquals(22.5, (double) state.get("damage"), 0.001);
        assertEquals(3, state.get("fights"));
    }

    @Test
    void fiveUnreachableFightsAreNotAGivingUpAndTheSixthKills() {
        seeAlex(3.5);
        for (int i = 0; i < 5; i++) fights.add(fail("unreachable", 0, 5));
        fights.add(kill());
        Map<String, Object> state = run(target("player", "Alex"));
        assertEquals(6, state.get("fights"));
        assertEquals("killed", state.get("outcome"));
    }

    @Test
    void anUnreachableTargetIsWalkedRightUpToAtRadiusTwo() {
        rig.seen.add(foe("z1", ZOMBIE, 3.6));
        fights.add(fail("unreachable", 0, 5));
        fights.add(kill());
        run(target("mob", ZOMBIE));
        assertEquals(1, walked().size());
        assertEquals(2, walked().getFirst().radius());
    }

    @Test
    void aFightThatBreaksOffAtTheFloorEndsLowHealthAndNoFightStartsAtIt() {
        seeAlex(3.5);
        bot.vitals(new Vitals(6, 20, 20, 0));
        assertEquals("low_health", run(target("player", "Alex")).get("outcome"));
        assertTrue(orders().isEmpty());
    }

    @Test
    void aFightThatBreaksOffForHealthEndsLowHealthWithItsTally() {
        seeAlex(3.5);
        fights.add(fail("low_health", 3, 40));
        assertTally(run(target("player", "Alex")), "low_health", "Alex", 0, 3, 1);
    }

    @Test
    void aFightLeftForAFoeThatClosedInPicksAgainAtOnce() {
        rig.seen.add(foe("z1", ZOMBIE, 3.6));
        fights.add(fail("pressed", 0, 5));
        fights.add(kill());
        rig.start(AttackJob.KIND, target("mob", ZOMBIE));
        for (int i = 0; i < AttackJob.DEFEND_WAIT_TICKS && orders().size() < 2; i++) rig.tick();
        assertEquals(2, orders().size(), "it must not stand waiting with a foe in its face");
        assertTrue(walked().isEmpty());
    }

    @Test
    void aCancelledFightCancelsTheJob() {
        seeAlex(3.5);
        fights.add(fail("cancelled:player_stop", 0, 3));
        run(target("player", "Alex"));
        assertEquals("CANCELLED", rig.status());
    }

    @Test
    void aBodyThatMayNotAttackFailsTheJobPlainly() {
        seeAlex(3.5);
        fights.add(new Fight(false, "not_allowed", new FightReport(0, false, null, 0, 0, 0, 0, 0, FightReport.NONE, "not_allowed")));
        run(target("player", "Alex"));
        assertEquals("FAILED", rig.status());
        assertTrue(((String) rig.state().get("detail")).contains("may not attack Alex"));
    }

    @Test
    void aFailedActionWithNoReportCountsAsAFightOfNothing() {
        rig.seen.add(foe("z1", ZOMBIE, 3.5));
        bot.onCall(call -> {
            if (call.op().equals("fight") && orders().size() == 1) call.handle().fail("busy", "x");
            else call.handle().done("", kill().report());
        });
        Map<String, Object> state = run(target("mob", ZOMBIE));
        assertEquals(2, state.get("fights"));
        assertEquals("killed", state.get("outcome"));
    }

    @Test
    void aTimeoutThatRanItsTicksIsNotWaitedOutButAQuickOneIs() {
        rig.seen.add(foe("z1", ZOMBIE, 3.5));
        fights.add(fail("timeout", 1, 200));
        fights.add(fail("timeout", 1, 2));
        fights.add(kill());
        rig.start(AttackJob.KIND, target("mob", ZOMBIE));
        rig.ticks(3);
        assertEquals(2, orders().size(), "no pause after a fight that ran its ticks");
        int before = bot.calls().size();
        rig.ticks(2);
        assertEquals(before, bot.calls().size(), "a fight that ended in 2 ticks leaves the rest of 10 to wait");
    }

    @Test
    void aStalledTimeoutWalksNearerButNotWhenTheTargetWasClosedOnOrHit() {
        rig.seen.add(foe("z1", ZOMBIE, 3.5));
        fights.add(new Fight(false, "timeout", new FightReport(0, false, null, 0, 0, 0, 0, 200, 11.6, "timeout")));
        fights.add(new Fight(false, "timeout", new FightReport(0, false, null, 0, 0, 0, 0, 200, 1.5, "timeout")));
        fights.add(new Fight(false, "timeout", new FightReport(0, false, null, 1, 0, 4.5, 0, 200, 11.6, "timeout")));
        fights.add(new Fight(false, "timeout", new FightReport(0, false, null, 0, 0, 0, 1, 200, 11.6, "timeout")));
        fights.add(kill());
        run(target("mob", ZOMBIE));
        assertEquals(5, orders().size());
        assertEquals(1, walked().size(), "only the first, which never came near, walks");
        assertEquals(2, walked().getFirst().radius());
    }

    // --- refusals ---------------------------------------------------------------------

    @Test
    void aNamedWeaponThatIsNotHeldFailsAndABowWithoutArrowsSaysSo() {
        seeAlex(3.5);
        run(Map.of("target", Map.of("player", "Alex"), "weapon", BOW));
        assertEquals("FAILED", rig.status());
        assertTrue(((String) rig.state().get("detail")).contains("not holding a bow"));

        bot.vitals(Vitals.FULL).inventory(held(BOW, SWORD));
        rig.job = "j2";
        run(Map.of("target", Map.of("player", "Alex"), "weapon", BOW));
        assertTrue(((String) rig.state().get("detail")).contains("no arrows"));
        assertTrue(orders().isEmpty());
    }

    @Test
    void aNamedBowSnipesWithTheSwordAsBackup() {
        seeAlex(3.5);
        bot.inventory(held(Map.of(BOW, 1, SWORD, 1, ARROW, 16)));
        fights.add(kill());
        run(Map.of("target", Map.of("player", "Alex"), "weapon", BOW));
        FightOrder order = orders().getFirst();
        assertEquals(BOW, order.weapon());
        assertEquals(SWORD, order.tactic().melee());
        assertEquals(Style.SNIPE, order.tactic().style());
    }

    // --- a mace smash: the opener on a wind-charge launch -----------------------------

    private static final String MACE = M + "mace";
    private static final String CHARGE = M + "wind_charge";
    private static final String STONE_SWORD = M + "stone_sword";
    private static final String VINDICATOR = M + "vindicator";

    /** Open sky over the body's column: the rise a wind charge gives has room. */
    private void openSky() {
        for (int y = 64; y <= 90; y++) rig.world.set(new Cell(0, y, 0), "minecraft:air");
    }

    private void vindicatorAhead() {
        openSky();
        rig.seen.add(foe("v1", VINDICATOR, 6.5));
    }

    @Test
    void aMaceAndAChargeSmashAVindicatorFromTheAirThenSwingTheSword() {
        vindicatorAhead();
        bot.inventory(held(STONE_SWORD, MACE, CHARGE));
        fights.add(kill(1));
        run(target("mob", VINDICATOR));
        FightOrder order = orders().getFirst();
        assertEquals(MACE, order.weapon(), String.valueOf(order));
        assertEquals(Style.SMASH, order.tactic().style());
        assertEquals(FightOrder.Lift.WIND, order.tactic().lift());
        assertEquals(STONE_SWORD, order.tactic().melee());
    }

    @Test
    void withoutAChargeTheMaceIsSwung() {
        vindicatorAhead();
        bot.inventory(held(STONE_SWORD, MACE));
        fights.add(kill());
        run(target("mob", VINDICATOR));
        assertNotEquals(Style.SMASH, orders().getFirst().tactic().style());
    }

    @Test
    void withoutAMaceTheChargeIsNotThrown() {
        vindicatorAhead();
        bot.inventory(held(STONE_SWORD, CHARGE));
        fights.add(kill());
        run(target("mob", VINDICATOR));
        assertNotEquals(Style.SMASH, orders().getFirst().tactic().style());
    }

    @Test
    void aCeilingTooLowForTheHighLaunchLeavesTheStandingOne() {
        vindicatorAhead();
        rig.world.set(new Cell(0, 73, 0), "minecraft:stone");  // 9 blocks over the feet: the standing launch needs 8
        bot.inventory(held(STONE_SWORD, MACE, CHARGE));
        fights.add(kill(1));
        run(target("mob", VINDICATOR));
        FightOrder order = orders().getFirst();
        assertEquals(Style.SMASH, order.tactic().style());
        assertEquals(FightOrder.Lift.WIND_STAND, order.tactic().lift());
    }

    @Test
    void aCeilingOverTheBodyLeavesNoRoomToRise() {
        vindicatorAhead();
        rig.world.set(new Cell(0, 70, 0), "minecraft:stone");
        bot.inventory(held(STONE_SWORD, MACE, CHARGE));
        fights.add(kill());
        run(target("mob", VINDICATOR));
        assertNotEquals(Style.SMASH, orders().getFirst().tactic().style());
    }

    @Test
    void anUnknownSkyOverTheBodyCountsAsBlocked() {
        vindicatorAhead();
        rig.world.unload(new Cell(0, 70, 0));  // a cell of the column that is not loaded
        bot.inventory(held(STONE_SWORD, MACE, CHARGE));
        fights.add(kill());
        run(target("mob", VINDICATOR));
        assertNotEquals(Style.SMASH, orders().getFirst().tactic().style());
    }
    private FightOrder arenaFight(MatchView.Participant... others) {
        openSky();
        bot.inventory(held(STONE_SWORD, MACE, CHARGE));
        arenaHere = "pit";
        views.add(new Match("running", 0, mob("v1", VINDICATOR, 6.5)).with(others));
        views.add(new Match("won", 1));
        fights.add(kill());
        run(Map.of("target", Map.of("arena", true)));
        return orders().getFirst();
    }
    @Test
    void aTeammateInTheSplashStopsTheSmashAndOneOutsideItDoesNot() {
        assertEquals(Style.SMASH, arenaFight(new MatchView.Participant("u-mate", "mate", "red", true, new Point(20.5, 64, 0.5))).tactic().style());
    }

    @Test
    void aTeammateInTheSplashStopsTheSmash() {
        assertNotEquals(Style.SMASH, arenaFight(new MatchView.Participant("u-mate", "mate", "red", true, new Point(8.5, 64, 0.5))).tactic().style());
    }

    // --- a trident -------------------------------------------------------------------

    private static final String TRIDENT = M + "trident", SKELETON = M + "skeleton";

    /** A sword and a trident in the bag, the trident with the given enchantments, as the body's inventory rows report them. */
    private static Inventory sworded(Map<String, Integer> tridentEnchantments) {
        return new Inventory(Map.of(SWORD, 1, TRIDENT, 1), 20, Map.of(), List.of(new Inventory.Stack(0, SWORD, 1),
            new Inventory.Stack(1, TRIDENT, 1, null, List.of(), tridentEnchantments)));
    }

    // --- wading into water for a Riptide launch -----------------------------------------

    private static final String BUCKET = M + "water_bucket";

    private static Inventory diver(boolean bucket, boolean mace) {
        Map<String, Integer> counts = new HashMap<>(Map.of(SWORD, 1, TRIDENT, 1));
        List<Inventory.Stack> stacks = new ArrayList<>(List.of(new Inventory.Stack(0, SWORD, 1),
            new Inventory.Stack(1, TRIDENT, 1, null, List.of(), Map.of(M + "riptide", 3))));
        if (bucket) { counts.put(BUCKET, 1); stacks.add(new Inventory.Stack(2, BUCKET, 1)); }
        if (mace) { counts.put(MACE, 1); stacks.add(new Inventory.Stack(3, MACE, 1)); }
        return new Inventory(counts, 20, Map.of(), stacks);
    }

    private void pool() {
        rig.world.set(new Cell(3, 63, 0), "minecraft:water[level=0]");
        rig.world.set(new Cell(3, 64, 0), "minecraft:air");
        rig.world.set(new Cell(3, 65, 0), "minecraft:air");
    }

    @Test
    void aDiverDryWithAPoolNearbyWadesInBeforeTheFight() {
        pool();
        rig.seen.add(foe("v1", VINDICATOR, 6.5));
        bot.inventory(diver(true, true));
        fights.add(kill());
        run(target("mob", VINDICATOR));
        assertFalse(walked().isEmpty(), "the body walks to the water first");
        assertEquals(3, walked().getFirst().centre().x());
        assertFalse(orders().isEmpty(), "a body that never gets wet still fights once the wade is given up");
    }

    @Test
    void withoutAPoolTheDiverJustFights() {
        rig.seen.add(foe("v1", VINDICATOR, 6.5));
        bot.inventory(diver(true, true));
        fights.add(kill());
        run(target("mob", VINDICATOR));
        assertFalse(orders().isEmpty());
    }

    @Test
    void withoutABucketOrAMaceThePoolIsIgnored() {
        pool();
        rig.seen.add(foe("v1", VINDICATOR, 6.5));
        bot.inventory(diver(false, true));
        fights.add(kill());
        run(target("mob", VINDICATOR));
        assertFalse(orders().isEmpty());
        assertTrue(walked().isEmpty());
    }

    @Test
    void aLoyaltyTridentInTheBagIsThrownAtASkeleton() {
        rig.seen.add(foe("s1", SKELETON, 3.5));
        bot.inventory(sworded(Map.of(M + "loyalty", 3)));
        fights.add(kill());
        run(target("mob", SKELETON));
        FightOrder order = orders().getFirst();
        assertEquals(Style.THROW, order.tactic().style());
        assertEquals(TRIDENT, order.weapon());
        assertEquals(SWORD, order.tactic().melee(), "the sword meets one that closes in while the trident flies home");
    }

    @Test
    void aPlainTridentInTheBagIsSwungAtASkeleton() {
        rig.seen.add(foe("s1", SKELETON, 3.5));
        bot.inventory(sworded(Map.of()));
        fights.add(kill());
        run(target("mob", SKELETON));
        FightOrder order = orders().getFirst();
        assertEquals(Style.MELEE, order.tactic().style(), "a trident that would not come back is swung, not thrown");
    }

    @Test
    void aNamedLoyaltyTridentIsThrownAndANamedPlainOneSwung() {
        rig.seen.add(foe("z1", ZOMBIE, 3.5));
        bot.inventory(sworded(Map.of(M + "loyalty", 1)));
        fights.add(kill());
        run(Map.of("target", Map.of("mob", ZOMBIE), "weapon", TRIDENT));
        assertEquals(Style.THROW, orders().getFirst().tactic().style());
        assertEquals(TRIDENT, orders().getFirst().weapon());

        rig.seen.clear();
        rig.seen.add(foe("z2", ZOMBIE, 3.5));
        bot.inventory(sworded(Map.of()));
        fights.add(kill());
        rig.job = "j2";
        run(Map.of("target", Map.of("mob", ZOMBIE), "weapon", TRIDENT));
        assertEquals(Style.MELEE, orders().getLast().tactic().style());
        assertEquals(TRIDENT, orders().getLast().weapon());
    }

    /** A player who keeps the gap over two looks is out of reach: a Loyalty trident reaches them as a bow would. */
    private List<Style> stylesAgainstARunnerWith(Inventory kit) {
        seeAlex(6.5);
        bot.inventory(kit);
        List<Double> at = new ArrayList<>(List.of(6.5, 16.5, 26.5, 36.5));
        bot.onCall(call -> {
            ActionHandle h = call.handle();
            double x = at.size() > 1 ? at.remove(0) : at.getFirst();
            rig.seen.clear();
            rig.seen.add(foe("u-Alex", PLAYER, x));
            roster.clear();
            roster.add(person("Alex", x));
            bot.pose(new Pose(x - 6, 64, 0.5, 0, 0, true));
            if (orders().size() >= 4) h.done("", kill().report());
            else h.fail("busy", "", new FightReport(0, false, null, 0, 0, 0, 0, 5, 6, "busy"));
        });
        run(target("player", "Alex"));
        return orders().stream().map(o -> o.tactic().style()).toList();
    }

    @Test
    void aPlayerTheBotCannotCloseOnIsThrownAtWithALoyaltyTrident() {
        List<Style> styles = stylesAgainstARunnerWith(sworded(Map.of(M + "loyalty", 3)));
        assertEquals(Style.MELEE, styles.getFirst());
        assertEquals(Style.THROW, styles.getLast());
    }

    @Test
    void aPlayerTheBotCannotCloseOnIsChasedWithAPlainTridentInTheBag() {
        List<Style> styles = stylesAgainstARunnerWith(sworded(Map.of()));
        assertEquals(List.of(Style.MELEE), styles.stream().distinct().toList(), "nothing in the bag reaches them");
    }

    @Test
    void withNothingToFightWithItFightsBareHanded() {
        rig.seen.add(foe("z1", ZOMBIE, 3.5));
        bot.inventory(Inventory.empty(20));
        fights.add(kill());
        run(target("mob", ZOMBIE));
        FightOrder order = orders().getFirst();
        assertNull(order.weapon());
        assertEquals(Style.MELEE, order.tactic().style());
        assertFalse(order.tactic().crit());
        assertFalse(order.tactic().sweep());
    }

    @Test
    void aWardenIsNeverEngaged() {
        rig.seen.add(foe("w1", M + "warden", 3.5));
        run(target("mob", M + "warden"));
        assertEquals("FAILED", rig.status());
        assertEquals("I won't fight a warden: it is too dangerous", rig.state().get("detail"));
        assertTrue(orders().isEmpty());
    }

    private static Entity hurt(String uuid, String type, double x, double health) {
        return new Entity(uuid, type, x, 64, 0.5, 0.6, 1.8, null, false, false, Set.of(), null, com.vulpine.mcb.core.world.Armor.NONE, health);
    }

    private static Inventory bowAndSword() {
        return new Inventory(Map.of(SWORD, 1, BOW, 1, ARROW, 64), 20, Map.of(), List.of(new Inventory.Stack(0, SWORD, 1),
            new Inventory.Stack(1, BOW, 1), new Inventory.Stack(2, ARROW, 64)));
    }

    @Test
    void anOrderedWitherAtFullHealthIsShotNotWalkedUpTo() {
        rig.seen.add(hurt("w1", M + "wither", 8, 1.0));
        bot.inventory(bowAndSword());
        fights.add(kill());
        Map<String, Object> payload = new HashMap<>(target("mob", M + "wither"));
        payload.put("boss", true);
        run(payload);
        assertEquals(Style.SNIPE, orders().getFirst().tactic().style());
        assertEquals(M + "wither", orders().getFirst().allow());
    }

    @Test
    void anOrderedWitherPoweredUpAtHalfHealthIsFoughtWithTheSword() {
        rig.seen.add(hurt("w1", M + "wither", 4, 0.4));
        bot.inventory(bowAndSword());
        fights.add(kill());
        Map<String, Object> payload = new HashMap<>(target("mob", M + "wither"));
        payload.put("boss", true);
        run(payload);
        assertEquals(SWORD, orders().getFirst().weapon());
        assertEquals(Style.MELEE, orders().getFirst().tactic().style());
    }

    @Test
    void aBuildingWitherIsWaitedOutNotFought() {
        rig.seen.add(hurt("w1", M + "wither", 8, 1.0));
        bot.inventory(bowAndSword());
        fights.add(kill());
        Map<String, Object> payload = new HashMap<>(target("mob", M + "wither"));
        payload.put("boss", true);
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 20; i++) rig.tick();
        assertTrue(orders().isEmpty());
        assertEquals("attacking", rig.state().get("stage"));
    }

    private Map<String, Object> dragonOrder(double x) {
        rig.seen.add(hurt("d1", M + "ender_dragon", x, 1.0));
        bot.inventory(bowAndSword());
        fights.add(kill());
        Map<String, Object> payload = new HashMap<>(target("mob", M + "ender_dragon"));
        payload.put("boss", true);
        return payload;
    }

    @Test
    void aDragonAcrossTheIslandIsWaitedForNotLostAndNotWalkedAfter() {
        rig.start(AttackJob.KIND, dragonOrder(80));
        for (int i = 0; i < 60; i++) rig.tick();
        assertEquals("RUNNING", String.valueOf(rig.status()));
        assertTrue(orders().isEmpty());
        assertTrue(walked().isEmpty(), "a flying dragon comes back round by itself");
    }

    @Test
    void aDragonInBowRangeIsShotFromWhereTheBodyStands() {
        run(dragonOrder(45));
        assertTrue(walked().isEmpty());
        assertEquals(Style.SNIPE, orders().getFirst().tactic().style());
        assertTrue(orders().getFirst().radius() >= 47, "the order must reach the dragon it names");
    }

    /** A body out by the rim of the End's island, the dragon {@code gap} blocks further along. */
    private Map<String, Object> dragonFromTheRim(double gap) {
        rig.dimension = "minecraft:the_end";
        bot.pose(new Pose(55.5, 64, -24.5, 0, 0, true));
        Map<String, Object> payload = dragonOrder(55.5 + gap);
        return payload;
    }

    @Test
    void withTheCrystalsDownTheBodyGoesBackToTheMiddleOfTheIsland() {
        rig.start(AttackJob.KIND, dragonFromTheRim(80));
        for (int i = 0; i < 5; i++) rig.tick();
        assertEquals(1, walked().size());
        Cell to = walked().getFirst().centre();
        assertEquals(20, Math.hypot(to.x() + 0.5, to.z() + 0.5), 1.5, "near the portal the dragon circles, not on it");
        assertTrue(to.x() > 0 && to.z() < 0, "on the body's own side");
        assertTrue(orders().isEmpty());
    }

    @Test
    void theWayBackToTheMiddleComesBeforeAShotFromTheRim() {
        Map<String, Object> payload = dragonFromTheRim(10);
        walksMoveTheBody(true);
        run(payload);
        List<String> ops = bot.calls().stream().map(c -> c.op()).filter(op -> op.equals("goTo") || op.equals("fight")).toList();
        assertEquals(List.of("goTo", "fight"), ops, "a dragon that knocks the body about out there knocks it into the void");
    }

    @Test
    void crystalsStillStandingAreShotBeforeTheWayBack() {
        Map<String, Object> payload = dragonFromTheRim(30);
        rig.seen.add(crystal("c1", 75));
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 5; i++) rig.tick();
        assertEquals("c1", orders().getFirst().entity());
    }

    @Test
    void aBodyThatCannotGetBackShootsFromWhereItStands() {
        Map<String, Object> payload = dragonFromTheRim(30);
        walksMoveTheBody(false);
        run(payload);
        assertEquals("d1", orders().getFirst().entity());
        assertEquals(1, walked().size(), "not walked at again at once");
    }

    @Test
    void aDragonOutsideTheEndHasNoIslandToGoBackTo() {
        Map<String, Object> payload = dragonFromTheRim(30);
        rig.dimension = "minecraft:overworld";
        run(payload);
        assertTrue(walked().isEmpty());
    }

    private static Entity crystal(String uuid, double x) {
        return new Entity(uuid, M + "end_crystal", x, 90, 0.5, 2, 2, null, false, false, Set.of(), null, Armor.NONE,
            Entity.HEALTH_UNKNOWN);
    }

    @Test
    void theNearestEndCrystalIsShotBeforeTheDragonAndItsKillDoesNotEndTheFight() {
        Map<String, Object> payload = dragonOrder(45);
        rig.seen.add(crystal("c-far", 40));
        rig.seen.add(crystal("c-near", 20));
        fights.add(kill());
        fights.add(kill());
        run(payload);
        assertEquals(List.of("c-near", "c-far", "d1"), orders().stream().map(FightOrder::entity).toList());
        assertEquals(Style.SNIPE, orders().getFirst().tactic().style());
        assertTrue(walked().isEmpty());
    }

    @Test
    void crystalsAreShotWhileTheDragonIsOutOfRange() {
        Map<String, Object> payload = dragonOrder(80);
        rig.seen.add(crystal("c1", 20));
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 60; i++) rig.tick();
        assertEquals("RUNNING", String.valueOf(rig.status()));
        assertEquals(List.of("c1"), orders().stream().map(FightOrder::entity).toList());
    }

    @Test
    void aCrystalNoArrowReachesIsGivenUpAfterTheSecondFailureAndTheDragonIsFought() {
        Map<String, Object> payload = dragonOrder(45);
        rig.seen.add(crystal("caged", 20));
        fights.clear();
        fights.add(fail("unreachable", 0, 40));
        fights.add(fail("unreachable", 0, 40));
        fights.add(kill());
        run(payload);
        assertEquals(List.of("caged", "caged", "d1"), orders().stream().map(FightOrder::entity).toList());
        assertEquals(1, walked().size(), "one other stand is tried before the crystal is left alone");
    }

    @Test
    void aCrystalHiddenByItsPillarIsShotFromAStandTowardTheIslandsMiddle() {
        Map<String, Object> payload = dragonOrder(45);
        rig.seen.add(crystal("hidden", 42));
        fights.clear();
        fights.add(fail("unreachable", 0, 20));
        fights.add(kill());
        fights.add(kill());
        run(payload);
        assertEquals(List.of("goTo", "fight"), bot.calls().stream().map(c -> c.op())
            .filter(op -> op.equals("goTo") || op.equals("fight")).skip(1).limit(2).toList());
        double[] stand = BossPlan.crystalStand(42, 90, 0.5, 64);
        assertEquals((int) Math.floor(stand[0]), walked().getFirst().centre().x());
        assertEquals((int) Math.floor(stand[1]), walked().getFirst().centre().z());
        assertEquals(64, walked().getFirst().centre().y(), "no ground is known there, so the body's own height is kept");
    }

    @Test
    void theStandForACrystalIsOnTheGroundThereAndNotInsideTheHill() {
        Map<String, Object> payload = dragonOrder(45);
        double[] stand = BossPlan.crystalStand(42, 90, 0.5, 64);
        int x = (int) Math.floor(stand[0]);
        int z = (int) Math.floor(stand[1]);
        for (int y = 55; y <= 67; y++) rig.world.set(new Cell(x, y, z), "minecraft:end_stone");
        rig.seen.add(crystal("hidden", 42));
        fights.clear();
        fights.add(fail("unreachable", 0, 20));
        fights.add(kill());
        fights.add(kill());
        run(payload);
        assertEquals(new Cell(x, 68, z), walked().getFirst().centre());
    }

    /** Has a walk really move the body to where it was sent, or leave it where it is; fights answer from the queue. */
    private void walksMoveTheBody(boolean arrives) {
        bot.onCall(call -> {
            ActionHandle h = call.handle();
            if (call.op().equals("goTo")) {
                Cell to = ((Goal.Near) call.args().getFirst()).centre();
                if (arrives) bot.pose(new Pose(to.x() + 0.5, 64, to.z() + 0.5, 0, 0, true));
                h.done("arrived");
            } else if (call.op().equals("fight")) {
                Fight f = fights.poll();
                if (f == null) return;
                if (f.ok()) h.done("", f.report());
                else h.fail(f.reason(), "", f.report());
            }
        });
    }

    private static Entity crystal(String uuid, double x, double y) {
        return new Entity(uuid, M + "end_crystal", x, y, 0.5, 2, 2, null, false, false, Set.of(), null, Armor.NONE,
            Entity.HEALTH_UNKNOWN);
    }

    @Test
    void aCrystalBesideTheBodyIsWalkedClearOfBeforeItIsShot() {
        Map<String, Object> payload = dragonOrder(25);
        rig.seen.add(crystal("beside", 3, 64));
        fights.clear();
        fights.add(kill());
        fights.add(kill());
        walksMoveTheBody(true);
        run(payload);
        assertEquals(1, walked().size());
        Cell to = walked().getFirst().centre();
        assertFalse(BossPlan.inBlast(Math.hypot(to.x() + 0.5 - 3, to.z())), "the walk ends out of the blast: " + to);
        assertEquals(List.of("goTo", "fight", "fight"), bot.calls().stream().map(c -> c.op())
            .filter(op -> op.equals("goTo") || op.equals("fight")).toList());
        assertEquals("beside", orders().getFirst().entity());
    }

    @Test
    void aCrystalAtASafeDistanceIsShotBeforeOneWhoseBlastWouldReachTheBody() {
        Map<String, Object> payload = dragonOrder(25);
        rig.seen.add(crystal("beside", 3, 64));
        rig.seen.add(crystal("safe", 30, 64));
        fights.clear();
        fights.add(kill());
        fights.add(kill());
        fights.add(kill());
        walksMoveTheBody(true);
        run(payload);
        assertEquals("safe", orders().getFirst().entity());
        assertEquals("fight", bot.calls().stream().map(c -> c.op())
            .filter(op -> op.equals("goTo") || op.equals("fight")).findFirst().orElseThrow());
    }

    @Test
    void aCrystalTheBodyCannotGetClearOfIsLeftAloneAndTheDragonIsFought() {
        Map<String, Object> payload = dragonOrder(45);
        rig.seen.add(crystal("beside", 3, 64));
        fights.clear();
        fights.add(kill());
        walksMoveTheBody(false);
        run(payload);
        assertEquals(1, walked().size(), "one walk, not one after another");
        assertEquals(List.of("d1"), orders().stream().map(FightOrder::entity).toList());
    }

    private static final String PICK = M + "iron_pickaxe", COBBLE = M + "cobblestone";

    /** A crystal on a pillar at (12, 80, -40) with iron bars all round it, and a body that can build up to it. */
    private Map<String, Object> cagedCrystal(Inventory carried) {
        Map<String, Object> payload = dragonOrder(45);
        bot.inventory(carried);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int y = 79; y <= 82; y++) {
                    if (Math.abs(dx) == 2 || Math.abs(dz) == 2 || y == 82) rig.world.set(new Cell(12 + dx, y, -40 + dz), M + "iron_bars");
                }
            }
        }
        rig.seen.add(new Entity("caged", M + "end_crystal", 12.5, 80, -39.5, 2, 2, null, false, false, Set.of(), null, Armor.NONE,
            Entity.HEALTH_UNKNOWN));
        return payload;
    }

    private static Inventory climber() {
        return new Inventory(Map.of(SWORD, 1, BOW, 1, ARROW, 64, PICK, 1, COBBLE, 64), 20, Map.of(), List.of(
            new Inventory.Stack(0, SWORD, 1), new Inventory.Stack(1, BOW, 1), new Inventory.Stack(2, ARROW, 64),
            new Inventory.Stack(3, PICK, 1), new Inventory.Stack(4, COBBLE, 64)));
    }

    /** Climbs, digs and walks work (or the climbs do not); returns the order things were done in. */
    private List<String> openTheCage(Map<String, Object> payload, boolean climbs) {
        List<String> done = new ArrayList<>();
        bot.onCall(call -> {
            ActionHandle h = call.handle();
            switch (call.op()) {
                case "goTo" -> {
                    if (call.args().getFirst() instanceof Goal.StandOn up) {
                        done.add("climb");
                        Cell to = up.cells().first();
                        assertEquals(new Cell(12, 79, -37), to, "beside the pillar, toward the island's middle");
                        if (climbs) bot.pose(new Pose(to.x() + 0.5, to.y(), to.z() + 0.5, 0, 0, true));
                        if (climbs) h.done("arrived"); else h.fail("no_path", "no way");
                        return;
                    }
                    Cell to = ((Goal.Near) call.args().getFirst()).centre();
                    done.add("walk");
                    bot.pose(new Pose(to.x() + 0.5, 64, to.z() + 0.5, 0, 0, true));
                    h.done("arrived");
                }
                case "breakBlock" -> {
                    Cell bars = (Cell) call.args().getFirst();
                    done.add("break " + bars.y());
                    rig.world.set(bars, M + "air");
                    h.done("");
                }
                case "fight" -> {
                    FightOrder order = (FightOrder) call.args().getFirst();
                    done.add("shoot " + order.entity());
                    if (order.entity().equals("caged")) {
                        Pose p = bot.pose();
                        assertFalse(BossPlan.inBlast(Math.sqrt(Math.pow(p.x() - 12.5, 2) + Math.pow(p.y() - 80, 2) + Math.pow(p.z() + 39.5, 2))));
                        assertEquals(12.5, p.x(), 1.0, "straight out from the gap");
                    }
                    h.done("", kill().report());
                }
                default -> { }
            }
        });
        run(payload);
        return done;
    }

    @Test
    void aCrystalBehindBarsIsBuiltUpToOpenedAndShotFromTheGround() {
        assertEquals(List.of("climb", "break 79", "break 80", "break 81", "walk", "shoot caged", "shoot d1"),
            openTheCage(cagedCrystal(climber()), true));
    }

    @Test
    void aCrystalAnArrowReachesIsShotBeforeTheOneBehindBars() {
        Map<String, Object> payload = cagedCrystal(climber());
        rig.seen.add(crystal("open", 30, 64));
        assertEquals(List.of("shoot open", "climb"), openTheCage(payload, true).subList(0, 2));
    }

    @Test
    void aCageTheBodyCannotClimbToIsLeftAfterTheSecondTry() {
        assertEquals(List.of("climb", "climb", "shoot d1"), openTheCage(cagedCrystal(climber()), false));
    }

    @Test
    void aBodyThatWouldNotSurviveTheFallFromTheCageShootsTheDragonInsteadOfClimbing() {
        bot.vitals(new Vitals(8, 20, 20, 0));
        assertEquals(List.of("shoot d1"), openTheCage(cagedCrystal(climber()), true));
    }

    @Test
    void aHurtClimberEatsFirstAndThenClimbs() {
        Map<String, Object> payload = cagedCrystal(new Inventory(Map.of(SWORD, 1, BOW, 1, ARROW, 64, PICK, 1, COBBLE, 64,
            M + "cooked_beef", 8), 20, Map.of(), List.of(new Inventory.Stack(0, SWORD, 1), new Inventory.Stack(1, BOW, 1),
            new Inventory.Stack(2, ARROW, 64), new Inventory.Stack(3, PICK, 1), new Inventory.Stack(4, COBBLE, 64),
            new Inventory.Stack(5, M + "cooked_beef", 8))));
        bot.vitals(new Vitals(8, 20, 10, 0));
        List<String> ops = new ArrayList<>();
        bot.onCall(call -> {
            ops.add(call.op());
            if (call.op().equals("eat")) bot.vitals(new Vitals(20, 20, 20, 5));
            if (!call.op().equals("goTo")) call.handle().done("");
        });
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 200 && !ops.contains("goTo"); i++) rig.tick();
        assertEquals(List.of("eat", "goTo"), ops);
    }

    @Test
    void aClimbTheBodyWasNotReadyForDoesNotCountAgainstTheCage() {
        Map<String, Object> payload = cagedCrystal(climber());
        int[] climbs = {0};
        bot.onCall(call -> {
            if (call.op().equals("goTo") && ++climbs[0] <= 3) call.handle().fail("cancelled", "settling");
        });
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 200; i++) rig.tick();
        assertEquals(4, climbs[0]);
        assertTrue(orders().isEmpty(), "the cage is still being climbed to");
    }

    @Test
    void aDragonThatPerchesWhileTheBodyIsAtACageWaitsUntilItsCrystalIsShot() {
        Map<String, Object> payload = cagedCrystal(climber());
        List<String> ops = new ArrayList<>();
        bot.onCall(call -> {
            ActionHandle h = call.handle();
            if (call.op().equals("goTo") && call.args().getFirst() instanceof Goal.StandOn up) {
                ops.add("climb");
                Cell to = up.cells().first();
                bot.pose(new Pose(to.x() + 0.5, to.y(), to.z() + 0.5, 0, 0, true));
                rig.seen.removeIf(e -> e.uuid().equals("d1"));
                rig.seen.add(perched(3));
                h.done("arrived");
            } else if (call.op().equals("breakBlock")) {
                ops.add("break");
                rig.world.set((Cell) call.args().getFirst(), M + "air");
                h.done("");
            } else {
                ops.add(call.op());
                if (!call.op().equals("goTo")) return;
                Cell to = ((Goal.Near) call.args().getFirst()).centre();
                bot.pose(new Pose(to.x() + 0.5, 64, to.z() + 0.5, 0, 0, true));
                h.done("arrived");
            }
        });
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 60; i++) rig.tick();
        assertEquals(List.of("climb", "break", "break", "break", "goTo", "fight"), ops);
        assertEquals("caged", orders().getFirst().entity());
    }

    @Test
    void withoutAPickaxeOrBlocksTheCrystalBehindBarsIsLeftAloneAndNoArrowIsWasted() {
        assertEquals(List.of("shoot d1"), openTheCage(cagedCrystal(bowAndSword()), true));
    }

    @Test
    void aCrystalBeyondBowRangeIsWalkedTowardOnceAndNotForEver() {
        Map<String, Object> payload = dragonOrder(80);
        rig.seen.add(crystal("far", 90));
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 60; i++) rig.tick();
        assertEquals("RUNNING", String.valueOf(rig.status()));
        assertEquals(1, walked().size(), "the stand did not bring it in range: it is not walked to again");
        assertTrue(orders().isEmpty());
    }

    @Test
    void withNoBowNoCrystalIsWalkedToward() {
        Map<String, Object> payload = dragonOrder(80);
        rig.seen.add(crystal("far", 90));
        bot.inventory(new Inventory(Map.of(SWORD, 1), 20, Map.of(), List.of(new Inventory.Stack(0, SWORD, 1))));
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 60; i++) rig.tick();
        assertTrue(walked().isEmpty());
    }

    @Test
    void withNoBowTheCrystalsAreLeftAlone() {
        Map<String, Object> payload = dragonOrder(20);
        rig.seen.add(crystal("c1", 20));
        bot.inventory(new Inventory(Map.of(SWORD, 1), 20, Map.of(), List.of(new Inventory.Stack(0, SWORD, 1))));
        run(payload);
        assertEquals("d1", orders().getFirst().entity());
    }

    @Test
    void aPerchedDragonIsWalkedToAndFoughtWithTheSword() {
        Map<String, Object> payload = dragonOrder(45);
        rig.seen.clear();
        rig.seen.add(new Entity("d1", M + "ender_dragon", 3, 64, 0.5, 0.6, 1.8, null, false, false,
            Set.of(Entity.PERCHED), null, Armor.NONE, 1.0));
        run(payload);
        assertEquals(SWORD, orders().getFirst().weapon());
        assertEquals(Style.MELEE, orders().getFirst().tactic().style());
    }

    private static Entity perched(double x) {
        return new Entity("d1", M + "ender_dragon", x, 64, 0.5, 0.6, 1.8, null, false, false, Set.of(Entity.PERCHED), null,
            Armor.NONE, 1.0);
    }

    @Test
    void aPerchedDragonFarOffIsWalkedToTheReachOfItsHeadAndNoPearlIsThrownAtIt() {
        Map<String, Object> payload = dragonOrder(45);
        bot.inventory(new Inventory(Map.of(SWORD, 1, BOW, 1, ARROW, 64, PEARL, 8), 20, Map.of(), List.of(
            new Inventory.Stack(0, SWORD, 1), new Inventory.Stack(1, BOW, 1), new Inventory.Stack(2, ARROW, 64),
            new Inventory.Stack(3, PEARL, 8))));
        rig.seen.clear();
        rig.seen.add(perched(45));
        bot.onCall(call -> { });
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 5; i++) rig.tick();
        assertTrue(pearlHops().isEmpty(), "a pearl lands inside it");
        assertEquals(BossPlan.PERCH_REACH, walked().getFirst().radius(), "its head and wings throw back whoever walks into it");
    }

    @Test
    void thePerchedDragonTheSwordCannotReachIsNotWalkedInto() {
        Map<String, Object> payload = dragonOrder(45);
        rig.seen.clear();
        rig.seen.add(perched(14));
        fights.clear();
        fights.add(fail("unreachable", 0, 47));
        fights.add(kill());
        run(payload);
        assertEquals(BossPlan.PERCH_REACH, walked().getFirst().radius());
    }

    @Test
    void theWalkToAPerchedDragonStopsWhenItTakesOff() {
        Map<String, Object> payload = dragonOrder(45);
        rig.seen.clear();
        rig.seen.add(perched(45));
        bot.onCall(call -> { });
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 20; i++) rig.tick();
        assertEquals(1, walked().size());
        assertTrue(orders().isEmpty());
        rig.seen.clear();
        rig.seen.add(hurt("d1", M + "ender_dragon", 45, 1.0));
        for (int i = 0; i < 20; i++) rig.tick();
        assertEquals(Style.SNIPE, orders().getFirst().tactic().style(), "it is shot again, not walked after");
    }

    @Test
    void theWalkToAPerchedDragonStopsWhenTheBodyIsHurtOnTheWay() {
        Map<String, Object> payload = dragonOrder(45);
        rig.seen.clear();
        rig.seen.add(perched(45));
        bot.onCall(call -> { });
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 20; i++) rig.tick();
        bot.vitals(new Vitals(6, 20, 20, 0));
        for (int i = 0; i < 20; i++) rig.tick();
        assertEquals("recovering", rig.state().get("stage"));
    }

    @Test
    void aFlyingDragonThatGotAwayIsNotWalkedAfter() {
        Map<String, Object> payload = dragonOrder(45);
        fights.clear();
        fights.add(fail("unreachable", 0, 40));
        fights.add(kill());
        run(payload);
        assertEquals(2, orders().size());
        assertTrue(walked().isEmpty());
    }

    @Test
    void aBossFightBrokenOffForHealthBacksAwayAndHealsInsteadOfEnding() {
        rig.seen.add(hurt("w1", M + "wither", 8, 1.0));
        bot.inventory(bowAndSword());
        bot.vitals(new Vitals(6, 20, 20, 0));
        fights.add(kill());
        Map<String, Object> payload = new HashMap<>(target("mob", M + "wither"));
        payload.put("boss", true);
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 60; i++) rig.tick();
        assertEquals("RUNNING", rig.status());
        assertTrue(orders().isEmpty());
        assertEquals("recovering", rig.state().get("stage"));
    }

    @Test
    void aBossFighterHurtUnderFireReachesForTheGoldenAppleNotTheBeef() {
        rig.seen.add(hurt("w1", M + "wither", 8, 1.0));
        bot.inventory(new Inventory(Map.of(SWORD, 1, BOW, 1, ARROW, 64, M + "golden_apple", 4, M + "cooked_beef", 8), 20,
            Map.of(), List.of(new Inventory.Stack(0, SWORD, 1), new Inventory.Stack(1, BOW, 1),
                new Inventory.Stack(2, ARROW, 64), new Inventory.Stack(3, M + "golden_apple", 4),
                new Inventory.Stack(4, M + "cooked_beef", 8))));
        bot.vitals(new Vitals(6, 20, 18, 0));
        fights.add(kill());
        Map<String, Object> payload = new HashMap<>(target("mob", M + "wither"));
        payload.put("boss", true);
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 10; i++) rig.tick();
        var meals = bot.calls().stream().filter(c -> c.op().equals("eat")).toList();
        assertFalse(meals.isEmpty());
        assertEquals(M + "golden_apple", meals.getFirst().args().getFirst());
    }

    @Test
    void aRecoveredBossFighterGoesBackIn() {
        rig.seen.add(hurt("w1", M + "wither", 8, 1.0));
        bot.inventory(bowAndSword());
        bot.vitals(new Vitals(6, 20, 20, 0));
        fights.add(kill());
        Map<String, Object> payload = new HashMap<>(target("mob", M + "wither"));
        payload.put("boss", true);
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 40; i++) rig.tick();
        bot.vitals(Vitals.FULL);
        for (int i = 0; i < 400; i++) rig.tick();
        assertEquals(1, orders().size());
        assertEquals(Style.SNIPE, orders().getFirst().tactic().style());
    }

    private void beatTheWitherWithered(Inventory.Stack... extra) {
        rig.seen.add(hurt("w1", M + "wither", 8, 1.0));
        Map<String, Integer> counts = new HashMap<>(Map.of(SWORD, 1, BOW, 1, ARROW, 64));
        List<Inventory.Stack> stacks = new ArrayList<>(List.of(new Inventory.Stack(0, SWORD, 1),
            new Inventory.Stack(1, BOW, 1), new Inventory.Stack(2, ARROW, 64)));
        for (Inventory.Stack s : extra) {
            counts.put(s.item(), s.count());
            stacks.add(s);
        }
        bot.inventory(new Inventory(counts, 20, Map.of(), stacks));
        bot.vitals(new Vitals(18, 20, 20, 0, List.of(new Vitals.Effect(M + "wither", 1, 800)), 0, 0));
        fights.add(kill());
        Map<String, Object> payload = new HashMap<>(target("mob", M + "wither"));
        payload.put("boss", true);
        rig.start(AttackJob.KIND, payload);
        for (int i = 0; i < 300 && orders().isEmpty(); i++) rig.tick();
        assertEquals(1, orders().size());
        rig.seen.clear();
    }

    @Test
    void aWonBossFightIsNotOverUntilTheWitheringIsCured() {
        beatTheWitherWithered(new Inventory.Stack(3, M + "milk_bucket", 1));
        for (int i = 0; i < 40; i++) rig.tick();
        var drinks = bot.calls().stream().filter(c -> c.op().equals("drink")).toList();
        assertFalse(drinks.isEmpty());
        assertEquals("milk", drinks.getFirst().args().getFirst());
        assertEquals("RUNNING", rig.status());
        assertEquals("recovering", rig.state().get("stage"));
        bot.vitals(Vitals.FULL);
        for (int i = 0; i < 60; i++) rig.tick();
        assertEquals("DONE", rig.status());
        assertEquals("killed", rig.state().get("outcome"));
    }

    @Test
    void withNoMilkTheWinnerWaitsTheWitheringOut() {
        beatTheWitherWithered();
        for (int i = 0; i < 60; i++) rig.tick();
        assertEquals("RUNNING", rig.status());
        bot.vitals(new Vitals(9, 20, 20, 0));
        for (int i = 0; i < 60; i++) rig.tick();
        assertEquals("killed", rig.state().get("outcome"));
    }

    @Test
    void aWinnerWhoDiesOfTheWitheringHasStillKilledTheBoss() {
        beatTheWitherWithered();
        for (int i = 0; i < 60; i++) rig.tick();
        rig.hub.died("bot", "minecraft:wither");
        assertEquals("DONE", rig.status());
        assertEquals("killed", rig.state().get("outcome"));
        assertEquals("died", steps().getLast().get("action"), "the death is on the record");
        assertEquals(true, rig.state().get("died"), "and in the result");
    }

    @Test
    void aWinnerWithNoWitheringIsDoneAtOnce() {
        beatTheWitherWithered();
        bot.vitals(Vitals.FULL);
        for (int i = 0; i < 40; i++) rig.tick();
        assertEquals("killed", rig.state().get("outcome"));
        assertFalse(rig.state().containsKey("died"));
    }

    @Test
    void aBossOrderNamesOnlyAPlannedBoss() {
        rig.seen.add(foe("w1", M + "warden", 3.5));
        Map<String, Object> payload = new HashMap<>(target("mob", M + "warden"));
        payload.put("boss", true);
        run(payload);
        assertEquals("FAILED", rig.status());
        assertTrue(orders().isEmpty());
    }

    @Test
    void aWitherWithoutAnOrderIsStillAvoided() {
        rig.seen.add(hurt("w1", M + "wither", 8, 1.0));
        run(target("mob", M + "wither"));
        assertEquals("FAILED", rig.status());
        assertTrue(orders().isEmpty());
    }

    @Test
    void aBadTargetIsABadRequest() {
        var two = Map.<String, Object>of("target", Map.of("mob", ZOMBIE, "player", "Alex"));
        assertThrows(IllegalArgumentException.class, () -> rig.hub.start(new com.vulpine.mcb.core.job.JobRequest("k", AttackJob.KIND, two), rig, List.of(bot)));
        var blank = Map.<String, Object>of("target", Map.of("player", " "));
        assertThrows(IllegalArgumentException.class, () -> rig.hub.start(new com.vulpine.mcb.core.job.JobRequest("k", AttackJob.KIND, blank), rig, List.of(bot)));
    }

    // --- progress ---------------------------------------------------------------------

    @Test
    void itSaysWhatItIsDoingWhileItFights() {
        seeAlex(3.5);
        rig.start(AttackJob.KIND, target("player", "Alex"));
        rig.tick();
        assertEquals("attacking", rig.state().get("stage"));
        assertTrue(((String) rig.state().get("detail")).contains("Alex"));
    }

    @Test
    void eachFightIsAStep() {
        seeAlex(3.5);
        fights.add(kill());
        run(target("player", "Alex"));
        Map<String, Object> step = steps().getFirst();
        assertEquals("fight", step.get("action"));
        assertEquals(SWORD, step.get("weapon"));
        assertEquals(PLAYER, step.get("target_type"));
        assertEquals(true, step.get("ok"));
        assertEquals(1, step.get("kills"));
        assertEquals(4, step.get("hits"));
    }

    // --- arenas -----------------------------------------------------------------------

    @Test
    void anArenaHuntFightsEveryWaveMobWhereverItIsAndEndsWithTheMatch() {
        views.add(new Match("running", 0, mob("r1", RAVAGER, 3.5)));
        views.add(new Match("running", 1));
        views.add(new Match("won", 2));
        rig.seen.add(foe("r1", RAVAGER, 3.5));
        fights.add(kill());
        Map<String, Object> state = run(target("arena", "vault"));
        assertEquals("won", state.get("outcome"));
        assertEquals("vault", state.get("target"));
        assertEquals(2, state.get("waves_cleared"));
        assertEquals(2, state.get("waves"));
        assertEquals(1, state.get("kills"));
        FightOrder order = orders().getFirst();
        assertEquals("r1", order.entity());
        assertFalse(order.allowPlayer());
        assertEquals(0, order.floor());
        assertEquals(32, order.radius());
        assertFalse(order.tactic() == null || order.tactic().style() == null);
    }

    @Test
    void aWaveMobTooFarToSeeIsWalkedTowardFirst() {
        views.add(new Match("running", 0, mob("r1", RAVAGER, 40.5)));
        views.add(new Match("running", 0, mob("r1", RAVAGER, 3.5)));
        views.add(new Match("won", 2));
        rig.seen.add(foe("r1", RAVAGER, 3.5));
        // the first look sees nothing of it
        List<Entity> there = new ArrayList<>(rig.seen);
        rig.seen.clear();
        bot.onCall(call -> {
            if (call.op().equals("goTo")) rig.seen.addAll(there);
            call.handle().done("", kill().report());
        });
        run(target("arena", "vault"));
        assertEquals(new Cell(40, 64, 0), walked().getFirst().centre());
    }

    @Test
    void aWaveMobInReachTheSensorMissesIsFoughtWithoutAWalk() {
        bot.pose(new Pose(0.5, 64, 0.5, 0, 0, true));
        views.add(new Match("running", 0, mob("p1", PILLAGER, 15.5)));
        views.add(new Match("won", 2));
        fights.add(kill(3));
        run(target("arena", "vault"));
        assertTrue(walked().isEmpty());
        assertEquals("p1", orders().getFirst().entity());
        assertEquals(32, orders().getFirst().radius());
    }

    @Test
    void betweenWavesItWaitsAndEatsWhenHungry() {
        bot.vitals(new Vitals(20, 20, 6, 0)).inventory(held(Map.of(SWORD, 1, M + "cooked_beef", 8)));
        views.add(new Match("running", 0));
        views.add(new Match("won", 2));
        rig.start(AttackJob.KIND, target("arena", "vault"));
        rig.tick();
        assertEquals("waiting", rig.state().get("stage"));
        assertEquals("vault: the next wave", rig.state().get("detail"));
        assertEquals("eat", bot.calls().getFirst().op());
        rig.ticks(40);
        assertEquals("DONE", rig.status());
    }

    @Test
    void betweenWavesItFetchesTheTotemsTheEvokersDropped() {
        bot.pose(new Pose(0.5, 64, 0.5, 0, 0, true));
        rig.lying.add(new Drop("d1", M + "emerald", 1, 3.5, 64, 0.5));
        rig.lying.add(new Drop("d2", M + "totem_of_undying", 1, 9.5, 64, 0.5));
        walks.add(false); // no way to it: left alone after that
        views.add(new Match("running", 0));
        for (int i = 0; i < 6; i++) views.add(new Match("running", 0));
        views.add(new Match("won", 2));
        run(target("arena", "vault"));
        assertEquals(List.of(new Cell(9, 64, 0)), walked().stream().map(Goal.Near::centre).toList());
    }

    @Test
    void aTotemAMateIsNearerToIsTheMates() {
        bot.pose(new Pose(0.5, 64, 0.5, 0, 0, true));
        rig.lying.add(new Drop("d2", M + "totem_of_undying", 1, 9.5, 64, 0.5));
        views.add(new Match("running", 0).with(new MatchView.Participant("u-ann", "Ann", null, true, new Point(8.5, 64, 0.5))));
        views.add(new Match("won", 2));
        run(target("arena", "vault"));
        assertTrue(walked().isEmpty());
    }

    @Test
    void anArenaNamedByTrueIsTheOneTheBotStandsIn() {
        arenaHere = "duel";
        views.add(new Match("won", 2));
        assertEquals("duel", run(target("arena", true)).get("target"));
    }

    @Test
    void anArenaHuntOutsideAnyArenaOrMatchFailsPlainly() {
        run(target("arena", true));
        assertEquals("FAILED", rig.status());
        assertTrue(((String) rig.state().get("detail")).contains("not in an arena"));
    }

    @Test
    void anArenaWithNoMatchFailsAndAnUnknownOneIsNamed() {
        run(target("arena", "vault"));
        assertEquals("FAILED", rig.status());
        assertTrue(((String) rig.state().get("detail")).contains("runs no match"));

        arenaKnown = false;
        rig.job = "j2";
        run(target("arena", "vault"));
        assertEquals("unknown_arena", rig.state().get("reason"));
    }

    @Test
    void aTeamMatchHuntsOnlyTheEnemyPlayers() {
        views.add(new Contest(
            new MatchView.Participant("u-Bob", "Bob", "red", true, new Point(3.5, 64, 0.5)),
            new MatchView.Participant("u-Ann", "Ann", "blue", true, new Point(5.5, 64, 0.5)),
            new MatchView.Participant("u-bot", "bot", "red", true, new Point(0.5, 64, 0.5))));
        team.set(Map.of("red", List.of("Bob", "bot"), "blue", List.of("Ann")), "duel", "teams", "m1", List.of(), Map.of());
        rig.seen.add(foe("u-Ann", PLAYER, 5.5));
        rig.seen.add(foe("u-Bob", PLAYER, 3.5));
        fights.add(kill());
        bot.onCall(call -> {
            call.handle().done("", kill().report());
            views.clear();
            views.add(new Match("won", 0));
        });
        run(target("arena", "duel"));
        assertEquals("u-Ann", orders().getFirst().entity());
        assertTrue(orders().getFirst().allowPlayer());
    }

    private String firstTarget(boolean solo) {
        views.add(new Match("running", 0, mob("near", "minecraft:zombie", 8.5), mob("taken", "minecraft:husk", 7.5)).with(
            new MatchView.Participant("u-Bob", "Bob", null, true, new Point(1.5, 64, 0.5)),
            new MatchView.Participant("u-bot", "bot", null, true, new Point(0.5, 64, 0.5))));
        team.set(Map.of("coop", List.of("Bob", "bot")), "duel", "waves", "m1", solo ? List.of("coop") : List.of(), Map.of());
        team.claim("Bob", "taken", "husk", "duel", rig.now);
        bot.onCall(call -> {
            call.handle().done("", kill().report());
            views.clear();
            views.add(new Match("won", 0));
        });
        run(target("arena", "duel"));
        return orders().getFirst().entity();
    }

    @Test
    void aSquadLeavesAMateTheFoeItHasTaken() {
        assertEquals("near", firstTarget(false));
    }

    @Test
    void aSoloTeamsBotTakesTheNearestWhoeverHasClaimedIt() {
        assertEquals("taken", firstTarget(true));
    }

    /** The bot fights "a"; then Bob, with "b" on him, is near death. */
    private void mateFallsDuringAFight(boolean solo) {
        MatchView.Participant me = new MatchView.Participant("u-bot", "bot", null, true, new Point(0.5, 64, 0.5));
        Match.Mob[] mobs = {mob("a", "minecraft:zombie", 5.5), mob("b", "minecraft:husk", 13.5)};
        views.add(new Match("running", 0, mobs).with(me, new MatchView.Participant("u-Bob", "Bob", null, true, new Point(12.5, 64, 0.5))));
        team.set(Map.of("coop", List.of("Bob", "bot")), "duel", "waves", "m1", solo ? List.of("coop") : List.of(), Map.of());
        bot.onCall(call -> { });
        rig.start(AttackJob.KIND, target("arena", "duel"));
        rig.ticks(25);
        assertEquals(List.of("a"), orders().stream().map(FightOrder::entity).toList(), "an unhurt mate breaks off nothing");
        views.clear();
        views.add(new Match("running", 0, mobs).with(me, new MatchView.Participant("u-Bob", "Bob", null, true, new Point(12.5, 64, 0.5), 6)));
        rig.ticks(60);
    }

    @Test
    void aFightIsBrokenOffOnceForAMateNearDeath() {
        mateFallsDuringAFight(false);
        assertEquals(List.of("a", "b"), orders().stream().map(FightOrder::entity).toList());
        assertEquals(AttackJob.FIGHT_TICKS, orders().getLast().maxTicks());
        assertEquals("RUNNING", rig.status());
    }

    /** A medic with splashes to spare fights a zombie; its mate Bob stands at {@code x} with {@code health}. */
    private List<String> medicsOps(double x, double health) {
        Inventory.Stack splash = new Inventory.Stack(3, "minecraft:splash_potion", 5, "minecraft:healing",
            List.of(new Vitals.Effect("minecraft:instant_health", 0, 1)));
        bot.inventory(new Inventory(Map.of(SWORD, 1, "minecraft:splash_potion", 5), 20, Map.of(), List.of(splash)));
        MatchView.Participant me = new MatchView.Participant("u-bot", "bot", null, true, new Point(0.5, 64, 0.5));
        Match.Mob zombie = mob("a", "minecraft:zombie", -9.5);
        views.add(new Match("running", 0, zombie).with(me, new MatchView.Participant("u-Bob", "Bob", null, true, new Point(x, 64, 0.5))));
        team.set(Map.of("coop", List.of("Bob", "bot")), "duel", "waves", "m1", List.of(), Map.of("bot", "medic"));
        bot.onCall(call -> {
            if (!"fight".equals(call.op())) call.handle().done("");
        });
        rig.start(AttackJob.KIND, target("arena", "duel"));
        rig.ticks(15);
        views.clear();
        views.add(new Match("running", 0, zombie).with(me, new MatchView.Participant("u-Bob", "Bob", null, true, new Point(x, 64, 0.5), health)));
        rig.ticks(40);
        return bot.calls().stream().map(c -> c.op()).toList();
    }

    @Test
    void theMedicBreaksOffToHealAMateInReachOnceTillThatShows() {
        assertEquals(List.of("fight", "throwPotion", "fight"), medicsOps(4.5, 9));
    }

    @Test
    void theMedicDoesNotBreakOffForASoreMate() {
        assertEquals(List.of("fight"), medicsOps(4.5, 15));
    }

    @Test
    void aSoloTeamsBotFightsOnWhateverHappensToItsMate() {
        mateFallsDuringAFight(true);
        assertEquals(List.of("a"), orders().stream().map(FightOrder::entity).toList());
    }

    /** The match lists players by name; the fleet's "default" body plays as MCBot, so the job asks for its name. */
    @Test
    void aTeamMatchFindsTheBotsSideByItsPlayerNameNotItsBodyId() {
        rig.names.put("bot", "MCBot");
        views.add(new Contest(
            new MatchView.Participant("u-Bob", "Bob", "red", true, new Point(3.5, 64, 0.5)),
            new MatchView.Participant("u-Ann", "Ann", "blue", true, new Point(5.5, 64, 0.5)),
            new MatchView.Participant("u-MCBot", "MCBot", "red", true, new Point(0.5, 64, 0.5))));
        team.set(Map.of("red", List.of("Bob", "MCBot"), "blue", List.of("Ann")), "duel", "teams", "m1", List.of(), Map.of());
        rig.seen.add(foe("u-Ann", PLAYER, 5.5));
        rig.seen.add(foe("u-Bob", PLAYER, 3.5));
        bot.onCall(call -> {
            call.handle().done("", kill().report());
            views.clear();
            views.add(new Match("won", 0));
        });
        run(target("arena", "duel"));
        assertEquals("u-Ann", orders().getFirst().entity());
    }

    /** The team book keys members by player name: the tactic op directs MCBot, and MCBot's claim is what mates see. */
    @Test
    void theDirectiveAndTheClaimGoUnderThePlayerName() {
        rig.names.put("bot", "MCBot");
        views.add(new Contest(
            new MatchView.Participant("u-Ann", "Ann", "blue", true, new Point(3.5, 64, 0.5)),
            new MatchView.Participant("u-Bob", "Bob", "blue", true, new Point(5.5, 64, 0.5)),
            new MatchView.Participant("u-MCBot", "MCBot", "red", true, new Point(0.5, 64, 0.5))));
        team.set(Map.of("red", List.of("MCBot", "mate"), "blue", List.of("Ann", "Bob")), "duel", "teams", "m1", List.of(), Map.of());
        rig.seen.add(foe("u-Ann", PLAYER, 3.5));
        rig.seen.add(foe("u-Bob", PLAYER, 5.5));
        team.direct("MCBot", new Directive(Mode.FOCUS, "u-Bob", null, null, null, null, "t", 0, Directive.NEVER));
        List<Set<String>> claimed = new ArrayList<>();
        bot.onCall(call -> {
            claimed.add(team.claimsFor("mate", rig.now).keySet());
            views.clear();
            views.add(new Match("won", 0));
            call.handle().done("", kill().report());
        });
        run(target("arena", "duel"));
        assertEquals("u-Bob", orders().getFirst().entity(), "the focus on Bob holds over the nearer Ann");
        assertEquals(List.of(Set.of("MCBot")), claimed);
        assertTrue(team.claimsFor("mate", rig.now).isEmpty(), "the claim is let go with the job");
    }

    @Test
    void aFlankGoesAroundTheTargetFromTheTeammatesNamedInTheMatch() {
        rig.names.put("bot", "MCBot");
        views.add(new Contest(
            new MatchView.Participant("u-Ann", "Ann", "blue", true, new Point(10.5, 64, 0.5)),
            new MatchView.Participant("u-Bob", "Bob", "red", true, new Point(-2.5, 64, 0.5)),
            new MatchView.Participant("u-MCBot", "MCBot", "red", true, new Point(0.5, 64, 0.5))));
        team.set(Map.of("red", List.of("MCBot", "Bob"), "blue", List.of("Ann")), "duel", "teams", "m1", List.of(), Map.of());
        rig.seen.add(foe("u-Ann", PLAYER, 10.5));
        team.direct("MCBot", new Directive(Mode.FLANK, null, null, null, null, null, "t", 0, Directive.NEVER));
        rig.start(AttackJob.KIND, target("arena", "duel"));
        rig.ticks(3);
        assertFalse(walked().isEmpty(), "the bot walks to the flank before it fights");
        assertTrue(walked().getFirst().centre().x() > 10, "the flank cell is past Ann, away from Bob");
    }

    @Test
    void aBodyWithNoPlayerFailsAtOnceWithTheReason() {
        rig.dimensions.put("bot", null);
        run(target("arena", "duel"));
        assertEquals("FAILED", rig.status());
        assertEquals("no_player", rig.state().get("reason"));
        assertTrue(orders().isEmpty());
    }

    @Test
    void aBodyAskedToAttackItsOwnPlayerNameEndsLostWithoutAFight() {
        rig.names.put("bot", "MCBot");
        roster.add(person("MCBot", 0.5));
        assertEquals("lost", run(target("player", "MCBot")).get("outcome"));
        assertTrue(orders().isEmpty());
    }

    // --- looking again ------------------------------------------------------------------

    @Test
    void aTeamFightAgainstAPlayerLooksEveryHalfMinuteTick() {
        seeAlex(3.5);
        team.direct("bot", new Directive(Mode.KITE, null, null, null, null, null, "t", 0, Directive.NEVER));
        fights.add(kill());
        run(target("player", "Alex"));
        assertEquals(60, orders().getFirst().maxTicks());
    }

    @Test
    void aPlayerTheBotCannotCloseOnIsShotNotChased() {
        seeAlex(6.5);
        bot.inventory(held(Map.of(BOW, 1, SWORD, 1, ARROW, 16)));
        // the player runs: the gap holds over two looks
        List<Double> at = new ArrayList<>(List.of(6.5, 16.5, 26.5, 36.5));
        bot.onCall(call -> {
            ActionHandle h = call.handle();
            double x = at.size() > 1 ? at.remove(0) : at.getFirst();
            rig.seen.clear();
            rig.seen.add(foe("u-Alex", PLAYER, x));
            roster.clear();
            roster.add(person("Alex", x));
            bot.pose(new Pose(x - 6, 64, 0.5, 0, 0, true));
            if (orders().size() >= 4) h.done("", kill().report());
            else h.fail("busy", "", new FightReport(0, false, null, 0, 0, 0, 0, 5, 6, "busy"));
        });
        run(target("player", "Alex"));
        List<Style> styles = orders().stream().map(o -> o.tactic().style()).toList();
        assertEquals(Style.MELEE, styles.getFirst());
        assertEquals(Style.SNIPE, styles.getLast());
    }

    @Test
    void aNamedWeaponOverridesTheRunnerLogic() {
        seeAlex(6.5);
        bot.inventory(held(Map.of(BOW, 1, SWORD, 1, ARROW, 16)));
        fights.add(fail("timeout", 0, 60));
        fights.add(kill());
        run(Map.of("target", Map.of("player", "Alex"), "weapon", SWORD));
        assertEquals(List.of(Style.MELEE, Style.MELEE), orders().stream().map(o -> o.tactic().style()).toList());
    }

    // --- directives ---------------------------------------------------------------------

    @Test
    void focusThenKiteSwitchesTheWeaponAndTheClaimIsReleasedAtTheEnd() {
        bot.inventory(held(Map.of(BOW, 1, SWORD, 1, ARROW, 16)));
        views.add(new Contest(
            new MatchView.Participant("u-Ann", "Ann", "blue", true, new Point(5.5, 64, 0.5)),
            new MatchView.Participant("u-Bob", "Bob", "blue", true, new Point(3.5, 64, 0.5)),
            new MatchView.Participant("u-bot", "bot", "red", true, new Point(0.5, 64, 0.5))));
        team.set(Map.of("red", List.of("bot", "mate"), "blue", List.of("Ann", "Bob")), "duel", "teams", "m1", List.of(), Map.of());
        rig.seen.add(foe("u-Ann", PLAYER, 5.5));
        rig.seen.add(foe("u-Bob", PLAYER, 3.5));
        team.direct("bot", new Directive(Mode.FOCUS, "u-Bob", null, null, null, null, "t", 0, Directive.NEVER));
        bot.onCall(call -> {
            ActionHandle h = call.handle();
            if (orders().size() == 1) {
                assertEquals(Set.of("bot"), team.claimsFor("mate", rig.now).keySet());
                team.direct("bot", new Directive(Mode.KITE, null, null, null, null, null, "t", 0, Directive.NEVER));
                h.fail("timeout", "", new FightReport(0, false, null, 0, 0, 0, 0, 60, 5, "timeout"));
            } else {
                views.clear();
                views.add(new Match("won", 0));
                h.done("", kill().report());
            }
        });
        run(target("arena", "duel"));
        assertEquals(List.of("u-Bob", "u-Bob"), orders().stream().map(FightOrder::entity).toList());
        assertEquals(Style.MELEE, orders().get(0).tactic().style());
        assertEquals(Style.KITE, orders().get(1).tactic().style());
        assertEquals(List.of("u-Ann", "u-Bob"), orders().get(1).group().rivals());
        assertTrue(team.claimsFor("mate", rig.now).isEmpty(), "the claim is let go with the job");
    }

    /** Three bots after Ann, a claim each for the two others; the last to see the fight begins it. */
    private FightOrder hunting(boolean solo, double botAt) {
        views.add(new Contest(
            new MatchView.Participant("u-Ann", "Ann", "blue", true, new Point(5.5, 64, 0.5)),
            new MatchView.Participant("u-Bob", "Bob", "red", true, new Point(1.5, 64, 0.5)),
            new MatchView.Participant("u-Cat", "Cat", "red", true, new Point(2.5, 64, 0.5)),
            new MatchView.Participant("u-bot", "bot", "red", true, new Point(botAt, 64, 0.5))));
        team.set(Map.of("red", List.of("bot", "Bob", "Cat"), "blue", List.of("Ann")), "duel", "teams", "m1", solo ? List.of("red") : List.of(), Map.of());
        team.claim("Bob", "u-Ann", "Ann", "duel", 0);
        team.claim("Cat", "u-Ann", "Ann", "duel", 0);
        rig.seen.add(foe("u-Ann", PLAYER, 5.5));
        fights.add(fail("timeout", 0, 60));
        rig.start(AttackJob.KIND, target("arena", "duel"));
        for (int i = 0; i < 20 && orders().isEmpty(); i++) rig.tick();
        return orders().getFirst();
    }

    @Test
    void aBotIsToldWhoHuntsTheSamePlayerWithIt() {
        assertEquals(List.of("u-Bob", "u-Cat"), hunting(false, 0.5).group().pack());
    }

    @Test
    void aTeamOnItsOwnHuntsAsNoPack() {
        assertEquals(List.of(), hunting(true, 0.5).group().pack());
    }

    @Test
    void aBotToldToKiteNeverWalksUpToAFoeFarOff() {
        bot.inventory(held(Map.of(BOW, 1, SWORD, 1, ARROW, 16)));
        team.direct("bot", new Directive(Mode.KITE, null, null, null, null, null, "t", 0, Directive.NEVER));
        for (double x : new double[] {50.5, 28.5}) {
            views.clear();
            views.add(new Contest(new MatchView.Participant("u-Ann", "Ann", "blue", true, new Point(x, 64, 0.5)),
                new MatchView.Participant("u-bot", "bot", "red", true, new Point(0.5, 64, 0.5))));
            rig.seen.clear();
            rig.seen.add(foe("u-Ann", PLAYER, x));
            if (x > 40) {
                rig.start(AttackJob.KIND, target("arena", "duel"));
                rig.ticks(60);
                assertTrue(orders().isEmpty());
            }
        }
        rig.ticks(60);
        assertTrue(walked().isEmpty());
        assertEquals(Style.KITE, orders().getFirst().tactic().style());
    }

    /** The styles of a bot's fights with a runner who keeps six blocks off, two mates in the hunt. */
    private Style lastAgainstARunner(double matesOff) {
        bot.inventory(held(Map.of(BOW, 1, SWORD, 1, ARROW, 16)));
        team.set(Map.of("red", List.of("bot", "Bob", "Cat"), "blue", List.of("Ann")), "duel", "teams", "m1", List.of(), Map.of());
        List<Double> at = new ArrayList<>(List.of(6.5, 16.5, 26.5, 36.5, 46.5));
        Runnable moves = () -> {
            double x = at.size() > 1 ? at.remove(0) : at.getFirst();
            team.claim("Bob", "u-Ann", "Ann", "duel", rig.now);
            team.claim("Cat", "u-Ann", "Ann", "duel", rig.now);
            rig.seen.clear();
            rig.seen.add(foe("u-Ann", PLAYER, x));
            views.clear();
            views.add(new Contest(
                new MatchView.Participant("u-Ann", "Ann", "blue", true, new Point(x, 64, 0.5)),
                new MatchView.Participant("u-Bob", "Bob", "red", true, new Point(x - matesOff, 64, 0.5)),
                new MatchView.Participant("u-Cat", "Cat", "red", true, new Point(x - matesOff, 64, 1.5)),
                new MatchView.Participant("u-bot", "bot", "red", true, new Point(x - 6, 64, 0.5))));
            bot.pose(new Pose(x - 6, 64, 0.5, 0, 0, true));
        };
        moves.run();
        bot.onCall(call -> {
            moves.run();
            if (orders().size() >= 5) {
                views.clear();
                views.add(new Match("won", 0));
                call.handle().done("", kill().report());
            } else {
                call.handle().fail("busy", "", new FightReport(0, false, null, 0, 0, 0, 0, 5, 6, "busy"));
            }
        });
        run(target("arena", "duel"));
        return orders().getLast().tactic().style();
    }

    @Test
    void ofAPackOnlyTheFarthestShootsTheRunnerTheRestChase() {
        assertEquals(Style.MELEE, lastAgainstARunner(12));
    }

    @Test
    void theFarthestOfThePackShoots() {
        assertEquals(Style.SNIPE, lastAgainstARunner(4));
    }

    @Test
    void regroupWalksTowardTheAllyAndStartsNoFight() {
        views.add(new Contest(
            new MatchView.Participant("u-Ann", "Ann", "blue", true, new Point(3.5, 64, 0.5)),
            new MatchView.Participant("u-Bob", "Bob", "red", true, new Point(16.5, 64, 0.5)),
            new MatchView.Participant("u-bot", "bot", "red", true, new Point(0.5, 64, 0.5))));
        team.set(Map.of("red", List.of("bot", "Bob"), "blue", List.of("Ann")), "duel", "teams", "m1", List.of(), Map.of());
        rig.seen.add(foe("u-Ann", PLAYER, 3.5));
        team.direct("bot", new Directive(Mode.REGROUP, null, "Bob", null, null, null, "t", 0, Directive.NEVER));
        rig.start(AttackJob.KIND, target("arena", "duel"));
        rig.ticks(3);
        assertEquals(new Cell(16, 64, 0), walked().getFirst().centre());
        assertEquals(6, walked().getFirst().radius());
        assertTrue(orders().isEmpty());
    }

    @Test
    void holdPassesTheAnchorAndALeash() {
        views.add(new Contest(new MatchView.Participant("u-Ann", "Ann", "blue", true, new Point(3.5, 64, 0.5)),
            new MatchView.Participant("u-bot", "bot", "red", true, new Point(0.5, 64, 0.5))));
        team.set(Map.of("red", List.of("bot"), "blue", List.of("Ann")), "duel", "teams", "m1", List.of(), Map.of());
        rig.seen.add(foe("u-Ann", PLAYER, 3.5));
        team.direct("bot", new Directive(Mode.HOLD, null, null, new Cell(2, 64, 0), null, null, "t", 0, Directive.NEVER));
        bot.onCall(call -> {
            views.clear();
            views.add(new Match("won", 0));
            call.handle().done("", kill().report());
        });
        run(target("arena", "duel"));
        FightOrder order = orders().getFirst();
        assertEquals(new Cell(2, 64, 0), order.anchor());
        assertTrue(order.leash() > 0);
    }

    @Test
    void aDirectiveWeaponIsUsedWhenHeldAndIgnoredWhenNot() {
        seeAlex(3.5);
        bot.inventory(held(Map.of(BOW, 1, SWORD, 1, ARROW, 16)));
        team.direct("bot", new Directive(Mode.FOCUS, null, null, null, BOW, null, "t", 0, Directive.NEVER));
        fights.add(kill());
        run(target("player", "Alex"));
        assertEquals(BOW, orders().getFirst().weapon());

        team.direct("bot", new Directive(Mode.FOCUS, null, null, null, M + "netherite_sword", null, "t", 0, Directive.NEVER));
        fights.add(kill());
        rig.job = "j2";
        run(target("player", "Alex"));
        assertEquals(SWORD, orders().getLast().weapon());
    }

    // --- medicine -----------------------------------------------------------------------

    @Test
    void aHurtHunterSplashesHealingOnItselfThenFightsOn() {
        Inventory.Stack heal = new Inventory.Stack(3, M + "splash_potion", 1, M + "strong_healing",
            List.of(new Vitals.Effect(M + "instant_health", 1, 1)));
        bot.vitals(new Vitals(8, 20, 20, 0)).inventory(new Inventory(Map.of(SWORD, 1, M + "splash_potion", 1), 20, Map.of(),
            List.of(new Inventory.Stack(0, SWORD, 1), heal)));
        views.add(new Match("running", 0, mob("v1", RAVAGER, 2.5)));
        for (int i = 0; i < 4; i++) views.add(new Match("running", 0, mob("v1", RAVAGER, 2.5)));
        views.add(new Match("won", 2));
        rig.seen.add(foe("v1", RAVAGER, 2.5));
        fights.add(kill());
        bot.onCall(call -> {
            call.handle().done("", kill().report());
            if (call.op().equals("throwPotion")) bot.vitals(new Vitals(15, 20, 20, 0)).inventory(held(SWORD));
        });
        assertEquals("won", run(target("arena", "vault")).get("outcome"));
        List<Map<String, Object>> done = steps();
        assertEquals("throw", done.getFirst().get("action"));
        assertEquals(true, done.getFirst().get("ok"));
        assertEquals("fight", done.getLast().get("action"));
    }

    @Test
    void aHuntHoldingAHealBreaksOffAtTheHealFloorAndAHuntWithoutOneFightsToTheDeath() {
        Inventory.Stack heal = new Inventory.Stack(3, M + "splash_potion", 1, M + "strong_healing",
            List.of(new Vitals.Effect(M + "instant_health", 1, 1)));
        bot.inventory(new Inventory(Map.of(SWORD, 1, M + "splash_potion", 1), 20, Map.of(), List.of(new Inventory.Stack(0, SWORD, 1), heal)));
        views.add(new Match("running", 0, mob("v1", RAVAGER, 2.5)));
        views.add(new Match("won", 2));
        rig.seen.add(foe("v1", RAVAGER, 2.5));
        fights.add(kill());
        run(target("arena", "vault"));
        assertTrue(orders().getFirst().floor() > 0, "with a heal held the fight stops short of death");
    }

    @Test
    void aHarmSplashIsThrownAtAGroupAtRange() {
        Inventory.Stack harm = new Inventory.Stack(3, M + "splash_potion", 1, M + "strong_harming",
            List.of(new Vitals.Effect(M + "instant_damage", 1, 1)));
        bot.inventory(new Inventory(Map.of(SWORD, 1, M + "splash_potion", 1), 20, Map.of(), List.of(new Inventory.Stack(0, SWORD, 1), harm)));
        views.add(new Match("running", 0, mob("a", PILLAGER, 6.5), mob("b", RAVAGER, 7.0)));
        views.add(new Match("won", 2));
        rig.seen.add(foe("a", PILLAGER, 6.5, new Entity.Velocity(0, 0, 0)));
        rig.seen.add(foe("b", RAVAGER, 7.0, new Entity.Velocity(0, 0, 0)));
        fights.add(kill());
        run(target("arena", "vault"));
        assertEquals("throwPotion", bot.calls().getFirst().op());
    }

    // --- joining and leaving ------------------------------------------------------------

    @Test
    void cancellingStopsTheBodyAndEndsTheJobCancelled() {
        seeAlex(3.5);
        rig.start(AttackJob.KIND, target("player", "Alex"));
        rig.tick();
        rig.hub.cancel("j", "stop");
        assertEquals("CANCELLED", rig.status());
        assertTrue(bot.last().status() != com.vulpine.mcb.core.body.Action.Status.RUNNING, "the fight is cancelled with the job");
    }

    @Test
    void aJobWithoutABodyFails() {
        rig.hub.start(new com.vulpine.mcb.core.job.JobRequest("j", AttackJob.KIND, target("mob", ZOMBIE)), rig, List.of());
        rig.tick();
        assertEquals("FAILED", rig.status());
    }

    @Test
    void aGuardTakingTheBodyDropsTheFightAndTheJobFightsAgainWhenItIsGivenBack() {
        rig.seen.add(foe("z1", ZOMBIE, 3.5));
        rig.start(AttackJob.KIND, target("mob", ZOMBIE));
        rig.tick();
        assertEquals(1, orders().size(), "the fight is on");
        var stop = Held.by(rig.hub, "defend", "bot");
        rig.tick();
        assertEquals("cancelled", bot.last().reason(), "the hub gave the fight up");
        rig.ticks(5);
        assertEquals(1, orders().size(), "nothing is started while the guard has the body");
        assertEquals("RUNNING", rig.status(), "the guard's cancel does not end the job");
        assertEquals("defending", rig.state().get("stage"));
        fights.add(kill());
        stop.cancel();
        rig.tick();
        assertEquals(2, orders().size(), "it fights again");
        assertNotEquals("defending", rig.state().get("stage"));
        rig.ticks(3);
        assertEquals("DONE", rig.status());
        assertEquals(1, rig.state().get("kills"));
    }

    @Test
    void anArenaHuntIsNotGuarded() {
        views.add(new Match("running", 0));
        rig.start(AttackJob.KIND, target("arena", "vault"));
        rig.tick();
        assertFalse(rig.hub.guarded("bot"));
    }

    @Test
    void aHuntOutsideAnArenaIsGuarded() {
        rig.seen.add(foe("z1", ZOMBIE, 3.5));
        rig.start(AttackJob.KIND, target("mob", ZOMBIE));
        assertTrue(rig.hub.guarded("bot"));
    }

    @Test
    void eachFightStepCarriesFullTelemetry() {
        seeAlex(3.5);
        Map<String, Object> chargeRow = new java.util.LinkedHashMap<>();
        chargeRow.put("tick", 20);
        chargeRow.put("eye", 3.2);
        chargeRow.put("dealt", 8.0);
        chargeRow.put("speed", 5.9);
        chargeRow.put("after", null);
        FightReport.Details details = new FightReport.Details(14.0, "clear", 2, 3, 45,
                Map.of(PLAYER, 1),
                Map.of(PLAYER, 6.0),
                PLAYER,
                Map.of("charge", 10, "melee", 8),
                List.of(chargeRow));
        fights.add(new Fight(true, "", new FightReport(1, true, null, 5, 2, 22.5, 1, 80, 1.4, "", details)));

        run(target("player", "Alex"));
        Map<String, Object> step = steps().getFirst();
        assertEquals(Map.of(PLAYER, 6.0), step.get("hurt_by"));
        assertEquals(PLAYER, step.get("killed_by"));
        assertEquals(Map.of(PLAYER, 1), step.get("kill_types"));
        assertEquals(14.0, step.get("health"));
        assertEquals(2, step.get("crits"));
        assertEquals(1, step.get("shots"));
        assertEquals(22.5, step.get("damage"));
        assertEquals(80, step.get("ticks"));
        assertEquals(1.4, step.get("closest"));
        assertEquals(2, step.get("flees"));
        assertEquals(3, step.get("raises"));
        assertEquals(45, step.get("block_ticks"));
        assertEquals(Map.of("charge", 10, "melee", 8), step.get("lance"));
        assertEquals(details.chargeLog(), step.get("charge_log"));
        assertEquals("clear", step.get("end"));
    }

    @Test
    void aBodyDyingWhileFightingEmitsTheFinalStepOnLeave() {
        rig.seen.add(foe("z1", ZOMBIE, 3.5));
        rig.start(AttackJob.KIND, target("mob", ZOMBIE));
        rig.tick();
        assertEquals(1, orders().size());
        FightReport.Details diedDetails = new FightReport.Details(0.0, "", 1, 0, 0, Map.of(),
                Map.of(M + "zombie", 20.0), M + "zombie", Map.of(), List.of());
        bot.last().fail("died", "", new FightReport(0, false, null, 2, 1, 9.5, 0, 18, 1.2, "died", diedDetails));

        assertTrue(rig.hub.leave(rig.job, "bot"));
        assertEquals("FAILED", rig.status());
        assertEquals("no_bodies", rig.state().get("reason"));
        assertEquals(1, rig.state().get("fights"));
        assertEquals(2, rig.state().get("hits"));
        List<Map<String, Object>> emitted = steps();
        assertEquals(1, emitted.size());
        Map<String, Object> step = emitted.getFirst();
        assertEquals("fight", step.get("action"));
        assertEquals(false, step.get("ok"));
        assertEquals("died", step.get("reason"));
        assertEquals(M + "zombie", step.get("killed_by"));
        assertEquals(Map.of(M + "zombie", 20.0), step.get("hurt_by"));
        assertEquals(0.0, step.get("health"));
        assertEquals(1, step.get("crits"));
        assertEquals(9.5, step.get("damage"));
        assertEquals(18, step.get("ticks"));
        assertEquals(1.2, step.get("closest"));
        assertEquals(1, step.get("flees"));
    }

    // --- a death ------------------------------------------------------------------------

    private static Map<String, Object> died(String killedBy, String during) {
        Map<String, Object> step = new java.util.LinkedHashMap<>();
        step.put("action", "died");
        step.put("ok", false);
        step.put("reason", "died");
        step.put("killed_by", killedBy);
        step.put("during", during);
        return step;
    }

    @Test
    void aBodyKilledWhileItHealsSaysTheHealFailedThenThatItDiedAndToWhat() {
        Inventory.Stack heal = new Inventory.Stack(3, M + "splash_potion", 1, M + "strong_healing",
            List.of(new Vitals.Effect(M + "instant_health", 1, 1)));
        bot.vitals(new Vitals(8, 20, 20, 0)).inventory(new Inventory(Map.of(SWORD, 1, M + "splash_potion", 1), 20, Map.of(),
            List.of(new Inventory.Stack(0, SWORD, 1), heal)));
        views.add(new Match("running", 0, mob("v1", RAVAGER, 2.5)));
        rig.seen.add(foe("v1", RAVAGER, 2.5));
        bot.onCall(call -> { });
        rig.start(AttackJob.KIND, target("arena", "vault"));
        rig.tick();
        assertEquals("throwPotion", bot.calls().getFirst().op());

        bot.last().fail("died", "");
        rig.hub.died("bot", PLAYER);

        assertEquals("FAILED", rig.status());
        List<Map<String, Object>> emitted = steps();
        assertEquals(2, emitted.size(), "the throw it never finished, then the death: " + emitted);
        assertEquals("throw", emitted.getFirst().get("action"));
        assertEquals(false, emitted.getFirst().get("ok"));
        assertEquals("died", emitted.getFirst().get("reason"));
        assertEquals(died(PLAYER, "throw"), emitted.getLast());
    }

    @Test
    void aBodyKilledOnTheWayToItsTargetSaysItDiedWalking() {
        seeAlex(30.5);
        bot.onCall(call -> { });
        rig.start(AttackJob.KIND, target("player", "Alex"));
        rig.tick();
        assertEquals(1, walked().size(), "it walks to Alex");

        bot.last().fail("died", "");
        rig.hub.died("bot", M + "arrow");

        assertEquals(List.of(died(M + "arrow", "walk")), steps());
    }

    @Test
    void aBodyKilledInAFightThatNamesItsKillerTellsTheDeathOnceInTheFightStep() {
        rig.seen.add(foe("z1", ZOMBIE, 3.5));
        rig.start(AttackJob.KIND, target("mob", ZOMBIE));
        rig.tick();
        FightReport.Details details = new FightReport.Details(0.0, "", 0, 0, 0, Map.of(), Map.of(ZOMBIE, 20.0), ZOMBIE, Map.of(),
            List.of());
        bot.last().fail("died", "", new FightReport(0, false, null, 2, 0, 9.0, 0, 18, 1.2, "died", details));

        rig.hub.died("bot", ZOMBIE);

        List<Map<String, Object>> emitted = steps();
        assertEquals(1, emitted.size(), "the fight step already says who killed it: " + emitted);
        assertEquals("fight", emitted.getFirst().get("action"));
        assertEquals(ZOMBIE, emitted.getFirst().get("killed_by"));
        assertEquals("FAILED", rig.status());
        assertEquals(1, rig.state().get("fights"));
    }

    @Test
    void aBodyKilledInAFightThatSawNoKillerAddsTheDeath() {
        rig.seen.add(foe("z1", ZOMBIE, 3.5));
        rig.start(AttackJob.KIND, target("mob", ZOMBIE));
        rig.tick();
        bot.last().fail("died", "", fail("died", 1, 10).report());

        rig.hub.died("bot", "fall");

        List<Map<String, Object>> emitted = steps();
        assertEquals(2, emitted.size(), emitted.toString());
        assertEquals("fight", emitted.getFirst().get("action"));
        assertEquals(died("fall", "fight"), emitted.getLast());
    }

    @Test
    void aBodyKilledWithNothingInHandSaysItDiedWaiting() {
        views.add(new Match("running", 0));
        rig.start(AttackJob.KIND, target("arena", "vault"));
        rig.tick();

        rig.hub.died("bot", null);

        assertEquals(List.of(died(null, "wait")), steps());
    }

    // --- the pearl gap-closer -----------------------------------------------------------

    private static final String PEARL = "minecraft:ender_pearl";

    private List<ScriptedBody.Call> pearlHops() {
        return bot.calls().stream().filter(c -> c.op().equals("pearlClose")).toList();
    }

    private void closeIn() {
        rig.seen.clear();
        rig.seen.add(foe("u-Alex", PLAYER, 6.5));
        roster.clear();
        roster.add(person("Alex", 6.5));
    }

    /** A foe in sight far out; the body answers a pearl hop by arriving (the foe then stands in reach) and a walk by arriving. */
    private void farFoeWith(Map<String, Integer> items, boolean hopWorks) {
        bot.inventory(held(items));
        seeAlex(40.5);
        fights.add(kill());
        bot.onCall(call -> {
            ActionHandle h = call.handle();
            switch (call.op()) {
                case "pearlClose" -> {
                    if (hopWorks) {
                        closeIn();
                        h.done("arrived");
                    } else {
                        h.fail("no_landing", "no safe landing");
                    }
                }
                case "goTo" -> {
                    closeIn();
                    h.done("arrived");
                }
                case "fight" -> h.done("", fights.poll().report());
                default -> { }
            }
        });
    }

    @Test
    void aFoeFarOutIsCrossedWithAPearlWhenOneIsHeldAndTheBodyIsWell() {
        farFoeWith(Map.of(SWORD, 1, PEARL, 2), true);
        run(target("player", "Alex"));
        assertEquals(1, pearlHops().size());
        assertEquals(List.of(40.5, 0.5), pearlHops().getFirst().args());
        assertEquals(0, walked().size());
        assertEquals(1, orders().size());
    }

    @Test
    void aMiddlingGapIsWalkedEvenWithAPearlHeld() {
        bot.inventory(held(Map.of(SWORD, 1, PEARL, 2)));
        seeAlex(28.5);
        fights.add(kill());
        bot.onCall(call -> {
            ActionHandle h = call.handle();
            switch (call.op()) {
                case "goTo" -> {
                    closeIn();
                    h.done("arrived");
                }
                case "fight" -> h.done("", fights.poll().report());
                default -> { }
            }
        });
        run(target("player", "Alex"));
        assertEquals(0, pearlHops().size());
        assertEquals(1, walked().size());
    }

    @Test
    void withoutAPearlTheFarFoeIsWalkedTo() {
        farFoeWith(Map.of(SWORD, 1), true);
        run(target("player", "Alex"));
        assertEquals(0, pearlHops().size());
        assertEquals(1, walked().size());
    }

    @Test
    void aHurtBodyWalksInsteadOfPayingThePearlsDamage() {
        farFoeWith(Map.of(SWORD, 1, PEARL, 2), true);
        bot.vitals(new Vitals(7, 20, Vitals.MAX_FOOD, 5));
        run(target("player", "Alex"));
        assertEquals(0, pearlHops().size());
    }

    @Test
    void aRefusedHopFallsBackToWalkingAndIsNotThrownAgainAtOnce() {
        farFoeWith(Map.of(SWORD, 1, PEARL, 2), false);
        run(target("player", "Alex"));
        assertEquals(1, pearlHops().size());
        assertEquals(1, walked().size());
        assertEquals(1, orders().size());
    }

    @Test
    void aDeathOfAnotherBodyIsNotThisJobs() {
        seeAlex(3.5);
        rig.start(AttackJob.KIND, target("player", "Alex"));
        rig.tick();
        rig.hub.died("someone-else", PLAYER);
        assertEquals("RUNNING", rig.status());
        assertEquals(List.of(), steps());
    }
}
