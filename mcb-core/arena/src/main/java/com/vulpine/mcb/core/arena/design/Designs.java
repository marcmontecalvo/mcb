package com.vulpine.mcb.core.arena.design;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The arena designs by name. Every design is a pure function of its parameters: the same name and parameters always give
 * the same plan, character for character. The lobby is not an arena and is not in {@link #NAMES}.
 */
public final class Designs {
    public static final List<String> NAMES = List.of("vault", "duel", "hall", "crossroads", "crash_site", "lagoon");

    /**
     * The design laid out from the dashboard form's numbers ({@link CustomSpec}). Its parameters name the arena, so it has
     * no plan of its own and is not in {@link #NAMES}.
     */
    public static final String CUSTOM = "custom";

    /** Raise it whenever the lobby design changes: a stale lobby is rebuilt on server start. */
    public static final int LOBBY_VERSION = LobbyRoom.VERSION;

    private static final Map<String, Set<String>> PARAMETERS = Map.of(
            "vault", Set.of("pillars"),
            "duel", Set.of("central_dais"),
            "hall", Set.of("pillars_per_row"),
            "crossroads", Set.of(),
            "crash_site", Set.of(),
            "lagoon", Set.of(),
            CUSTOM, CustomSpec.FIELDS);

    private static final Map<String, String> DESCRIPTIONS = Map.of(
            "vault", Vault.DESCRIPTION,
            "duel", Duel.DESCRIPTION,
            "hall", Hall.DESCRIPTION,
            "crossroads", Crossroads.DESCRIPTION,
            "crash_site", CrashSite.DESCRIPTION,
            "lagoon", Lagoon.DESCRIPTION,
            CUSTOM, CustomArena.DESCRIPTION,
            "lobby", LobbyRoom.DESCRIPTION);

    private Designs() {}

    public static Plan build(String name) {
        return build(name, new JsonObject());
    }

    /** The plan of design {@code name} with {@code params} (an empty object for the defaults), with pads for every team. */
    public static Plan build(String name, JsonObject params) {
        Plan drawn = drawn(name, params);
        return StartPads.fill(drawn, name.equals(CUSTOM) ? drawn.capacity().perTeam() : PlanLimits.MAX_PER_TEAM);
    }

    /** The design as it is drawn: the bases it has walls and rugs for, before {@link StartPads} adds the rest. */
    static Plan drawn(String name, JsonObject params) {
        if (!PARAMETERS.containsKey(name)) throw new DesignException("unknown_design", "no arena design named " + name + "; known: " + NAMES);
        JsonObject given = params == null ? new JsonObject() : params;
        for (String key : given.keySet()) {
            if (!PARAMETERS.get(name).contains(key)) throw new DesignException("bad_params", name + " has no parameter " + key);
        }
        try {
            return switch (name) {
                case "vault" -> Vault.plan(integer(given, name, "pillars", 6));
                case "duel" -> Duel.plan(flag(given, name, "central_dais", true));
                case "hall" -> {
                    int perRow = integer(given, name, "pillars_per_row", 3);
                    if (perRow < 0 || perRow > 7) throw new DesignException("bad_params", "hall pillars_per_row must be 0 to 7");
                    yield Hall.plan(perRow);
                }
                case "crossroads" -> Crossroads.plan();
                case "crash_site" -> CrashSite.plan();
                case CUSTOM -> CustomArena.plan(CustomSpec.of(given));
                default -> Lagoon.plan();
            };
        } catch (IllegalArgumentException e) {
            throw new DesignException("bad_params", e.getMessage());
        } catch (IllegalStateException e) {
            throw new DesignException("design_failed", e.getMessage());
        }
    }

    /** The arena server's lobby room. */
    public static Plan lobby() {
        try {
            return LobbyRoom.plan();
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new DesignException("design_failed", e.getMessage());
        }
    }

    /** One line saying what the design is; {@code lobby} and {@link #CUSTOM} are accepted too. */
    public static String description(String name) {
        String text = DESCRIPTIONS.get(name);
        if (text == null) throw new DesignException("unknown_design", "no arena design named " + name + "; known: " + NAMES);
        return text;
    }

    private static int integer(JsonObject params, String design, String key, int fallback) {
        JsonElement value = params.get(key);
        if (value == null) return fallback;
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            double number = value.getAsDouble();
            if (number == Math.rint(number) && Math.abs(number) < Integer.MAX_VALUE) return (int) number;
        }
        throw new DesignException("bad_params", design + " " + key + " must be an integer");
    }

    private static boolean flag(JsonObject params, String design, String key, boolean fallback) {
        JsonElement value = params.get(key);
        if (value == null) return fallback;
        if (value.isJsonPrimitive()) {
            JsonPrimitive primitive = value.getAsJsonPrimitive();
            if (primitive.isBoolean()) return primitive.getAsBoolean();
        }
        throw new DesignException("bad_params", design + " " + key + " must be true or false");
    }
}
