package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * CompanionBody.stances as recorded in golden/reach/stances.json.gz against Spots.find: the ranked
 * list, the walk costs, each spot's soundness and cover count. Differences are named and pinned;
 * each pinned case is checked to have its reason before it is accepted.
 */
class GoldenSpotsTest {
    private static final String STONE = GoldenSpotCases.STONE;

    @Test
    void stancesAgainstTheRecordedPython() {
        var file = GoldenReach.file("reach/stances.json.gz");
        var worlds = GoldenSpotCases.worlds(file, false);
        var air = GoldenSpotCases.worlds(file, true);
        var cases = GoldenReach.cases(file);
        var tally = new GoldenReach.Tally("stances", cases.size());
        for (int i = 0; i < cases.size(); i++) {
            var c = cases.get(i);
            var run = new Run(c, worlds.get((String) c.get("world")), air.get((String) c.get("world")));
            String category = run.category();
            run.compareWalk(tally, i);
            run.compareHigh(tally, i);
            run.compareSlabs(tally, i);
            if (category != null) {
                tally.differ(category, i, c.get("source") + " placing=" + run.place + " target=" + run.plain.state(run.target) + " " + run.diff());
                continue;
            }
            run.compareFields(tally, i);
        }
        System.out.println("stances agreement " + (cases.size() - tally.differing()) + "/" + cases.size());
        GoldenSpotCases.expect(tally, pinned());
    }

    private static Map<String, Set<Integer>> pinned() {
        // each category's reason is checked per case in Run.category / compareWalk / compareFields; the ids are the recording's
        var out = new TreeMap<String, Set<Integer>>();
        out.put("aim_point_python_did_not_have", Set.of(95));
        out.put("executor_sight_rule", Set.of(0, 1, 5, 15, 24, 25, 30, 40, 45, 50, 59, 64, 69, 74, 79, 93, 98, 108, 113, 118));
        out.put("none_target_is_air_to_place_and_solid_to_walk", Set.of(6));
        out.put("sound_at_the_reach_limit", Set.of(100));
        // the item goes out sideways from inside of a tower too (ScaffoldingBlockItem, a click with the eye in the block)
        out.put("stands_inside_a_scaffolding_tower", Set.of(18, 19, 20, 125, 126, 129, 130));
        out.put("same_stands_ranked_by_a_walk_through_a_scaffolding_tower", Set.of(123, 124));
        out.put("stands_inside_a_scaffolding_tower+executor_sight_rule", Set.of(16));
        out.put("stands_more_than_one_above", Set.of(
            36, 38, 39, 42, 46, 48, 49, 69, 70, 72, 73, 74, 76, 85, 87, 88, 90, 93, 95, 105, 108, 109, 111, 112,
            114, 116, 117));
        // a walk past a block in the way of a drop or a jump, or over a door, which the body does not make, or one
        // onto a slab or a stair's lower step, which it does and Python's whole-cell walk did not (checked against
        // PythonWalk, rule by rule)
        out.put("walk_through_a_block", Set.of(22, 23, 24, 31, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 74, 75, 76, 77, 78, 79, 80, 81, 82, 83, 84,
            85, 86, 87, 88, 103, 104, 105, 106, 107, 108, 109, 110, 111, 112, 113, 114, 115, 116, 117));
        out.put("walk_through_a_block+executor_sight_rule", Set.of(35, 84, 103));
        out.put("walk_through_a_scaffolding_tower", Set.of(16, 17, 123, 124));
        return out;
    }

    /** One recorded case asked of Java in its two readings of the world. */
    private static final class Run {
        final Map<String, Object> c;
        final Cell target;
        final double reach;
        final boolean place;
        final ReachWorld plain;
        /**
         * Python's {@code interacts} rays at any cell, air included, where the executor has no block to use. A
         * non-place case whose target is not a block is asked with stone there so the ranking is still compared.
         */
        final boolean stoneTarget;
        final ReachWorld strict, asAir;
        final SpotRequest request;
        final List<Cell> python;
        final List<Spot> javaSpots;
        final List<Cell> high;
        /** Stands on a floor partway up their cell, which Python left out: its eyes were reckoned from the bottom of a cell. */
        final List<Cell> slabs;
        final List<Cell> java, javaAir;
        /** The recorded walk is Python's own, and the two rules it left out make it Java's. */
        final boolean walkedThroughBlocks;

