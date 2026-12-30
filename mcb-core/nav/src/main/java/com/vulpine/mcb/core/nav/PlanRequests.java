package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.body.HotFloor;
import com.vulpine.mcb.body.Leap;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.PowderSnowFloor;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.body.CutRule;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.function.BooleanSupplier;

/** Builds the RoutePlanner for one plan from the body's state and the caller's rules. */
final class PlanRequests {
    /** A search with edit edges branches far more, so it gets a larger node budget. */
    static final int NODES_WITH_EDITS = 10_000, NODES_WALKING = 4_000;
    /** The planner refuses larger supplies as malformed. */
    private static final int MAX_SUPPLY = 4096;
    private static final int MAX_STACK = 3, BREAK_BUDGET = 64, PLACE_BUDGET = 64;
    /** Walking sprints only while food allows it (vanilla stops sprinting at 6 or less). */
    private static final int SPRINT_FOOD_ABOVE = 6;
    /** The most places looked at for a plain way before the search that may dig and build is begun. */
    static final int NODES_AT_FIRST = 300;
    private static final String COBBLESTONE = "minecraft:cobblestone";

    private PlanRequests() { }

    /**
     * Everything one plan reads. target: the cells it may end in (one cell is a radius of 0), unless it has ends: stands
     * it may end on instead, with the extra ticks each costs; favored: the previous route's nodes (kept routes are
     * cheaper, so replans do not flip-flop); excluded: [source, target] edges the motor just proved fail;
     * stanceCosts: other bodies and claimed stands as extra ticks; kept: cells no step may cut away (footholds this
     * walk placed, the targets it walks to); edgeCosts: [source, target] edges this body failed on in earlier walks,
     * as extra ticks (priced, never banned).
     */
    record PlanInput(RouteGeometry.Reader reader, Node start, Goal.Near target, WalkRules rules, Abilities abilities,
                     Condition body, Set<List<Node>> excluded, List<Node> favored, Map<Long, Double> stanceCosts,
                     Set<Cell> kept, SortedMap<Cell, Double> ends, Map<List<Node>, Double> edgeCosts) {
        PlanInput(RouteGeometry.Reader reader, Node start, Goal.Near target, WalkRules rules, Abilities abilities,
                  Condition body, Set<List<Node>> excluded, List<Node> favored, Map<Long, Double> stanceCosts,
                  Set<Cell> kept, SortedMap<Cell, Double> ends) {
            this(reader, start, target, rules, abilities, body, excluded, favored, stanceCosts, kept, ends, Map.of());
        }

        /** To the target itself. */
        PlanInput(RouteGeometry.Reader reader, Node start, Goal.Near target, WalkRules rules, Abilities abilities,
                  Condition body, Set<List<Node>> excluded, List<Node> favored, Map<Long, Double> stanceCosts, Set<Cell> kept) {
            this(reader, start, target, rules, abilities, body, excluded, favored, stanceCosts, kept, Collections.emptySortedMap());
        }
    }

    /**
     * A search and the terms it runs under. Whoever holds the search past its end keeps only the {@link Terms}: a
     * finished planner is its whole open set, rise field and cell cache, and kept alive beside the next one (the plan
     * searched on the way, {@link Prefetching}) it doubled what a walk held.
     */
    record Built(RoutePlanner planner, Terms terms) {
        int nodeLimit() { return terms.nodeLimit(); }
        boolean edits() { return terms.edits(); }
        int placeSupply() { return terms.placeSupply(); }
    }

    /** What a search was asked to do, and whether it touched other jobs' cells: all a walk needs of it once it ends. */
    record Terms(int nodeLimit, boolean edits, int placeSupply, BooleanSupplier touchedOthers) { }

    /** The plan and the orders it becomes must agree on sprinting, or the motor refuses the gaps. */
    static boolean sprint(Condition body) {
        return body.food() > SPRINT_FOOD_ABOVE;
    }

    static int nodeLimit(boolean edits) {
        return edits ? NODES_WITH_EDITS : NODES_WALKING;
    }

    /**
     * How deep below a stance the planner and the motors look for a landing: the deepest drop this
     * body's health allows (never below the health floor), or the deepest harmless one when the
     * owner forbids damage. It goes to the motor orders and the spot search (the planner scans to
     * LANDING_MAX and refuses by health itself).
     */
    static int dropDepth(Condition body, WalkRules rules) {
        return FallDamage.deepestDrop(body.fall(), rules.noFallDamage(), RoutePlanner.LANDING_MAX);
    }

    /** The world as the body sees it: what is a floor to it alone, under its boots or since it already stands there. */
    private static RouteGeometry.Reader seen(PlanInput in) {
        var frost = in.body().frost();
        return HotFloor.of(PowderSnowFloor.of(in.reader(), frost.leatherBoots(), frost.inPowderSnow()), in.start().x() + .5, in.start().y(), in.start().z() + .5);
    }

