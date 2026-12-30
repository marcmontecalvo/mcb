package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.EscapeReport;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.combat.Burrow;
import com.vulpine.mcb.core.combat.DefensePolicy;
import com.vulpine.mcb.core.combat.Guard;
import com.vulpine.mcb.core.combat.GuardAction;
import com.vulpine.mcb.core.combat.GuardAction.Kind;
import com.vulpine.mcb.core.combat.Point;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.MemoryWorld;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Defender: one guard step at a time, never blocking. */
class DefenderTest {
    private static final String M = "minecraft:";
    private static final String SWORD = M + "iron_sword";
    private static final Guard.Threat ZOMBIE = new Guard.Threat("z1", M + "zombie", new Point(5.5, 64, 0.5), 5);

    private ScriptedBody body;
    private WorldView world = new MemoryWorld();
    private List<Entity> seen = List.of();
    private Defender defender;
    private long now;

    private final Defender.Around around = new Defender.Around() {
        @Override public DefensePolicy policy() { return DefensePolicy.DEFAULT; }
        @Override public List<Entity> seen() { return seen; }
        @Override public WorldView world() { return world; }
        @Override public boolean night() { return false; }
    };

    @BeforeEach
    void setUp() {
        body = new ScriptedBody("bot").pose(new Pose(0.5, 64, 0.5, 0, 0, true));
        rebuild();
    }

    private void rebuild() {
        defender = new Defender(body, ItemFacts.of(Map.of(), Map.of(M + "bread", 5)), Burrow.Knowledge.vanilla(), around);
    }

    private static GuardAction action(Kind kind, String target, Point where) {
        return new GuardAction(kind, "why", target, kind == Kind.FIGHT ? SWORD : null, where, null, null, List.of(ZOMBIE),
                kind == Kind.FIGHT ? FightOrder.Tactic.MELEE : null);
    }

    private static GuardAction fight() {
        return action(Kind.FIGHT, "z1", null);
    }

    /** Ticks until the step has an outcome, at most {@code limit} ticks. */
    private Map<String, Object> run(int limit) {
        for (int i = 0; i < limit; i++) {
            Map<String, Object> out = defender.tick(now++);
            if (out != null) return out;
        }
        return null;
    }

    private Map<String, Object> step(GuardAction a, int limit) {
        defender.start(a, now++);
        return run(limit);
    }

    private static Consumer<ScriptedBody.Call> settle(String op, Consumer<ActionHandle> how) {
        return call -> {
            if (call.op().equals(op)) how.accept(call.handle());
        };
    }

    private List<String> ops() {
        List<String> ops = new ArrayList<>();
        for (ScriptedBody.Call c : body.calls()) ops.add(c.op());
        return ops;
    }

    @Test
    void aFightSettlesWithItsReport() {
        body.onCall(settle("fight", h -> h.done("", new FightReport(1, true, null, 3, 1, 12.0, 0, 80, 2.5, ""))));
        Map<String, Object> out = step(fight(), 5);
        assertEquals("fight", out.get("action"));
        assertEquals(SWORD, out.get("weapon"));
        assertEquals(M + "zombie", out.get("target_type"));
        assertEquals(true, out.get("ok"));
        assertEquals(1, out.get("kills"));
        assertEquals(3, out.get("hits"));
        assertEquals("melee", out.get("style"));
        assertEquals(2.5, out.get("closest"));
        FightOrder order = (FightOrder) body.calls().getFirst().args().getFirst();
        assertEquals("z1", order.entity());
        assertEquals(SWORD, order.weapon());
        assertFalse(order.allowPlayer());
        assertEquals(Defender.FIGHT_TICKS, order.maxTicks());
    }

    @Test
    void aWindSmashFightIsOrderedAndReportedAsOne() {
        body.onCall(settle("fight", h -> h.done("", new FightReport(1, true, null, 1, 0, 25.0, 0, 40, 0.6, ""))));
        FightOrder.Tactic smash = FightOrder.Tactic.smash(FightOrder.Lift.WIND, SWORD);
        GuardAction action = new GuardAction(Kind.FIGHT, "why", "z1", M + "mace", null, null, null, List.of(ZOMBIE), smash);
        Map<String, Object> out = step(action, 5);
        assertEquals("smash", out.get("style"));
        assertEquals(M + "mace", out.get("weapon"));
        FightOrder order = (FightOrder) body.calls().getFirst().args().getFirst();
        assertEquals(smash, order.tactic());
        assertEquals(FightOrder.Lift.WIND, order.tactic().lift());
        assertEquals(SWORD, order.tactic().melee());
    }

