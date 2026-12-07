package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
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
    private Defender defender;
    private long now;

    private final Defender.Around around = new Defender.Around() {
        @Override public DefensePolicy policy() { return DefensePolicy.DEFAULT; }
        @Override public List<Entity> seen() { return List.of(); }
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
    void aFightEndedByLowHealthEndsTheStepAtOnce() {
        body.onCall(settle("fight", h -> h.fail("low_health", "", new FightReport(0, false, null, 1, 0, 2, 0, 3, 1, "low_health"))));
        Map<String, Object> out = step(fight(), 1);
        assertEquals("low_health", out.get("reason"));
        assertEquals(java.util.Set.of(), defender.outOfReach(now));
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
    void aUseThatSucceedsIsTheStep() {
        body.vitals(new Vitals(4, 20, 10, 0)).inventory(new Inventory(Map.of(M + "bread", 3), 30, Map.of(), List.of(new Inventory.Stack(0, M + "bread", 3))));
        body.onCall(settle("eat", h -> h.done("")));
        Map<String, Object> out = step(new GuardAction(Kind.WALK_AWAY, "why", null, null, null, null, null, List.of(), null), 5);
        assertEquals(List.of("eat"), ops());
        assertEquals(true, out.get("ok"));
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
}
