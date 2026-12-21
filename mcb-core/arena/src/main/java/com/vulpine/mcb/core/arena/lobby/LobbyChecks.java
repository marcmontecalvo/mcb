package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.lobby.LobbyData.Bot;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** The lobby's sums: is there room on a team, what stops the match from starting, and which team a newcomer goes to. */
final class LobbyChecks {
    private final LobbyData d;

    LobbyChecks(LobbyData data) { d = data; }

    // ---- room

    void requireTeam(String team) {
        var info = d.mapInfo();
        if (!info.teams().contains(team))
            throw new LobbyRefusal("invalid_team",
                "Team " + team + " is not available on " + info.name() + " (available: " + String.join(", ", info.teams()) + ").");
    }

    /** Refuses a seat on {@code team} when it or the map is full. {@code moving} (a player or bot id already seated) frees its own. */
    void requireSeat(String team, String moving) {
        requireTeam(team);
        var info = d.mapInfo();
        int onTeam = 0, all = 0;
        for (var human : d.humans) {
            if (LobbyState.same(human.name, moving)) continue;
            all++;
            if (human.team.equals(team)) onTeam++;
        }
        for (var bot : d.bots.values()) {
            if (bot.id.equals(moving)) continue;
            all++;
            if (bot.team.equals(team)) onTeam++;
        }
        if (onTeam >= info.perTeam())
            throw new LobbyRefusal(LobbyRefusal.FULL,
                "Team " + team + " is full on " + info.name() + " (" + onTeam + "/" + info.perTeam() + " per team).");
        if (all >= info.seats())
            throw new LobbyRefusal(LobbyRefusal.FULL,
                info.name() + " holds at most " + info.seats() + " total players (" + all + "/" + info.seats() + ").");
    }

    void requireMobRoom(String team, int count) {
        requireTeam(team);
        var info = d.mapInfo();
        long wanted = (long) d.allies() + count;
        if (wanted > info.maxMobs())
            throw new LobbyRefusal(LobbyRefusal.FULL,
                info.name() + " holds at most " + info.maxMobs() + " allied mobs (requested " + wanted + ").");
    }

    /** The team a newcomer joins: the first in a co-op game, else the smallest of the teams already playing; null when full. */
    String openTeam(String preferred) {
        var info = d.mapInfo();
        var players = d.players();
        var room = info.teams().stream().filter(t -> players.getOrDefault(t, 0) < info.perTeam()).toList();
        if (preferred != null && room.contains(preferred)) return preferred;
        if (d.mode.equals(LobbyMap.WAVES)) return room.contains(info.teams().getFirst()) ? info.teams().getFirst() : null;
        var playing = room.stream().filter(players::containsKey).toList();
        return (playing.size() >= 2 ? playing : room).stream()
            .min(Comparator.comparingInt(t -> players.getOrDefault(t, 0))).orElse(null);
    }

    LobbyRefusal allFull() {
        var info = d.mapInfo();
        return new LobbyRefusal(LobbyRefusal.FULL,
            "All teams are full on " + info.name() + " (" + info.seats() + "/" + info.seats() + ").");
    }

    // ---- what the match still needs

    /** What the settings and the seats must be before anyone's ready counts. */
    List<String> settingErrors() {
        var info = d.mapInfo();
        var errors = new ArrayList<String>();
        if (!info.modes().contains(d.mode))
            errors.add(LobbyWords.modeLabel(d.mode) + " does not work on " + LobbyWords.mapLabel(info.name()) + " (it supports: "
                + String.join(", ", info.modes().stream().map(LobbyWords::modeLabel).toList()) + ").");
        if (LobbyMap.needsWaves(d.mode) && !d.hasWaves()) errors.add(LobbyWords.modeLabel(d.mode) + " requires mob waves.");
        var players = d.players();
        var members = new LinkedHashMap<>(players);
        if (d.mode.equals(LobbyMap.TEAMS)) {  // allied mobs fight only in Team Battle
            for (var group : d.mobs) members.merge(group.team(), group.count(), Integer::sum);
            if (d.allies() > info.maxMobs())
                errors.add("Allied mobs (" + d.allies() + ") exceed " + info.name() + " limit (" + info.maxMobs() + ").");
        }
        if (d.mode.equals(LobbyMap.WAVES)) coopErrors(info, players, errors);
        else sideErrors(info, players, members, errors);
        if (KitNames.Choice.of(d.kitMode) == KitNames.Choice.PER_TEAM)
            for (var team : info.teams())
                if (players.containsKey(team) && blank(d.teamKits.get(team)) && blank(d.kitOverrides.get(LobbyData.TEAM_KIT + team)))
                    errors.add("Pick a kit for the " + LobbyWords.teamLabel(team) + ".");
        return errors;
    }

    private void coopErrors(LobbyMap info, Map<String, Integer> players, List<String> errors) {
        int all = players.values().stream().mapToInt(Integer::intValue).sum();
        if (all < 1) errors.add("Need at least 1 participant to start.");
        if (all > info.seats())
            errors.add("Players (" + all + ") exceed " + info.name() + " total capacity (" + info.seats() + ").");
        players.forEach((team, count) -> seatError(info, team, count, errors));
    }

    private void sideErrors(LobbyMap info, Map<String, Integer> players, Map<String, Integer> members, List<String> errors) {
        var sides = new LinkedHashMap<String, Integer>();
        members.forEach((team, count) -> {
            seatError(info, team, players.getOrDefault(team, 0), errors);
            if (info.teams().contains(team)) sides.put(team, count);
        });
        if (sides.size() < 2) {
            errors.add(LobbyWords.modeLabel(d.mode) + " needs players on at least 2 teams.");
        } else if (!d.allowUneven && new LinkedHashSet<>(sides.values()).size() > 1) {
            var sizes = new ArrayList<String>();
            sides.forEach((team, count) -> sizes.add(LobbyWords.upperFirst(team) + " " + count));
            errors.add("Teams are uneven (" + String.join(", ", sizes) + "). Balance the teams or allow uneven teams.");
        }
    }

    private static void seatError(LobbyMap info, String team, int players, List<String> errors) {
        if (!info.teams().contains(team))
            errors.add("The " + LobbyWords.teamLabel(team) + " is not on " + LobbyWords.mapLabel(info.name()) + ".");
        else if (players > info.perTeam())
            errors.add("The " + LobbyWords.teamLabel(team) + " has " + players + " players; " + LobbyWords.mapLabel(info.name())
                + " holds at most " + info.perTeam() + " per team.");
    }

    List<String> botErrors() {
        var out = new ArrayList<String>();
        for (var bot : d.bots.values()) {
            if (bot.status.equals(Bot.FAILED))
                out.add("Bot " + bot.name + " failed to connect: " + (blank(bot.error) ? "provisioning failed" : bot.error));
            else if (!bot.status.equals(Bot.CONNECTED)) out.add("Waiting for bot " + bot.name + " to connect");
        }
        return out;
    }

    List<String> notReady() {
        var waiting = d.humans.stream().filter(h -> !d.ready(h)).map(h -> h.name).toList();
        return waiting.isEmpty() ? List.of() : List.of("Waiting for: " + String.join(", ", waiting));
    }

    boolean everyoneReady() { return !d.humans.isEmpty() && d.humans.stream().allMatch(d::ready); }

    boolean canStart() { return settingErrors().isEmpty() && botErrors().isEmpty() && everyoneReady(); }

    static boolean blank(String text) { return text == null || text.isBlank(); }
}
