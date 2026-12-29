package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.Leap;
import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Turns planned edges into the orders the motors take. Pure: nothing here reads or writes the world. */
final class Orders {
    /** The motor's own default: a point is reached within a fifth of a block of its centre. */
    static final double ARRIVAL_RADIUS = 0.2;
    /** Centring for a stance: the reach unit judges from the exact eye, so get as close as the motor can. */
    static final double CENTRE_RADIUS = 0.05;
    /** A step is bounded by this many ticks (the motor accepts 20..400). */
    static final int STEP_TICKS = 160;
    private static final int BREAK_BUDGET = 64, PLACE_BUDGET = 64, MAX_STACK = 3;

    private Orders() { }

    static MovePolicy move(WalkRules rules, Condition body) {
        boolean sprint = PlanRequests.sprint(body);
        // The motor re-checks the drop against the body's health at step-off (route_drop_hurts), so this
        // is only the landing-scan depth, decided by the same rule the plan used.
        return new MovePolicy(true, sprint, true, PlanRequests.dropDepth(body, rules), sprint ? Leap.GAP_MAX : 1, true, true);
    }

    static RouteOrder route(String id, List<Spot> points, WalkRules rules, Condition body) {
        return new RouteOrder(id, points, move(rules, body), false, ARRIVAL_RADIUS, rules.keepShut());
    }

    /** The motor only centres the body: a route of one point twice. */
    static RouteOrder centre(String id, Spot at, WalkRules rules, Condition body) {
        return new RouteOrder(id, List.of(at, at), move(rules, body), true, CENTRE_RADIUS, rules.keepShut());
    }

    static StepOrder step(String id, RoutePlanner.Edit e, WalkRules rules, Abilities abilities, Set<Cell> kept) {
        List<Cell> breaks = cells(e.breaks()), places = cells(e.places());
        // of what the walk protects the motor needs only what this step would touch: a build protects its whole template
        Set<Cell> protectedCells = new HashSet<>();
        for (List<Cell> edits : List.of(breaks, places)) {
            for (Cell c : edits) if (rules.protectedCells().contains(c) || kept.contains(c)) protectedCells.add(c);
        }
        boolean place = abilities.mayPlace();
        List<String> materials = new ArrayList<>(abilities.materials());
        if (abilities.scaffolding() > 0) materials.add(ItemIds.SCAFFOLDING);
        StepRules step = new StepRules(abilities.mayBreak(), place, place, place, BREAK_BUDGET, PLACE_BUDGET,
            abilities.reserve(), MAX_STACK, STEP_TICKS, materials, Set.of(), protectedCells);
        // A pillar ends standing on the block it placed: that is its exit.
        Spot exit = e.kind().equals("pillar") ? spot(e.target()) : null;
        return new StepOrder(id, spot(e.source()), spot(e.target()), e.kind(), breaks, places,
            cells(e.scaffold()), exit, step, abilities.tools());
    }

    static LeapOrder leap(String id, Leap kind, Node from, Node to, WalkRules rules, Condition body) {
        return new LeapOrder(id, kind, spot(from), spot(to), move(rules, body));
    }

    /** "x,y,z" for logs; a half-block height keeps its fraction. */
    static String text(Node n) {
        double y = n.y();
        return n.x() + "," + (y == Math.rint(y) ? String.valueOf((long) y) : String.valueOf(y)) + "," + n.z();
    }

    static Spot spot(Node n) {
        return new Spot(n.x(), n.y(), n.z());
    }

    /** The planner's int triples (scaffold entries carry a fourth number, the support distance). */
    private static List<Cell> cells(List<int[]> raw) {
        List<Cell> cells = new ArrayList<>();
        for (int[] c : raw) cells.add(new Cell(c[0], c[1], c[2]));
        return cells;
    }
}
