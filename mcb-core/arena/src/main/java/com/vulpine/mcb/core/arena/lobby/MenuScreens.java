package com.vulpine.mcb.core.arena.lobby;

import static com.vulpine.mcb.core.arena.lobby.LobbyWords.mapLabel;
import static com.vulpine.mcb.core.arena.lobby.LobbyWords.modeLabel;
import static com.vulpine.mcb.core.arena.lobby.LobbyWords.plural;
import static com.vulpine.mcb.core.arena.lobby.LobbyWords.teamLabel;
import static com.vulpine.mcb.core.arena.lobby.Widgets.BACK;
import static com.vulpine.mcb.core.arena.lobby.Widgets.CHECK;
import static com.vulpine.mcb.core.arena.lobby.Widgets.act;
import static com.vulpine.mcb.core.arena.lobby.Widgets.action;
import static com.vulpine.mcb.core.arena.lobby.Widgets.go;
import static com.vulpine.mcb.core.arena.lobby.Widgets.line;
import static com.vulpine.mcb.core.arena.lobby.Widgets.screen;

import com.vulpine.mcb.core.arena.kit.StoredKit;
import com.vulpine.mcb.core.arena.lobby.LobbyState.Phase;
import com.vulpine.mcb.core.arena.lobby.LobbyState.Team;
import com.vulpine.mcb.core.arena.lobby.Menu.Button;
import com.vulpine.mcb.core.arena.lobby.Menu.Line;
import com.vulpine.mcb.core.arena.lobby.Menu.Screen;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** The game menu: what every player sees, and the host's extra screens ({@link SettingsScreens}, {@link RosterScreens}). */
public final class MenuScreens {
    private static final int HOME_BUTTON_WIDTH = 100, MAX_KIT_PICKS = 22, MAX_SCORES = 6;

    private final LobbyState state;
    private final String player;
    private final LobbyState.Seat seat;
    private final boolean host;
    private final KitNames kits;

    private MenuScreens(LobbyState state, String player, KitNames kits) {
        this.state = state;
        this.player = player;
        this.kits = kits;
        seat = state.seat(player);
        host = state.hostedBy(player);
    }

    /**
     * The game menu for {@code player}. The host's screens exist only in the host's menu, and {@code draft} (their unsaved
     * settings) is ignored for anyone else.
     */
    public static Menu menuFor(LobbyState state, String player, List<StoredKit> library, SettingsDraft draft) {
        var kits = new KitNames(library);
        var menu = new MenuScreens(state, player, kits);
        var screens = new LinkedHashMap<String, Screen>();
        screens.put("home", menu.home());
        screens.put("teams", menu.teams());
        screens.put("kits", menu.kits());
        screens.put("info", menu.info());
        screens.put("recap", menu.recap());
        if (menu.host) {
            screens.putAll(new SettingsScreens(state, kits, draft).all());
            screens.put("maps", maps(state));
            screens.putAll(RosterScreens.bots(state));
            screens.put("mobs", RosterScreens.mobs(state));
            var others = state.others(player);
            if (!others.isEmpty()) screens.put("host", giveHost(others));
        }
        return new Menu("home", screens);
    }

    // ---- home

    /** A short status block over rows of three short buttons: everything fits without scrolling. */
    private Screen home() {
        var rules = LobbyWords.rules(state);
        if (host) rules += " · You are the host";
        else if (state.hosted()) rules += " · Host: " + state.host();
        var body = new ArrayList<Line>();
        body.add(line(LobbyWords.upperFirst(rules), "gray"));
        body.add(seatLine());
        if (state.phase() == Phase.OPEN && state.lastStartError() != null && !state.lastStartError().isEmpty())
            body.add(line("The last match could not start: " + state.lastStartError(), "red"));
        body.addAll(LobbyWords.status(state));

        var buttons = playerButtons();
        buttons.add(go("Game Info", "info"));
        if (host) buttons.addAll(hostButtons());
        return screen(mapLabel(state.map()) + " · " + modeLabel(state.mode()), body, Widgets.wide(buttons, HOME_BUTTON_WIDTH), 3,
                Menu.DEFAULT_EXIT);
    }

    private Line seatLine() {
        if (seat.watching()) return line("You are watching", "aqua");
        if (!seat.seated()) return line("You have not joined a team yet", "gray");
        var text = "You are on the " + teamLabel(seat.team());
        if (state.phase() == Phase.OPEN || state.phase() == Phase.COUNTDOWN) text += state.isReady(player) ? " · Ready" : " · Not ready";
        return line(text, state.teamColor(seat.team()));
    }