        @SuppressWarnings("unchecked")
        Run(Map<String, Object> c, ReachWorld strictWorld, ReachWorld airWorld) {
            this.c = c;
            this.target = GoldenReach.cell(c.get("target"));
            this.reach = ((Number) c.get("reach")).doubleValue();
            this.plain = strictWorld;
            Goal.Reach goal = GoldenSpotCases.goal(c, target);
            this.place = goal.purpose() == Goal.Purpose.PLACE;
            String state = strictWorld.state(target);
            this.stoneTarget = !place && (state == null || BlockState.isAir(state) || strictWorld.blocks().liquid(state));
            this.strict = stoneTarget ? strictWorld.with(Map.of(target, STONE)) : strictWorld;
            this.asAir = stoneTarget ? airWorld.with(Map.of(target, STONE)) : airWorld;
            var cover = new TreeMap<Cell, String>();
            for (Object o : (List<Object>) c.get("stance_cover")) {
                var row = (List<Object>) o;
                cover.put(GoldenReach.cell(row.get(0)), row.get(2) == null ? STONE : (String) row.get(2));
            }
            this.request = new SpotRequest(goal, GoldenSpotCases.here(c.get("position")), Set.of(), Set.of(),
                GoldenReach.cellSet(c.get("required_support")), cover, ((Number) c.get("max_drop")).intValue());
            this.python = GoldenSpotCases.cellList(c.get("stances"));
            List<Spot> found = new ArrayList<>(new Spots(strict, reach).find(request));
            this.slabs = found.stream().map(Spot::stand).filter(s -> onSlab(strict, s)).toList();
            found.removeIf(s -> onSlab(strict, s.stand()));
            this.high = found.stream().filter(s -> s.stand().y() > target.y() + 1).map(Spot::stand).toList();
            this.javaSpots = found.stream().filter(s -> s.stand().y() <= target.y() + 1).toList();
            this.java = stands(javaSpots);
            this.javaAir = stands(new Spots(asAir, reach).find(request).stream().filter(s -> !onSlab(asAir, s.stand())).toList());
            this.walkedThroughBlocks = !javaWalk().equals(pythonWalk()) && near(PythonWalk.costs(plain, request.from(), request.maxDrop(), false)).equals(pythonWalk())
                && near(PythonWalk.costs(plain, request.from(), request.maxDrop(), true)).equals(javaWalk());
        }

        static boolean onSlab(ReachWorld world, Cell s) {
            return !world.standable(s) && world.walkable(s);
        }

        /** Each of them works from the eye of a body on that floor. */
        void compareSlabs(GoldenReach.Tally tally, int i) {
            var check = new ReachCheck(strict, reach);
            for (Cell s : slabs) {
                if (!check.check(strict.eyeAt(s), request.goal(), request.supports()).ok()) tally.differ("stand_on_a_slab_that_does_not_work", i, c.get("source") + " " + s);
            }
        }

        List<Cell> stands(List<Spot> spots) {
            var out = new ArrayList<Cell>();
            // the stone put in an empty target is a floor Python's air never gave
            for (Spot s : spots) {
                if (!(stoneTarget && s.stand().equals(target.offset(0, 1, 0))) && s.stand().y() <= target.y() + 1) out.add(s.stand());
            }
            return out;
        }

        /** Python never looked for a stand more than one above the target; the executor accepts each one Java adds. */
        void compareHigh(GoldenReach.Tally tally, int i) {
            if (high.isEmpty()) return;
            var check = new ReachCheck(strict, reach);
            boolean works = high.stream().allMatch(s -> strict.standable(s) && check.check(ReachCheck.eyeAt(s), request.goal(), request.supports()).ok());
            tally.differ(works ? "stands_more_than_one_above" : "high_stand_that_does_not_work", i, c.get("source") + " " + high);
        }

