package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.SpotRequest;
import com.vulpine.mcb.core.reach.Spots;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The live adapter over the reach unit. {@link #facts} starts a tick: it makes that tick's
 * {@code ReachWorld} (one per decision: it caches reads), and the stance questions in the same
 * tick are answered from it, so the planner, the motors and the spot search read one world.
 */
final class ReachSurroundings implements Stances, Sight {
    private final NavTerrain terrain;
    private ReachWorld world;
    private Spots spots;

    ReachSurroundings(NavTerrain terrain) {
        this.terrain = terrain;
    }

    @Override
    public RouteGeometry.Reader facts(Set<Cell> keepShut) {
        ReachWorld w = new ReachWorld(terrain.world(), terrain.shapes(), terrain.blocks());
        world = w;
        spots = null;
        return NavFacts.reader(w, keepShut);
    }

    @Override
    public List<Cell> spots(Goal.Reach goal, Cell from, Set<Cell> occupied, Set<Cell> claimed, int maxDrop) {
        SpotRequest request = SpotRequest.of(goal, from).occupied(occupied).claimed(claimed).maxDrop(maxDrop);
        return spots().find(request).stream().map(com.vulpine.mcb.core.reach.Spot::stand).toList();
    }

    @Override
    public Map<String, Integer> refusals(Goal.Reach goal, Cell from, Set<Cell> occupied, Set<Cell> claimed, int maxDrop) {
        return spots().refusals(SpotRequest.of(goal, from).occupied(occupied).claimed(claimed).maxDrop(maxDrop));
    }

    @Override
    public boolean reaches(Goal.Reach goal, Pose pose) {
        return spots().arrived(pose, goal, Set.of()).ok();
    }

    private Spots spots() {
        if (spots == null) spots = new Spots(world);
        return spots;
    }
}
