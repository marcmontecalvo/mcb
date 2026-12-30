package com.vulpine.mcb.core.reach;

import static com.vulpine.mcb.core.reach.Box3.px;

import com.vulpine.mcb.core.tend.Lanterns;
import com.vulpine.mcb.core.world.BlockState;
import java.util.List;

/**
 * Blocks that sit against a face of their cell: doors, trapdoors, ladders, torches, signs,
 * banners, buttons, levers, plus the pole-like end rods and chains. Shapes are written for
 * facing north and turned, as vanilla's per-direction tables are.
 */
final class AttachedShapes {
    /** A 3/16 panel against the south edge: a ladder or closed door facing north. */
    private static final Box3 PANEL = px(0, 0, 13, 16, 16, 16);
    private static final Box3 TORCH = px(6, 0, 6, 10, 10, 10);
    private static final Box3 POST_SIGN = px(4, 0, 4, 12, 16, 12);

    private AttachedShapes() {}

    /** The shape of an attached block, or null when {@code id} is none. */
    static Shape of(String id, BlockState s) {
        int turns = Boxes.turns(s.property("facing"));
        if (id.endsWith("_door")) return Shape.solid(Boxes.rotate(PANEL, doorTurns(s, turns)));
        if (id.endsWith("_trapdoor")) return Shape.solid(trapdoor(s, turns));
        if (id.equals("ladder")) return Shape.solid(Boxes.rotate(PANEL, turns));
        if (id.endsWith("wall_torch")) return Shape.ghost(Boxes.rotate(px(5.5, 3, 11, 10.5, 13, 16), turns));
        if (id.endsWith("torch")) return Shape.ghost(TORCH);
        if (id.endsWith("_wall_hanging_sign")) return wallHangingSign(turns);
        if (id.endsWith("_hanging_sign")) return Shape.ghost(px(1, 0, 1, 15, 10, 15));
        if (id.endsWith("_wall_sign")) return Shape.ghost(Boxes.rotate(px(0, 4.5, 14, 16, 12.5, 16), turns));
        if (id.endsWith("_sign")) return Shape.ghost(POST_SIGN);
        if (id.endsWith("_wall_banner")) return Shape.ghost(Boxes.rotate(px(0, 0, 14, 16, 12.5, 16), turns));
        if (id.endsWith("_banner")) return Shape.ghost(POST_SIGN);
        if (id.endsWith("_button")) return Shape.ghost(button(s, turns));
        if (id.equals("lever")) return Shape.ghost(lever(s, turns));
        if (Lanterns.small(id)) return Shape.solid(lantern("true".equals(s.property("hanging"))));
        if (id.equals("end_rod")) return Shape.solid(endRod(s.property("facing")));
        if (id.endsWith("lightning_rod")) return Shape.solid(lightningRod(s.property("facing")));
        if (id.endsWith("chain")) return Shape.solid(chain(s.property("axis")));
        if (id.endsWith("_wall_head") || id.endsWith("_wall_skull")) return Shape.solid(Boxes.rotate(px(4, 4, 8, 12, 12, 16), turns));
        if (id.endsWith("_head") || id.endsWith("_skull")) return Shape.solid(px(4, 0, 4, 12, 8, 12));
        return null;
    }

    /** DoorBlock.getShape: opening swings the panel a quarter turn about its hinge. */
    private static int doorTurns(BlockState s, int turns) {
        if (!"true".equals(s.property("open"))) return turns;
        return "right".equals(s.property("hinge")) ? turns - 1 : turns + 1;
    }

    private static List<Box3> trapdoor(BlockState s, int turns) {
        if ("true".equals(s.property("open"))) return List.of(Boxes.rotate(PANEL, turns));
        return List.of("top".equals(s.property("half")) ? px(0, 13, 0, 16, 16, 16) : px(0, 0, 0, 16, 3, 16));
    }

    /** A hanging sign's plank shows and collides; the board below it is left out (it is not stood on or clicked usefully). */
    private static Shape wallHangingSign(int turns) {
        var plank = px(0, 14, 6, 16, 16, 10);
        return Shape.solid(Boxes.rotate(plank, turns));
    }

    private static Box3 button(BlockState s, int turns) {
        double t = "true".equals(s.property("powered")) ? 1 : 2;
        String face = s.property("face");
        boolean alongZ = turns % 2 == 0;
        if ("ceiling".equals(face)) return alongZ ? px(5, 16 - t, 6, 11, 16, 10) : px(6, 16 - t, 5, 10, 16, 11);
        if ("floor".equals(face)) return alongZ ? px(5, 0, 6, 11, t, 10) : px(6, 0, 5, 10, t, 11);
        return Boxes.rotate(px(5, 6, 16 - t, 11, 10, 16), turns);
    }

    private static Box3 lever(BlockState s, int turns) {
        String face = s.property("face");
        boolean alongZ = turns % 2 == 0;
        if ("ceiling".equals(face)) return alongZ ? px(5, 10, 4, 11, 16, 12) : px(4, 10, 5, 12, 16, 11);
        if ("floor".equals(face)) return alongZ ? px(5, 0, 4, 11, 6, 12) : px(4, 0, 5, 12, 6, 11);
        return Boxes.rotate(px(5, 4, 10, 11, 12, 16), turns);
    }

    private static List<Box3> lantern(boolean hanging) {
        return hanging ? List.of(px(5, 1, 5, 11, 8, 11), px(6, 8, 6, 10, 10, 10)) : List.of(px(5, 0, 5, 11, 7, 11), px(6, 7, 6, 10, 9, 10));
    }

    /** A 1/16 base plate at the back and the 2/16 rod running out along the facing. */
    private static List<Box3> endRod(String facing) {
        if ("down".equals(facing)) return List.of(px(6, 15, 6, 10, 16, 10), px(7, 0, 7, 9, 15, 9));
        if (facing == null || facing.equals("up")) return List.of(px(6, 0, 6, 10, 1, 10), px(7, 1, 7, 9, 16, 9));
        // horizontal: written for north (rod toward -z), turned to the facing
        int turns = Boxes.turns(facing);
        return List.of(Boxes.rotate(px(6, 6, 15, 10, 10, 16), turns), Boxes.rotate(px(7, 7, 0, 9, 9, 15), turns));
    }

    /** Every copper kind of it: 4/16 thick from side to side of its cell (RodBlock). */
    private static List<Box3> lightningRod(String facing) {
        if ("east".equals(facing) || "west".equals(facing)) return List.of(px(0, 6, 6, 16, 10, 10));
        if ("north".equals(facing) || "south".equals(facing)) return List.of(px(6, 6, 0, 10, 10, 16));
        return List.of(px(6, 0, 6, 10, 16, 10));
    }

    private static List<Box3> chain(String axis) {
        if ("x".equals(axis)) return List.of(px(0, 6.5, 6.5, 16, 9.5, 9.5));
        if ("z".equals(axis)) return List.of(px(6.5, 6.5, 0, 9.5, 9.5, 16));
        return List.of(px(6.5, 0, 6.5, 9.5, 16, 9.5));
    }
}
