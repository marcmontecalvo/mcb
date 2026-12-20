package com.vulpine.mcb.core.arena.kit;

import com.google.gson.JsonElement;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The {@code roles} config of {@code arena_start}/{@code arena_kit}: a preset and {@code {name: role}}. */
public record RolesRequest(String preset, Map<String, String> players) {
    static final Set<String> FIELDS = Set.of("preset", "players");

    public RolesRequest {
        players = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(players));
    }

    public static RolesRequest parse(JsonElement el) {
        var obj = Strict.object(el, "'roles'");
        Strict.only(obj, FIELDS, "'roles'");
        var preset = Strict.string(obj, "preset");
        var raw = Strict.stringMap(obj, "players");
        var players = new LinkedHashMap<String, String>();
        var seen = new HashSet<String>();
        for (var e : raw.entrySet()) {
            var name = e.getKey().strip();
            if (name.isEmpty()) throw new KitError("invalid_roles", "a role is NAME=ROLE, not an empty name");
            if (!seen.add(name.toLowerCase(Locale.ROOT))) {
                throw new KitError("invalid_roles", name + " is given a role twice");
            }
            players.put(name, Roles.check(e.getValue()));
        }
        return new RolesRequest(preset == null || preset.isBlank() ? Roles.DEFAULT_PRESET : preset.strip(), players);
    }
}
