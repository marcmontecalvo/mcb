package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.build.rules.BlockFacts;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.scaffold.ScaffoldGame;
import com.vulpine.mcb.core.sim.BodyLift;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldChanges;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/**
 * Scaffolding that falls when it loses its hold, as in the game ({@link ScaffoldGame}): the simulator
 * has no block updates, so breaking a tower's root would leave the rest of the column standing and
 * the job's cleanup would never see it end. Listens to the world and, after a change that touches
 * scaffolding, drops every block of the connected structure whose distance reaches the limit. What
 * falls is lost (the game drops items for the body to pick up; the bench's stock is generous).
 */
public final class ScaffoldPhysics implements WorldChanges {
    private static final int FLOOD = 2048;
    private static final int MIN_Y = -64;

    private static final int[][] AROUND = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};

    private final SimWorld world;
    private final BlockFacts facts;
    private final Simulation sim;
    private boolean falling;

    public ScaffoldPhysics(SimWorld world, BlockFacts facts, Simulation sim) {
        this.world = world;
        this.facts = facts;
        this.sim = sim;
    }

    @Override
    public void onChange(Cell c, String oldState, String newState) {
        if (falling) return;
        boolean touches = States.isScaffolding(oldState) || States.isScaffolding(newState);
        if (!touches && !States.isScaffolding(world.state(c.offset(0, 1, 0)))) return;
        falling = true;
        try {
            Set<Cell> seen = new HashSet<>();
            for (int[] v : AROUND) start(seen, c.offset(v[0], v[1], v[2]));
            start(seen, c);
            start(seen, c.offset(0, 1, 0));
            start(seen, c.offset(0, -1, 0));
        } finally {
            falling = false;
        }
    }

    /**
     * Bodies whose footing went with the scaffolding fall to the first ground below (the simulator has
     * no gravity: a body left hanging in the air can walk nowhere). A request in the build report. Called
     * between ticks, never from a world change: that may be the middle of the body's own walk.
     */
    public void drop() {
        for (SimBody b : sim.bodies()) {
            Cell at = b.feet();
            while (at.y() > MIN_Y && !sim.rules().standable(world, at) && sim.rules().passable(world, at)) at = at.offset(0, -1, 0);
            if (at.equals(b.feet()) || !sim.rules().standable(world, at)) continue;
            b.cancel(); // a walk under way would put the feet back where its route went
            BodyLift.moveTo(b, at);
        }
    }

    private void start(Set<Cell> seen, Cell from) {
        if (seen.contains(from) || !States.isScaffolding(world.state(from))) return;
        Set<Cell> group = new HashSet<>();
        ArrayDeque<Cell> todo = new ArrayDeque<>(java.util.List.of(from));
        group.add(from);
        while (!todo.isEmpty() && group.size() < FLOOD) {
            Cell p = todo.poll();
            for (int[] v : AROUND) {
                Cell n = p.offset(v[0], v[1], v[2]);
                if (!group.contains(n) && States.isScaffolding(world.state(n))) {
                    group.add(n);
                    todo.add(n);
                }
            }
        }
        seen.addAll(group);
        ScaffoldGame.distances(group, p -> {
            Cell under = p.offset(0, -1, 0);
            return !group.contains(under) && States.sturdyUp(world.state(under), facts);
        }).forEach((p, d) -> {
            if (d >= ScaffoldGame.UNSTABLE) world.set(p, "minecraft:air");
        });
    }

}
