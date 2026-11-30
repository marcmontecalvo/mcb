package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.nav.NavPolicy;
import com.vulpine.mcb.core.world.Cell;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A goto request read: the goal and the walk policy (docs/BODY_ACTION_OPS.md, "goto"). Every malformed field is
 * {@code bad_request: <field>}. No policy is {@link NavPolicy#OPEN}: the policy only restricts a walk, and it belongs to
 * this request alone (Walks hands it to the navigator on every start, so nothing carries over to the next goto).
 */
record GotoRequest(Goal goal, NavPolicy policy) {
    private static final int MAX_CELLS = 64, MAX_POLICY_CELLS = 4096, MAX_RESERVE = 36 * 64;
    private static final Set<String> STAND_KEYS = Set.of("stand_on");
    private static final Set<String> REACH_KEYS = Set.of("reach", "purpose", "state", "avoid");
    private static final Set<String> POLICY_KEYS = Set.of("protected", "keep_shut", "costly", "reserve", "no_fall_damage");

    static GotoRequest parse(Map<String, Object> request) {
        var goal = JobPayload.object(request.get("goal"), "goal");
        var policy = request.get("policy");
        return new GotoRequest(goal(goal), policy == null ? NavPolicy.OPEN : policy(JobPayload.object(policy, "policy")));
    }

    private static Goal goal(Map<String, Object> g) {
        boolean stand = g.containsKey("stand_on"), reach = g.containsKey("reach");
        if (stand == reach) throw JobPayload.bad("goal");
        if (stand) {
            unknown(g, STAND_KEYS, "goal.");
            var cells = cells(g.get("stand_on"), "goal.stand_on", MAX_CELLS);
            if (cells.isEmpty()) throw JobPayload.bad("goal.stand_on");
            return Goal.standOn(cells);
        }
        unknown(g, REACH_KEYS, "goal.");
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

    /** Only restrictions: every ability is on, so there is no key to switch one on (the retired ones are refused by name). */
    private static NavPolicy policy(Map<String, Object> p) {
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
        return new NavPolicy(protectedCells, costly, keepShut, reserved, noFallDamage);
    }

    /** {item_id: count}: what the walk must leave in the inventory (only the excess is spendable as a foothold). */
    private static Map<String, Integer> reserve(Object raw) {
        var out = new HashMap<String, Integer>();
        for (var e : JobPayload.object(raw, "policy.reserve").entrySet()) {
            if (!namespaced(e.getKey()) || out.size() >= MAX_CELLS) throw JobPayload.bad("policy.reserve");
            out.put(e.getKey(), whole(e.getValue(), "policy.reserve", 0, MAX_RESERVE));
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
            if (!(entry instanceof List<?> e) || e.size() != 4 || !(e.get(3) instanceof Number n)
                    || !(n.doubleValue() > 0) || Double.isInfinite(n.doubleValue())) throw JobPayload.bad("policy.costly");
            out.put(JobPayload.cell(e.subList(0, 3), "policy.costly"), n.doubleValue());
        }
        return out;
    }

    private static boolean namespaced(String id) {
        return id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+");
    }

    private static int whole(Object raw, String field, int low, int high) {
        if (!(raw instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue())
                || n.doubleValue() < low || n.doubleValue() > high) throw JobPayload.bad(field);
        return n.intValue();
    }
}
