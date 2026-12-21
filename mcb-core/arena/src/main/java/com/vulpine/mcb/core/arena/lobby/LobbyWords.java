package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.kit.StoredKit;
import com.vulpine.mcb.core.arena.lobby.LobbyState.MobGroup;
import com.vulpine.mcb.core.arena.lobby.LobbyState.Respawns;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** How the lobby says things to its players: names for modes, maps, teams, respawns, kits and results. */
final class LobbyWords {
    private LobbyWords() {}

    static final String TEAMS_MODE = "teams", ELIMINATION = "elimination", RANDOM = "random";
    static final int MAX_RESPAWNS = 99;
    private static final Map<String, String> MODES = Map.of("teams", "Team Battle", "waves", "Co-op Waves", "race", "Kill Race");
    private static final Map<String, String> MODE_TIPS = Map.of(
            "teams", "Teams fight until one team is left standing",
            "waves", "Everybody works together against waves of mobs",
            "race", "Teams race to defeat the most mobs");

    // ---- text

    /** {@code text} shortened to {@code limit} characters, with no ellipsis: kids read this. */
    static String cut(String text, int limit) { return head(text, limit).stripTrailing(); }

    /** The first {@code limit} characters; a character outside the basic plane is one, and never split. */
    static String head(String text, int limit) {
        return text.codePointCount(0, text.length()) <= limit ? text : text.substring(0, text.offsetByCodePoints(0, limit));
    }

    /** "iron golem" as "Iron Golem": a capital after anything that is not a letter. */
    static String title(String text) {
        var out = new StringBuilder(text.length());
        boolean inWord = false;
        for (int c : text.codePoints().toArray()) {
            out.appendCodePoint(inWord ? Character.toLowerCase(c) : Character.toTitleCase(c));
            inWord = Character.isLetter(c);
        }
        return out.toString();
    }

    static String upperFirst(String text) {
        return text.isEmpty() ? text : head(text, 1).toUpperCase(Locale.ROOT) + text.substring(text.offsetByCodePoints(0, 1));
    }

    static String plural(int n, String word) { return n + " " + word + (n == 1 ? "" : "s"); }

    // ---- the game

    static String modeLabel(String mode) {
        var label = MODES.get(mode);
        return label != null ? label : title(mode.replace('_', ' '));
    }

    /** What a mode is, or its name when there is nothing more to say. */
    static String modeTip(String mode) { return MODE_TIPS.getOrDefault(mode, modeLabel(mode)); }

    static String mapLabel(String map) { return title(map.replace('_', ' ').replace('-', ' ')); }

    static String teamLabel(String team) { return title(team.replace('_', ' ')) + " Team"; }

    /** The respawn setting, short: "None", "3 each", "5 per team, shared". */
    static String respawnValue(Respawns respawns) {
        return switch (respawns.mode()) {
            case "player" -> respawns.count() + " each";
            case "team" -> respawns.count() + " per team, shared";
            default -> "None";
        };
    }

    /** The respawn setting in a sentence: "No respawns", "3 respawns each". */
    static String respawnLabel(Respawns respawns) {
        return switch (respawns.mode()) {
            case "player" -> plural(respawns.count(), "respawn") + " each";
            case "team" -> plural(respawns.count(), "respawn") + " per team, shared";
            default -> "No respawns";
        };
    }

    /** The respawn setting as an action carries it: "elimination", "player:3". */
    static String livesId(Respawns respawns) {
        return respawns.mode().equals(ELIMINATION) ? ELIMINATION : respawns.mode() + ":" + respawns.count();
    }

    /** What {@link #livesId} wrote, or null for anything else. */
    static Respawns parseLives(String text) {
        var value = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
        if (value.equals(ELIMINATION)) return new Respawns(ELIMINATION, 0);
        if (!value.matches("(player|team):[0-9]{1,9}")) return null;
        int colon = value.indexOf(':');
        int count = Integer.parseInt(value.substring(colon + 1));
        return count >= 1 && count <= MAX_RESPAWNS ? new Respawns(value.substring(0, colon), count) : null;
    }

    /** "No respawns · no mobs": the rules that matter to the current mode. */
    static String rules(LobbyState state) {
        var mobs = state.mobWaves() ? "mob waves" : "no mobs";
        return state.mode().equals(TEAMS_MODE) ? respawnLabel(state.respawns()) + " · " + mobs : mobs;
    }

    static String itemLabel(String item) { return title(item.substring(item.lastIndexOf(':') + 1).replace('_', ' ')); }

    static String mobText(MobGroup group) {
        var mob = group.mob();
        return group.count() + " " + (mob.startsWith("minecraft:") ? mob.substring("minecraft:".length()) : mob);
    }

    // ---- kits

    static String kitItems(StoredKit kit) {
        var parts = new ArrayList<String>();
        for (var entry : kit.items()) parts.add(itemLabel(entry.item()) + (entry.count() > 1 ? " x" + entry.count() : ""));
        return String.join(", ", parts);
    }

    // ---- time and results

    /** How long a match ran: "45s", "2m 5s". */
    static String duration(double seconds) {
        int total = (int) Math.max(0, Math.rint(seconds));
        return total >= 60 ? total / 60 + "m " + total % 60 + "s" : total + "s";
    }

    private static final List<String> DRAWS = List.of("draw", "tie", "none"), WINS = List.of("won", "win", "victory"),
            LOSSES = List.of("lost", "lose", "failed", "defeat");

    /** How the last match ended, in a few words ("Match over" when there is nothing more to say). */
    static String result(LobbyState state) {
        var recap = state.lastRecap();
        if (recap == null) return "Match over";
        if (recap.winner() != null && !recap.winner().isEmpty())
            return DRAWS.contains(LobbyState.key(recap.winner())) ? "It was a draw" : teamLabel(recap.winner()) + " won";
        var outcome = LobbyState.key(recap.outcome());
        return WINS.contains(outcome) ? "You beat the waves!" : LOSSES.contains(outcome) ? "The waves won this time" : "Match over";
    }

    /** What the game is waiting for, a line for each reason (two at most). */
    static List<Menu.Line> status(LobbyState state) {
        return switch (state.phase()) {
            case COUNTDOWN -> List.of(Widgets.line("Starting in " + plural(secondsLeft(state), "second"), "green"));
            case RUNNING -> List.of(Widgets.line("A match is in progress", "gold"));
            case RECAP -> List.of(Widgets.line("Last match: " + result(state), "aqua"));
            case OPEN -> {
                if (state.humans().isEmpty()) yield List.of(Widgets.line("Waiting for players to join", "yellow"));
                if (state.blockingReasons().isEmpty()) yield List.of(Widgets.line("Everyone is ready", "green"));
                yield state.blockingReasons().stream().limit(2).map(reason -> Widgets.line(reason, "yellow")).toList();
            }
        };
    }

    static int secondsLeft(LobbyState state) {
        var left = state.countdown();
        return left == null ? 0 : left;
    }
}
