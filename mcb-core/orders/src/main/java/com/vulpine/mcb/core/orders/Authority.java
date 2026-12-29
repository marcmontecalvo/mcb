package com.vulpine.mcb.core.orders;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Who may command the bots: the {@code owners} and {@code allowlist} of config/companion.json, each a player's uuid or name
 * in any case.
 *
 * @param anyone nobody is listed, so every player may
 * @param people the listed uuids and names, in lower case
 */
public record Authority(boolean anyone, Set<String> people) {
    static final Authority EVERYONE = new Authority(true, Set.of());
    private static final Authority NOBODY = new Authority(false, Set.of());

    /** No file lists nobody, so every player may. One that cannot be read lets no player in. */
    public static Authority read(Path file) {
        if (file == null || !Files.isRegularFile(file)) return EVERYONE;
        try {
            return parse(JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject());
        } catch (IOException | RuntimeException unreadable) {
            return NOBODY;
        }
    }

    static Authority parse(JsonObject from) {
        var people = new HashSet<String>();
        boolean listed = false;
        for (String key : List.of("owners", "allowlist")) {
            if (!from.has(key) || from.get(key).isJsonNull()) continue;
            JsonArray names = from.getAsJsonArray(key);
            for (var name : names) {
                listed = true;
                people.add(name.getAsString().toLowerCase(Locale.ROOT));
            }
        }
        people.remove(""); // a blank entry names nobody, but the list is not empty
        return new Authority(!listed, Set.copyOf(people));
    }

    /** May they make a bot act: jobs, stop, say? */
    public boolean commands(Actor who) {
        return who.operator() || who.player() && (anyone || named(who));
    }

    /**
     * May they order an attack on a player? Stricter than {@link #commands}: with nobody listed every player commands the
     * bots, but only the operator has them hit a person.
     */
    boolean attacksPlayers(Actor who) {
        return who.operator() || who.player() && named(who);
    }

    private boolean named(Actor who) { return listed(who.uuid()) || listed(who.name()); }

    private boolean listed(String who) { return who != null && people.contains(who.toLowerCase(Locale.ROOT)); }
}
