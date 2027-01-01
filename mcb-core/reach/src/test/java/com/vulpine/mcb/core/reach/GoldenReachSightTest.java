package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * clickable_from, places_from, interacts and standable against the recorded Python results. Where Java
 * differs for a reason, the case indexes are pinned per category with the reason, and the test checks
 * the reason holds for each case (re-asking with the Python rule's own reading) before it accepts it.
 */
class GoldenReachSightTest {
    private static final String STONE = "minecraft:stone";
    private static final String SCAFFOLD = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";

    private static void expect(GoldenReach.Tally tally, Map<String, Set<Integer>> pinned) {
        tally.write();
        var actual = new TreeMap<String, Set<Integer>>(tally.found);
        assertEquals(new TreeMap<>(pinned), actual, () -> tally.name + " differences changed; see build/golden-report/" + tally.name + ".txt");
    }

    /** One file's worlds, built once each; {@code unlistedIsAir} reads an unlisted cell as air, as the Python recordings do. */
    private static Map<String, ReachWorld> worlds(Map<String, Object> file, boolean unlistedIsAir) {
        var out = new HashMap<String, ReachWorld>();
        @SuppressWarnings("unchecked")
        var names = ((Map<String, Object>) file.get("worlds")).keySet();
        for (String id : names) out.put(id, GoldenWorlds.world(file, id, unlistedIsAir));
        return out;
    }

    private static String category(Verdict java, boolean python) {
        if (java.ok() == python) return null;
        return python ? "java_refuses:" + java.reason() : "java_accepts";
    }

    /**
     * Java says "unknown" where Python reads an unlisted cell as nothing: re-ask with those cells as air,
     * so the geometry is still compared and only a genuine disagreement is a difference of its own.
     */
    private static String unlistedCellsAsAir(Verdict java, Verdict asAir, boolean python) {
        String direct = category(java, python);
        if (direct == null || !"unknown".equals(java.reason())) return direct;
        String again = category(asAir, python);
        return again == null ? "unlisted_cells_are_unknown" : "unlisted_cells_are_unknown+" + again;
    }

    private static boolean taller(ReachWorld world, Cell target) {
        for (Face d : Face.values()) {
            for (Box3 b : world.outline(d.step(target), false)) if (b.max(1) > 1.0) return true;
        }
        return false;
    }

    private static boolean fullCube(java.util.List<Box3> boxes) {
        if (boxes.size() != 1) return false;
        for (int a = 0; a < 3; a++) if (boxes.get(0).min(a) > 0 || boxes.get(0).max(a) < 1) return false;
        return true;
    }

    private static boolean isScaffolding(String state) {
        return state != null && BlockState.name(state).equals("minecraft:scaffolding");
    }

    @Test
    void clickableFrom() {
        var file = GoldenReach.file("reach/clickable_from.json");
        var worlds = worlds(file, false);
        var air = worlds(file, true);
        var cases = GoldenReach.cases(file);
        var tally = new GoldenReach.Tally("clickable_from", cases.size());
        for (int i = 0; i < cases.size(); i++) {
            var c = cases.get(i);
            String state = (String) c.get("state");
            double reach = ((Number) c.get("reach")).doubleValue();
            var eye = GoldenReach.vec(c.get("eye"));
            var target = GoldenReach.cell(c.get("target"));
            var sources = GoldenReach.cellSet(c.get("sources"));
            String wanted = state == null ? STONE : state;
            var verdict = new ReachCheck(worlds.get((String) c.get("world")), reach).placeFrom(eye, target, wanted, sources);
            var asAir = new ReachCheck(air.get((String) c.get("world")), reach).placeFrom(eye, target, wanted, sources);
            String category = unlistedCellsAsAir(verdict, asAir, (Boolean) c.get("result"));
            // the generator records a fence's outline at its collision height (1.5); vanilla's outline stays inside the cell
            if (category != null && !asAir.ok() && taller(air.get((String) c.get("world")), target)) category = "generator_outline_taller_than_a_cell";
            // Python never clicked the block that is replaced (a layer of snow, a vine); vanilla does
            if (category != null && verdict.ok() && verdict.click().source().equals(target)) category = "click_on_the_replaced_block";
            if ("java_accepts".equals(category) && GoldenReach.onASideEdge(verdict.click())) category = "aim_point_python_did_not_have";
            if (category != null) tally.differ(category, i, c.get("source") + " " + verdict.reason());
        }
        expect(tally, Map.of(
            "aim_point_python_did_not_have", GoldenReach.ids("446"),
            "click_on_the_replaced_block", GoldenReach.ids("9"),
            "generator_outline_taller_than_a_cell", GoldenReach.ids("337"),
            // Python reads a cell it was not told about as nothing in the way, and an unlisted target as empty; reach
            // refuses to judge a ray through a cell nobody loaded. Re-asked with the cells as air, Java agrees.
            "unlisted_cells_are_unknown", GoldenReach.ids("16,17,18,21,23,26,27,29,45,58,120,124,136,191,195,204,231,261,267,288,290,292,315,318,321,332,380,384,442,506,535,538,593")));
    }

    @Test
    void placesFrom() {
        var file = GoldenReach.file("reach/places_from.json");
        var worlds = worlds(file, false);
        var air = worlds(file, true);
        var cases = GoldenReach.cases(file);
        var tally = new GoldenReach.Tally("places_from", cases.size());
        for (int i = 0; i < cases.size(); i++) {
            var c = cases.get(i);
            String state = (String) c.get("state");
            boolean scaffold = (Boolean) c.get("scaffold"), python = (Boolean) c.get("result");
            // companion_body.places_from(scaffold=True) is "the body holds scaffolding"
            String wanted = scaffold && state == null ? SCAFFOLD : state == null ? STONE : state;
            double reach = ((Number) c.get("reach")).doubleValue();
            var check = new ReachCheck(worlds.get((String) c.get("world")), reach);
            var eye = GoldenReach.vec(c.get("eye"));
            var target = GoldenReach.cell(c.get("target"));
            var required = GoldenReach.cellSet(c.get("required"));
            var verdict = check.placeFrom(eye, target, wanted, required);
            var asAir = new ReachCheck(air.get((String) c.get("world")), reach).placeFrom(eye, target, wanted, required);
            String category = unlistedCellsAsAir(verdict, asAir, python);
            if (category != null) category = explain(category, check, worlds.get((String) c.get("world")), c, wanted, python, verdict, eye, target, required);
            if (category != null) tally.differ(category, i, c.get("source") + " " + verdict.reason());
        }
        expect(tally, Map.of(
            "unlisted_cells_are_unknown", GoldenReach.ids("0,3,4,6,8,10,11,131,132,172"),
            // python: scaffold=True is a flag, whatever block is placed; Java opens the column and bridge sources
            // only for the scaffolding item (BodyBuild), and sees scaffolding as a full cube only while holding it.
            // Asked with scaffolding, Java agrees with Python; 135, 155 and 186 have scaffolding beside the cell.
            "scaffold_flag_with_another_item", GoldenReach.ids("111,135,155,157,186,187"),
            // python: scaffold=False with the scaffolding state is a plain neighbour test; Java opens the
            // column and bridge sources from the item itself, so the click lands on a block beside the cell
            "scaffolding_item_without_the_flag", GoldenReach.ids("134,144,176,184"),
            // python's column rule wants all five eyes (centre and four 0.2 offsets) to see a side of the column
            // (a soundness margin); Java is asked about the one eye it is given, Spots checks the margin itself
            "column_rule_needs_five_eyes", GoldenReach.ids("70,99"),
            // python never clicked from inside of a block of scaffolding; the item then goes out on the side the player looks to
            "click_from_inside_a_scaffolding_tower", GoldenReach.ids("178")));
    }

    /** Names the reason one places_from disagreement is a known difference, or returns it unexplained. */
    private static String explain(String category, ReachCheck check, ReachWorld world, Map<String, Object> c, String wanted, boolean python,
                                  Verdict verdict, Vec eye, Cell target, Set<Cell> required) {
        boolean scaffold = (Boolean) c.get("scaffold");
        String state = (String) c.get("state");
        Cell head = new Cell((int) Math.floor(eye.x()), (int) Math.floor(eye.y()), (int) Math.floor(eye.z()));
        if (isScaffolding(wanted) && verdict.ok() && !python && scaffold && verdict.click().source().equals(head) && isScaffolding(String.valueOf(world.state(head)))) {
            return "click_from_inside_a_scaffolding_tower";
        }
        if (scaffold && state != null && !isScaffolding(state)) {
            // re-ask as a body holding scaffolding would
            var held = check.placeFrom(eye, target, SCAFFOLD, required);
            if (held.ok() == python) return "scaffold_flag_with_another_item";
            // Python's flag also makes the scaffolding beside the cell a full cube to sight; the executor holds the
            // item it places, so with another block in hand that scaffolding is its thin shape
            if (python && !verdict.ok() && scaffoldingBeside(world, target)) return "scaffold_flag_with_another_item";
            return category;
        }
        if (!scaffold && isScaffolding(wanted) && verdict.ok() && !python) {
            var click = verdict.click();
            // a plain neighbour click puts the block against the clicked face; anything else is the item's own column or bridge walk
            return click.face().step(click.source()).equals(target) ? category : "scaffolding_item_without_the_flag";
        }
        if (scaffold && isScaffolding(wanted) && verdict.ok() && !python) {
            return allFiveEyes(check, eye, target, wanted, required) ? category : "column_rule_needs_five_eyes";
        }
        return category;
    }

    private static boolean scaffoldingBeside(ReachWorld world, Cell target) {
        for (Face d : Face.values()) if (isScaffolding(world.state(d.step(target)))) return true;
        return false;
    }

    /** Python's soundness margin: the centre and the four corners 0.2 away. */
    private static boolean allFiveEyes(ReachCheck check, Vec eye, Cell target, String state, Set<Cell> required) {
        for (double[] o : new double[][] {{0, 0}, {0.2, 0.2}, {-0.2, 0.2}, {0.2, -0.2}, {-0.2, -0.2}}) {
            var shifted = eye.add(o[0], 0, o[1]);
            if (!check.placeFrom(shifted, target, state, required).ok()) return false;
        }
        return true;
    }

    @Test
    void interactsAgainstTheExecutorsRule() {
        var file = GoldenReach.file("reach/interacts.json");
        var worlds = worlds(file, false);
        var cases = GoldenReach.cases(file);
        var tally = new GoldenReach.Tally("interacts", cases.size());
        int pythonReadCorrectly = 0;
        for (int i = 0; i < cases.size(); i++) {
            var c = cases.get(i);
            var world = worlds.get((String) c.get("world"));
            Cell node = GoldenReach.cell(c.get("node"));
            Cell target = GoldenReach.cell(c.get("target"));
            double reach = ((Number) c.get("reach")).doubleValue();
            boolean python = (Boolean) c.get("result");
            // the re-expression of the Python rule must reproduce every recorded answer
            if (PythonInteracts.interacts(world, node, target, reach) == python) pythonReadCorrectly++;
            var eye = ReachCheck.eyeAt(node);
            var verdict = new ReachCheck(world, reach).useFrom(eye, target);
            String category = category(verdict, python);
            if (category == null) continue;
            if (verdict.reason().equals("nothing_to_use")) {
                // python rays to any cell; the executor has no block there to use
                tally.differ("target_is_air_or_fluid", i, "" + c.get("source"));
                continue;
            }
            // is the straight line to the centre (python's only ray) stopped by an outline before the target?
            var centre = Sight.clip(world, false, eye, Vec.centre(target));
            boolean centreBlocked = centre.hit() != null && !centre.hit().cell().equals(target);
            if (python) {
                tally.differ(centreBlocked ? "outline_stops_a_ray_that_collision_does_not" : "java_refuses:" + verdict.reason(), i, "" + c.get("source"));
            } else if (centreBlocked) {
                tally.differ("another_point_of_the_block_is_in_sight", i, "" + c.get("source"));
            } else {
                // Python stops at any cell with a collision box, whole-cell; the centre ray here passes beside a partial box
                Cell blocker = PythonInteracts.blocker(world, node, target, reach);
                boolean partial = blocker != null && !blocker.equals(PythonInteracts.TOO_FAR) && !fullCube(world.collision(blocker));
                boolean far = PythonInteracts.TOO_FAR.equals(blocker);
                tally.differ(partial ? "python_stops_at_a_partial_box_the_ray_passes_beside" : far ? "centre_out_of_reach_a_nearer_point_is_in" : "java_accepts", i, "" + c.get("source") + " blocker=" + blocker);
            }
        }
        assertEquals(cases.size(), pythonReadCorrectly, "the Python rule as re-expressed here must match every recorded case");
        System.out.println("interacts agreement " + (cases.size() - tally.differing()) + "/" + cases.size());
        expect(tally, Map.of(
            "target_is_air_or_fluid", GoldenReach.ids("2,6,10,33,43,44,47,53,55,58,90,91,92,94,95,99,140,147,149"),
            "outline_stops_a_ray_that_collision_does_not", GoldenReach.ids("79,110,135,152,156,158,163,169,178,181,183,188,192,205"),
            "another_point_of_the_block_is_in_sight", GoldenReach.ids("20,25,27,68,84,88,167,187"),
            // python blocks on any cell holding a collision box; the executor's ray passes the empty part of a slab or stair
            "python_stops_at_a_partial_box_the_ray_passes_beside", GoldenReach.ids("67,80,139"),
            // python measures reach to the block's centre; the executor to the point it clicks, and a near face is in reach
            "centre_out_of_reach_a_nearer_point_is_in", GoldenReach.ids("73,161,177")));
    }

    @Test
    void standableIsTheMotorsGeometryOrATowerTop() {
        var file = GoldenReach.file("reach/standable.json");
        var worlds = worlds(file, false);
        var cases = GoldenReach.cases(file);
        var tally = new GoldenReach.Tally("standable", cases.size());
        for (int i = 0; i < cases.size(); i++) {
            var c = cases.get(i);
            var world = worlds.get((String) c.get("world"));
            Cell node = GoldenReach.cell(c.get("node"));
            boolean python = (Boolean) c.get("standable") || (Boolean) c.get("tower_top");
            boolean java = world.standable(node);
            if (java == python) continue;
            // the motor's geometry lets a body stand inside a scaffolding tower (it climbs); collision_geometry does not
            boolean inTower = java && isScaffolding(world.state(node)) && isScaffolding(world.state(node.offset(0, -1, 0)));
            tally.differ(inTower ? "stands_inside_a_scaffolding_tower" : java ? "java_stands" : "java_refuses", i, c.get("source") + " " + c.get("node"));
        }
        expect(tally, Map.of("stands_inside_a_scaffolding_tower", GoldenReach.ids("53,54,123,124,193,263,264,300")));
    }
}
