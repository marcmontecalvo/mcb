package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.world.Cell;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A goto request read: the goal and the walk rules (docs/BODY_ACTION_OPS.md, "goto"). Every malformed field is
 * {@code bad_request: <field>}. No policy is {@link WalkRules#OPEN}: the rules only add to a walk, and they belong to
 * this request alone (Walks hands them to the navigator with every walk, so nothing carries over to the next goto).
 */
record GotoRequest(Goal goal, WalkRules rules) {
    private static final int MAX_CELLS = 64, MAX_POLICY_CELLS = 4096, MAX_RESERVE = 36 * 64, MAX_HEIGHT = 384;
    /** Each kind of goal by the key that names it, with the keys it takes. */
    private static final Map<String, Set<String>> GOAL_KEYS = Map.of(
            "stand_on", Set.of("stand_on"),
            "near", Set.of("near", "radius", "height"),
            "reach", Set.of("reach", "purpose", "state", "avoid", "distance"),
            "reach_any", Set.of("reach_any", "purpose", "avoid", "distance"));
    private static final Set<String> POLICY_KEYS = Set.of("protected", "keep_shut", "costly", "reserve", "no_fall_damage");

    static GotoRequest parse(Map<String, Object> request) {
        var goal = JobPayload.object(request.get("goal"), "goal");
        var policy = request.get("policy");
        return new GotoRequest(goal(goal), policy == null ? WalkRules.OPEN : rules(JobPayload.object(policy, "policy")));
    }

    private static Goal goal(Map<String, Object> g) {
        var kinds = GOAL_KEYS.keySet().stream().filter(g::containsKey).toList();
        if (kinds.size() != 1) throw JobPayload.bad("goal");
        String kind = kinds.getFirst();
        unknown(g, GOAL_KEYS.get(kind), "goal.");
        return switch (kind) {
            case "stand_on" -> {
                var cells = cells(g.get("stand_on"), "goal.stand_on", MAX_CELLS);
                if (cells.isEmpty()) throw JobPayload.bad("goal.stand_on");
                yield Goal.standOn(cells);
            }
            case "near" -> near(g);
            case "reach_any" -> {
                var any = reachAny(g);
                yield g.containsKey("distance") ? any.within(positive(g.get("distance"), "goal.distance")) : any;
            }
            default -> {
                var reach = reach(g);
                yield g.containsKey("distance") ? reach.within(positive(g.get("distance"), "goal.distance")) : reach;
            }
        };
    }

    private static Goal near(Map<String, Object> g) {
        Cell centre = JobPayload.cell(g.get("near"), "goal.near");
        double radius = JobPayload.number(g.get("radius"), "goal.radius", 0, Goal.Near.MAX_RADIUS);
        if (!g.containsKey("height")) return Goal.near(centre, radius);
        return Goal.near(centre, radius, JobPayload.whole(g.get("height"), "goal.height", 0, MAX_HEIGHT));
    }

    private static Goal.Reach reach(Map<String, Object> g) {
        Cell target = JobPayload.cell(g.get("reach"), "goal.reach");
        var avoid = g.containsKey("avoid") ? cells(g.get("avoid"), "goal.avoid", MAX_CELLS) : Set.<Cell>of();
        Object state = g.get("state");
        if (!(g.get("purpose") instanceof String purpose)) throw JobPayload.bad("goal.purpose");
        return switch (purpose) {
            case "place" -> {
                if (!(state instanceof String s) || s.isEmpty() || s.length() > 512) throw JobPayload.bad("goal.state");
                yield Goal.reachToPlace(target, s, avoid);
            }
            case "break", "use" -> {
                if (state != null) throw JobPayload.bad("goal.state");
                yield purpose.equals("break") ? Goal.reachToBreak(target, avoid) : Goal.reachToUse(target, avoid);
            }
            default -> throw JobPayload.bad("goal.purpose");
        };
    }

    private static Goal.ReachAny reachAny(Map<String, Object> g) {
        var targets = cells(g.get("reach_any"), "goal.reach_any", MAX_CELLS);
        if (targets.isEmpty()) throw JobPayload.bad("goal.reach_any");
        var avoid = g.containsKey("avoid") ? cells(g.get("avoid"), "goal.avoid", MAX_CELLS) : Set.<Cell>of();
        return switch (g.get("purpose") instanceof String purpose ? purpose : "") {
            case "break" -> Goal.reachToBreakAny(targets, avoid);
            case "use" -> Goal.reachToUseAny(targets, avoid);
            default -> throw JobPayload.bad("goal.purpose");
        };
    }

    /** Only additions: every ability is on, so there is no key to switch one on (the retired ones are refused by name). */
    private static WalkRules rules(Map<String, Object> p) {
        unknown(p, POLICY_KEYS, "policy.");
        Set<Cell> protectedCells = p.containsKey("protected") ? cells(p.get("protected"), "policy.protected", MAX_POLICY_CELLS) : Set.of();
        Set<Cell> keepShut = p.containsKey("keep_shut") ? cells(p.get("keep_shut"), "policy.keep_shut", MAX_POLICY_CELLS) : Set.of();
        Map<Cell, Double> costly = p.containsKey("costly") ? costly(p.get("costly")) : Map.of();
        Map<String, Integer> reserved = p.containsKey("reserve") ? reserve(p.get("reserve")) : Map.of();
        boolean noFallDamage = false;
        if (p.containsKey("no_fall_damage")) {
            if (!(p.get("no_fall_damage") instanceof Boolean b)) throw JobPayload.bad("policy.no_fall_damage");
            noFallDamage = b;
        }
        return new WalkRules(protectedCells, costly, keepShut, reserved, noFallDamage);
    }

    /** {item_id: count}: what the walk must leave in the inventory (only the excess is spendable as a foothold). */
    private static Map<String, Integer> reserve(Object raw) {
        var out = new HashMap<String, Integer>();
        for (var e : JobPayload.object(raw, "policy.reserve").entrySet()) {
            if (!namespaced(e.getKey()) || out.size() >= MAX_CELLS) throw JobPayload.bad("policy.reserve");
            out.put(e.getKey(), JobPayload.whole(e.getValue(), "policy.reserve", 0, MAX_RESERVE));
        }
        return out;
    }

    private static void unknown(Map<String, Object> map, Set<String> known, String prefix) {
        for (String key : map.keySet()) if (!known.contains(key)) throw JobPayload.bad(prefix + key);
    }

    private static Set<Cell> cells(Object raw, String field, int max) {
        var out = new LinkedHashSet<Cell>();
        for (Object c : JobPayload.list(raw, field, max)) out.add(JobPayload.cell(c, field));
        return out;
    }

    /** [x, y, z, cost] entries: a walk may break the cell only at that extra (positive, finite) cost. */
    private static Map<Cell, Double> costly(Object raw) {
        var out = new HashMap<Cell, Double>();
        for (Object entry : JobPayload.list(raw, "policy.costly", MAX_POLICY_CELLS)) {
            if (!(entry instanceof List<?> e) || e.size() != 4) throw JobPayload.bad("policy.costly");
            out.put(JobPayload.cell(e.subList(0, 3), "policy.costly"), positive(e.get(3), "policy.costly"));
        }
        return out;
    }

    private static boolean namespaced(String id) {
        return id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+");
    }

    /** More than 0 and finite. */
    private static double positive(Object raw, String field) {
        return JobPayload.number(raw, field, Double.MIN_VALUE, Double.MAX_VALUE);
    }
}
