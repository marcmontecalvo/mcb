package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * bridge_stances, can_reach_from_tower, prop_stances and can_place_with_prop_here as recorded in
 * golden/reach/scaffold_spots.json.gz, against ScaffoldSpots. Differences are named and pinned; each
 * pinned case is re-asked the way its reason says Python asked, and must then agree.
 */
class GoldenScaffoldSpotsTest {
    private static final String STONE = GoldenSpotCases.STONE;
    private static final String SCAFFOLD = GoldenSpotCases.SCAFFOLD;

    @Test
    void scaffoldSpotsAgainstTheRecordedPython() {
        var file = GoldenReach.file("reach/scaffold_spots.json.gz");
        var worlds = GoldenSpotCases.worlds(file, false);
        var air = GoldenSpotCases.worlds(file, true);
        var cases = GoldenReach.cases(file);
        var tally = new GoldenReach.Tally("scaffold_spots", cases.size());
        for (int i = 0; i < cases.size(); i++) {
            var c = cases.get(i);
            String id = (String) c.get("world");
            Object python = c.get("result");
            if (same(python, java(worlds.get(id), c, null))) continue;
            String name = (String) c.get("function");
            String placing = (String) c.get("placing_state");
            if (same(python, java(air.get(id), c, null))) {
                tally.differ("unlisted_cells_are_unknown", i, "" + c.get("source"));
            } else if (Boolean.TRUE.equals(c.get("placing_scaffold")) && placing != null && !isScaffolding(placing)
                && same(python, java(air.get(id), c, SCAFFOLD))) {
                // python: placing_scaffold is a flag, whatever block is placed, and makes scaffolding beside the cell a
                // full cube to the sight; the executor holds the item it places, so with another block in hand it is thin
                tally.differ("scaffold_flag_with_another_item", i, "" + c.get("source"));
            } else if (!Boolean.TRUE.equals(c.get("placing_scaffold")) && isScaffolding(placing)
                && same(python, java(air.get(id), c, STONE))) {
                // python: the scaffolding state without the flag is a plain neighbour test; the executor opens the
                // column and bridge sources from the item itself
                tally.differ("scaffolding_item_without_the_flag", i, "" + c.get("source"));
            } else if (name.equals("bridge_stances") && !(Boolean.TRUE.equals(c.get("placing"))) && explainBridge(worlds.get(id), air.get(id), c) != null) {
                tally.differ(explainBridge(worlds.get(id), air.get(id), c), i, "" + c.get("source"));
            } else {
                tally.differ(name + "_differs", i, c.get("source") + " " + setDiff(python, java(air.get(id), c, null)));
            }
        }
        System.out.println("scaffold_spots agreement " + (cases.size() - tally.differing()) + "/" + cases.size());
        GoldenSpotCases.expect(tally, pinned());
    }

    private static Map<String, Set<Integer>> pinned() {
        // each category's reason is re-checked per case above (the case is re-asked the way python asked it)
        return Map.of(
            "executor_sight_rule", Set.of(3, 37),
            "scaffold_flag_with_another_item", Set.of(32),
            "scaffolding_item_without_the_flag", Set.of(38, 40),
            "unlisted_nodes_are_no_air_to_the_bridge+executor_sight_rule", Set.of(33));
    }

    /**
     * Names why every node only one side lists differs, or null when one is unexplained or the nodes both list
     * change order. A node whose cell or head cell the recording never listed is None to python's bridge, no
     * air, where the air reading makes it a node; any other is where python's ray to the target's centre and
     * the executor's nearest visible point disagree (interacts.json, same categories).
     */
    private static String explainBridge(ReachWorld strict, ReachWorld air, Map<String, Object> c) {
        var target = GoldenReach.cell(c.get("target"));
        double reach = ((Number) c.get("reach")).doubleValue();
        var python = GoldenSpotCases.cellList(c.get("result"));
        @SuppressWarnings("unchecked")
        var got = (List<Cell>) java(air, c, null);
        var all = new java.util.ArrayList<>(python);
        for (Cell n : got) if (!all.contains(n)) all.add(n);
        boolean unlisted = false, sight = false;
        for (Cell n : all) {
            boolean inPython = python.contains(n), inJava = got.contains(n);
            if (inPython == inJava) continue;
            if (inJava && (strict.state(n) == null || strict.state(n.offset(0, 1, 0)) == null)) {
                unlisted = true;
                continue;
            }
            var view = air.with(Map.of(n.offset(0, -1, 0), SCAFFOLD));
            if (PythonInteracts.interacts(view, n, target, reach) != inPython) return null;
            sight = true;
        }
        var common = new java.util.ArrayList<>(python);
        common.retainAll(got);
        var commonJava = new java.util.ArrayList<>(got);
        commonJava.retainAll(python);
        if (!common.equals(commonJava) || !(unlisted || sight)) return null;
        return unlisted && sight ? "unlisted_nodes_are_no_air_to_the_bridge+executor_sight_rule"
            : unlisted ? "unlisted_nodes_are_no_air_to_the_bridge" : "executor_sight_rule";
    }