    @Test
    void aFightThatDidLittleWaitsOutTheRestOfTenTicks() {
        body.onCall(settle("fight", h -> h.done("", new FightReport(0, false, null, 0, 0, 0, 0, 4, FightReport.NONE, ""))));
        defender.start(fight(), 100);
        for (long t = 100; t < 105; t++) assertNull(defender.tick(t), "waiting at " + t);
        Map<String, Object> out = null;
        for (long t = 105; t < 112 && out == null; t++) out = defender.tick(t);
        assertEquals("fight", out.get("action"));
        assertFalse(out.containsKey("closest"));
    }

    @Test
    void aFailedFightWaitsTheFullTenTicksWhateverItsReportSays() {
        // Python counted a failed fight as nothing spent: a long failed report must not skip the wait
        body.onCall(settle("fight", h -> h.fail("no_target", "", new FightReport(0, false, null, 0, 0, 0, 0, 80, FightReport.NONE, ""))));
        defender.start(fight(), 100);
        for (long t = 100; t < 109; t++) assertNull(defender.tick(t), "waiting at " + t);
        Map<String, Object> out = null;
        for (long t = 109; t < 115 && out == null; t++) out = defender.tick(t);
        assertEquals(false, out.get("ok"));
        assertEquals("no_target", out.get("reason"));
    }

    @Test
    void aTargetTheBodyWillNotFightIsRetriedWithNoEntity() {
        body.onCall(call -> {
            if (!call.op().equals("fight")) return;
            if (((FightOrder) call.args().getFirst()).entity() != null) call.handle().fail("not_found", "");
            else call.handle().done("", new FightReport(1, true, null, 1, 0, 4, 0, 60, 1, ""));
        });
        Map<String, Object> out = step(fight(), 5);
        assertEquals(true, out.get("ok"));
        assertEquals(List.of("fight", "fight"), ops());
        assertNull(((FightOrder) body.calls().get(1).args().getFirst()).entity());
    }

    @Test
    void aFightThatFindsNoWalkMarksTheTargetOutOfReach() {
        body.onCall(settle("fight", h -> h.fail("unreachable", "", new FightReport(0, false, null, 0, 0, 0, 0, 0, FightReport.NONE, "unreachable"))));
        Map<String, Object> out = step(fight(), 5);
        assertEquals(false, out.get("ok"));
        assertEquals("unreachable", out.get("reason"));
        assertEquals(java.util.Set.of("z1"), defender.outOfReach(now));
        assertEquals(java.util.Set.of(), defender.outOfReach(now + Defender.OUT_OF_REACH_TICKS + 5));
    }

    @Test
    void whatAFightWasPickedWithIsRememberedPastTheDefence() {
        step(fight(), 1);
        assertEquals(java.util.Set.of("z1"), defender.foughtFoes(now));
        defender.forgetDefence();
        assertEquals(java.util.Set.of("z1"), defender.foughtFoes(now));
        assertEquals(java.util.Set.of(), defender.foughtFoes(now + Defender.FOUGHT_TICKS + 5));
    }

    /** Live: the second vindicator came up while the first was fought, and the fight was called over with it 15 blocks off. */
    @Test
    void oneThatComesUpDuringAFightIsFoughtToo() {
        defender.start(fight(), now++);
        seen = List.of(mob("v2", "vindicator", 9.5, 64), mob("far", "vindicator", 14.5, 64), mob("cow", "cow", 3.5, 64),
                mob("below", "zombie", 3.5, 50));
        defender.tick(now++);
        assertEquals(java.util.Set.of("z1", "v2"), defender.foughtFoes(now));
        now += Defender.FOUGHT_TICKS - 5;
        defender.tick(now++);
        assertEquals(java.util.Set.of("v2"), defender.foughtFoes(now + 10), "for as long as it is near, and a while after");
    }

    private static Entity mob(String uuid, String type, double x, double y) {
        return new Entity(uuid, M + type, x, y, 0.5, 0.6, 1.95, null, false, false);
    }

    @Test
    void aFightEndedByLowHealthEndsTheStepAtOnce() {
        body.onCall(settle("fight", h -> h.fail("low_health", "", new FightReport(0, false, null, 1, 0, 2, 0, 3, 1, "low_health"))));
        Map<String, Object> out = step(fight(), 1);
        assertEquals("low_health", out.get("reason"));
        assertEquals(java.util.Set.of(), defender.outOfReach(now));
    }