        private static boolean edge(Verdict v) {
            return v.ok() && GoldenReach.onASideEdge(v.click());
        }

        /** null when the lists agree; otherwise the named reason, or "stances_differ" when nothing explains it. */
        String category() {
            if (python.equals(java)) return null;
            if (python.equals(javaAir)) return "unlisted_cells_are_unknown";
            // python's recording lists an empty target as a None entry: air to place into, yet no floor and no
            // passage to its walk (the walk matches in the strict world); Java's air world walks through it, so only
            // the order among equal-looking stands moves, never the set
            if (place && plain.state(target) == null && Set.copyOf(python).equals(Set.copyOf(javaAir))) {
                return "none_target_is_air_to_place_and_solid_to_walk";
            }
            String viaStrict = explain(java);
            if (viaStrict != null) return viaStrict;
            String viaAir = explain(javaAir);
            if (viaAir != null) return "unlisted_cells_are_unknown+" + viaAir;
            var more = new ArrayList<>(java);
            more.removeAll(python);
            var rest = new ArrayList<>(java);
            rest.retainAll(python);
            var check = new ReachCheck(strict, reach);
            if (place && rest.equals(python) && more.stream().allMatch(s -> edge(check.check(ReachCheck.eyeAt(s), request.goal(), request.supports())))) return "aim_point_python_did_not_have";
            return "stances_differ";
        }

        /**
         * Names why every stand only one side lists differs, or null when some stand is unexplained or the stands
         * both list change order. A stand inside a scaffolding tower is one RouteGeometry lets a body stand in (the
         * recording's tower top is no collision); any other, in a non-place case, is where Python's ray to the
         * target's centre and the executor's nearest visible point disagree (the interacts.json categories).
         */
        String explain(List<Cell> got) {
            var check = new ReachCheck(strict, reach);
            var all = new ArrayList<>(python);
            for (Cell s : got) if (!all.contains(s)) all.add(s);
            boolean tower = false, sight = false;
            for (Cell s : all) {
                boolean inPython = python.contains(s), inJava = got.contains(s);
                if (inPython == inJava) continue;
                if (Stands.isScaffolding(plain.state(s))) {
                    tower = true;
                    continue;
                }
                if (place) return null;
                // the Python rule as re-expressed must reproduce the recording, and the executor must give the other answer
                if (PythonInteracts.interacts(plain, s, target, reach) != inPython) return null;
                if (check.useFrom(ReachCheck.eyeAt(s), target).ok() != inJava) return null;
                sight = true;
            }
            var common = new ArrayList<>(python);
            common.retainAll(got);
            var commonJava = new ArrayList<>(got);
            commonJava.retainAll(python);
            // a tower moves the walk costs the ranking is built on, and so does a walk through a block
            if (!tower && !sight && !common.equals(commonJava) && all.stream().anyMatch(s -> Stands.isScaffolding(plain.state(s)))) {
                return "same_stands_ranked_by_a_walk_through_a_scaffolding_tower";
            }
            if (!tower && !walkedThroughBlocks && !common.equals(commonJava)) return null;
            if (!(tower || sight)) return walkedThroughBlocks ? "walk_through_a_block" : null;
            if (!tower && !common.equals(commonJava)) return "walk_through_a_block+executor_sight_rule";
            return tower && sight ? "stands_inside_a_scaffolding_tower+executor_sight_rule" : tower ? "stands_inside_a_scaffolding_tower" : "executor_sight_rule";
        }

        String diff() {
            return diff(java) + " | asAir: " + diff(javaAir);
        }

        private String diff(List<Cell> got) {
            var missing = new ArrayList<>(python);
            missing.removeAll(got);
            var extra = new ArrayList<>(got);
            extra.removeAll(python);
            String order = "";
            if (missing.isEmpty() && extra.isEmpty()) {
                for (int k = 0; k < python.size(); k++) {
                    if (!python.get(k).equals(got.get(k))) {
                        order = " order@" + k + " python=" + python.get(k) + " java=" + got.get(k);
                        break;
                    }
                }
            }
            return "missing=" + missing + " extra=" + extra + order;
        }