    private static String setDiff(Object python, Object java) {
        if (!(java instanceof List<?> got)) return "java=" + java + " python=" + python;
        var want = GoldenSpotCases.cellList(python);
        var missing = new java.util.ArrayList<>(want);
        missing.removeAll(got);
        var extra = new java.util.ArrayList<Object>(got);
        extra.removeAll(want);
        return "missing=" + missing + " extra=" + extra;
    }

    private static boolean isScaffolding(String state) {
        return state != null && BlockState.name(state).equals("minecraft:scaffolding");
    }

    /**
     * Java's answer in the shape the recording has: a cell list, a 0/1/2 or a boolean. {@code asState}
     * replaces the placed state to re-ask a case the way its pinned reason says Python asked it.
     */
    @SuppressWarnings("unchecked")
    private static Object java(ReachWorld recorded, Map<String, Object> c, String asState) {
        double reach = ((Number) c.get("reach")).doubleValue();
        var target = GoldenReach.cell(c.get("target"));
        switch ((String) c.get("function")) {
            case "bridge_stances": {
                var goal = withState(goal(recorded, c, target), asState);
                return new ScaffoldSpots(blockAt(recorded, goal), reach).bridge(goal, GoldenSpotCases.here(c.get("position")),
                    GoldenReach.cellSet(c.get("required_support")));
            }
            case "can_reach_from_tower": {
                var goal = withState(goal(recorded, c, target), asState);
                return new ScaffoldSpots(blockAt(recorded, goal), reach).fromTower(goal, GoldenReach.cell(c.get("foot")),
                    GoldenSpotCases.cellList(c.get("tower")), (Boolean) c.get("scaffolding"), GoldenReach.cellSet(c.get("required_support")));
            }
            case "prop_stances":
                return new ScaffoldSpots(recorded, reach).prop(GoldenReach.cell(c.get("prop_pos")), (String) c.get("prop_item"),
                    propGoal(c, target), GoldenSpotCases.here(c.get("position")), 3);
            case "can_place_with_prop_here": {
                var p = (List<Object>) c.get("position");
                var eye = new Vec(((Number) p.get(0)).doubleValue(), ((Number) p.get(1)).doubleValue() + ReachCheck.EYE_HEIGHT, ((Number) p.get(2)).doubleValue());
                return new ScaffoldSpots(recorded, reach).propFrom(eye, GoldenReach.cell(c.get("prop_pos")), (String) c.get("prop_item"), propGoal(c, target));
            }
            default:
                throw new IllegalStateException("unknown function " + c.get("function"));
        }
    }

    /**
     * Python's {@code interacts} rays at any cell, air included; the executor has no block to use there. A
     * non-place goal whose target is no block is asked with stone there, so the geometry is still compared.
     */
    private static ReachWorld blockAt(ReachWorld world, Goal.Reach goal) {
        if (goal.purpose() == Goal.Purpose.PLACE) return world;
        String state = world.state(goal.target());
        boolean block = state != null && !BlockState.isAir(state) && !world.blocks().liquid(state);
        return block ? world : world.with(Map.of(goal.target(), STONE));
    }

    private static Goal.Reach withState(Goal.Reach goal, String state) {
        if (state == null || goal.purpose() != Goal.Purpose.PLACE) return goal;
        return new Goal.Reach(goal.target(), goal.purpose(), state, goal.avoid());
    }

    /** CompanionBody._placing: a precise stance into a cell that takes a block (air, fluid, grass or unknown). */
    private static Goal.Reach goal(ReachWorld world, Map<String, Object> c, Cell target) {
        if (c.containsKey("placing")) return GoldenSpotCases.goal(c, target);
        String state = world.state(target);
        boolean placing = Boolean.TRUE.equals(c.get("precise_stance")) && (state == null || world.blocks().replaceable(state));
        return GoldenSpotCases.goal(c, target, placing);
    }

    private static Goal.Reach propGoal(Map<String, Object> c, Cell target) {
        return new Goal.Reach(target, Goal.Purpose.PLACE, (String) c.get("target_state"), GoldenSpotCases.cells(c.get("avoid")));
    }

    private static boolean same(Object python, Object java) {
        if (java instanceof List<?> l) return GoldenSpotCases.cellList(python).equals(l);
        if (java instanceof Integer n) return ((Number) python).intValue() == n;
        return python.equals(java);
    }
}
