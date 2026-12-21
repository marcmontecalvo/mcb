package com.vulpine.mcb.core.arena.lobby;

import static com.vulpine.mcb.core.arena.lobby.LobbyWords.mobText;
import static com.vulpine.mcb.core.arena.lobby.LobbyWords.teamLabel;
import static com.vulpine.mcb.core.arena.lobby.Widgets.BACK;
import static com.vulpine.mcb.core.arena.lobby.Widgets.act;
import static com.vulpine.mcb.core.arena.lobby.Widgets.action;
import static com.vulpine.mcb.core.arena.lobby.Widgets.back;
import static com.vulpine.mcb.core.arena.lobby.Widgets.dropdown;
import static com.vulpine.mcb.core.arena.lobby.Widgets.go;
import static com.vulpine.mcb.core.arena.lobby.Widgets.line;
import static com.vulpine.mcb.core.arena.lobby.Widgets.nameBox;
import static com.vulpine.mcb.core.arena.lobby.Widgets.screen;
import static com.vulpine.mcb.core.arena.lobby.Widgets.submit;

import com.vulpine.mcb.core.arena.lobby.LobbyState.Bot;
import com.vulpine.mcb.core.arena.lobby.Menu.Button;
import com.vulpine.mcb.core.arena.lobby.Menu.Input;
import com.vulpine.mcb.core.arena.lobby.Menu.Line;
import com.vulpine.mcb.core.arena.lobby.Menu.Option;
import com.vulpine.mcb.core.arena.lobby.Menu.Screen;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** The host's screens for who else fights: companion bots and allied mobs. */
final class RosterScreens {
    private RosterScreens() {}

    private static final int MAX_BOTS = 20, MAX_MOB_LINES = 8, MAX_MOB_BUTTONS = 10, MAX_MOBS_AT_ONCE = 20;
    /** The bot form's id for any team with room. */
    private static final String AUTO = "auto";
    private static final List<Option> MOBS = Stream.of("zombie", "husk", "skeleton", "stray", "spider", "creeper", "iron_golem",
            "wither_skeleton", "blaze", "pillager", "vindicator", "witch").map(id -> new Option(id, LobbyWords.itemLabel(id))).toList();

    // ---- bots

    /** A screen for each bot, their list, and the form that adds one. */
    static Map<String, Screen> bots(LobbyState state) {
        var teams = teamOptions(state);
        var out = new LinkedHashMap<String, Screen>();
        var buttons = new ArrayList<Button>();
        buttons.add(go("Add a Bot", "bot_add", "green", "A computer player"));
        for (var bot : Widgets.first(state.bots(), MAX_BOTS)) {
            var id = "bot_" + buttons.size();
            buttons.add(go(bot.name() + " (" + teamLabel(bot.team()) + ")", id, state.teamColor(bot.team()), status(bot)));
            out.put(id, bot(bot, teams));
        }
        var hint = out.isEmpty() ? "No bots yet. Bots fill empty spots on a team." : "Click a bot to change it.";
        out.put("bots", screen("Bots", List.of(line(hint)), Widgets.wide(buttons, Widgets.LIST_WIDTH), 1, BACK));
        var choices = new ArrayList<Option>();
        choices.add(new Option(AUTO, "Any team with room"));
        choices.addAll(teams);
        out.put("bot_add", screen("Add a Bot", List.of(),
                List.of(dropdown("team", "Team", choices, AUTO), nameBox("Name (leave empty for a default)", "")),
                List.of(submit("Add Bot", action("bot_add", "then", "bots"), "green")), 1, back("bots")));
        return out;
    }

    private static Screen bot(Bot bot, List<Option> teams) {
        var choices = new ArrayList<>(teams);
        var own = new Option(bot.team(), teamLabel(bot.team()));
        if (!choices.contains(own)) choices.add(own);
        var body = new ArrayList<Line>();
        body.add(line("Team: " + teamLabel(bot.team())));
        body.add(bot.failed() ? line("This bot could not connect.", "red") : line("Status: " + status(bot), "gray"));
        if (bot.failed() && bot.error() != null && !bot.error().isEmpty()) body.add(line(bot.error(), "gray"));
        var buttons = new ArrayList<Button>();
        buttons.add(submit("Rename Bot", forBot("bot_rename", bot), null));
        buttons.add(submit("Move to Team", forBot("bot_move", bot), null));
        if (bot.failed()) buttons.add(act("Retry", forBot("bot_retry", bot), null, null));
        buttons.add(act("Remove Bot", forBot("bot_remove", bot), "red", null));
        return screen(bot.name(), body, List.of(nameBox("Name", bot.name()), dropdown("team", "Team", choices, bot.team())), buttons,
                Menu.DEFAULT_COLUMNS, back("bots"));
    }

    private static Map<String, Object> forBot(String name, Bot bot) { return action(name, "bot", bot.id(), "then", "bots"); }

    private static String status(Bot bot) { return bot.connected() ? "Ready" : bot.failed() ? "Could not connect" : "Connecting"; }

    private static List<Option> teamOptions(LobbyState state) {
        return state.mapTeams().stream().map(team -> new Option(team, teamLabel(team))).toList();
    }

    // ---- allied mobs

    /** Allied mobs can be added: Team Battle on a map with room for them. */
    private static boolean takesMobs(LobbyState state) { return state.mode().equals(LobbyWords.TEAMS_MODE) && state.mapInfo().maxMobs() > 0; }

    /** The home shows the mobs button: they can be added, or some are set up and can be removed, whatever the mode. */
    static boolean showsMobs(LobbyState state) { return takesMobs(state) || !state.mobGroups().isEmpty(); }

    static Screen mobs(LobbyState state) {
        var groups = state.mobGroups();
        boolean takes = takesMobs(state);
        int room = takes ? state.mapInfo().maxMobs() - groups.stream().mapToInt(LobbyState.MobGroup::count).sum() : 0;
        var body = new ArrayList<Line>();
        for (var group : Widgets.first(groups, MAX_MOB_LINES)) body.add(line(mobText(group) + " (" + teamLabel(group.team()) + ")"));
        if (groups.isEmpty()) body.add(line("No allied mobs yet."));
        if (!state.mode().equals(LobbyWords.TEAMS_MODE)) body.add(line("Allied mobs only fight in Team Battle. They sit this mode out.", "gray"));

        var teams = teamOptions(state);
        var inputs = new ArrayList<Input>();
        var buttons = new ArrayList<Button>();
        if (room >= 2 && !teams.isEmpty()) { // a slider needs two ends
            inputs.add(dropdown("team", "Team", teams, teams.getFirst().id()));
            inputs.add(dropdown("mob", "Mob", MOBS, MOBS.getFirst().id()));
            inputs.add(new Menu.Slider("count", "How many", 1, Math.min(room, MAX_MOBS_AT_ONCE), 1, 1));
            buttons.add(submit("Add Mobs", action("mob_add", "then", "mobs"), "green"));
        } else if (takes) {
            body.add(line("The mob limit for this map is reached.", "gray"));
        }
        for (var group : Widgets.first(groups, MAX_MOB_BUTTONS))
            buttons.add(act("Remove " + mobText(group) + " (" + teamLabel(group.team()) + ")",
                    action("mob_remove", "group_id", group.id(), "then", "mobs"), "red", null));
        return screen("Allied Mobs", body, inputs, Widgets.wide(buttons, Widgets.LIST_WIDTH), 1, BACK);
    }
}