    private List<Button> playerButtons() {
        var join = go("Join a Team", "teams", null, "Pick the team you want to fight for");
        var switchTeam = go("Switch Team", "teams");
        var pickKit = go("Pick My Kit", "kits");
        var leave = act("Leave Game", action("leave"), "red", null);
        var watch = act("Watch", action("watch"), null, "Watch without playing");
        var out = new ArrayList<Button>();
        switch (state.phase()) {
            case OPEN -> {
                if (seat.seated()) out.addAll(List.of(readyButton(), switchTeam, pickKit, watch, leave));
                else out.addAll(List.of(join, seat.watching() ? leave : watch));
            }
            case COUNTDOWN -> {
                if (seat.seated()) out.add(act("Not Ready", action("unready"), "gold", "Stop the countdown"));
                out.add(seat.seated() || seat.watching() ? leave : watch);
            }
            case RUNNING -> {
                if (seat.watching()) out.add(leave);
                else if (!seat.seated()) out.add(act("Watch", action("watch"), null, "A match is running. Watch it and join the next round."));
            }
            case RECAP -> {
                if (seat.seated()) out.addAll(List.of(act("Play Again", action("play_again"), "green", null), switchTeam, pickKit, watch, leave));
                else out.add(join);
                if (seat.watching()) out.add(leave);
                out.add(go("See Results", "recap"));
            }
        }
        return out;
    }

    private Button readyButton() {
        return state.isReady(player) ? act("Not Ready", action("ready_toggle"), "gold", null)
                : act("I'm Ready", action("ready_toggle"), "green", "The game starts when everyone is ready");
    }

    private List<Button> hostButtons() {
        var out = new ArrayList<Button>();
        if (state.phase() == Phase.OPEN || state.phase() == Phase.RECAP) {
            out.add(go("Game Settings", "settings", null, "Mode, lives, kits and more"));
            out.add(go("Choose Map", "maps"));
            out.add(go("Bots", "bots", null, "Add computer players"));
            if (RosterScreens.showsMobs(state)) out.add(go("Allied Mobs", "mobs", null, "Mobs that fight on a team"));
        }
        if (state.phase() == Phase.COUNTDOWN)
            out.add(act("Reopen Lobby", action("reopen"), "gold", "Stop the countdown so settings can change"));
        if (!state.others(player).isEmpty()) out.add(go("Give Host", "host", null, "Let someone else run the game"));
        return out;
    }

    // ---- teams and kits

    private Screen teams() {
        var title = "Choose a Team";
        if (state.phase() == Phase.COUNTDOWN || state.phase() == Phase.RUNNING)
            return screen(title, List.of(line("Teams are locked while a match is starting or running.", "gray")), List.of(),
                    Menu.DEFAULT_COLUMNS, BACK);
        var buttons = new ArrayList<Button>();
        for (var name : state.mapTeams()) buttons.add(teamButton(name));
        return screen(title, List.of(line("Pick the team you want to fight for.")), buttons, 1, BACK);
    }

    private Button teamButton(String name) {
        var team = state.teams().getOrDefault(name, Team.EMPTY);
        int room = state.mapInfo().perTeam();
        var label = teamLabel(name) + " (" + team.playerCount() + "/" + room + ")";
        var members = team.members().isEmpty() ? "Nobody yet" : String.join(", ", team.members());
        if (name.equals(seat.team())) return go(label + " - you are here", "home", state.teamColor(name), "You are on this team: " + members);
        if (room > 0 && team.playerCount() >= room) return go(label, "teams", "gray", "This team is full: " + members);
        return act(label, action("join", "team", name, "then", "home"), state.teamColor(name), members);
    }

    private Screen kits() {
        var choice = KitNames.Choice.of(state.kitMode());
        if (choice == KitNames.Choice.CLASS_PICKER) return kitPicker();
        var body = new ArrayList<Line>();
        body.add(line("Kits: " + kits.choiceLabel(state.kitMode(), state.kit()), "gold"));
        if (choice == null) {
            if (state.kitMode().equals(KitNames.UNIFORM)) body.add(line("Everyone gets the same kit: " + kits.inSentence(state.kit()) + "."));
        } else {
            switch (choice) {
                case PER_TEAM -> {
                    body.add(line("Each team gets its own kit."));
                    for (var team : state.mapTeams())
                        if (state.teamKits().containsKey(team))
                            body.add(line(teamLabel(team) + ": " + kits.inSentence(state.teamKits().get(team)), state.teamColor(team)));
                }
                case EVERYONE_RANDOM -> body.add(line("Everybody gets their own random kit when the match starts."));
                default -> body.add(line("One random kit is picked for everyone when the match starts."));
            }
        }
        if (state.reroll()) body.add(line("You get a new random kit every time you respawn."));
        body.add(line("The host can change how kits are chosen.", "gray"));
        return kitScreen(body, List.of());
    }

