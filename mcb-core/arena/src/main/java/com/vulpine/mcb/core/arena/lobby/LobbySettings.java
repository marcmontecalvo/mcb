package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonArray;
import com.vulpine.mcb.core.arena.WaveSpec;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Caller;
import com.vulpine.mcb.core.arena.lobby.LobbyState.Respawns;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/** The host's rules for the next match: map, game mode, mob waves, lives and uneven teams, one by one or as a whole form. */
final class LobbySettings {
    static final Respawns ONE_LIFE = new Respawns("elimination", 0);
    private static final int MOST_RESPAWNS = 99;
    private static final List<String> RESPAWN_MODES = List.of("elimination", "player", "team");
    /** What the lives sign steps through. */
    private static final List<Respawns> RESPAWN_CYCLE =
        List.of(ONE_LIFE, new Respawns("player", 1), new Respawns("player", 2), new Respawns("team", 2), new Respawns("team", 4));
    private static final String TEAM_KIT_FIELD = "team_kit_", UNCHANGED_KIT = "current";

    private final LobbyData d;
    private final LobbyKits kits;

    LobbySettings(LobbyData data, LobbyKits kits) {
        d = data;
        this.kits = kits;
    }

    // ---- map and mode

    void map(Caller caller, String name) {
        d.requireHostChange(caller);
        var id = LobbyState.key(name.strip());
        var info = d.maps.get(id);
        if (info == null)
            throw new LobbyRefusal("Unknown map " + LobbyRefusal.quoted(id) + " (available: "
                + String.join(", ", new TreeSet<>(d.maps.keySet())) + ")");
        d.leaveRecap();
        d.map = info.name();
        var extra = "";
        if (!info.modes().contains(d.mode)) {
            d.mode = info.modes().getFirst();
            wavesForMode();
            extra = " (the mode is now " + LobbyWords.modeLabel(d.mode) + ")";
        }
        d.bump(caller.name() + " chose the map " + LobbyWords.mapLabel(d.map) + extra + ".");
    }

    void cycleMap(Caller caller) {
        d.requireHostChange(caller);
        map(caller, after(List.copyOf(d.maps.keySet()), d.map));
    }

    void mode(Caller caller, String name) {
        d.requireHostChange(caller);
        var mode = LobbyState.key(name.strip());
        if (!LobbyMap.MODES.contains(mode))
            throw new LobbyRefusal("Unknown mode " + LobbyRefusal.quoted(name) + " (valid: " + String.join(", ", LobbyMap.MODES) + ").");
        var info = d.mapInfo();
        if (!info.modes().contains(mode))
            throw new LobbyRefusal("incompatible_mode",
                "Map " + info.name() + " only supports: " + String.join(", ", info.modes()) + " (not " + mode + ").");
        d.leaveRecap();
        d.mode = mode;
        if (mode.equals(LobbyMap.TEAMS)) clearWaves();
        else wavesForMode();
        d.bump(caller.name() + " set the mode to " + LobbyWords.modeLabel(mode) + ".");
    }

    void cycleMode(Caller caller) {
        d.requireHostChange(caller);
        mode(caller, after(d.mapInfo().modes(), d.mode));
    }

    /** The one after {@code current}, round to the first; the first when {@code current} isn't in the list. */
    private static <T> T after(List<T> list, T current) { return list.get((list.indexOf(current) + 1) % list.size()); }

    private void wavesForMode() {
        if (LobbyMap.needsWaves(d.mode) && !d.hasWaves()) d.wavesPreset = d.defaultPreset();
    }

    private void clearWaves() {
        d.waves = new JsonArray();
        d.wavesPreset = null;
    }

    // ---- waves

