package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Blocks that are set by using them once they stand (a repeater's delay, a note, a lever), and what redstone and the
 * blocks beside it decide about a block, which nobody can place and which changes while the thing runs.
 */
public final class Dials {
    /** How a property is set: from the value a placed block has, one step each time {@code item} is used on it (null: the bare hand). */
    private record Dial(String property, String first, String item, boolean round) {}

    private static final Map<String, Dial> DIALS = Map.of(
        "minecraft:repeater", new Dial("delay", "1", null, true),
        "minecraft:comparator", new Dial("mode", "compare", null, true),
        "minecraft:note_block", new Dial("note", "0", null, true),
        "minecraft:daylight_detector", new Dial("inverted", "false", null, true),
        "minecraft:lever", new Dial("powered", "false", null, true),
        "minecraft:cake", new Dial("bites", "0", null, false),
        // the one thing that always raises it by a layer
        "minecraft:composter", new Dial("level", "0", "minecraft:pumpkin_pie", false));
    private static final Set<String> SIDES = Set.of("north", "east", "south", "west");
    private static final Map<String, Set<String>> DRIVEN = Map.ofEntries(
        Map.entry("piston", Set.of("extended")), Map.entry("sticky_piston", Set.of("extended")),
        Map.entry("redstone_lamp", Set.of("lit")), Map.entry("redstone_torch", Set.of("lit")), Map.entry("redstone_wall_torch", Set.of("lit")),
        Map.entry("redstone_ore", Set.of("lit")), Map.entry("deepslate_redstone_ore", Set.of("lit")),
        Map.entry("redstone_wire", SIDES), Map.entry("repeater", Set.of("locked")), Map.entry("note_block", Set.of("instrument")),
        Map.entry("tripwire", Set.of("north", "east", "south", "west", "attached", "disarmed")), Map.entry("tripwire_hook", Set.of("attached")),
        Map.entry("sculk_sensor", Set.of("sculk_sensor_phase")), Map.entry("calibrated_sculk_sensor", Set.of("sculk_sensor_phase")),
        Map.entry("sculk_catalyst", Set.of("bloom")), Map.entry("scaffolding", Set.of("bottom")),
        Map.entry("beehive", Set.of("honey_level")), Map.entry("bee_nest", Set.of("honey_level")),
        Map.entry("pointed_dripstone", Set.of("thickness")), Map.entry("decorated_pot", Set.of("cracked")));
    private static final String HEAD = "minecraft:piston_head", MOVING = "minecraft:moving_piston";

    private Dials() {}

    /** A value that comes by itself: any will do. */
    public static boolean driven(String name, String property) {
        String id = name.substring(name.indexOf(':') + 1);
        return DRIVEN.getOrDefault(id, Set.of()).contains(property) || property.equals("lit") && id.endsWith("copper_bulb")
            || property.equals("in_wall") && id.endsWith("_fence_gate")
            || property.equals("shape") && (id.equals("rail") || id.endsWith("_rail"));
    }

    /** What goes on and off in a machine that runs. */
    private static final Set<String> ON_AND_OFF = Set.of("powered", "power", "lit", "triggered", "enabled", "crafting", "locked");

    /** The block is the one it was, and a machine at work switched it on or off. */
    public static boolean runs(String before, String after) {
        if (before == null || after == null || before.equals(after)) return false;
        BlockState was = BlockState.parse(before), is = BlockState.parse(after);
        if (!was.name().equals(is.name()) || !was.properties().keySet().equals(is.properties().keySet())) return false;
        return is.properties().entrySet().stream().allMatch(e -> e.getValue().equals(was.property(e.getKey())) || ON_AND_OFF.contains(e.getKey()));
    }

    /** A value somebody sets by hand afterwards. */
    public static boolean dialled(String name, String property) {
        Dial dial = DIALS.get(name);
        return dial != null && dial.property.equals(property);
    }

    /** The same, and nothing is used up and nobody has to be hungry for it: a cake is not eaten to size, nor a composter fed. */
    public static boolean byHand(String name, String property) {
        return dialled(name, property) && DIALS.get(name).round;
    }

    /** {@code state} as it is put down: its dial where every new one stands, and nothing said of what is driven. */
    public static String fresh(String state) {
        BlockState wanted = BlockState.parse(state);
        Map<String, String> out = new TreeMap<>();
        wanted.properties().forEach((key, value) -> {
            // two ends of a rail are a matter of the click; a bend and a slope of the rails beside it
            boolean straight = key.equals("shape") && (value.equals("north_south") || value.equals("east_west"));
            if (driven(wanted.name(), key) && !straight) return;
            out.put(key, dialled(wanted.name(), key) ? DIALS.get(wanted.name()).first : value);
        });
        return out.equals(wanted.properties()) ? state : new BlockState(wanted.name(), out).toString();
    }

    /** What to use next on the block that stands there, "" for the bare hand; empty when its dial is right, or cannot be turned back. */
    public static Optional<String> turn(BlockState want, BlockState have) {
        Dial dial = want.name().equals(have.name()) ? DIALS.get(want.name()) : null;
        if (dial == null) return Optional.empty();
        String to = want.property(dial.property), at = have.properties().getOrDefault(dial.property, dial.first);
        if (to == null || to.equals(at) || !dial.round && Integer.parseInt(at) > Integer.parseInt(to)) return Optional.empty();
        return Optional.of(dial.item == null ? "" : dial.item);
    }

    /** The block after {@code item} (null: the bare hand) was used on it, as the game does it; null when that does not turn it. */
    public static String turned(BlockState have, String item) {
        Dial dial = DIALS.get(have.name());
        if (dial == null || !Objects.equals(dial.item, item)) return null;
        String at = have.properties().getOrDefault(dial.property, dial.first);
        String next = switch (dial.property) {
            case "delay" -> String.valueOf(Integer.parseInt(at) % 4 + 1);
            case "note" -> String.valueOf((Integer.parseInt(at) + 1) % 25);
            case "mode" -> at.equals("compare") ? "subtract" : "compare";
            case "inverted", "powered" -> at.equals("true") ? "false" : "true";
            // the seventh layer turns to bone meal by itself
            case "level" -> Integer.parseInt(at) >= 6 ? "8" : String.valueOf(Integer.parseInt(at) + 1);
            default -> String.valueOf(Integer.parseInt(at) + 1);
        };
        return have.with(dial.property, next).toString();
    }

    /** A block on its way: it is something else in a moment. */
    public static boolean moving(String state) {
        return state != null && BlockState.name(state).equals(MOVING);
    }

    /** The same for a state that is parsed already. */
    public static boolean moving(BlockState state) {
        return state.name().equals(MOVING);
    }

    /** The arm of a piston comes and goes with its power: a cell it is drawn in, or that is drawn empty, is right either way. */
    public static boolean arm(String want, String have) {
        return arm(BlockState.name(want), BlockState.name(have), BlockState.isAir(want), BlockState.isAir(have));
    }

    /** The same for states that are parsed already. */
    public static boolean arm(BlockState want, BlockState have) {
        boolean drawn = want.name().equals(HEAD), there = have.name().equals(HEAD) || moving(have);
        return (drawn || there) && arm(want.name(), have.name(), BlockState.isAir(want.name()), BlockState.isAir(have.name()));
    }

    private static boolean arm(String want, String have, boolean wantAir, boolean haveAir) {
        boolean drawn = want.equals(HEAD), there = have.equals(HEAD) || have.equals(MOVING);
        return drawn && (there || haveAir) || there && wantAir;
    }
}
