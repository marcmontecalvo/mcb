package com.vulpine.mcb.core.sim;

/**
 * Failure reasons a {@link SimBody} gives. Body-op codes are the mod's own (BodyBuild,
 * BreakTask, BodyContainer, BodyActions); walk codes are the navigator's
 * ({@code GoToAction.reason()} in mcb-core/nav/API.md: unreachable, no_spot, no_progress,
 * cancelled; the sim never gives stuck or refused).
 */
public final class SimReasons {
    private SimReasons() {}

    public static final String BUSY = "busy";
    public static final String CANCELLED = "cancelled";
    public static final String OCCUPIED = "occupied";
    public static final String NOTHING_TO_BREAK = "nothing_to_break";
    public static final String UNBREAKABLE = "unbreakable";
    public static final String WRONG_TOOL = "wrong_tool";
    public static final String TIMEOUT = "timeout";
    public static final String DROWNING = "drowning";
    public static final String NOT_FOUND = "not_found";
    public static final String NOT_ALLOWED = "not_allowed";
    public static final String NO_EFFECT = "no_effect";
    public static final String MISSING_ITEM = "missing_item";
    public static final String OUT_OF_REACH = "out_of_reach";
    public static final String NO_LINE_OF_SIGHT = "no_line_of_sight";
    public static final String NO_SUPPORT_FACE = "no_support_face";
    public static final String STATE_UNREACHABLE = "state_unreachable";
    public static final String ENTITY_IN_WAY = "entity_in_way";
    public static final String NOT_A_CONTAINER = "not_a_container";
    public static final String CANNOT_OPEN = "cannot_open";
    public static final String NOT_A_SIGN = "not_a_sign";
    public static final String WAXED = "waxed";
    public static final String NO_ROOM = "no_room";
    public static final String CONTAINER_FULL = "container_full";
    public static final String INVENTORY_FULL = "inventory_full";
    public static final String UNKNOWN_RECIPE = "unknown_recipe";
    public static final String NO_TABLE = "no_table";
    public static final String INVALID_TIMES = "invalid_times";
    public static final String MISSING_INGREDIENTS = "missing_ingredients";
    public static final String NOT_USABLE = "not_usable";
    public static final String NO_FOOD = "no_food";
    public static final String NOT_HUNGRY = "not_hungry";
    public static final String NOT_A_FURNACE = "not_a_furnace";
    public static final String NOT_SMELTABLE = "not_smeltable";
    public static final String NOT_FUEL = "not_fuel";
    public static final String MISSING_INPUT = "missing_input";
    public static final String MISSING_FUEL = "missing_fuel";
    public static final String SLOT_OCCUPIED = "slot_occupied";
    public static final String INVALID_STATE = "invalid_state";
    /** The game does this; this simulator does not model it yet. */
    public static final String NOT_SIMULATED = "not_simulated";

    /** No standable path to any goal cell. */
    public static final String UNREACHABLE = "unreachable";
    /** The goal has no standable cell at all (no spot to stand on or work from). */
    public static final String NO_SPOT = "no_spot";
    /** The path stayed blocked by other bodies or people past the stall window (100 ticks). */
    public static final String NO_PROGRESS = "no_progress";
}
