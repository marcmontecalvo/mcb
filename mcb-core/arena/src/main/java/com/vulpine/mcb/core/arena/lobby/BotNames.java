package com.vulpine.mcb.core.arena.lobby;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** What each bot is called in the game: MCBot, MCBot2 and so on, until someone renames it. */
public record BotNames(Map<String, String> renamed) {
    static final String FIRST = "default";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}"), ID = Pattern.compile("mcbot([2-9]|[1-9][0-9])");
    private static final int MOST = 99;

    public BotNames {
        renamed = Map.copyOf(renamed);
    }

    /** The first bot id that isn't taken. */
    static String nextId(java.util.Set<String> taken) {
        if (!taken.contains(FIRST)) return FIRST;
        for (int n = 2; n <= MOST; n++) if (!taken.contains("mcbot" + n)) return "mcbot" + n;
        throw new LobbyRefusal(LobbyRefusal.FULL, "There can be at most " + MOST + " bots.");
    }

    private static String derived(String id) { return id.equals(FIRST) ? "MCBot" : "MCB" + id.substring(3); }

    String nameFor(String id) { return renamed.getOrDefault(id, derived(id)); }

    /** The bot called {@code name}; null when no bot could be. */
    String idFor(String name) {
        for (var entry : renamed.entrySet()) if (LobbyState.same(entry.getValue(), name)) return entry.getKey();
        var id = LobbyState.key(name);
        if (id.equals("mcbot")) id = FIRST;
        else if (!ID.matcher(id).matches()) return null;
        return renamed.containsKey(id) ? null : id;
    }

    /** These names with one bot called something else. */
    BotNames rename(String id, String name) {
        if (!NAME.matcher(name).matches())
            throw new LobbyRefusal("a bot's name must be 3-16 letters, digits or _, not " + LobbyRefusal.quoted(name));
        var other = idFor(name);
        if (other != null && !other.equals(id)) throw new LobbyRefusal(name + " is already another bot's name");
        var next = new LinkedHashMap<>(renamed);
        if (name.equals(derived(id))) next.remove(id);
        else next.put(id, name);
        return new BotNames(next);
    }
}
