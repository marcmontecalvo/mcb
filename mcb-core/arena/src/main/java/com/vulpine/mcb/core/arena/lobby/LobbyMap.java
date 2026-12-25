package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import java.util.ArrayList;
import java.util.List;

/** A map the lobby offers: its teams, the seats on each, how many allied mobs fit and the modes it can play. */
public record LobbyMap(String name, List<String> teams, int perTeam, int maxMobs) {
    static final String TEAMS = "teams", WAVES = "waves", RACE = "race";
    static final List<String> MODES = List.of(TEAMS, WAVES, RACE);

    public LobbyMap {
        teams = List.copyOf(teams);
    }

    /** The map a plan describes. A plan that states no seats has one per team, and one that states no mobs has none. */
    public static LobbyMap of(Plan plan) {
        var capacity = plan.capacity();
        return new LobbyMap(plan.name(), List.copyOf(plan.teams().keySet()), capacity == null ? 1 : Math.max(1, capacity.perTeam()),
            capacity == null ? 0 : capacity.mobs());
    }

    /** Players the map takes in all: its teams full, but no more than one match holds. */
    public int maxPlayers() { return Math.min(PlanLimits.MAX_PLAYERS, perTeam * Math.max(1, teams.size())); }

    int seats() { return maxPlayers(); }

    List<String> modes() {
        boolean sides = teams.size() >= 2, mobs = maxMobs > 0;
        var out = new ArrayList<String>();
        if (sides) out.add(TEAMS);
        if (mobs || !sides) out.add(WAVES);
        if (sides && mobs) out.add(RACE);
        return out;
    }

    /** Whether {@code mode} is played against mob waves. */
    static boolean needsWaves(String mode) { return !mode.equals(TEAMS); }

    JsonObject json() {
        var out = new JsonObject();
        out.addProperty("name", name);
        out.add("teams", strings(teams));
        out.addProperty("per_team", perTeam);
        out.addProperty("max_players", seats());
        out.addProperty("max_mobs", maxMobs);
        out.add("compatible_modes", strings(modes()));
        return out;
    }

    static JsonArray strings(Iterable<String> values) {
        var out = new JsonArray();
        for (var value : values) out.add(value);
        return out;
    }
}
