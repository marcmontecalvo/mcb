package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.BlockState;
import java.util.Set;

/**
 * Which blockstates one click can make. The executor (BodyBuild.place) runs the block's own
 * {@code getStateForPlacement} for every visible hit point and four cardinal yaws, so a property
 * the player's facing decides (stairs, furnaces) takes any click, as does the
 * {@code rotation} of a sign, banner or head, for which it turns to that very sixteenth. Only what
 * the yaw cannot change is checked here:
 * <ul>
 * <li>slab {@code type}, stair and trapdoor {@code half}: bottom on a floor, top under a ceiling,
 * on a side face by the half of the block that was clicked;</li>
 * <li>a trapdoor clicked on a side face faces that face's direction;</li>
 * <li>a pillar's {@code axis} (logs, chains) is the clicked face's axis;</li>
 * <li>a hopper faces away from the clicked face, down from a floor or a ceiling;</li>
 * <li>a barrel, a dispenser, a piston and the like face up or down only for an eye that looks more down or up
 * than across, and sideways only for one that does not ({@link #looks}).</li>
 * <li>what hangs on a wall (torch, button, lever, ladder) hangs on the clicked one, and what stands (a torch, a sign)
 * needs a click on the floor: the game tries the clicked block before it looks at the yaw;</li>
 * </ul>
 * {@link #gives} is the old Python {@code place_state.click_gives} exactly; {@link #makes} adds
 * the rules the executor's cardinal yaws impose and Python never modelled.
 */
public final class ClickRules {
    /** A side click this close to a face's middle is a float away from either half: neither half is promised. */
    private static final double MIDDLE = 1e-6;

    /** They face the player, up and down included (BlockPlaceContext.getNearestLookingDirection). */
    private static final Set<String> FACES_THE_EYE = Set.of("barrel", "dispenser", "dropper", "piston", "sticky_piston", "crafter",
        "command_block", "chain_command_block", "repeating_command_block");
    private static final String OBSERVER = "observer";

    private ClickRules() {}

    /**
     * Does the slope from {@code eye} to {@code hit} let the block face as {@code state} says? The executor turns to any
     * of the four sides, but its pitch is the one of the click. An observer looks the way the player does, the others back.
     */
    static boolean looks(String state, Vec eye, Vec hit) {
        BlockState parsed = BlockState.parse(state);
        String name = parsed.name().substring(parsed.name().indexOf(':') + 1);
        boolean observer = name.equals(OBSERVER);
        if (!observer && !FACES_THE_EYE.contains(name)) return true;
        String facing = parsed.property(name.equals("crafter") ? "orientation" : "facing");
        if (facing == null) return true;
        double down = eye.y() - hit.y();
        double across = Math.hypot(hit.x() - eye.x(), hit.z() - eye.z());
        // a crafter's orientation is its front, then its top: up_north
        return switch (facing.split("_")[0]) {
            case "up" -> (observer ? -down : down) > across + MIDDLE;
            case "down" -> (observer ? down : -down) > across + MIDDLE;
            default -> Math.abs(down) < across - MIDDLE;
        };
    }