        @SuppressWarnings("unchecked")
        void compareFields(GoldenReach.Tally tally, int i) {
            var sound = (List<Object>) c.get("sound");
            var covers = (List<Object>) c.get("covers");
            for (int k = 0; k < javaSpots.size(); k++) {
                if (sound.get(k) != null && javaSpots.get(k).sound() != (Boolean) sound.get(k)) {
                    // a stand at the very end of the reach: an eye 0.15 off the centre decides on a hair, and the two
                    // click-point searches round it differently. Asked with 0.3 less reach, Java's answer is python's.
                    var tighter = new Spots(strict, reach - 0.3).find(request);
                    Cell stand = javaSpots.get(k).stand();
                    boolean expected = (Boolean) sound.get(k);
                    boolean agreesWhenTight = tighter.stream().filter(s -> s.stand().equals(stand)).allMatch(s -> s.sound() == expected);
                    tally.differ(agreesWhenTight ? "sound_at_the_reach_limit" : "sound", i, c.get("source") + " " + stand);
                    break;
                }
            }
            for (int k = 0; k < javaSpots.size(); k++) {
                if (javaSpots.get(k).covers() != ((Number) covers.get(k)).intValue()) {
                    tally.differ("covers", i, c.get("source") + " " + javaSpots.get(k).stand());
                    break;
                }
            }
        }

        private Map<Cell, Integer> javaWalk() {
            return near(WalkFlood.from(plain, request.from(), request.maxDrop(), WalkFlood.LIMIT).costs());
        }

        @SuppressWarnings("unchecked")
        private Map<Cell, Integer> pythonWalk() {
            var out = new HashMap<Cell, Integer>();
            for (Object o : (List<Object>) c.get("walk")) {
                var row = (List<Object>) o;
                out.put(GoldenReach.cell(row), ((Number) row.get(3)).intValue());
            }
            return out;
        }

        /** The cells round the target, which are the ones recorded. */
        private Map<Cell, Integer> near(Map<Cell, Integer> costs) {
            var out = new HashMap<Cell, Integer>();
            costs.forEach((cell, cost) -> {
                int far = Math.max(Math.abs(cell.x() - target.x()), Math.max(Math.abs(cell.y() - target.y()), Math.abs(cell.z() - target.z())));
                if (far <= 6) out.put(cell, cost);
            });
            return out;
        }

        void compareWalk(GoldenReach.Tally tally, int i) {
            var seen = javaWalk();
            var pythonCosts = pythonWalk();
            if (seen.equals(pythonCosts)) return;
            if (walkedThroughBlocks) {
                tally.differ("walk_through_a_block", i, c.get("source") + " " + walkDiff(seen, pythonCosts));
                return;
            }
            // a cell in or beside a scaffolding column is one RouteGeometry lets a body stand in and climb through,
            // where python's walk saw no floor; costs elsewhere agree
            var cells = new HashSet<Cell>(seen.keySet());
            cells.addAll(pythonCosts.keySet());
            boolean tower = cells.stream().filter(n -> !Objects.equals(seen.get(n), pythonCosts.get(n)))
                .allMatch(n -> nearScaffolding(n));
            tally.differ(tower ? "walk_through_a_scaffolding_tower" : "walk", i, c.get("source") + " " + walkDiff(seen, pythonCosts));
        }

        private boolean nearScaffolding(Cell n) {
            for (int dy = -1; dy <= 1; dy++) if (Stands.isScaffolding(plain.state(n.offset(0, dy, 0)))) return true;
            return false;
        }

        private static String walkDiff(Map<Cell, Integer> java, Map<Cell, Integer> python) {
            var out = new ArrayList<String>();
            for (var e : java.entrySet()) if (!e.getValue().equals(python.get(e.getKey()))) out.add(e.getKey() + " java=" + e.getValue() + " python=" + python.get(e.getKey()));
            for (var e : python.entrySet()) if (!java.containsKey(e.getKey())) out.add(e.getKey() + " java=null python=" + e.getValue());
            return out.size() > 6 ? out.subList(0, 6).toString() : out.toString();
        }
    }
}
