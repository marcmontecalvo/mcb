package com.vulpine.mcb.core.arena.kit;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Role kit presets: one kit per role as give entries, shipped as {@code arenas/kits/<name>.json} and bundled into the
 * mod. A preset is addressed by name only; the give entries are authored data that goes straight to the bots, so they
 * are held to {@link Limits#ROLE_PRESET} (legal items, enchantments and shape, no aggregate caps), not the library's.
 */
public final class RolePresets {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");
    static final String RESOURCE_DIR = "/mcb/arena_kits/";

    private RolePresets() {}

    /** Where preset files come from; {@code null} for a missing one. */
    @FunctionalInterface
    public interface Source {
        String read(String ref) throws IOException;
    }

    /** The presets bundled into the mod jar. */
    public static Source bundled() {
        return ref -> {
            try (InputStream in = RolePresets.class.getResourceAsStream(RESOURCE_DIR + ref + ".json")) {
                return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        };
    }

    public static Map<String, List<GiveEntry>> load(String preset, Source source) {
        if (preset == null || !NAME.matcher(preset).matches() || preset.contains("..")) {
            throw new KitError("unknown_preset", "no role kits named '" + preset + "'");
        }
        String text;
        try {
            text = source.read(preset);
        } catch (IOException e) {
            throw new KitError("invalid_roles", "role kits '" + preset + "' cannot be read: " + e.getMessage());
        }
        if (text == null) throw new KitError("unknown_preset", "no role kits named '" + preset + "'");

        com.google.gson.JsonElement doc;
        try {
            doc = JsonParser.parseString(text);
        } catch (JsonParseException e) {
            throw new KitError("invalid_roles", preset + " is not valid JSON: " + e.getMessage());
        }
        var roles = doc.isJsonObject() && doc.getAsJsonObject().has("roles") && doc.getAsJsonObject().get("roles").isJsonObject()
                ? doc.getAsJsonObject().getAsJsonObject("roles") : null;
        if (roles == null || roles.size() == 0) throw new KitError("invalid_roles", preset + " has no roles");

        var out = new LinkedHashMap<String, List<GiveEntry>>();
        for (var e : roles.entrySet()) {
            var role = Roles.check(e.getKey());
            List<GiveEntry> give;
            try {
                give = GiveJson.parseList(e.getValue(), role);
            } catch (KitError bad) {
                throw new KitError("invalid_roles", bad.getMessage());
            }
            var issues = KitRules.check(give, Limits.ROLE_PRESET);
            if (!issues.isEmpty()) {
                throw new KitError("invalid_roles", "the " + role + " kit: "
                        + issues.stream().map(Issue::message).collect(Collectors.joining("; ")));
            }
            out.put(role, List.copyOf(give));
        }
        return out;
    }
}
