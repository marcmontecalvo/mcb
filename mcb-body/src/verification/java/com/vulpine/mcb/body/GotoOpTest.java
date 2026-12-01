package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.nav.NavOutcome;
import com.vulpine.mcb.core.world.Cell;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** The goto op's request (goal and walk rules) and its reply (the walk's outcome). */
public final class GotoOpTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }
    private static void bad(Runnable call, String field) { BadRequest.expect(call, field); checks++; }

    private static Map<String, Object> request(Map<String, Object> goal) {
        var r = new HashMap<String, Object>();
        r.put("op", "goto");
        r.put("goal", goal);
        return r;
    }
    private static List<Object> c(int x, int y, int z) { return List.of((double) x, (double) y, (double) z); }

    public static void main(String[] args) {
        goals();
        nearGoals();
        reachDistances();
        reachAny();
        rules();
        replies();
        System.out.println("GotoOp: " + checks + " checks passed");
    }

    private static void goals() {
        var stand = GotoRequest.parse(request(Map.of("stand_on", List.of(c(1, 64, 2), c(1, 64, 3)))));
        check(stand.goal().equals(Goal.standOn(new Cell(1, 64, 2), new Cell(1, 64, 3))), "stand on two cells");
        check(stand.rules().equals(WalkRules.OPEN), "no policy is the open rules: nothing restricted, nothing kept from an earlier request");
        var reach = GotoRequest.parse(request(Map.of("reach", c(5, 65, 0), "purpose", "break")));
        check(reach.goal().equals(Goal.reachToBreak(new Cell(5, 65, 0))), "reach to break");
        var place = GotoRequest.parse(request(Map.of("reach", c(5, 65, 0), "purpose", "place", "state", "minecraft:stone",
                "avoid", List.of(c(5, 64, 1)))));
        check(place.goal().equals(Goal.reachToPlace(new Cell(5, 65, 0), "minecraft:stone", Set.of(new Cell(5, 64, 1)))), "reach to place");
        check(GotoRequest.parse(request(Map.of("reach", c(0, 64, 0), "purpose", "use"))).goal()
                .equals(Goal.reachToUse(new Cell(0, 64, 0))), "reach to use");
        bad(() -> GotoRequest.parse(Map.of("op", "goto")), "goal");
        bad(() -> GotoRequest.parse(request(Map.of())), "goal");
        bad(() -> GotoRequest.parse(request(Map.of("stand_on", List.of()))), "goal.stand_on");
        bad(() -> GotoRequest.parse(request(Map.of("stand_on", List.of(c(0, 64, 0)), "reach", c(0, 64, 0)))), "goal");
        bad(() -> GotoRequest.parse(request(Map.of("stand_on", List.of(List.of(0.5, 64.0, 0.0))))), "goal.stand_on");
        bad(() -> GotoRequest.parse(request(Map.of("reach", c(0, 64, 0), "purpose", "dig"))), "goal.purpose");
        bad(() -> GotoRequest.parse(request(Map.of("reach", c(0, 64, 0), "purpose", "place"))), "goal.state");
        bad(() -> GotoRequest.parse(request(Map.of("reach", c(0, 64, 0), "purpose", "break", "state", "minecraft:stone"))), "goal.state");
        bad(() -> GotoRequest.parse(request(Map.of("reach", c(0, 64, 0), "purpose", "use", "jump", true))), "goal.jump");
    }

    private static void nearGoals() {
        var near = GotoRequest.parse(request(Map.of("near", c(5, 64, -3), "radius", 2.5)));
        check(near.goal().equals(Goal.near(new Cell(5, 64, -3), 2.5)), "near a cell");
        var flat = GotoRequest.parse(request(Map.of("near", c(5, 64, -3), "radius", 12.0, "height", 1.0)));
        check(flat.goal().equals(Goal.near(new Cell(5, 64, -3), 12, 1)), "near a cell, about level with it");
        check(GotoRequest.parse(request(Map.of("near", c(0, 64, 0), "radius", 0.0))).goal()
                .equals(Goal.near(new Cell(0, 64, 0), 0)), "a radius of 0 is the cell itself");
        bad(() -> GotoRequest.parse(request(Map.of("near", c(0, 64, 0)))), "goal.radius");
        bad(() -> GotoRequest.parse(request(Map.of("near", c(0, 64, 0), "radius", -1.0))), "goal.radius");
        bad(() -> GotoRequest.parse(request(Map.of("near", c(0, 64, 0), "radius", Goal.Near.MAX_RADIUS + 1))), "goal.radius");
        bad(() -> GotoRequest.parse(request(Map.of("near", c(0, 64, 0), "radius", "far"))), "goal.radius");
        bad(() -> GotoRequest.parse(request(Map.of("near", "here", "radius", 2.0))), "goal.near");
        bad(() -> GotoRequest.parse(request(Map.of("near", c(0, 64, 0), "radius", 2.0, "height", -1.0))), "goal.height");
        bad(() -> GotoRequest.parse(request(Map.of("near", c(0, 64, 0), "radius", 2.0, "height", 1.5))), "goal.height");
        bad(() -> GotoRequest.parse(request(Map.of("near", c(0, 64, 0), "radius", 2.0, "purpose", "use"))), "goal.purpose");
        bad(() -> GotoRequest.parse(request(Map.of("near", c(0, 64, 0), "radius", 2.0, "stand_on", List.of(c(0, 64, 0))))), "goal");
        bad(() -> GotoRequest.parse(request(Map.of("near", c(0, 64, 0), "radius", 2.0, "reach", c(0, 64, 0)))), "goal");
        bad(() -> GotoRequest.parse(request(Map.of("stand_on", List.of(c(0, 64, 0)), "radius", 2.0))), "goal.radius");
    }

    private static void reachDistances() {
        var reach = GotoRequest.parse(request(Map.of("reach", c(5, 65, 0), "purpose", "break", "distance", 3.0)));
        check(reach.goal().equals(Goal.reachToBreak(new Cell(5, 65, 0)).within(3)), "work from at most 3 blocks");
        var place = GotoRequest.parse(request(Map.of("reach", c(5, 65, 0), "purpose", "place", "state", "minecraft:stone", "distance", 2.5)));
        check(place.goal().equals(Goal.reachToPlace(new Cell(5, 65, 0), "minecraft:stone").within(2.5)), "place from at most 2.5 blocks");
        for (var wrong : List.<Object>of(0.0, -1.0, "near", Double.POSITIVE_INFINITY, Double.NaN)) {
            bad(() -> GotoRequest.parse(request(Map.of("reach", c(0, 64, 0), "purpose", "use", "distance", wrong))), "goal.distance");
        }
    }

    private static void reachAny() {
        Set<Cell> two = Set.of(new Cell(5, 65, 0), new Cell(9, 12, -4));
        var any = GotoRequest.parse(request(Map.of("reach_any", List.of(c(5, 65, 0), c(9, 12, -4)), "purpose", "break")));
        check(any.goal().equals(Goal.reachToBreakAny(two)), "any of two to break");
        var use = GotoRequest.parse(request(Map.of("reach_any", List.of(c(5, 65, 0), c(9, 12, -4)), "purpose", "use",
                "avoid", List.of(c(5, 64, 1)), "distance", 3.0)));
        check(use.goal().equals(Goal.reachToUseAny(two, Set.of(new Cell(5, 64, 1))).within(3)), "any of two to use, nearer");
        var many = new java.util.ArrayList<Object>();
        for (int x = 0; x <= 64; x++) many.add(c(x, 64, 0));
        bad(() -> GotoRequest.parse(request(Map.of("reach_any", many, "purpose", "break"))), "goal.reach_any");
        bad(() -> GotoRequest.parse(request(Map.of("reach_any", List.of(), "purpose", "break"))), "goal.reach_any");
        bad(() -> GotoRequest.parse(request(Map.of("reach_any", c(5, 65, 0), "purpose", "break"))), "goal.reach_any");
        // Many places to put one block have one state each: that is a plan, not one walk.
        bad(() -> GotoRequest.parse(request(Map.of("reach_any", List.of(c(5, 65, 0)), "purpose", "place"))), "goal.purpose");
        bad(() -> GotoRequest.parse(request(Map.of("reach_any", List.of(c(5, 65, 0))))), "goal.purpose");
        bad(() -> GotoRequest.parse(request(Map.of("reach_any", List.of(c(5, 65, 0)), "purpose", "use", "state", "x"))), "goal.state");
        bad(() -> GotoRequest.parse(request(Map.of("reach_any", List.of(c(5, 65, 0)), "purpose", "use", "distance", 0.0))), "goal.distance");
        bad(() -> GotoRequest.parse(request(Map.of("reach_any", List.of(c(5, 65, 0)), "reach", c(5, 65, 0), "purpose", "use"))), "goal");
    }

    private static void rules() {
        var r =request(Map.of("stand_on", List.of(c(0, 64, 0))));
        r.put("policy", Map.of("protected", List.of(c(1, 64, 0)), "keep_shut", List.of(c(2, 64, 0)),
                "reserve", Map.of("minecraft:cobblestone", 4.0, "minecraft:dirt", 2.0), "no_fall_damage", true));
        var p = GotoRequest.parse(r).rules();
        check(p.protectedCells().equals(Set.of(new Cell(1, 64, 0))), "protected cells");
        check(p.keepShut().equals(Set.of(new Cell(2, 64, 0))), "keep shut");
        check(p.reserved().equals(Map.of("minecraft:cobblestone", 4, "minecraft:dirt", 2)), "reserve is item -> count");
        check(p.noFallDamage(), "no fall damage");
        check(!WalkRules.OPEN.noFallDamage(), "drops that hurt are allowed by default");
        var costly = request(Map.of("stand_on", List.of(c(0, 64, 0))));
        costly.put("policy", Map.of("costly", List.of(List.of(3.0, 64.0, 1.0, 12.5), List.of(4.0, 65.0, 1.0, 8.0))));
        check(GotoRequest.parse(costly).rules().costlyCells()
                .equals(Map.of(new Cell(3, 64, 1), 12.5, new Cell(4, 65, 1), 8.0)), "costly cells");
        for (var wrong : List.<Object>of("x", List.of(c(1, 64, 1)), List.of(List.of(1.0, 64.0, 1.0, 0.0)),
                List.of(List.of(1.0, 64.0, 1.0, -2.0)), List.of(List.of(1.0, 64.0, 1.0, "a")),
                List.of(List.of(1.5, 64.0, 1.0, 2.0)), List.of(List.of(1.0, 64.0, 1.0, Double.POSITIVE_INFINITY)))) {
            var bad = request(Map.of("stand_on", List.of(c(0, 64, 0))));
            bad.put("policy", Map.of("costly", wrong));
            bad(() -> GotoRequest.parse(bad), "policy.costly");
        }
        var empty = request(Map.of("stand_on", List.of(c(0, 64, 0))));
        empty.put("policy", Map.of());
        check(GotoRequest.parse(empty).rules().equals(WalkRules.OPEN), "an empty policy is open");
        // The retired keys are refused by name, not ignored: a caller still sending them is wrong about what the walk does.
        for (var wrong : List.<Map<String, Object>>of(Map.of("max_drop", 6.0), Map.of("materials", List.of("minecraft:dirt")),
                Map.of("break_costs", Map.of("minecraft:stone", 20.0)), Map.of("tools", Map.of("minecraft:stone", "minecraft:iron_pickaxe")),
                Map.of("reserve", 4.0), Map.of("reserve", List.of("minecraft:dirt")), Map.of("reserve", Map.of("dirt", 4.0)),
                Map.of("reserve", Map.of("minecraft:dirt", -1.0)), Map.of("reserve", Map.of("minecraft:dirt", 1.5)),
                Map.of("no_fall_damage", "yes"), Map.of("fly", true))) {
            var bad = request(Map.of("stand_on", List.of(c(0, 64, 0))));
            bad.put("policy", wrong);
            String field = "policy." + wrong.keySet().iterator().next();
            bad(() -> GotoRequest.parse(bad), field);
        }
    }

    private static void replies() {
        var arrived = new NavOutcome("", new Pose(1.5, 64, 2.5, 0, 0, true), new Cell(1, 64, 2), 40, 1, 0, "reached", "", false,
                List.of(new Cell(3, 63, 2)), Map.of(new Cell(4, 64, 2), "minecraft:stone"), 3.5, "",
                new TreeSet<>(Set.of(new Cell(2, 66, 2), new Cell(1, 66, 2))));
        var out = GotoReply.outcome(arrived);
        check(out.get("targets").equals(List.of(List.of(1, 66, 2), List.of(2, 66, 2))), "what the stand serves");
        check(out.get("damage").equals(3.5), "damage taken on the walk");
        check(out.get("no_spot_why").equals(""), "no refusals on a walk that arrived");
        check(out.get("end").equals(List.of(1.5, 64.0, 2.5)) && out.get("spot").equals(List.of(1, 64, 2)), "end and spot");
        check(out.get("ticks").equals(40L) && out.get("plans").equals(1) && out.get("replans").equals(0), "counts");
        check(out.get("last_plan").equals("reached") && out.get("motor_reason").equals("") && out.get("boxed_in").equals(false), "plan facts");
        check(out.get("placed").equals(List.of(List.of(3, 63, 2))), "placed cells");
        check(out.get("broken").equals(List.of(List.of(4, 64, 2, "minecraft:stone"))), "broken cells with their old state");
        var done = GotoReply.finished(7, arrived);
        check(GotoReply.type(arrived).equals("goto_done") && done.get("request_sequence").equals(7L) && done.get("reason").equals("")
                && done.get("detail").equals(arrived.text()), "done reply");
        var lost = new NavOutcome("unreachable", new Pose(0.5, 64, 0.5, 0, 0, true), null, 12, 2, 1, "unreachable", "", true,
                List.of(), Map.of(), 0, "no_line_of_sight=27 out_of_reach=40", new TreeSet<>());
        check(GotoReply.outcome(lost).get("targets").equals(List.of()), "a failed walk serves nothing");
        var failed = GotoReply.finished(8, lost);
        check(GotoReply.type(lost).equals("goto_failed") && failed.get("reason").equals("unreachable"), "failed reply");
        check(GotoReply.outcome(lost).get("no_spot_why").equals("no_line_of_sight=27 out_of_reach=40")
                && GotoReply.outcome(lost).get("damage").equals(0.0), "a failed walk reports its damage and the reach refusals");
        check(!GotoReply.outcome(lost).containsKey("spot"), "no spot is left out");
        var refused = GotoReply.refused(9, "body_busy", "break_block running");
        check(refused.get("reason").equals("body_busy") && refused.get("detail").equals("break_block running")
                && !refused.containsKey("outcome"), "a refusal before any walk has no outcome");
    }
}