    /**
     * Whether no eye can click {@code face} and have the block face as {@code state} says: a piston that is to face down is
     * placed looking up, and nobody who looks up sees the top of the block under it.
     */
    public static boolean outOfSight(String state, String face) {
        BlockState parsed = BlockState.parse(state);
        String name = parsed.name().substring(parsed.name().indexOf(':') + 1);
        boolean observer = name.equals(OBSERVER);
        if (!observer && !FACES_THE_EYE.contains(name)) return false;
        String facing = parsed.property(name.equals("crafter") ? "orientation" : "facing");
        if (facing == null) return false;
        String front = facing.split("_")[0];
        if (!front.equals("up") && !front.equals("down")) return false;
        boolean lookingUp = front.equals("down") != observer;
        return face.equals(lookingUp ? "up" : "down");
    }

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
            return face == Face.DOWN && !sneak && (rotation == null || Integer.parseInt(rotation) % 4 == 0);
        }
        if (isSheet(name)) return "true".equals(parsed.property(face.opposite().id()));
        Face held = held(parsed, name);
        if (held != null && held != face) return false;
        // the game goes by the yaw only where the clicked side is no wall
        if ((name.equals("ladder") || name.equals("tripwire_hook")) && face.horizontal()) return face.id().equals(parsed.property("facing"));
        if (facesClickedSide(name)) {
            Face facing = Face.of(parsed.property("facing"));
            if (facing != null && facing != face) return false;
        }
        return true;
    }

    /** What {@code state} comes to as a click on a plain block: on the end of a rod another faces the other way (EndRodBlock.getStateForPlacement). */
    static String onto(String clicked, String state, Face face) {
        if (state == null || !state.startsWith("minecraft:end_rod") || clicked == null || !clicked.startsWith("minecraft:end_rod")) return state;
        Face facing = Face.of(BlockState.parse(state).property("facing"));
        if (facing == null || Face.of(BlockState.parse(clicked).property("facing")) != face) return state;
        return state.replace("facing=" + facing.id(), "facing=" + facing.opposite().id());
    }

    /** A hanging sign on two chains, straight under a full block: sneaking hangs it on one point instead. */
    static boolean freeHanging(BlockState state) {
        return state.name().endsWith("_hanging_sign") && "false".equals(state.property("attached"));
    }

    private static final java.util.regex.Pattern ANSWERS = java.util.regex.Pattern.compile(
        ".*(chest|shulker_box|_trapdoor|_door|_fence_gate|_button|_bed|_sign|cake|anvil)|barrel|(blast_)?furnace|smoker|hopper|dropper|dispenser|crafter"
            + "|.*_table|lever|repeater|comparator|note_block|jukebox|daylight_detector|beacon|brewing_stand|lectern|loom|stonecutter|grindstone");

    /** Nothing bumps into it, and yet a block is placed against it by a click: a sign, a lever, redstone dust, or the string of a tripwire. */
    public static boolean ghostHolds(String state) {
        return isSign(state) || isDust(state) || Set.of("minecraft:lever", "minecraft:tripwire").contains(BlockState.name(state));
    }

    /** Redstone dust: thin as it is, a player puts the next block on top of it. */
    public static boolean isDust(String state) {
        return state != null && BlockState.name(state).equals("minecraft:redstone_wire");
    }

    /** Solid to what hangs on it and clicked like a block, though nothing bumps into it (forceSolidOn). */
    static boolean isSign(String state) {
        return BlockState.name(state).endsWith("_sign");
    }

    /** Without the sneak key a click on it opens, throws or eats it, and nothing is placed. */
    public static boolean answers(String state) {
        String name = BlockState.name(state);
        return ANSWERS.matcher(name.substring(name.indexOf(':') + 1)).matches();
    }

    /** The one face a click has to land on for a block that hangs or stands on what is clicked; null for any other block. */
    private static Face held(BlockState state, String name) {
        if (name.endsWith("wall_torch") || name.endsWith("_wall_fan")) return Face.of(state.property("facing"));
        if (name.equals("torch") || name.endsWith("_torch")) return Face.UP;
        // StandingAndWallBlockItem: on the side of a block it goes to the wall, wherever that holds it
        boolean stands = (name.endsWith("_sign") && !name.endsWith("_hanging_sign") || name.endsWith("_banner") || name.endsWith("_skull")
            || name.endsWith("_head") && !name.equals("piston_head") || name.endsWith("_coral_fan")) && !name.contains("_wall_");
        if (stands) return Face.UP;
        if (name.endsWith("_hanging_sign") && !name.contains("_wall_")) return Face.DOWN; // the same item, the other way up
        if (!name.endsWith("_button") && !name.equals("lever") && !name.equals("grindstone")) return null;
        String on = state.property("face");
        return on == null ? null : switch (on) {
            case "floor" -> Face.UP;
            case "ceiling" -> Face.DOWN;
            default -> Face.of(state.property("facing"));
        };
    }

    private static boolean facesClickedSide(String name) {
        return name.equals("end_rod") || name.endsWith("lightning_rod") || name.endsWith("amethyst_cluster") || name.endsWith("amethyst_bud")
            || name.endsWith("_wall_sign") || name.endsWith("_wall_banner") || name.endsWith("shulker_box");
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
