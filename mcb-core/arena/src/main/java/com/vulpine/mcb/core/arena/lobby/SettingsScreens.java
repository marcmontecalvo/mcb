package com.vulpine.mcb.core.arena.lobby;

import static com.vulpine.mcb.core.arena.lobby.LobbyWords.teamLabel;
import static com.vulpine.mcb.core.arena.lobby.Widgets.CHECK;
import static com.vulpine.mcb.core.arena.lobby.Widgets.act;
import static com.vulpine.mcb.core.arena.lobby.Widgets.action;
import static com.vulpine.mcb.core.arena.lobby.Widgets.back;
import static com.vulpine.mcb.core.arena.lobby.Widgets.go;
import static com.vulpine.mcb.core.arena.lobby.Widgets.line;
import static com.vulpine.mcb.core.arena.lobby.Widgets.screen;
import static com.vulpine.mcb.core.arena.lobby.Widgets.wide;

import com.vulpine.mcb.core.arena.lobby.Menu.Button;
import com.vulpine.mcb.core.arena.lobby.Menu.Input;
import com.vulpine.mcb.core.arena.lobby.Menu.Line;
import com.vulpine.mcb.core.arena.lobby.Menu.Screen;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The host's settings: a list of them, a picker for each, all showing the draft and saved in one go. */
final class SettingsScreens {
    private static final int BUTTON_WIDTH = 250, RESPAWN_SLIDER_MAX = 10, MAX_UNIFORM_KITS = 16, MAX_TEAM_KITS = 22;
    private static final List<String> SIDED_MODES = List.of("teams", "race");

    private final LobbyState state;
    private final KitNames kits;
    private final SettingsDraft.Settings now;
    private final boolean unsaved;

    SettingsScreens(LobbyState state, KitNames kits, SettingsDraft draft) {
        this.state = state;
        this.kits = kits;
        now = draft.over(state, kits);
        unsaved = !now.equals(SettingsDraft.NONE.over(state, kits));
    }

    Map<String, Screen> all() {
        var out = new LinkedHashMap<String, Screen>();
        out.put("settings", settings());
        out.put("set_mode", mode());
        out.put("set_respawns", respawns());
        out.put("set_kits", kitMode());
        out.putAll(teamKits());
        return out;
    }

    private Screen settings() {
        var b = new ArrayList<Button>();
        b.add(go("Game mode: " + LobbyWords.modeLabel(now.mode()), "set_mode", null, LobbyWords.modeTip(now.mode())));
        if (now.teamBattle())
            b.add(go("Respawns: " + LobbyWords.respawnValue(now.respawns()), "set_respawns", null,
                    "How many times players come back after being knocked out"));
        b.add(go("Kits: " + kits.choiceLabel(now.kitMode(), now.uniformKit(state)), "set_kits", null, "How everyone gets a kit"));
        if (now.perTeam()) b.add(go("Choose Each Team's Kit", "team_kits"));
        if (now.teamBattle()) {
            if (!now.respawns().mode().equals(LobbyWords.ELIMINATION))
                b.add(flip("New kit each respawn: " + onOff(now.reroll()), "reroll", now.reroll(),
                        "Players get a new random kit every time they come back"));
            b.add(flip("Mob waves: " + onOff(now.waves()), "waves", now.waves(), "Waves of mobs join the battle"));
        }
        if (SIDED_MODES.contains(now.mode()))
            b.add(flip("Uneven teams: " + (now.uneven() ? "Allowed" : "Not allowed"), "uneven", now.uneven(),
                    "Let a match start when the teams are not the same size"));
        b.add(act("Save Settings", save(), "green", "Saving makes everyone ready up again"));

        var body = new ArrayList<Line>();
        body.add(line("Click a setting to change it, then Save.", "gray"));
        if (unsaved) body.add(line("You have unsaved changes", "gold"));
        var leave = unsaved ? act("Cancel", action(SettingsDraft.CANCEL, "then", "home"), null, "Forget these changes") : Widgets.BACK;
        return screen("Game Settings", body, wide(b, BUTTON_WIDTH), 1, leave);
    }

    private static String onOff(boolean on) { return on ? "On" : "Off"; }

    private static Button flip(String label, String key, boolean on, String tip) {
        return act(label, action(SettingsDraft.CHANGE, key, !on, "then", "settings"), null, tip);
    }

    /** The one action that applies the draft. Waves are Team Battle's to switch: the other modes always have theirs. */
    private Map<String, Object> save() {
        var out = action("settings", "mode", now.mode(), "lives", LobbyWords.livesId(now.respawns()), "kit_mode", now.kitMode(),
                "kit", now.kit(), "reroll", now.reroll());
        if (now.teamBattle()) out.put("waves", now.waves());
        out.put("uneven", now.uneven());
        if (now.perTeam())
            now.teamKits().forEach((team, kit) -> {
                if (kit.equals(LobbyWords.RANDOM) || kits.has(kit)) out.put(SettingsDraft.TEAM_KIT + team, kit);
            });
        out.put("then", "home");
        return out;
    }

