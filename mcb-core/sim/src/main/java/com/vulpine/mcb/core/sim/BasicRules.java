package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Stand-in standing and reach rules until the reach unit publishes its API (see
 * {@link SimRules}). Whole cells only: a block either collides as a full cube or not at all
 * (slabs, stairs, fences count as full cubes), fluids and fire are not passable, unknown cells
 * are never passable or standable. Scaffolding is passable (bodies walk through it) and also
 * supports a body standing on top. Reach is measured from the eye (feet + 1.62, cell centre) to
 * the target's centre; line of sight needs every cell the ray crosses, other than the eye, feet
 * and target cells, to be passable. The purpose does not change the test: a place target is
 * normally air and passes the same way.
 */
public final class BasicRules implements SimRules {
    public static final double EYE_HEIGHT = 1.62;
    /** Spacing of line-of-sight samples; finer than a cell so a ray cannot skip a corner cell. */
    private static final double STEP = 0.05;

    private static final Set<String> NON_COLLIDING = Set.of(
        "torch", "wall_torch", "soul_torch", "soul_wall_torch", "redstone_torch", "redstone_wall_torch",
        "redstone_wire", "rail", "powered_rail", "detector_rail", "activator_rail", "vine", "ladder", "scaffolding");
    private static final Set<String> HAZARDS = Set.of(
        "lava", "fire", "soul_fire", "magma_block", "campfire", "soul_campfire", "cactus", "sweet_berry_bush",
        "powder_snow");

    private final double reach;
    /** Classification by state text: block names repeat endlessly, so parse each state once. */
    private final Map<String, Boolean> passableByState = new HashMap<>();

    public BasicRules(double reach) {
        this.reach = reach;
    }

    public static BasicRules measured() {
        return new BasicRules(SimCosts.measured().reach());
    }

    @Override
    public boolean standable(WorldView world, Cell feet) {
        // Every hazard is non-passable, so a hazard at the feet already fails passable().
        if (!passable(world, feet) || !passable(world, feet.offset(0, 1, 0))) return false;
        String below = world.state(feet.offset(0, -1, 0));
        if (below == null) return false;
        String name = BlockState.name(below);
        if (HAZARDS.contains(Blocks.bare(name)) || Blocks.isFluid(name)) return false;
        return !isPassable(below) || Blocks.bare(name).equals("scaffolding");
    }

    @Override
    public boolean passable(WorldView world, Cell c) {
        String state = world.state(c);
        return state != null && isPassable(state);
    }

    @Override
    public String reach(WorldView world, Cell feet, Cell target, Goal.Purpose purpose, double distance) {
        double ex = feet.x() + 0.5, ey = feet.y() + EYE_HEIGHT, ez = feet.z() + 0.5;
        double dx = target.x() + 0.5 - ex, dy = target.y() + 0.5 - ey, dz = target.z() + 0.5 - ez;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length > Math.min(reach, distance)) return SimReasons.OUT_OF_REACH;
        Cell head = feet.offset(0, 1, 0);
        int samples = (int) Math.ceil(length / STEP);
        for (int i = 0; i <= samples; i++) {
            // The eye is never at a cell centre (1.62 is not a half), so length > 0 and samples >= 1.
            double t = (double) i / samples;
            Cell at = new Cell(
                (int) Math.floor(ex + dx * t), (int) Math.floor(ey + dy * t), (int) Math.floor(ez + dz * t));
            if (at.equals(target) || at.equals(feet) || at.equals(head)) continue;
            if (!passable(world, at)) return SimReasons.NO_LINE_OF_SIGHT;
        }
        return null;
    }

    private boolean isPassable(String state) {
        return passableByState.computeIfAbsent(state, BasicRules::classify);
    }

    private static boolean classify(String state) {
        BlockState s = BlockState.parse(state);
        String b = Blocks.bare(s.name());
        if (BlockState.isAir(s.name()) || NON_COLLIDING.contains(b) || Blocks.isSmallPlant(s.name())) return true;
        if (b.endsWith("_sapling") || b.endsWith("_button") || b.endsWith("_pressure_plate") || b.endsWith("_carpet")
            || b.endsWith("_sign") || b.endsWith("_banner")) {
            return true;
        }
        if (b.equals("snow")) return "1".equals(s.property("layers"));
        if (b.endsWith("_door") || b.endsWith("_trapdoor") || b.endsWith("_fence_gate")) return "true".equals(s.property("open"));
        return false;
    }
}
