package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;

/**
 * Port for the Minecraft-typed facts reach needs to agree with the executor: a blockstate's
 * shapes. mcb-body implements it over the registry ({@code BlockState.getCollisionShape} and
 * {@code getShape} on {@code EmptyBlockGetter.INSTANCE} at {@code BlockPos.ZERO} with
 * {@code CollisionContext.empty()}, {@code isFaceSturdy}); {@link ShapeTable} is the
 * table-backed version for tests and the simulator.
 *
 * <p>States are canonical blockstate strings. Context-dependent shapes follow the empty context:
 * scaffolding collides as its top and legs (the shape for a body above it; a body beside or inside
 * it still walks through, so callers exempt it) and its outline is the same plus the bottom plate;
 * reach adds the held-scaffolding case itself.
 */
public interface BlockShapes {
    /** The collision boxes (empty for air, fluids, plants, torches, signs). */
    List<Box3> collision(String state);

    /** The outline a click ray stops at (ClipContext.Block.OUTLINE): a plant has one, air and fluids none. */
    List<Box3> outline(String state);

    /** The outline in one cell: the game shifts a flower within its block by where it stands. */
    default List<Box3> outline(String state, Cell cell) {
        return outline(state);
    }

    /** How much of a face must be solid: vanilla {@code SupportType}. */
    enum Support { FULL, CENTER, RIGID }

    /**
     * {@code Block.isFaceSturdy(state, face, support)}: can a block that needs support rest on
     * this face. The default reads the collision boxes: FULL needs the whole face covered, CENTER
     * the middle 4/16 square (a lantern, a torch on a post), RIGID all but a 2/16 rim.
     */
    default boolean sturdy(String state, Face face, Support support) {
        double lo = switch (support) { case FULL -> 0; case CENTER -> 7 / 16.0; case RIGID -> 2 / 16.0; };
        double hi = 1 - lo;
        return Faces.covers(collision(state), face, lo, hi);
    }
}