    private Screen kitPicker() {
        if (!seat.seated()) return kitScreen(List.of(line("Join a team first to pick your kit.")), List.of());
        var mine = "";
        for (var entry : state.playerKits().entrySet()) if (LobbyState.same(entry.getKey(), player)) mine = LobbyState.key(entry.getValue());
        var buttons = new ArrayList<Button>();
        var pool = state.kitPool().isEmpty() ? kits.ids() : state.kitPool().stream().map(LobbyState::key).toList();
        for (var id : Widgets.first(pool, MAX_KIT_PICKS))
            if (kits.has(id)) buttons.add(kitButton(kits.get(id).name(), id, mine.equals(id), LobbyWords.kitItems(kits.get(id))));
        buttons.add(kitButton("Random", LobbyWords.RANDOM, mine.equals(LobbyWords.RANDOM), "Get a surprise kit when the match starts"));
        var pick = mine.isEmpty() ? "none yet" : kits.inSentence(mine);
        return kitScreen(List.of(line("Pick the kit you want to fight with."), line("Your pick: " + LobbyWords.upperFirst(pick), "gold")), buttons);
    }

    private static Button kitButton(String name, String id, boolean chosen, String tip) {
        return act(chosen ? CHECK + name : name, action("kit_pick", "kit", id, "then", "home"), null, tip);
    }

    private static Screen kitScreen(List<Line> body, List<Button> buttons) { return screen("Kits", body, buttons, Menu.DEFAULT_COLUMNS, BACK); }

    // ---- info and results

    private Screen info() {
        var map = state.mapInfo();
        var body = new ArrayList<Line>();
        body.add(line("Map: " + mapLabel(state.map()) + " (" + plural(map.teams().size(), "team") + ", up to " + map.perTeam() + " each)"));
        body.add(line("Mode: " + modeLabel(state.mode())));
        body.add(line("Respawns: " + (state.mode().equals(LobbyWords.TEAMS_MODE) ? LobbyWords.respawnValue(state.respawns()) : "None")));
        body.add(line(state.mobWaves() ? "Mobs: Mob waves on" : "Mobs: No mobs"));
        body.add(line("Kits: " + kits.choiceLabel(state.kitMode(), state.kit())));
        body.add(line(state.allowUneven() ? "Balance: Uneven teams are allowed" : "Balance: Teams must be even"));
        body.add(line("Host: " + state.hostName(), "gold"));
        state.teams().forEach((name, team) -> {
            if (!team.members().isEmpty()) body.add(line(teamLabel(name) + ": " + String.join(", ", team.members()), state.teamColor(name)));
        });
        if (!state.spectators().isEmpty()) body.add(line("Watching: " + String.join(", ", state.spectators()), "aqua"));
        return screen("Game Info", body, List.of(), 1, BACK);
    }

    private Screen recap() {
        var recap = state.lastRecap();
        var body = new ArrayList<Line>();
        if (recap == null) {
            body.add(line("No match has finished yet."));
        } else {
            body.add(line(LobbyWords.result(state), "gold", true, Menu.MAX_LINE));
            if (recap.seconds() != null) body.add(line("Length: " + LobbyWords.duration(recap.seconds()), "gray"));
            recap.scores().stream().map(MenuScreens::score).filter(text -> !text.isEmpty()).limit(MAX_SCORES).forEach(text -> body.add(line(text)));
            if (recap.kits() != null && !recap.kits().isEmpty()) body.add(line("Kits: " + recap.kits(), "gray"));
        }
        var buttons = seat.seated()
                ? List.of(act("Play Again", action("play_again", "then", "home"), "green", null), go("Switch Team", "teams"),
                        act("Watch", action("watch", "then", "home"), null, null))
                : List.of(go("Join a Team", "teams"));
        return screen("Match Results", body, buttons, Menu.DEFAULT_COLUMNS, BACK);
    }

    /** "Ann: 3 kills, 1 death", or "" when nothing was counted for them. */
    private static String score(LobbyState.Score score) {
        var counts = new ArrayList<String>();
        if (score.kills() != null) counts.add(plural(score.kills(), "kill"));
        if (score.deaths() != null) counts.add(plural(score.deaths(), "death"));
        return counts.isEmpty() || score.name().isEmpty() ? "" : score.name() + ": " + String.join(", ", counts);
    }

    // ---- the host's map and host pickers

    private static Screen maps(LobbyState state) {
        var buttons = new ArrayList<Button>();
        state.maps().forEach((name, map) -> {
            var modes = String.join(", ", map.compatibleModes().stream().map(LobbyWords::modeLabel).toList());
            boolean chosen = name.equals(state.map());
            buttons.add(act((chosen ? CHECK : "") + mapLabel(name), action("map", "map", name, "then", "home"), chosen ? "gold" : null,
                    plural(map.teams().size(), "team") + " · up to " + map.perTeam() + " each · " + modes));
        });
        return screen("Choose Map", List.of(line("Changing the map makes everyone ready up again.", "gray")), buttons, Menu.DEFAULT_COLUMNS, BACK);
    }

    private static Screen giveHost(List<String> others) {
        var buttons = others.stream().map(name -> act(name, action("host", "target", name, "then", "home"), null, null)).toList();
        return screen("Give Host", List.of(line("Pick who runs the game from now on.")), buttons, Menu.DEFAULT_COLUMNS, BACK);
    }
}