    static Built build(PlanInput in) {
        int supply = placeSupply(in);
        boolean edits = in.abilities().mayBreak() || supply > 0;
        boolean sprint = sprint(in.body());
        Cell centre = in.target().centre();
        Node goal = new Node(centre.x(), centre.y(), centre.z());
        // Unloaded space is planned through at a price (2.0) and ends a segment at the loaded
        // edge: the walk extends it as the body moves, so no goal is "too far" to try.
        // The planner scans every landing down to LANDING_MAX and lets withFalls refuse the ones health forbids:
        // a drop it never saw could not be reported as "refused for health", and the walk could not wait to heal.
        RoutePlanner planner = new RoutePlanner(seen(in), in.start(), goal, in.target().radius(), RoutePlanner.LANDING_MAX, sprint, 2.0)
            .withMoves(true, true)
            .withClimb(true)
            .withGaps(sprint ? Leap.GAP_MAX : 1)
            .withLeaps(in.abilities().windCharges(), in.abilities().waterBucket())
            .withTide(in.abilities().riptide() > 0)
            .withPolicy(true, true, true, true, true, edits ? 4 : 1)
            .withSurvival(0, 1, 8, List.of())
            .withFalls(in.body().fall(), in.rules().noFallDamage())
            .withBreath(in.body().breath())
            .withHistory(Set.copyOf(in.favored()), in.excluded())
            .withStanceCosts(in.stanceCosts())
            .withEdgeCosts(in.edgeCosts());
        if (in.target().radius() > 0) planner.withRegion(in.target().height());
        boolean[] touchedOthers = {false};
        if (edits) planner.withEdits(editPolicy(in.rules(), in.abilities(), in.kept(), touchedOthers));
        if (!in.ends().isEmpty()) {
            Map<Node, Double> ends = new HashMap<>();
            in.ends().forEach((c, cost) -> ends.put(new Node(c.x(), c.y(), c.z()), cost));
            planner.withGoals(ends);
        }
        return new Built(planner, new Terms(nodeLimit(edits), edits, supply, () -> touchedOthers[0]));
    }

    /**
     * The search for a walk, for a job that asks for it ({@link WalkRules#onFootFirst}): most walks are a few steps over open floor, and one that may dig and build first prices what
     * that would cost all round the goal (up to 150,000 cells, half of a server's tick with ten builders on a tower), so a
     * plain way is looked for first: found by the deadline within {@link #NODES_AT_FIRST} places, and nearly straight, so that no edit
     * could shorten it, it is the answer, and the search comes back finished. Otherwise nothing is decided by it.
     */
    static Built search(PlanInput in, long deadlineNanos) {
        Abilities a = in.abilities();
        int supply = placeSupply(in);
        if (!in.rules().onFootFirst() || !a.mayBreak() && supply == 0) return build(in);
        Built plain = build(new PlanInput(in.reader(), in.start(), in.target(), in.rules(), a.onFoot(), in.body(), in.excluded(),
            in.favored(), in.stanceCosts(), in.kept(), in.ends(), in.edgeCosts()));
        // the terms stay what the body could do: that is what the walk was asked under
        return plain.planner().plainWay(NODES_AT_FIRST, deadlineNanos, a.breakCosts())
            ? new Built(plain.planner(), new Terms(nodeLimit(true), true, supply, () -> false)) : build(in);
    }

    /** What the walk's own steps may dig, as the planner decides it: the reach unit asks it for stands to dig out. */
    static CutRule cuts(RouteGeometry.Reader reader, WalkRules rules, Abilities abilities, Set<Cell> kept) {
        return new CutRule(reader, editPolicy(rules, abilities, kept));
    }

    /** Blocks placeable in a row: the spendable solids (beyond the owner's reserve) plus scaffolding. */
    static int placeSupply(PlanInput in) {
        return placeSupply(in.abilities());
    }

    static int placeSupply(Abilities a) {
        return Math.min(MAX_SUPPLY, a.solids() + a.scaffolding());
    }

    static RoutePlanner.EditPolicy editPolicy(PlanInput in) {
        return editPolicy(in.rules(), in.abilities(), in.kept(), null);
    }

    private static RoutePlanner.EditPolicy editPolicy(WalkRules rules, Abilities a, Set<Cell> kept) {
        return editPolicy(rules, a, kept, null);
    }

    private static RoutePlanner.EditPolicy editPolicy(WalkRules rules, Abilities a, Set<Cell> kept, boolean[] touchedOthers) {
        int supply = placeSupply(a);
        boolean place = supply > 0;
        List<String> materials = a.materials();
        Set<Long> protectedCells = new HashSet<>();
        for (Cell c : kept) protectedCells.add(key(c));
        Map<Long, Double> costly = new HashMap<>();
        rules.costlyCells().forEach((c, cost) -> costly.put(key(c), cost));
        // No protected block ids: the break set is natural terrain only, so a chest or a station is never cut.
        return new RoutePlanner.EditPolicy(true, a.breakCosts(), a.fallCosts(), place, place, place, MAX_STACK,
            BREAK_BUDGET, PLACE_BUDGET, supply, protectedCells, Set.of(),
            materials.isEmpty() ? COBBLESTONE : materials.get(0), materials, costly, Math.min(MAX_SUPPLY, a.scaffolding()),
            (x, y, z) -> {
                // a build protects its whole template: asked, never copied for a plan
                if (rules.fixed().contains(x, y, z)) return true;
                boolean hit = rules.others().test(new Cell(x, y, z));
                if (hit && touchedOthers != null) touchedOthers[0] = true;
                return hit;
            });
    }

    private static long key(Cell c) {
        return RoutePlanner.key(c.x(), c.y(), c.z());
    }
}
