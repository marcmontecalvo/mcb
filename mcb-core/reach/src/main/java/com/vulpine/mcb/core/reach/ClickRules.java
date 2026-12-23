package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.BlockState;
import java.util.Set;

/**
 * Which blockstates one click can make. The executor (BodyBuild.place) runs the block's own
 * {@code getStateForPlacement} for every visible hit point and four cardinal yaws, so a property
 * the player's facing decides (stairs, furnaces, doors, wall torches) takes any click, as does the
 * {@code rotation} of a sign, banner or head, for which it turns to that very sixteenth. Only what
 * the yaw cannot change is checked here:
 * <ul>
 * <li>slab {@code type}, stair and trapdoor {@code half}: bottom on a floor, top under a ceiling,
 * on a side face by the half of the block that was clicked;</li>
 * <li>a trapdoor clicked on a side face faces that face's direction;</li>
 * <li>a pillar's {@code axis} (logs, chains) is the clicked face's axis;</li>
 * <li>a hopper faces away from the clicked face, down from a floor or a ceiling.</li>
 * </ul>
 * {@link #gives} is the old Python {@code place_state.click_gives} exactly; {@link #makes} adds
 * the rules the executor's cardinal yaws impose and Python never modelled.
 */
final class ClickRules {
    /** A side click this close to a face's middle is a float away from either half: neither half is promised. */
    private static final double MIDDLE = 1e-6;

    /** Looking this close to halfway down, either way may come out. */
    private static final double STEEP = 1e-3;
    private static final Set<String> FACES_THE_BODY = Set.of("barrel", "dispenser", "dropper", "observer", "piston", "sticky_piston", "crafter",
        "command_block", "chain_command_block", "repeating_command_block");

    private ClickRules() {}

    /**
     * Can a click on {@code face} (the clicked block's face toward the target: UP for the floor
     * under it) at height {@code fracY} (hit y minus target y) give {@code state}? A null state
     * or one no click decides: yes.
     */
    static boolean gives(String state, Face face, double fracY) {
        if (state == null || state.isEmpty()) return true;
        BlockState parsed = BlockState.parse(state);
        String name = parsed.name().substring(parsed.name().indexOf(':') + 1);
        var props = parsed.properties();
        if (name.endsWith("_slab")) {
            String kind = props.get("type");
            if (isHalf(kind) && !kind.equals(half(face, fracY))) return false;
        } else if (name.endsWith("_stairs") || name.endsWith("_trapdoor")) {
            String half = props.get("half");
            if (isHalf(half) && !half.equals(half(face, fracY))) return false;
            if (name.endsWith("_trapdoor") && face.horizontal() && !face.id().equals(props.get("facing"))) return false;
        } else if (name.equals("hopper")) {
            String facing = props.get("facing");
            String made = face.horizontal() ? face.opposite().id() : "down";
            if (facing != null && !facing.equals(made)) return false;
        }
        String axis = props.get("axis");
        if (axis != null && (axis.equals("x") || axis.equals("y") || axis.equals("z")) && !axisName(face).equals(axis)) return false;
        return true;
    }

    /**
     * {@link #gives} plus what the item's own checks leave out: blocks that face the clicked side
     * (amethyst, end and lightning rods, wall signs and banners) do, a hanging sign on a wall faces
     * along it, and one under a full block that is not {@code attached} looks one of four ways and
     * takes a click that is not sneaking (WallHangingSignBlock, CeilingHangingSignBlock).
     */
    static boolean makes(String state, Face face, double fracY, boolean sneak) {
        if (!gives(state, face, fracY)) return false;
        if (state == null || state.isEmpty()) return true;
        BlockState parsed = BlockState.parse(state);
        String name = parsed.name().substring(parsed.name().indexOf(':') + 1);
        if (name.endsWith("_wall_hanging_sign")) {
            Face facing = Face.of(parsed.property("facing"));
            return face != Face.DOWN && (facing == null || facing.axis() != face.axis());
        }
        if (freeHanging(parsed)) {
            String rotation = parsed.property("rotation");
            return !sneak && (rotation == null || Integer.parseInt(rotation) % 4 == 0);
        }
        if (isSheet(name)) return "true".equals(parsed.property(face.opposite().id()));
        if (facesClickedSide(name)) {
            Face facing = Face.of(parsed.property("facing"));
            if (facing != null && facing != face) return false;
        }
        return true;
    }

    /**
     * Whether a body that looks from its eye at the clicked point can put this state down. A barrel, a piston and their like
     * face the body, or away from it for an observer, and up or down when it looks more down or up than ahead. The
     * executor's yaws make every horizontal side, so only the pitch decides.
     */
    static boolean looks(String state, Vec eye, Vec hit) {
        if (state == null || state.isEmpty()) return true;
        BlockState parsed = BlockState.parse(state);
        String name = parsed.name().substring(parsed.name().indexOf(':') + 1);
        if (!FACES_THE_BODY.contains(name)) return true;
        String facing = name.equals("crafter") ? parsed.property("orientation") : parsed.property("facing");
        if (facing == null) return true;
        double down = eye.y() - hit.y(), ahead = Math.hypot(hit.x() - eye.x(), hit.z() - eye.z());
        boolean up = facing.startsWith("up");
        if (!up && !facing.startsWith("down")) return ahead > Math.abs(down) + STEEP;
        return Math.abs(down) > ahead + STEEP && down > 0 == (up != name.equals("observer"));
    }

    /** A hanging sign on two chains, straight under a full block: sneaking hangs it on one point instead. */
    static boolean freeHanging(BlockState state) {
        return state.name().endsWith("_hanging_sign") && "false".equals(state.property("attached"));
    }

    private static boolean facesClickedSide(String name) {
        return name.equals("end_rod") || name.equals("lightning_rod") || name.endsWith("amethyst_cluster") || name.endsWith("amethyst_bud")
            || name.endsWith("_wall_sign") || name.endsWith("_wall_banner");
    }

    /** A vine or a lichen hangs on the block that was clicked. */
    private static boolean isSheet(String name) {
        return name.equals("vine") || name.equals("glow_lichen") || name.equals("sculk_vein") || name.equals("resin_clump");
    }

    private static boolean isHalf(String value) {
        return "top".equals(value) || "bottom".equals(value);
    }

    /** The half a click makes: SlabBlock, StairBlock and TrapDoorBlock agree. */
    private static String half(Face face, double fracY) {
        if (face == Face.UP) return "bottom";
        if (face == Face.DOWN) return "top";
        if (Math.abs(fracY - 0.5) < MIDDLE) return null;
        return fracY > 0.5 ? "top" : "bottom";
    }

    private static String axisName(Face face) {
        return switch (face.axis()) { case 0 -> "x"; case 1 -> "y"; default -> "z"; };
    }
}
