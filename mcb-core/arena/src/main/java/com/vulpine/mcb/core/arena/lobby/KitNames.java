package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.kit.StoredKit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The kit library as the menu reads it: its kits in order, looked up by id in any case. */
final class KitNames {
    /** How kits are handed out: the label and tooltip of each way but "uniform", which names its kit instead. */
    enum Choice {
        CLASS_PICKER("Everyone picks their own", "Each player picks a kit on the Pick My Kit screen"),
        EVERYONE_RANDOM("Random kit for each player", "Everybody gets a different surprise kit"),
        RANDOM_SHARED("Same random kit for everyone", "One surprise kit, the same for everybody"),
        PER_TEAM("Each team gets its own kit", "Pick a kit for each team");

        final String label, tip;

        Choice(String label, String tip) {
            this.label = label;
            this.tip = tip;
        }

        /** Its id in the settings: "class_picker". */
        String id() { return LobbyState.key(name()); }

        static Choice of(String kitMode) {
            for (var choice : values()) if (choice.id().equals(kitMode)) return choice;
            return null;
        }
    }

    static final String UNIFORM = "uniform";

    private final List<StoredKit> kits;
    private final Map<String, StoredKit> byId = new LinkedHashMap<>();

    KitNames(List<StoredKit> kits) {
        this.kits = List.copyOf(kits);
        for (var kit : kits) byId.put(LobbyState.key(kit.id()), kit);
    }

    /** The first {@code limit} kits. */
    List<StoredKit> first(int limit) { return kits.subList(0, Math.min(limit, kits.size())); }

    /** Every kit id, lower case. */
    List<String> ids() { return List.copyOf(byId.keySet()); }

    boolean has(String id) { return byId.containsKey(id); }

    StoredKit get(String id) { return byId.get(id); }

    static boolean knownMode(String kitMode) { return UNIFORM.equals(kitMode) || Choice.of(kitMode) != null; }

    /** A kit id as a player reads it in a sentence: its name, "a random kit" or "the standard loadout". */
    String inSentence(String id) { return name(id, "a random kit", "the standard loadout"); }

    /** A kit id as a player reads it on its own: its name, "Random kit" or "Standard loadout". */
    String onItsOwn(String id) { return name(id, "Random kit", "Standard loadout"); }

    private String name(String id, String random, String other) {
        var key = LobbyState.key(id.strip());
        if (key.equals(LobbyWords.RANDOM)) return random;
        return byId.containsKey(key) ? byId.get(key).name() : other;
    }

    /** How kits are handed out: "Everyone picks their own", "Everyone gets Tank". */
    String choiceLabel(String kitMode, String kit) {
        var choice = Choice.of(kitMode);
        return choice != null ? choice.label : "Everyone gets " + inSentence(kit);
    }
}
