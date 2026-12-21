package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.lobby.LobbyState.Respawns;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The host's unsaved settings: only what they changed, by the settings action's own keys. Each picker click adds to it and
 * only Save sends the lot, so players ready up again once and not once per click.
 */
public record SettingsDraft(Map<String, Object> values) {
    public static final SettingsDraft NONE = new SettingsDraft(Map.of());
    /** The actions the menu answers itself, changing the draft and forgetting it: they never reach the lobby. */
    public static final String CHANGE = "settings_draft", CANCEL = "settings_cancel";
    static final String TEAM_KIT = "team_kit_";
    /** The lobby's own kit, for one that is not in the library. */
    static final String CURRENT = "current";
    private static final List<String> WORDS = List.of("mode", "kit_mode", "kit"), FLAGS = List.of("reroll", "waves", "uneven");

    public SettingsDraft {
        values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    /** The draft after a click carrying {@code payload}; anything in it that is not a setting is dropped. */
    public SettingsDraft with(Map<String, ?> payload) {
        var out = new LinkedHashMap<>(values);
        for (var key : WORDS) putWord(out, key, payload.get(key));
        for (var key : FLAGS) {
            var flag = flag(payload.get(key));
            if (flag != null) out.put(key, flag);
        }
        var count = whole(payload.get("respawns"));
        if (count != null && count >= 0 && count <= LobbyWords.MAX_RESPAWNS) {
            var mode = count == 0 ? LobbyWords.ELIMINATION : Boolean.TRUE.equals(flag(payload.get("shared"))) ? "team" : "player";
            out.put("lives", LobbyWords.livesId(new Respawns(mode, count)));
        }
        payload.forEach((key, value) -> {
            if (key.startsWith(TEAM_KIT) && key.length() > TEAM_KIT.length()
                    && key.substring(TEAM_KIT.length()).codePoints().allMatch(Character::isLetter)) putWord(out, key, value);
        });
        return new SettingsDraft(out);
    }

    private static void putWord(Map<String, Object> out, String key, Object value) {
        if (value instanceof String s && !s.isBlank()) out.put(key, LobbyWords.head(s.strip().toLowerCase(Locale.ROOT), Menu.MAX_PAYLOAD_TEXT));
    }

    private static Boolean flag(Object value) {
        return switch (value) {
            case Boolean b -> b;
            case Number n -> n.doubleValue() != 0;
            case String s -> switch (s.strip().toLowerCase(Locale.ROOT)) {
                case "true", "1", "yes", "on" -> true;
                case "false", "0", "no", "off" -> false;
                default -> null;
            };
            case null, default -> null;
        };
    }

    private static Integer whole(Object value) {
        if (value instanceof Number n) return n.doubleValue() == Math.rint(n.doubleValue()) ? (Integer) n.intValue() : null;
        return value instanceof String s && s.strip().matches("[0-9]{1,9}") ? Integer.valueOf(s.strip()) : null;
    }

    // ---- the settings it leaves

    /** Every setting as the draft leaves it. {@code kit} is {@link #CURRENT} while the lobby's own kit stands. */
    record Settings(String mode, Respawns respawns, String kitMode, String kit, Map<String, String> teamKits, boolean reroll,
            boolean waves, boolean uneven) {
        /** The kit everyone gets in the same-kit mode. */
        String uniformKit(LobbyState state) { return kit.equals(CURRENT) ? ownKit(state) : kit; }

        boolean teamBattle() { return mode.equals(LobbyWords.TEAMS_MODE); }

        boolean perTeam() { return kitMode.equals(KitNames.Choice.PER_TEAM.id()); }
    }

    static String ownKit(LobbyState state) { return LobbyState.key(state.kit().strip()); }

    /** The settings with this draft over them; a value the lobby could not take (a mode this map cannot play, a kit that is gone) is ignored. */
    Settings over(LobbyState state, KitNames kits) {
        var mode = word("mode");
        var respawns = LobbyWords.parseLives(word("lives"));
        var kitMode = word("kit_mode");
        var kit = word("kit");
        var teamKits = new LinkedHashMap<String, String>();
        for (var team : state.mapTeams()) {
            var pick = word(TEAM_KIT + team);
            teamKits.put(team, takes(kits, pick) ? pick : savedTeamKit(state, team));
        }
        return new Settings(mode != null && state.modes().contains(mode) ? mode : state.mode(), respawns != null ? respawns : state.respawns(),
                KitNames.knownMode(kitMode) ? kitMode : state.kitMode(), takes(kits, kit) ? kit : CURRENT, teamKits,
                isOn("reroll", state.reroll()), isOn("waves", state.mobWaves()), isOn("uneven", state.allowUneven()));
    }

    private static boolean takes(KitNames kits, String kit) { return kit != null && (kit.equals(LobbyWords.RANDOM) || kits.has(kit)); }

    private static String savedTeamKit(LobbyState state, String team) {
        var kit = state.teamKits().get(team);
        if (kit == null || kit.isEmpty()) kit = state.kitOverrides().get("team:" + team);
        return kit == null || kit.isEmpty() ? LobbyWords.RANDOM : LobbyState.key(kit.strip());
    }

    private String word(String key) { return values.get(key) instanceof String s ? s : null; }

    private boolean isOn(String key, boolean saved) { return values.get(key) instanceof Boolean b ? b : saved; }
}
