package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.tend.Lanterns;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;

/**
 * Can this state exist in this cell: the block item's own checks that do not depend on where
 * the click landed ({@code canSurvive} of the support it needs, the cells a two-block item also
 * fills). BodyBuild leaves these to the game and reports {@code state_unreachable} after trying
 * every hit point; reach knows them up front, so a planner does not walk to a spot where the
 * block can never go.
 */
final class Attach {
    /** NO: it can never go here; UNKNOWN: a cell the answer needs is not loaded. */
    enum Fit { OK, NO, UNKNOWN }

    private Attach() {}

    static Fit fits(ReachWorld world, Cell at, String state) {
        BlockState s = BlockState.parse(state);
        String name = s.name().substring(s.name().indexOf(':') + 1);
        // A door, tall flower or bed is placed by its lower half or its foot: the item fills the rest
        // itself, so the upper half or head is not a state any click makes in its own cell.
        if ("upper".equals(s.property("half")) || "head".equals(s.property("part"))) return Fit.NO;
        if ("lower".equals(s.property("half"))) {
            Fit up = replaceable(world, at.offset(0, 1, 0));
            if (up != Fit.OK) return up;
        }
        if ("foot".equals(s.property("part"))) {
            Face facing = Face.of(s.property("facing"));
            if (facing == null) return Fit.NO;
            Fit head = replaceable(world, facing.step(at));
            if (head != Fit.OK) return head;
        }
        BlockTable.Support support = world.blocks().support(state);
        if (support.kind() == BlockTable.SupportKind.NONE || support.side() == null) return Fit.OK;
        Cell holder = support.cell(at);
        String below = world.state(holder);
        if (below == null) return Fit.UNKNOWN;
        if (Tend.column(state, below)) return Fit.OK;
        // the support's face that touches the block
        Face touching = support.side().opposite();
        return holds(world, below, touching, name, support.kind()) ? Fit.OK : Fit.NO;
    }

    private static Fit replaceable(ReachWorld world, Cell cell) {
        String s = world.state(cell);
        if (s == null) return Fit.UNKNOWN;
        return world.blocks().replaceable(s) ? Fit.OK : Fit.NO;
    }

    /** The vanilla {@code canSurvive} of each family, as the support requirement it comes down to. */
    private static boolean holds(ReachWorld world, String support, Face touching, String name, BlockTable.SupportKind kind) {
        BlockShapes shapes = world.shapes();
        return switch (kind) {
            case ABOVE -> shapes.sturdy(support, touching, BlockShapes.Support.CENTER);
            // WallSignBlock and WallBannerBlock ask the block's legacy isSolid, not a sturdy face:
            // a sign hangs on a bed, a bottom slab or a stair (run 20261130T133257608468Z)
            case FACING_OPPOSITE -> name.endsWith("_wall_sign") || name.endsWith("_wall_banner")
                ? legacySolid(shapes, support)
                : name.equals("chorus_plant") ? BlockState.name(support).equals("minecraft:chorus_plant")
                : shapes.sturdy(support, touching, BlockShapes.Support.FULL);
            // GrindstoneBlock survives anywhere: it hangs under a chest as well
            case ANY_FACE -> name.equals("grindstone") || shapes.sturdy(support, touching, BlockShapes.Support.FULL);
            case BELOW -> below(world, support, name);
            case NONE -> true;
        };
    }

    /**
     * {@code BlockState.isSolid} (legacySolid): the collision shape's bounds average at least
     * 0.7291666 across the three axes, or reach a full block high. A sign is by its own word.
     */
    private static boolean legacySolid(BlockShapes shapes, String state) {
        if (ClickRules.isSign(state)) return true;
        var boxes = shapes.collision(state);
        if (boxes.isEmpty()) return false;
        double[] lo = {1, 1, 1}, hi = {0, 0, 0};
        for (Box3 b : boxes) {
            for (int axis = 0; axis < 3; axis++) {
                lo[axis] = Math.min(lo[axis], b.min(axis));
                hi[axis] = Math.max(hi[axis], b.max(axis));
            }
        }
        double sizeY = hi[1] - lo[1];
        return ((hi[0] - lo[0]) + sizeY + (hi[2] - lo[2])) / 3 >= 0.7291666666666666 || sizeY >= 1.0;
    }

    private static boolean below(ReachWorld world, String support, String name) {
        BlockShapes shapes = world.shapes();
        if (name.endsWith("torch") || name.endsWith("candle") || Lanterns.small(name)) {
            return shapes.sturdy(support, Face.UP, BlockShapes.Support.CENTER);
        }
        if (name.endsWith("carpet")) return !BlockState.isAir(support); // CarpetBlock: any block under it
        if (name.endsWith("pressure_plate")) {
            return shapes.sturdy(support, Face.UP, BlockShapes.Support.RIGID) || shapes.sturdy(support, Face.UP, BlockShapes.Support.CENTER);
        }
        if (name.endsWith("rail") || name.equals("repeater") || name.equals("comparator")) {
            return shapes.sturdy(support, Face.UP, BlockShapes.Support.RIGID);
        }
        if (name.equals("redstone_wire") && BlockState.name(support).equals("minecraft:hopper")) return true;
        if (name.endsWith("door") || name.equals("redstone_wire")) {
            return shapes.sturdy(support, Face.UP, BlockShapes.Support.FULL);
        }
        // Signs, banners, crops, flowers, cake: vanilla wants a solid block, soil for plants. The pack
        // does not say which soil, so any block with collision that a block can be placed against.
        return !shapes.collision(support).isEmpty() && !world.blocks().replaceable(support);
    }
}