    @Test
    void aFightLeftForAFoeThatClosedInEndsTheStepAtOnce() {
        body.onCall(settle("fight", h -> h.fail("pressed", "", new FightReport(0, false, null, 0, 0, 2, 0, 0, 0, "pressed"))));
        Map<String, Object> out = step(fight(), 1);
        assertEquals("pressed", out.get("reason"));
        assertEquals(java.util.Set.of(), defender.outOfReach(now));
    }

    @Test
    void anEscapeThatChoseAPearlOrdersTheThrowAndAPlainOneDoesNot() {
        body.onCall(settle("escape", h -> h.done("")));
        step(action(Kind.ESCAPE, null, null), 5);
        assertEquals(com.vulpine.mcb.core.body.EscapeOrder.DEFAULT, body.calls().getFirst().args().getFirst());
    }

    @Test
    void anEscapeWithAPearlOrdersThePearledEscape() {
        body.onCall(settle("escape", h -> h.done("")));
        GuardAction pearled = new GuardAction(Kind.ESCAPE, "why", null, null, null, null, null, List.of(ZOMBIE), null, true);
        step(pearled, 5);
        assertEquals(com.vulpine.mcb.core.body.EscapeOrder.PEARLED, body.calls().getFirst().args().getFirst());
    }

    @Test
    void anEscapeThatChoseToGlideOrdersTheGlidedEscapeEvenWithAPearlHeld() {
        body.onCall(settle("escape", h -> h.done("")));
        GuardAction glided = new GuardAction(Kind.ESCAPE, "why", null, null, null, null, null, List.of(ZOMBIE), null, true, true);
        step(glided, 5);
        assertEquals(com.vulpine.mcb.core.body.EscapeOrder.GLIDED, body.calls().getFirst().args().getFirst());
    }

    @Test
    void anEscapeReportsItsOutcome() {
        body.onCall(settle("escape", h -> h.done("")));
        Map<String, Object> out = step(action(Kind.ESCAPE, null, null), 5);
        assertEquals(Map.of("action", "escape", "ok", true, "reason", ""), out);
    }

    @Test
    void anEscapeThatIsCorneredWalksAwayInstead() {
        body.onCall(call -> {
            if (call.op().equals("escape")) call.handle().fail("cornered", "");
            if (call.op().equals("goTo")) call.handle().done("");
        });
        Map<String, Object> out = step(action(Kind.ESCAPE, null, null), 5);
        assertEquals("escape", out.get("action"));
        assertEquals(false, out.get("ok"));
        assertEquals("cornered", out.get("reason"));
        assertEquals(List.of("escape", "goTo"), ops());
        Goal.Near goal = (Goal.Near) body.calls().get(1).args().getFirst();
        assertTrue(goal.centre().x() < 0, "away from the zombie in the east: " + goal);
    }

    @Test
    void walkingAwayGoesTwelveBlocksFromTheThreats() {
        body.onCall(settle("goTo", h -> h.done("")));
        Map<String, Object> out = step(action(Kind.WALK_AWAY, null, null), 5);
        assertEquals(Map.of("action", "walk_away"), out);
        Goal.Near goal = (Goal.Near) body.calls().getFirst().args().getFirst();
        assertEquals(new Cell(-12, 64, 0), goal.centre());
        assertEquals(Defender.FLEE_RADIUS, goal.radius());
    }

    @Test
    void walkingAwayTriesTheNextTurnAfterARefusedWalk() {
        List<Goal> goals = new ArrayList<>();
        body.onCall(call -> {
            if (!call.op().equals("goTo")) return;
            goals.add((Goal) call.args().getFirst());
            if (goals.size() < 3) call.handle().fail("unreachable", "");
            else call.handle().done("");
        });
        Map<String, Object> out = step(action(Kind.WALK_AWAY, null, null), 5);
        assertEquals(Map.of("action", "walk_away"), out);
        assertEquals(3, goals.size());
        assertEquals(new Cell(-12, 64, 0), ((Goal.Near) goals.get(0)).centre());
        assertEquals(new Cell(-8, 64, -8), ((Goal.Near) goals.get(1)).centre());
        assertEquals(new Cell(-8, 64, 8), ((Goal.Near) goals.get(2)).centre());
    }

    @Test
    void walkingAwayWaitsWhenEveryTurnIsRefused() {
        body.onCall(settle("goTo", h -> h.fail("unreachable", "")));
        defender.start(action(Kind.WALK_AWAY, null, null), 0);
        assertEquals(5, body.calls().size());
        for (long t = 0; t < 9; t++) assertNull(defender.tick(t));
        assertEquals(Map.of("action", "walk_away"), defender.tick(10));
    }