    /** The mobs of a match: a preset by name, waves written out, or neither for a match without mobs. */
    void waves(Caller caller, Ask ask) {
        d.requireHostChange(caller);
        var waves = ask.list("waves", "Waves must be a list.");
        var preset = ask.optional("preset");
        if (waves != null && preset != null) throw new LobbyRefusal("Choose custom waves or a wave preset, not both.");
        if (preset != null) {
            if (!d.wavePresets.contains(preset))
                throw new LobbyRefusal("Unknown wave preset " + LobbyRefusal.quoted(preset) + " (available: "
                    + String.join(", ", d.wavePresets) + ").");
            clearWaves();
            d.wavesPreset = preset;
            d.bump(caller.name() + " set waves to " + preset + ".");
            return;
        }
        if (waves == null || waves.isEmpty()) {
            if (LobbyMap.needsWaves(d.mode))
                throw new LobbyRefusal("Mode " + d.mode + " requires " + (waves == null ? "mob waves." : "at least one wave."));
            clearWaves();
            d.bump(caller.name() + " cleared mob waves (mob-free PvP).");
            return;
        }
        try {
            WaveSpec.parseAll(waves);
        } catch (WaveSpec.Bad error) {
            throw new LobbyRefusal(error.getMessage());
        }
        clearWaves();
        d.waves = waves.deepCopy();
        d.bump(caller.name() + " set " + waves.size() + " custom wave(s).");
    }

    // ---- lives and team sizes

    /** {@code count} is null when it wasn't a number. */
    void respawns(Caller caller, String modeText, Integer count) {
        var mode = LobbyState.key(modeText.strip());
        if (!RESPAWN_MODES.contains(mode))
            throw new LobbyRefusal("Respawn mode must be one of " + String.join(", ", RESPAWN_MODES) + ".");
        if (count == null || count < 0 || count > MOST_RESPAWNS)
            throw new LobbyRefusal("Respawn count must be an integer from 0 to " + MOST_RESPAWNS + ".");
        boolean oneLife = mode.equals(ONE_LIFE.mode());
        if (oneLife && count != 0) throw new LobbyRefusal("Elimination mode cannot have extra respawns (use count 0).");
        if (!oneLife && count < 1) throw new LobbyRefusal("Respawn mode " + mode + " needs count >= 1.");
        d.requireHostChange(caller);
        d.respawns = new Respawns(mode, count);
        d.bump(caller.name() + " set respawns to " + LobbyWords.respawnValue(d.respawns) + ".");
    }

    void cycleRespawns(Caller caller) {
        d.requireHostChange(caller);
        var next = after(RESPAWN_CYCLE, d.respawns);
        respawns(caller, next.mode(), next.count());
    }

    void uneven(Caller caller, boolean allow) {
        d.requireHostChange(caller);
        d.allowUneven = allow;
        d.bump(caller.name() + " " + (allow ? "enabled" : "disabled") + " uneven teams.");
    }

    // ---- the whole form at once

    /**
     * The settings screen's form as one change, so players lose their ready once and not once a field. Nothing changes when
     * any field is refused, and ready players stay ready when nothing differs. True when something changed.
     */
    boolean form(Caller caller, Ask ask) {
        d.requireHostChange(caller);
        var form = new Form();
        form.mode(ask.text("mode"));
        form.waves(ask);
        form.lives(ask.text("lives"));
        form.kitMode(ask.text("kit_mode"));
        form.kit(ask.text("kit"));
        for (var field : new TreeSet<>(ask.fields().keySet()))
            if (field.startsWith(TEAM_KIT_FIELD)) form.teamKit(field.substring(TEAM_KIT_FIELD.length()), ask.text(field));
        form.reroll = form.toggled(ask, "reroll", d.reroll, "new kit each respawn");
        form.uneven = form.toggled(ask, "uneven", d.allowUneven, "uneven teams");
        if (form.changed.isEmpty()) return false;
        form.save();
        d.leaveRecap();
        d.bump(caller.name() + " changed the game settings (" + String.join(", ", form.changed) + ").");
        return true;
    }

    /** The settings as the form will leave them, and the names of the ones that differ. */
    private final class Form {
        final List<String> changed = new ArrayList<>();
        String mode = d.mode, preset = d.wavesPreset, kitMode = d.kitMode, kit = d.kit;
        JsonArray waves = d.waves;
        Respawns respawns = d.respawns;
        final Map<String, String> teamKits = new LinkedHashMap<>(d.teamKits), overrides = new LinkedHashMap<>(d.kitOverrides);
        boolean reroll, uneven;

