package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.reach.Verdict;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.nio.file.Path;
import java.util.Set;

/**
 * {@link SimRules} answered by the reach unit, the code the live mod runs: standing is
 * RouteGeometry's, break / use / place follow the executor's clicks. Nothing is copied here.
 * <ul>
 *   <li>{@code standable}: {@link ReachWorld#standable}.</li>
 *   <li>{@code passable}: the cell is loaded and has no collision box. Thin collision counts
 *       (open door, ladder, carpet): the body can enter those cells, but the planner's
 *       "clean feet" rule in reach says the same, so a path never needs them to be free.</li>
 *   <li>{@code reach}: the real eye (feet + 1.62) against {@link ReachCheck}. A PLACE has no
 *       state in this interface, so it is judged with a full cube: the position question
 *       (distance, sight to a neighbour face) is the same for every solid block, and the
 *       body's own checks report an occupied cell or a missing support face.</li>
 * </ul>
 * A verdict that is not about where the body stands (occupied, nothing to break, unbreakable,
 * no support face) does not refuse the spot: the body's action reports it with its own reason.
 * A ray through cells nobody loaded is {@code unknown} in reach and counts as not seen here.
 * One {@link ReachWorld} is made per question: it caches reads and must not outlive the tick.
 */
public final class ReachRules implements SimRules {
    /** Stands for "some solid block": placing it needs a neighbour to click and a line of sight. */
    private static final String PROBE = "minecraft:stone";

    private static final double CREATIVE_MORE = .5;

    private final BlockShapes shapes;
    private final BlockTable blocks;
    private final double reach;

    public ReachRules(BlockShapes shapes, BlockTable blocks, double reach) {
        this.shapes = shapes;
        this.blocks = blocks;
        this.reach = reach;
    }

    public static ReachRules measured() {
        return new ReachRules(ShapeTable.vanilla(), BlockTable.vanilla(), SimCosts.measured().reach());
    }

    BlockShapes shapes() { return shapes; }

    BlockTable blocks() { return blocks; }

    /** Vanilla shapes and the KnowledgeDump block pack in {@code packDir} (blocks, tags, items json). */
    public static ReachRules fromPack(Path packDir, double reach) {
        return new ReachRules(ShapeTable.vanilla(), BlockTable.fromPackDir(packDir), reach);
    }

    @Override
    public boolean standable(WorldView world, Cell feet) {
        return world(world).standable(feet);
    }

    @Override
    public boolean passable(WorldView world, Cell c) {
        ReachWorld w = world(world);
        return w.state(c) != null && w.collision(c).isEmpty();
    }

    @Override
    public String reach(WorldView world, Cell feet, Cell target, Goal.Purpose purpose, double distance) {
        return reach(world, ReachCheck.eyeAt(feet), target, purpose, null, distance, reach);
    }

    /** {@code creative}: the game lets a creative player reach half a block further. */
    String reach(WorldView world, Vec eye, Cell target, Goal.Purpose purpose, String state, boolean creative) {
        return reach(world, eye, target, purpose, state, Double.MAX_VALUE, creative ? reach + CREATIVE_MORE : reach);
    }

    private String reach(WorldView world, Vec eye, Cell target, Goal.Purpose purpose, String state, double distance, double arm) {
        String placing = purpose == Goal.Purpose.HANG || purpose == Goal.Purpose.FILL ? state : purpose != Goal.Purpose.PLACE ? null : state == null ? PROBE : state;
        Goal.Reach goal = new Goal.Reach(target, purpose, placing, Set.of(), distance);
        Verdict verdict = new ReachCheck(world(world), arm).check(eye, goal, Set.of());
        if (verdict.ok()) return null;
        return switch (verdict.reason()) {
            case "out_of_reach" -> SimReasons.OUT_OF_REACH;
            case "no_line_of_sight", "state_unreachable", "unknown" -> SimReasons.NO_LINE_OF_SIGHT;
            case "no_support_face", "unplaceable" -> state == null ? null : SimReasons.NO_SUPPORT_FACE;
            default -> null;
        };
    }

    private ReachWorld world(WorldView view) {
        return new ReachWorld(view, shapes, blocks);
    }
}
