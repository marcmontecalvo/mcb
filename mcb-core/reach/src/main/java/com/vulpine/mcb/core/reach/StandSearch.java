package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.body.CutRule;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Every stand of a goal, with the targets each serves. Besides the cells a body can stand in now it offers, for
 * breaking and using, cells a walk could dig out: the body's two cells open or cuttable, with a floor, and the target
 * in sight once they are open. Nothing but those two cells is ever opened for a stand, so the step that takes the body
 * into it makes every cut it needs: a carved stand costs no more than the planner already charges for that step, and
 * arrival stays a plain look from the body's real eye.
 *
 * <p>Carved stands are offered beside a target (it touches the body's feet or head cell). One that sees the target
 * across open space is offered only for a target with no stand at all otherwise: on open ground every visible target
 * would offer dozens of pits beside the ground a body can simply stand on.
 */
final class StandSearch {
    private static final String AIR = "minecraft:air";
    private static final String PILLAR_FLOOR = "minecraft:cobblestone";
    private static final int PILLAR_MAX_DROP = 64; // as many blocks as one walk may place
    private static final Cell[] SIDES = {new Cell(1, 0, 0), new Cell(-1, 0, 0), new Cell(0, 1, 0), new Cell(0, -1, 0), new Cell(0, 0, 1), new Cell(0, 0, -1)};

    private final ReachWorld world;
    private final double reach;
    private final CutRule cuts;
    private final Predicate<Cell> placeable;
    private final Set<Cell> occupied;
    private final ReachCheck check;
    private final SpotSearch search;
    /** The cells looked at as they are, swimming in water, and dug out: what sees the world from there; null where nobody can use. */
    private final Map<Cell, SpotSearch> standing = new HashMap<>();
    private final Map<Cell, SpotSearch> swimming = new HashMap<>();
    private final Map<Cell, SpotSearch> dug = new HashMap<>();
    private final SortedMap<Cell, TreeSet<Cell>> served = new TreeMap<>();

    /** @param cuts what a walk may dig; null: only stands that are standable now */
    StandSearch(ReachWorld world, double reach, Set<Cell> occupied, CutRule cuts, Predicate<Cell> placeable) {
        this.world = world;
        this.reach = reach;
        this.occupied = occupied;
        this.cuts = cuts;
        this.placeable = placeable;
        this.check = new ReachCheck(world, reach, true);
        this.search = new SpotSearch(world, check);
    }

    SortedMap<Cell, Stand> run(Goal goal) {
        List<Goal.Reach> left = new ArrayList<>();
        List<Goal.Reach> ungrounded = new ArrayList<>();
        for (Goal.Reach one : Spots.parts(goal)) {
            if (one.purpose() == Goal.Purpose.PLACE || one.purpose() == Goal.Purpose.HANG) {
                visit(one, false);
                continue;
            }
            if (!present(one.target())) continue;
            // A stand that does not touch the target opens none of the cells around it.
            boolean hidden = hidden(one.target());
            boolean found = !hidden && visit(one, false);
            if (!hidden && (!found || wetTarget(one.target()))) found |= swim(one);
            if (cuts != null) {
                found |= carve(one);
                if (!found && !hidden) left.add(one);
            }
            if (placeable != null && !hidden && !hasOffTargetStand(one.target())) ungrounded.add(one);
        }
        for (Goal.Reach one : left) visit(one, true);
        for (Goal.Reach one : ungrounded) {
            if (!hasOffTargetStand(one.target())) pillar(one);
        }
        SortedMap<Cell, Stand> out = new TreeMap<>();
        served.forEach((stand, targets) -> {
            boolean dry = standing.get(stand) != null;
            boolean wet = !dry && swimming.get(stand) != null;
            boolean carved = !dry && !wet;
            double cost = dry ? (awkward(goal, stand) ? Stand.AWKWARD : 0)
                : wet ? (isWater(stand.offset(0, 1, 0)) ? Stand.UNDERWATER : 0) : 0;
            out.put(stand, new Stand(targets, cost, carved));
        });
        return out;
    }

    private boolean present(Cell target) {
        String state = world.state(target);
        return state != null && !BlockState.isAir(state) && !world.blocks().liquid(state);
    }

    /** All cells around the target; carved ones too, or only the ones standable now. */
    private boolean visit(Goal.Reach goal, boolean carved) {
        boolean found = false;
        for (Cell stand : search.around(goal)) {
            SpotSearch place = standing(stand, goal.avoid());
            if (place == null && carved) place = dug(stand, goal.avoid());
            if (place != null) found |= serves(stand, place, goal);
        }
        return found;
    }

    /** Swimmable stands around an underwater or otherwise ungrounded BREAK/USE target. */
    private boolean swim(Goal.Reach goal) {
        boolean found = false;
        for (Cell stand : search.around(goal)) {
            if (standing(stand, goal.avoid()) != null) continue;
            SpotSearch place = swimming(stand, goal.avoid());
            if (place != null) found |= serves(stand, place, goal);
        }
        return found;
    }

    private boolean isWater(Cell c) {
        String s = world.state(c);
        if (s == null) return false;
        var f = world.blocks().fluid(s);
        return f == BlockTable.Fluid.WATER || f == BlockTable.Fluid.FLOWING_WATER;
    }

    private boolean wetTarget(Cell target) {
        if (isWater(target)) return true;
        for (Cell side : SIDES) {
            if (isWater(target.offset(side.x(), side.y(), side.z()))) return true;
        }
        return false;
    }
    /** The carved stands that touch the target: feet or head beside it, on it, or under it. */
    private boolean carve(Goal.Reach goal) {
        boolean found = false;
        for (Cell side : SIDES) {
            Cell body = goal.target().offset(side.x(), side.y(), side.z());
            // The body's feet there, or its head: below the target only a head, above it only feet.
            if (side.y() != -1) found |= carved(body, goal);
            if (side.y() != 1) found |= carved(body.offset(0, -1, 0), goal);
        }
        return found;
    }

    private boolean carved(Cell stand, Goal.Reach goal) {
        if (Math.abs(stand.y() - goal.target().y()) > Stands.radius(check.reach(goal))) return false;
        if (standing(stand, goal.avoid()) != null) return false;
        SpotSearch place = dug(stand, goal.avoid());
        return place != null && serves(stand, place, goal);
    }

    private boolean serves(Cell stand, SpotSearch place, Goal.Reach goal) {
        if (place.refused(stand, goal, Set.of()) != null) return false;
        served.computeIfAbsent(stand, __ -> new TreeSet<>()).add(goal.target());
        return true;
    }

    /** Full cubes on all six sides: no ray reaches the block, whatever its shape. */
    private boolean hidden(Cell target) {
        for (Cell side : SIDES) {
            if (!world.outline(target.offset(side.x(), side.y(), side.z()), false).contains(Box3.FULL)) return false;
        }
        return true;
    }

    // The goals of one search avoid the same cells, so a place is the same for all of them.

    private SpotSearch standing(Cell stand, Set<Cell> avoid) {
        if (standing.containsKey(stand)) return standing.get(stand);
        SpotSearch place = open(stand, avoid) && world.standable(stand) ? search : null;
        standing.put(stand, place);
        return place;
    }

    private SpotSearch swimming(Cell stand, Set<Cell> avoid) {
        if (swimming.containsKey(stand)) return swimming.get(stand);
        SpotSearch place = open(stand, avoid) && world.swimmable(stand) ? search : null;
        swimming.put(stand, place);
        return place;
    }

    private SpotSearch dug(Cell stand, Set<Cell> avoid) {
        if (dug.containsKey(stand)) return dug.get(stand);
        SpotSearch place = open(stand, avoid) ? dugOut(stand) : null;
        dug.put(stand, place);
        return place;
    }

    private boolean open(Cell stand, Set<Cell> avoid) { return !avoid.contains(stand) && !occupied.contains(stand); }

    private SpotSearch dugOut(Cell feet) {
        if (cuts == null) return null;
        Map<Cell, String> opened = new HashMap<>();
        for (Cell c : List.of(feet, feet.offset(0, 1, 0))) {
            if (cuts.allows(c.x(), c.y(), c.z())) opened.put(c, AIR);
            else if (world.state(c) == null || !world.collision(c).isEmpty()) return null;
        }
        if (opened.isEmpty()) return null;
        ReachWorld dug = world.with(opened);
        return dug.standable(feet) ? new SpotSearch(dug, new ReachCheck(dug, reach, true)) : null;
    }

    private boolean awkward(Goal goal, Cell stand) {
        return goal instanceof Goal.Reach r && r.purpose() == Goal.Purpose.PLACE && !Stands.sound(check, stand, r, Set.of());
    }

    private boolean hasOffTargetStand(Cell target) {
        Cell other = BoxSlots.otherHalf(target, world::state).orElse(null);
        for (var e : served.entrySet()) {
            if (!e.getValue().contains(target)) continue;
            Cell s = e.getKey();
            if (!onTarget(s, target) && (other == null || !onTarget(s, other))) return true;
        }
        return false;
    }

    private static boolean onTarget(Cell stand, Cell target) {
        return stand.equals(target) || stand.equals(target.offset(0, 1, 0));
    }

    /** Offers ungrounded stands whose column can be pillared from standable ground below. */
    private void pillar(Goal.Reach goal) {
        for (Cell stand : search.around(goal)) {
            if (!open(stand, goal.avoid())) continue;
            if (standing(stand, goal.avoid()) != null || swimming(stand, goal.avoid()) != null || dug(stand, goal.avoid()) != null) continue;
            if (!hasPillarBase(stand)) continue;
            ReachWorld withFloor = world.with(Map.of(stand.offset(0, -1, 0), PILLAR_FLOOR));
            if (withFloor.standable(stand)
                && new SpotSearch(withFloor, new ReachCheck(withFloor, reach, true)).refused(stand, goal, Set.of()) == null) {
                served.computeIfAbsent(stand, __ -> new TreeSet<>()).add(goal.target());
            }
        }
    }

    private boolean hasPillarBase(Cell stand) {
        Cell head = stand.offset(0, 1, 0);
        if (world.state(stand) == null || world.state(head) == null) return false;
        if (!world.collision(stand).isEmpty() || !world.collision(head).isEmpty()) return false;
        for (int d = 1; d <= PILLAR_MAX_DROP; d++) {
            Cell cur = stand.offset(0, -d, 0);
            String state = world.state(cur);
            if (state == null || !world.blocks().replaceable(state) || !placeable.test(cur)) return false;
            if (world.standable(cur)) return true;
        }
        return false;
    }
}