        void mode(String text) {
            if (text.isEmpty()) return;
            var wanted = LobbyState.key(text.strip());
            if (!LobbyMap.MODES.contains(wanted)) throw new LobbyRefusal("Unknown game mode " + LobbyRefusal.quoted(text) + ".");
            if (!d.mapInfo().modes().contains(wanted))
                throw new LobbyRefusal("incompatible_mode",
                    LobbyWords.modeLabel(wanted) + " does not work on " + LobbyWords.mapLabel(d.map) + ".");
            if (wanted.equals(mode)) return;
            mode = wanted;
            if (mode.equals(LobbyMap.TEAMS)) noWaves();
            changed.add("game mode");
        }

        void waves(Ask ask) {
            var wanted = ask.first("waves");
            if (!wanted.isJsonNull() && Ask.flag(wanted) != d.hasWaves()) {
                if (Ask.flag(wanted)) {
                    noWaves();
                    preset = d.defaultPreset();
                    if (preset == null) throw new LobbyRefusal("No mob waves are available.");
                } else if (LobbyMap.needsWaves(mode)) {
                    throw new LobbyRefusal(LobbyWords.modeLabel(mode) + " needs mob waves.");
                } else {
                    noWaves();
                }
            }
            if (LobbyMap.needsWaves(mode) && waves.isEmpty() && preset == null) preset = d.defaultPreset();
            boolean same = waves.equals(d.waves) && Objects.equals(preset, d.wavesPreset);
            if (!same && !changed.contains("game mode")) changed.add("mob waves");
        }

        private void noWaves() {
            waves = new JsonArray();
            preset = null;
        }

        void lives(String text) {
            if (text.isEmpty()) return;
            respawns = LobbyWords.parseLives(text);
            if (respawns == null) throw new LobbyRefusal("Pick one of the lives options.");
            if (!respawns.equals(d.respawns)) changed.add("respawns");
        }

        void kitMode(String text) {
            if (text.isEmpty()) return;
            var wanted = LobbyState.key(text.strip());
            if (!KitNames.knownMode(wanted)) throw new LobbyRefusal("Pick one of the kit options.");
            if (wanted.equals(kitMode)) return;
            kitMode = wanted;
            changed.add("kits");
        }

        void kit(String text) {
            if (text.isEmpty() || text.equals(UNCHANGED_KIT) || text.equals(kit)) return;
            var wanted = known(text);
            if (wanted.equals(kit)) return;
            kit = wanted;
            changed.add("kit");
        }

        void teamKit(String team, String text) {
            if (text.isEmpty()) return;
            if (!d.mapInfo().teams().contains(team))
                throw new LobbyRefusal("The " + LobbyWords.teamLabel(team) + " is not on " + LobbyWords.mapLabel(d.map) + ".");
            var wanted = known(text);
            if (wanted.equals(teamKits.get(team))) return;
            teamKits.put(team, wanted);
            overrides.put(LobbyData.TEAM_KIT + team, wanted);
            if (!changed.contains("team kits")) changed.add("team kits");
        }

        private String known(String text) {
            var id = LobbyState.key(text.strip());
            if (!kits.offers(id)) throw new LobbyRefusal("unknown_kit", "There is no kit called " + LobbyRefusal.quoted(text) + ".");
            return id;
        }

        boolean toggled(Ask ask, String field, boolean now, String name) {
            var wanted = ask.first(field);
            if (wanted.isJsonNull() || Ask.flag(wanted) == now) return now;
            changed.add(name);
            return !now;
        }

        void save() {
            d.mode = mode;
            d.waves = waves;
            d.wavesPreset = preset;
            d.respawns = respawns;
            d.kitMode = kitMode;
            d.kit = kit;
            d.teamKits.putAll(teamKits);
            d.kitOverrides.putAll(overrides);
            d.reroll = reroll;
            d.allowUneven = uneven;
        }
    }
}