    @Test
    void aFailedWalkToTheChestSpendsIt() {
        Cell chest = new Cell(4, 64, 4);
        body.onCall(settle("goTo", h -> h.fail("unreachable", "")));
        Map<String, Object> out = step(new GuardAction(Kind.ARM, "arm", null, SWORD, new Point(4.5, 64, 4.5), null, null, List.of(ZOMBIE), null), 5);
        assertEquals(Map.of("action", "arm"), out);
        assertEquals(java.util.Set.of(chest), defender.spentChests());
        assertEquals(List.of("goTo"), ops());
    }

    @Test
    void aChestThatGivesNothingIsSpentToo() {
        Cell chest = new Cell(4, 64, 4);
        body.onCall(call -> {
            if (call.op().equals("goTo")) call.handle().done("");
            if (call.op().equals("container")) call.handle().fail("not_found", "");
        });
        step(new GuardAction(Kind.ARM, "arm", null, SWORD, new Point(4.5, 64, 4.5), null, null, List.of(ZOMBIE), null), 5);
        assertEquals(java.util.Set.of(chest), defender.spentChests());
        assertEquals(List.of("goTo", "container"), ops());
        assertEquals(Map.of(SWORD, 1), body.calls().get(1).args().get(2));
        defender.forgetDefence();
        assertTrue(defender.spentChests().isEmpty());
    }

    @Test
    void aWithdrawnWeaponLeavesTheChestUnspent() {
        body.onCall(settle("goTo", h -> h.done("")));
        body.onCall(call -> call.handle().done(""));
        step(new GuardAction(Kind.ARM, "arm", null, SWORD, new Point(4.5, 64, 4.5), null, null, List.of(ZOMBIE), null), 5);
        assertTrue(defender.spentChests().isEmpty());
    }

    @Test
    void aBurrowThatCannotBePlannedRemembersTheFeet() {
        Map<String, Object> out = step(action(Kind.BURROW, null, null), 3);
        assertEquals(Map.of("action", "burrow"), out);
        assertEquals(new Cell(0, 64, 0), defender.burrowFailed());
        assertTrue(ops().isEmpty());
        assertFalse(defender.canBurrow());
        defender.forgetDefence();
        assertNull(defender.burrowFailed());
    }

