package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Where scaffolding or a prop block would make a goal workable when no spot does. */
public final class ScaffoldSpots {
    /** A scaffolding block as the sensor reports it: no collision for a body beside it. */
    private static final String SCAFFOLD = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
    /** A temporary full-cube block (dirt or cobblestone) for a tower of solid blocks. */
    private static final String SOLID = "minecraft:dirt";

    private final ReachWorld world;
    private final double reach;

    public ScaffoldSpots(ReachWorld world) {
        this(world, ReachCheck.REACH);
    }

    /** A different reach (creative 5.0, a test's short arm); the body's own is {@link ReachCheck#REACH}. */
    public ScaffoldSpots(ReachWorld world, double reach) {
        this.world = world;
        this.reach = reach;
    }

    /** Air cells from which the goal works once a scaffolding block is put under them (a bridge off a tower), nearest first. */
    public List<Cell> bridge(Goal.Reach goal, Cell from, Set<Cell> supports) {
        Cell target = goal.target();
        Cell under = target.offset(0, -1, 0);
        var found = new ArrayList<Cell>();
        int radius = radius(goal);
        for (Cell node : Stands.around(target, radius, -radius, 1)) {
            Cell floor = node.offset(0, -1, 0);
            if (goal.avoid().contains(node) || node.equals(target) || node.equals(under) || floor.equals(target)) continue;
            if (!air(world.state(node)) || !air(world.state(node.offset(0, 1, 0))) || !takesBlock(world.state(floor))) continue;
            var view = world.with(Map.of(floor, SCAFFOLD));
            if (new ReachCheck(view, reach).check(ReachCheck.eyeAt(node), goal, supports).ok()) found.add(node);
        }
        found.sort(Comparator.comparingLong((Cell c) -> c.distanceSquared(from)).thenComparing(Comparator.naturalOrder()));
        return found;
    }

    /** Standing at {@code foot} on top of {@code tower} (scaffolding or a solid temporary): 2 sound, 1 centre only, 0 no. */
    public int fromTower(Goal.Reach goal, Cell foot, Collection<Cell> tower, boolean scaffolding, Set<Cell> supports) {
        Cell target = goal.target();
        if (goal.avoid().contains(foot) || foot.equals(target) || foot.equals(target.offset(0, -1, 0))) return 0;
        var virtual = new HashMap<Cell, String>();
        for (Cell c : tower) virtual.put(c, scaffolding ? SCAFFOLD : SOLID);
        var check = new ReachCheck(world.with(virtual), reach);
        if (!check.check(ReachCheck.eyeAt(foot), goal, supports).ok()) return 0;
        // a break or a use has no margin of its own to measure: the centre eye is the whole answer
        if (goal.purpose() != Goal.Purpose.PLACE) return 2;
        return Stands.sound(check, foot, goal, supports) ? 2 : 1;
    }

    /** Spots from which {@code propState} can be placed at {@code prop} and then clicked to place the goal's state. */
    public List<Cell> prop(Cell prop, String propState, Goal.Reach goal, Cell from, int maxDrop) {
        requirePlace(goal);
        Cell target = goal.target();
        var excluded = new HashSet<>(goal.avoid());
        excluded.addAll(List.of(target, target.offset(0, -1, 0), prop, prop.offset(0, -1, 0)));
        var both = new Both(prop, propState, goal);
        var stands = new ArrayList<Cell>();
        int radius = radius(goal);
        for (Cell node : Stands.around(target, radius, -radius, 1)) {
            if (!excluded.contains(node) && world.standable(node) && both.from(ReachCheck.eyeAt(node))) stands.add(node);
        }
        if (stands.isEmpty()) return List.of();
        WalkFlood flood = WalkFlood.from(world, from, maxDrop, WalkFlood.LIMIT);
        var ranked = new ArrayList<Stands.Ranked>(stands.size());
        for (Cell s : stands) {
            ranked.add(new Stands.Ranked(s, flood.cost(s), s.distanceSquared(from), Stands.cleanFeet(world, s), false, 0));
        }
        ranked.sort(Stands.ORDER);
        var out = new ArrayList<>(ranked.stream().map(Stands.Ranked::stand).toList());
        int head = Math.min(Spots.SOUND_RANKED, out.size());
        var sorted = new ArrayList<>(out.subList(0, head));
        sorted.sort((a, b) -> Boolean.compare(!Stands.sound(a, eye -> both.from(eye)), !Stands.sound(b, eye -> both.from(eye))));
        for (int i = 0; i < head; i++) out.set(i, sorted.get(i));
        return out;
    }

    /** The same two placements from one eye. */
    public boolean propFrom(Vec eye, Cell prop, String propState, Goal.Reach goal) {
        requirePlace(goal);
        // the body's box at this eye must be out of both cells, or the game refuses the block
        var body = new Pose(eye.x(), eye.y() - ReachCheck.EYE_HEIGHT, eye.z(), 0, 0, true);
        if (ReachCheck.crowded(body, prop) || ReachCheck.crowded(body, goal.target())) return false;
        return new Both(prop, propState, goal).from(eye);
    }

    /** Cells round the target a stand can be in. */
    private int radius(Goal.Reach goal) {
        return Stands.radius(new ReachCheck(world, reach).reach(goal));
    }

    private static void requirePlace(Goal.Reach goal) {
        if (goal.purpose() != Goal.Purpose.PLACE) throw new IllegalArgumentException("a prop is for a place goal: " + goal);
    }

    /** Air, any kind: the cell a body or a block may occupy. An unknown cell is not known to be. */
    private static boolean air(String state) {
        return BlockState.isAir(state);
    }

    /** place_sight.takes_block: air, fluid, grass or an unknown cell (the server decides). */
    private boolean takesBlock(String state) {
        return state == null || world.blocks().replaceable(state);
    }

    /** Place the prop, then click it for the goal: both from one eye. */
    private final class Both {
        private final Cell prop;
        private final String propState;
        private final Goal.Reach goal;
        private final ReachCheck plain = new ReachCheck(world, reach);
        private final ReachCheck withProp;

        Both(Cell prop, String propState, Goal.Reach goal) {
            this.prop = prop;
            this.propState = propState;
            this.goal = goal;
            this.withProp = new ReachCheck(world.with(Map.of(prop, propState)), reach);
        }

        boolean from(Vec eye) {
            return plain.placeFrom(eye, prop, propState, Set.of()).ok()
                && withProp.check(eye, goal, Set.of(prop)).ok();
        }
    }
}