    /** One choice of a picker: it changes the draft, and is marked when it is the one in force. */
    private static Button pick(String label, boolean chosen, String tip, Object... fields) {
        return act(chosen ? CHECK + label : label, action(SettingsDraft.CHANGE, fields), chosen ? "gold" : null, tip);
    }

    private Screen mode() {
        var b = state.modes().stream()
                .map(m -> pick(LobbyWords.modeLabel(m), m.equals(now.mode()), LobbyWords.modeTip(m), "mode", m, "then", "settings")).toList();
        return screen("Game Mode", List.of(line("Pick how the game is played.")), wide(b, BUTTON_WIDTH), 1, back("settings"));
    }

    private Screen respawns() {
        int count = now.respawns().count();
        var inputs = List.<Input>of(new Menu.Slider("respawns", "Respawns", 0, Math.max(RESPAWN_SLIDER_MAX, count), 1, count),
                new Menu.Toggle("shared", "Shared by the whole team", now.respawns().mode().equals("team")));
        var body = List.of(line("How many times a player comes back after being knocked out."),
                line("Shared: the whole team uses one pile of respawns.", "gray"));
        return screen("Respawns", body, inputs, List.of(Widgets.submit("Done", action(SettingsDraft.CHANGE, "then", "settings"), "green")), 1,
                back("settings"));
    }

    private Screen kitMode() {
        boolean uniform = now.kitMode().equals(KitNames.UNIFORM);
        var chosen = now.uniformKit(state);
        var b = new ArrayList<Button>();
        for (var choice : KitNames.Choice.values()) if (choice != KitNames.Choice.PER_TEAM) b.add(pickMode(choice, "settings"));
        for (var kit : kits.first(MAX_UNIFORM_KITS)) {
            var id = LobbyState.key(kit.id());
            b.add(pickUniform(kit.name(), id, uniform && chosen.equals(id), orElse(LobbyWords.kitItems(kit), "Everyone fights with this kit")));
        }
        var own = SettingsDraft.ownKit(state);
        if (!kits.has(own)) // the lobby's kit is not a library kit: keep it on offer
            b.add(pickUniform(kits.inSentence(own), SettingsDraft.CURRENT, uniform && chosen.equals(own), "Everyone fights with the same kit"));
        b.add(pickMode(KitNames.Choice.PER_TEAM, "team_kits"));
        return screen("How Kits Are Chosen", List.of(line("How does everyone get their kit?")), wide(b, BUTTON_WIDTH), 1, back("settings"));
    }

    private Button pickMode(KitNames.Choice choice, String then) {
        return pick(choice.label, now.kitMode().equals(choice.id()), choice.tip, "kit_mode", choice.id(), "then", then);
    }

    private static Button pickUniform(String name, String id, boolean chosen, String tip) {
        return pick("Everyone gets " + name, chosen, tip, "kit_mode", KitNames.UNIFORM, "kit", id, "then", "settings");
    }

    private Map<String, Screen> teamKits() {
        var out = new LinkedHashMap<String, Screen>();
        var rows = new ArrayList<Button>();
        now.teamKits().forEach((team, kit) -> {
            var id = SettingsDraft.TEAM_KIT + team;
            rows.add(go(teamLabel(team) + ": " + kits.onItsOwn(kit), id, state.teamColor(team), null));
            var picks = new ArrayList<Button>();
            for (var k : kits.first(MAX_TEAM_KITS)) {
                var kitId = LobbyState.key(k.id());
                picks.add(pick(k.name(), kit.equals(kitId), orElse(LobbyWords.kitItems(k), k.name()), id, kitId, "then", "team_kits"));
            }
            picks.add(pick("Random kit", kit.equals(LobbyWords.RANDOM), "A surprise kit when the match starts", id, LobbyWords.RANDOM,
                    "then", "team_kits"));
            out.put(id, screen(teamLabel(team) + " Kit", List.of(line("Pick the kit the " + teamLabel(team) + " fights with.")), picks,
                    Menu.DEFAULT_COLUMNS, back("team_kits")));
        });
        out.put("team_kits", screen("Team Kits", List.of(line("Pick a kit for each team. Teams without a pick get a random kit.")),
                wide(rows, BUTTON_WIDTH), 1, back("settings")));
        return out;
    }

    private static String orElse(String text, String other) { return text.isEmpty() ? other : text; }
}