    @Test
    void aBurrowWhoseDigFailsRemembersTheFeet() {
        Map<Cell, String> cells = new HashMap<>();
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                for (int y = 56; y < 70; y++) cells.put(new Cell(x, y, z), y <= 63 ? M + "dirt" : M + "air");
            }
        }
        world = cells::get;
        assertTrue(defender.canBurrow());
        body.onCall(call -> call.handle().fail("blocked", ""));
        Map<String, Object> out = step(action(Kind.BURROW, null, null), 50);
        assertEquals(Map.of("action", "burrow"), out);
        assertEquals(new Cell(0, 64, 0), defender.burrowFailed());
    }

    @Test
    void aHurtBodyCorneredWithNoWayOutDigsIn() {
        Map<Cell, String> cells = new HashMap<>();
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                for (int y = 56; y < 70; y++) cells.put(new Cell(x, y, z), y <= 63 ? M + "dirt" : M + "air");
            }
        }
        world = cells::get;
        body.vitals(new Vitals(4, 20, 10, 0));
        body.onCall(call -> call.handle().fail(call.op().equals("escape") ? "cornered" : "blocked", ""));
        step(action(Kind.ESCAPE, null, null), 50);
        assertEquals(new Cell(0, 64, 0), defender.burrowFailed(), "it tried to dig: " + ops());
    }

    @Test
    void aUseThatSucceedsIsTheStep() {
        body.vitals(new Vitals(4, 20, 10, 0)).inventory(new Inventory(Map.of(M + "bread", 3), 30, Map.of(), List.of(new Inventory.Stack(0, M + "bread", 3))));
        body.onCall(settle("eat", h -> h.done("")));
        Map<String, Object> out = step(new GuardAction(Kind.WALK_AWAY, "why", null, null, null, null, null, List.of(), null), 5);
        assertEquals(List.of("eat"), ops());
        assertEquals(true, out.get("ok"));
    }

    @Test
    void itDoesNotStopForAGoldenAppleWithAVindicatorOnIt() {
        body.vitals(new Vitals(4, 20, 10, 0)).inventory(new Inventory(Map.of(M + "golden_apple", 2), 30, Map.of(),
                List.of(new Inventory.Stack(0, M + "golden_apple", 2))));
        body.onCall(call -> call.handle().done(""));
        Guard.Threat vindicator = new Guard.Threat("v", M + "vindicator", new Point(2, 64, 0), 2.0);
        step(new GuardAction(Kind.WALK_AWAY, "why", null, null, null, null, null, List.of(vindicator), null), 5);
        assertEquals(List.of("goTo"), ops());
    }

    @Test
    void aUseThatFailsFallsThroughToTheAction() {
        body.vitals(new Vitals(4, 20, 10, 0)).inventory(new Inventory(Map.of(M + "bread", 3), 30, Map.of(), List.of(new Inventory.Stack(0, M + "bread", 3))));
        body.onCall(call -> {
            if (call.op().equals("eat")) call.handle().fail("interrupted", "");
            if (call.op().equals("goTo")) call.handle().done("");
        });
        Map<String, Object> out = step(new GuardAction(Kind.WALK_AWAY, "why", null, null, null, null, null, List.of(), null), 5);
        assertEquals(List.of("eat", "goTo"), ops());
        assertEquals(Map.of("action", "walk_away"), out);
    }

    @Test
    void armorCarriedIsWornOncePerChangeInWhatIsCarried() {
        body.inventory(new Inventory(Map.of(M + "iron_helmet", 1), 30, Map.of(),
                List.of(new Inventory.Stack(5, M + "iron_helmet", 1))));
        body.onCall(call -> call.handle().done(""));
        step(action(Kind.WALK_AWAY, null, null), 5);
        step(action(Kind.WALK_AWAY, null, null), 5);
        assertEquals(1, ops().stream().filter("wear"::equals).count());
    }

    @Test
    void aWearRefusedIsAskedAgainNextStep() {
        body.inventory(new Inventory(Map.of(M + "iron_helmet", 1), 30, Map.of(),
                List.of(new Inventory.Stack(5, M + "iron_helmet", 1))));
        body.onCall(call -> {
            if (call.op().equals("wear")) call.handle().fail("busy", "");
            else call.handle().done("");
        });
        step(action(Kind.WALK_AWAY, null, null), 5);
        step(action(Kind.WALK_AWAY, null, null), 5);
        assertEquals(2, ops().stream().filter("wear"::equals).count());
    }

    @Test
    void regroupWalksToTheFriendAndRestsWhenNear() {
        body.onCall(settle("goTo", h -> h.done("")));
        Map<String, Object> out = step(action(Kind.REGROUP, null, new Point(20.5, 64, 0.5)), 5);
        assertEquals(Map.of("action", "regroup"), out);
        assertEquals(1, body.calls().size());
        out = step(action(Kind.REGROUP, null, new Point(1.5, 64, 0.5)), 15);
        assertEquals(Map.of("action", "regroup"), out);
        assertEquals(1, body.calls().size());
    }

    @Test
    void shelterWalksToTheBaseAndRestsWhenThere() {
        body.onCall(settle("goTo", h -> h.done("")));
        Map<String, Object> out = step(action(Kind.SHELTER, null, new Point(30.5, 64, 0.5)), 5);
        assertEquals(Map.of("action", "shelter"), out);
        assertEquals(1, body.calls().size());
        step(action(Kind.SHELTER, null, new Point(0.5, 64, 0.5)), 15);
        assertEquals(1, body.calls().size());
    }

    @Test
    void cancelStopsThePendingAction() {
        defender.start(fight(), 0);
        assertTrue(defender.busy());
        defender.cancel();
        assertFalse(defender.busy());
        assertEquals(ActionHandle.class, body.last().getClass());
        assertEquals("cancelled", body.last().reason());
        assertNull(defender.tick(1));
    }

    @Test
    void canHealWithFoodOrAFullBar() {
        body.vitals(new Vitals(10, 20, 3, 0)).inventory(Inventory.empty(36));
        assertFalse(defender.canHeal());
        body.inventory(new Inventory(Map.of(M + "bread", 1), 30, Map.of(), List.of(new Inventory.Stack(0, M + "bread", 1))));
        assertTrue(defender.canHeal());
        body.vitals(new Vitals(10, 20, 20, 0)).inventory(Inventory.empty(36));
        assertTrue(defender.canHeal());
    }

    @Test
    void mayLeaveWhenHealedAndArmedOrDay() {
        body.vitals(new Vitals(9, 20, 20, 0)).inventory(Inventory.empty(36));
        assertFalse(defender.mayLeave());
        body.vitals(new Vitals(10, 20, 20, 0));
        assertTrue(defender.mayLeave());
        body.vitals(new Vitals(9, 20, 3, 0));
        assertTrue(defender.mayLeave(), "cannot heal, so waiting helps nothing");
    }

    @Test
    void aFightEmitsFullStepTelemetry() {
        Map<String, Object> chargeEntry = new java.util.LinkedHashMap<>();
        chargeEntry.put("tick", 10);
        chargeEntry.put("eye", 3.5);
        chargeEntry.put("dealt", 7.0);
        chargeEntry.put("speed", 5.8);
        chargeEntry.put("after", null);
        FightReport.Details details = new FightReport.Details(12.5, "clear", 2, 3, 40,
                Map.of(M + "evoker", 1, M + "vex", 2),
                Map.of(M + "evoker_fangs", 7.5),
                M + "evoker_fangs",
                Map.of("charge", 8, "melee", 5),
                List.of(chargeEntry));
        body.onCall(settle("fight", h -> h.done("", new FightReport(3, true, null, 5, 2, 22.0, 1, 90, 1.5, "", details))));

        Map<String, Object> out = step(fight(), 5);
        assertEquals(Map.of(M + "evoker", 1, M + "vex", 2), out.get("kill_types"));
        assertEquals(12.5, out.get("health"));
        assertEquals(2, out.get("flees"));
        assertEquals(3, out.get("raises"));
        assertEquals(40, out.get("block_ticks"));
        assertEquals(Map.of(M + "evoker_fangs", 7.5), out.get("hurt_by"));
        assertEquals(M + "evoker_fangs", out.get("killed_by"));
        assertEquals(Map.of("charge", 8, "melee", 5), out.get("lance"));
        assertEquals(details.chargeLog(), out.get("charge_log"));
        assertEquals("clear", out.get("end"));
    }

    @Test
    void anEscapeEmitsItsReportFieldsAndOmitsEndWhenCornered() {
        body.onCall(settle("escape", h -> h.done("", new EscapeReport("clear", 25, 4, 15.0, 19.5, 13.0))));
        Map<String, Object> done = step(action(Kind.ESCAPE, null, null), 5);
        assertEquals(4, done.get("jumps"));
        assertEquals(25, done.get("ticks"));
        assertEquals(15.0, done.get("distance"));
        assertEquals(19.5, done.get("nearest"));
        assertEquals(13.0, done.get("health"));
        assertEquals("clear", done.get("end"));

        body.onCall(call -> {
            if (call.op().equals("escape")) call.handle().fail("cornered", "", new EscapeReport("", 30, 2, 3.0, 2.2, 8.0));
            if (call.op().equals("goTo")) call.handle().done("");
        });
        Map<String, Object> cornered = step(action(Kind.ESCAPE, null, null), 5);
        assertEquals(false, cornered.get("ok"));
        assertEquals("cornered", cornered.get("reason"));
        assertEquals(2, cornered.get("jumps"));
        assertEquals(30, cornered.get("ticks"));
        assertEquals(3.0, cornered.get("distance"));
        assertEquals(2.2, cornered.get("nearest"));
        assertEquals(8.0, cornered.get("health"));
        assertFalse(cornered.containsKey("end"));
    }

    @Test
    void aFatalDiedFightEndsAtOnceWithoutTenTickWait() {
        FightReport.Details details = new FightReport.Details(0.0, "", 0, 0, 0, Map.of(),
                Map.of(M + "zombie", 20.0), M + "zombie", Map.of(), List.of());
        body.onCall(settle("fight", h -> h.fail("died", "", new FightReport(0, false, null, 1, 0, 4.0, 0, 2, 1.5, "died", details))));
        Map<String, Object> out = step(fight(), 1);
        assertEquals(false, out.get("ok"));
        assertEquals("died", out.get("reason"));
        assertEquals(0.0, out.get("health"));
        assertEquals(M + "zombie", out.get("killed_by"));
        assertEquals(Map.of(M + "zombie", 20.0), out.get("hurt_by"));
    }

    @Test
    void flushSettledReturnsSettledStepWithoutFollowUpWork() {
        FightReport.Details diedDetails = new FightReport.Details(0.0, "", 1, 0, 0, Map.of(),
                Map.of(M + "creeper", 20.0), M + "creeper", Map.of(), List.of());
        defender.start(fight(), 0);
        assertNull(defender.flushSettled(1), "running action flushes null");
        body.last().fail("died", "", new FightReport(0, false, null, 1, 0, 4.0, 0, 2, 2.0, "died", diedDetails));
        Map<String, Object> diedStep = defender.flushSettled(1);
        assertEquals(false, diedStep.get("ok"));
        assertEquals("died", diedStep.get("reason"));
        assertEquals(0.0, diedStep.get("health"));
        assertEquals(M + "creeper", diedStep.get("killed_by"));
        assertEquals(Map.of(M + "creeper", 20.0), diedStep.get("hurt_by"));
        assertFalse(defender.busy());
        assertEquals(List.of("fight"), ops());

        // not_found does not retry during flushSettled
        rebuild();
        defender.start(fight(), 10);
        body.last().fail("not_found", "");
        Map<String, Object> notFoundStep = defender.flushSettled(10);
        assertEquals("not_found", notFoundStep.get("reason"));
        assertEquals(List.of("fight", "fight"), ops(), "no retry started by flushSettled");

        // cornered escape does not start flee walk during flushSettled
        rebuild();
        defender.start(action(Kind.ESCAPE, null, null), 20);
        body.last().fail("cornered", "", new EscapeReport("", 12, 1, 1.5, 1.2, 0.0));
        Map<String, Object> escapeStep = defender.flushSettled(20);
        assertEquals("cornered", escapeStep.get("reason"));
        assertEquals(1, escapeStep.get("jumps"));
        assertFalse(escapeStep.containsKey("end"));
        assertEquals(List.of("fight", "fight", "escape"), ops(), "no follow-up goTo started");

        // USE ok==true returns step; ok==false returns null without calling act()
        GuardAction useSafe = new GuardAction(Kind.WALK_AWAY, "why", null, null, null, null, null, List.of(), null);
        body.vitals(new Vitals(4, 20, 10, 0)).inventory(new Inventory(Map.of(M + "bread", 3), 30, Map.of(),
                List.of(new Inventory.Stack(0, M + "bread", 3))));
        rebuild();
        defender.start(useSafe, 30);
        assertEquals("eat", body.calls().getLast().op());
        body.last().done("");
        Map<String, Object> eatDone = defender.flushSettled(30);
        assertEquals(true, eatDone.get("ok"));
        assertEquals("eat", eatDone.get("action"));

        rebuild();
        defender.start(useSafe, 40);
        assertEquals("eat", body.calls().getLast().op());
        body.last().fail("interrupted", "");
        assertNull(defender.flushSettled(40));
        assertEquals(List.of("fight", "fight", "escape", "eat", "eat"), ops(), "no follow-up walk started after failed eat");

        // ready outcome already prepared at start() is returned and cleared by flushSettled
        rebuild();
        defender.start(action(Kind.BURROW, null, null), 50);
        Map<String, Object> readyOut = defender.flushSettled(50);
        assertEquals(Map.of("action", "burrow"), readyOut);
        assertNull(defender.flushSettled(50));
    }

    // --- cornered: what got no farther from the threat is not tried again unchanged (issue 147)

    private void zombieAt(double x) {
        seen = List.of(new Entity("z1", M + "zombie", x, 64, 0.5, 0.6, 1.95, null, false, false));
    }

    private static EscapeReport timeout() {
        return new EscapeReport("timeout", 200, 0, 0.04, 5.0, 20);
    }

    /** An escape that ran out its time on the spot. */
    private Map<String, Object> runsNowhere() {
        zombieAt(5.5);
        body.onCall(settle("escape", h -> h.done("", timeout())));
        return step(action(Kind.ESCAPE, null, null), 5);
    }

    @Test
    void anEscapeThatGotNoFartherIsRemembered() {
        Map<String, Object> out = runsNowhere();
        assertEquals(true, out.get("no_gain"));
        assertEquals(java.util.Set.of("z1"), defender.flight(now).run());
        assertEquals(java.util.Set.of(), defender.flight(now).walk());
        defender.forgetDefence();
        assertEquals(java.util.Set.of("z1"), defender.flight(now).run(), "it outlasts the defence, or the next one runs again");
        assertEquals(java.util.Set.of(), defender.flight(now + Defender.CORNERED_TICKS + 5).run());
    }

    @Test
    void anEscapeThatGotAwayIsNot() {
        body.onCall(settle("escape", h -> {
            zombieAt(9.5);
            h.done("", timeout());
        }));
        Map<String, Object> out = step(action(Kind.ESCAPE, null, null), 5);
        assertFalse(out.containsKey("no_gain"));
        assertEquals(Guard.Flight.NONE, defender.flight(now));
    }

    @Test
    void aCornerIsForgottenSomewhereElseOrOnceTheBotIsHurt() {
        runsNowhere();
        body.pose(new Pose(0.5 - Defender.CORNER_SIZE - 1, 64, 0.5, 0, 0, true));
        assertEquals(java.util.Set.of(), defender.flight(now).run(), "new ground, new ways out");
        body.pose(new Pose(0.5, 64, 0.5, 0, 0, true));
        runsNowhere();
        body.vitals(new Vitals(18, 20, 20, 5));
        assertEquals(java.util.Set.of(), defender.flight(now).run(), "it reaches the bot after all");
    }

    @Test
    void aMobOutOfReachThatBitesIsWithinReachAgain() {
        runsNowhere();
        body.onCall(settle("fight", h -> h.fail("unreachable", "", new FightReport(0, false, null, 0, 0, 0, 0, 0, FightReport.NONE, "unreachable"))));
        step(fight(), 5);
        assertEquals(java.util.Set.of("z1"), defender.flight(now).run());
        assertEquals(java.util.Set.of("z1"), defender.outOfReach(now));
        body.vitals(new Vitals(18, 20, 20, 5));
        defender.flight(now);
        assertEquals(java.util.Set.of(), defender.outOfReach(now));
    }

    @Test
    void theFightThatFollowsKeepsTheCorner() {
        runsNowhere();
        body.onCall(settle("fight", h -> {
            body.pose(new Pose(5.5, 64, 0.5, 0, 0, true)).vitals(new Vitals(15, 20, 20, 5));
            h.done("", new FightReport(0, false, null, 3, 0, 6.0, 5, 200, 1, ""));
        }));
        step(fight(), 20);
        assertEquals(java.util.Set.of("z1"), defender.flight(now).run(), "a fight begun is fought on, not run from again");
    }

    @Test
    void aCorneredEscapeWithNoRouteEitherIsRemembered() {
        zombieAt(5.5);
        body.onCall(call -> {
            if (call.op().equals("escape")) call.handle().fail("cornered", "");
            if (call.op().equals("goTo")) call.handle().fail("unreachable", "");
        });
        step(action(Kind.ESCAPE, null, null), 20);
        assertEquals(java.util.Set.of("z1"), defender.flight(now).run());
    }

    @Test
    void aWalkAwayOrHomeThatGotNowhereIsRememberedAsAWalk() {
        zombieAt(5.5);
        body.onCall(settle("goTo", h -> h.fail("unreachable", "")));
        for (GuardAction walk : List.of(action(Kind.WALK_AWAY, null, null), action(Kind.REGROUP, null, new Point(20, 64, 0)),
                action(Kind.SHELTER, null, new Point(20, 64, 0)))) {
            rebuild();
            step(walk, 20);
            assertEquals(new Guard.Flight(java.util.Set.of("z1"), java.util.Set.of(), java.util.Set.of()), defender.flight(now), walk.kind().name());
        }
    }

    @Test
    void theLastStandDoesNotBreakOffAtTheHealthFloor() {
        body.vitals(new Vitals(4, 20, 20, 5));
        step(fight(), 1);
        FightOrder order = (FightOrder) body.calls().getLast().args().getFirst();
        assertEquals(0, order.floor());
    }

    /** Live (20261224T031048833339Z): a stopped escape said nothing about the way out, yet the bot took itself for cornered. */
    @Test
    void aRunOrAWalkThatWasStoppedProvesNothing() {
        zombieAt(5.5);
        body.onCall(call -> call.handle().fail("cancelled:check", ""));
        step(action(Kind.ESCAPE, null, null), 5);
        step(action(Kind.REGROUP, null, new Point(20, 64, 0)), 20);
        assertEquals(Guard.Flight.NONE, defender.flight(now));
    }

    @Test
    void aMobGotAwayFromTwiceIsInTheWay() {
        body.onCall(settle("escape", h -> h.done("", new EscapeReport("clear", 60, 0, 14, null, 20))));
        for (int i = 0; i < 3; i++) step(action(Kind.ESCAPE, null, null), 5); // one chase, however many runs
        defender.forgetDefence();
        defender.forgetDefence();
        assertEquals(java.util.Set.of(), defender.flight(now).back());
        step(action(Kind.ESCAPE, null, null), 5);
        defender.forgetDefence();
        assertEquals(java.util.Set.of("z1"), defender.flight(now).back());
        assertEquals(java.util.Set.of(), defender.flight(now + Defender.GETAWAY_TICKS + 5).back());
    }
}