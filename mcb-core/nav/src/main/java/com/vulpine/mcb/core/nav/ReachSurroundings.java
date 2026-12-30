package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.CutRule;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Spots;
import com.vulpine.mcb.core.reach.Stand;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.function.Predicate;

/**
 * The live adapter over the reach unit. {@link #facts} starts a tick: it makes that tick's
 * {@code ReachWorld} (one per decision: it caches reads), and the stance questions in the same
 * tick are answered from it, so the planner, the motors and the stand search read one world.
 */
final class ReachSurroundings implements Stances, Sight {
    private final NavTerrain terrain;
    private ReachWorld world;
    private Spots spots;

    ReachSurroundings(NavTerrain terrain) {
        this.terrain = terrain;
    }

    @Override
    public RouteGeometry.Reader facts(WalkRules rules) {
        ReachWorld w = new ReachWorld(terrain.world(), terrain.shapes(), terrain.blocks());
        world = w;
        spots = null;
        return NavFacts.reader(w, rules);
    }

    @Override
    public boolean sees(Vec from, Vec to) {
        return world.sees(from, to);
    }

    @Override
    public SortedMap<Cell, Stand> stands(Goal goal, Set<Cell> occupied, CutRule cuts) {
        return spots().stands(goal, occupied, cuts);
    }

    @Override
    public SortedMap<Cell, Stand> stands(Goal goal, Set<Cell> occupied, CutRule cuts, Predicate<Cell> placeable) {
        return spots().stands(goal, occupied, cuts, placeable);
    }

    @Override
    public Map<String, Integer> refusals(Goal goal, Set<Cell> occupied) {
        return spots().refusals(goal, occupied);
    }

    @Override
    public SortedSet<Cell> served(Goal goal, Pose pose) {
        return spots().served(pose, goal);
    }

    private Spots spots() {
        if (spots == null) spots = new Spots(world);
        return spots;
    }
}
