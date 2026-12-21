package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Bot;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Mobs;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Phase;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** The lobby written out: whole for the screens and the dashboard, the match alone for whoever runs it, and in one line of chat. */
final class LobbySnapshot {
    private LobbySnapshot() { }

    static JsonObject of(LobbyData d, LobbyChecks checks, double now) {
        var out = new JsonObject();
        out.addProperty("schema", 1);
        out.addProperty("revision", d.revision);
        out.addProperty("phase", d.phase.id());
        out.addProperty("host", d.host);
        out.addProperty("map", d.map);
        out.addProperty("mode", d.mode);
        out.add("compatible_modes", LobbyMap.strings(d.mapInfo().modes()));
        var maps = new JsonObject();
        d.maps.forEach((name, info) -> maps.add(name, info.json()));
        out.add("maps", maps);
        out.add("waves", d.waves.deepCopy());
        out.addProperty("waves_preset", d.wavesPreset);
        out.addProperty("hazards_enabled", d.hasWaves());
        out.addProperty("hazards_summary", d.wavesPreset != null ? "Mob waves: " + d.wavesPreset
            : d.waves.isEmpty() ? "No mob waves (mob-free PvP)" : "Custom mob waves (" + d.waves.size() + ")");
        rules(d, out);
        out.add("last_kit_assignment", copy(d.lastKits));
        out.add("teams", teams(d));
        var bots = new JsonObject();
        d.bots.forEach((id, bot) -> bots.add(id, slot(bot)));
        out.add("bots", bots);
        out.add("mob_groups", groups(d.mobs));
        out.add("spectators", LobbyMap.strings(d.spectators));
        out.add("queued_next", LobbyMap.strings(d.queued));
        var ready = new JsonObject();
        d.ready.forEach(ready::addProperty);
        out.add("ready_revisions", ready);
        var settingErrors = checks.settingErrors();
        var botErrors = checks.botErrors();
        out.addProperty("bots_ready", botErrors.isEmpty());
        out.add("validation_errors", LobbyMap.strings(settingErrors));
        out.add("blocking_reasons", LobbyMap.strings(blocking(settingErrors, botErrors, checks.notReady())));
        out.addProperty("can_start", checks.canStart());
        out.addProperty("last_change_reason", d.reason);
        out.addProperty("countdown_revision", d.countdownRevision);
        out.addProperty("countdown_remaining_s",
            d.phase == Phase.COUNTDOWN ? Math.round(Math.max(0, d.countdownEnds - now) * 100) / 100.0 : null);
        out.add("last_recap", copy(d.lastRecap));
        out.addProperty("last_start_error", d.startError);
        return out;
    }

    /** What the match about to start is made of. */
    static JsonObject match(LobbyData d) {
        var out = new JsonObject();
        out.addProperty("map", d.map);
        out.addProperty("mode", d.mode);
        var teams = new JsonObject();
        for (var human : d.humans) member(teams, human.team, human.name);
        for (var bot : d.bots.values()) member(teams, bot.team, bot.name);
        var everyone = new JsonArray();
        for (var team : teams.entrySet()) everyone.addAll(team.getValue().getAsJsonArray());
        out.add("teams", teams);
        out.add("participants", everyone);
        out.add("humans", LobbyMap.strings(d.humans.stream().map(h -> h.name).toList()));
        var bots = new JsonArray();
        for (var bot : d.bots.values()) bots.add(slot(bot));
        out.add("bots", bots);
        out.add("mob_groups", groups(d.mobs));
        out.add("spectators", LobbyMap.strings(d.spectators));
        out.add("waves", d.waves.deepCopy());
        out.addProperty("waves_preset", d.wavesPreset);
        rules(d, out);
        out.addProperty("revision", d.revision);
        return out;
    }

    private static void member(JsonObject teams, String team, String name) {
        if (!teams.has(team)) teams.add(team, new JsonArray());
        teams.getAsJsonArray(team).add(name);
    }

    /** The settings that go for the lobby and its match alike. */
    private static void rules(LobbyData d, JsonObject out) {
        out.addProperty("kit", d.kit);
        out.addProperty("kit_mode", d.kitMode);
        out.add("kit_pool", LobbyMap.strings(d.kitPool));
        out.add("team_kits", object(d.teamKits));
        out.add("player_kits", object(d.playerKits));
        out.addProperty("reroll_on_respawn", d.reroll);
        out.addProperty("weapon_material", d.weaponMaterial);
        out.addProperty("armor_material", d.armorMaterial);
        out.add("kit_overrides", object(d.kitOverrides));
        out.addProperty("respawn_mode", d.respawns.mode());
        out.addProperty("respawn_count", d.respawns.count());
        out.addProperty("allow_uneven", d.allowUneven);
    }

    private static JsonObject teams(LobbyData d) {
        var info = d.mapInfo();
        var names = new LinkedHashSet<>(info.teams());
        d.humans.forEach(h -> names.add(h.team));
        d.bots.values().forEach(b -> names.add(b.team));
        d.mobs.forEach(m -> names.add(m.team()));
        var out = new JsonObject();
        for (var name : names) {
            var humans = d.humans.stream().filter(h -> h.team.equals(name)).map(h -> h.name).toList();
            var bots = new JsonArray();
            for (var bot : d.bots.values()) if (bot.team.equals(name)) bots.add(slot(bot));
            var mobs = d.mobs.stream().filter(m -> m.team().equals(name)).toList();
            var team = new JsonObject();
            team.add("humans", LobbyMap.strings(humans));
            team.add("bots", bots);
            team.add("mob_groups", groups(mobs));
            int players = humans.size() + bots.size();
            team.addProperty("active", players > 0 || !mobs.isEmpty());
            team.addProperty("player_count", players);
            team.addProperty("capacity", room(info, name));
            out.add(name, team);
        }
        return out;
    }

    static JsonObject slot(Bot bot) {
        var out = new JsonObject();
        out.addProperty("bot_id", bot.id);
        out.addProperty("name", bot.name);
        out.addProperty("team", bot.team);
        out.addProperty("status", bot.status);
        out.addProperty("error", bot.error);
        return out;
    }

    static JsonObject group(Mobs mobs) {
        var out = new JsonObject();
        out.addProperty("id", mobs.id());
        out.addProperty("team", mobs.team());
        out.addProperty("mob", mobs.mob());
        out.addProperty("count", mobs.count());
        if (mobs.kit() != null) out.addProperty("kit", mobs.kit());
        return out;
    }

    private static JsonArray groups(List<Mobs> mobs) {
        var out = new JsonArray();
        for (var group : mobs) out.add(group(group));
        return out;
    }

    private static JsonObject object(Map<String, String> map) {
        var out = new JsonObject();
        map.forEach(out::addProperty);
        return out;
    }

    private static JsonElement copy(JsonObject object) {
        return object == null ? com.google.gson.JsonNull.INSTANCE : object.deepCopy();
    }

    private static List<String> blocking(List<String> settings, List<String> bots, List<String> humans) {
        var out = new ArrayList<>(settings);
        out.addAll(bots);
        out.addAll(humans);
        return out;
    }

    // ---- in chat

    /** The lobby in one line, for {@code /mcb lobby status}. */
    static String text(LobbyData d, LobbyChecks checks, LobbyState state) {
        var phase = switch (d.phase) {
            case OPEN -> "open";
            case COUNTDOWN -> "starting";
            case RUNNING -> "match running";
            case RECAP -> "match over";
        };
        var parts = new ArrayList<String>();
        parts.add("Lobby (" + phase + "): " + LobbyWords.mapLabel(d.map) + " · " + LobbyWords.modeLabel(d.mode));
        parts.add(LobbyWords.rules(state));
        parts.add("host: " + (d.host == null ? "nobody yet" : d.host));
        var teams = new ArrayList<String>();
        for (var name : teams(d).keySet()) {
            var members = new ArrayList<String>();
            for (var human : d.humans) if (human.team.equals(name)) members.add(human.name);
            for (var bot : d.bots.values()) if (bot.team.equals(name)) members.add(bot.name + " (bot)");
            int players = members.size();
            for (var group : d.mobs)
                if (group.team().equals(name)) members.add(group.count() + "x " + group.mob().replace("minecraft:", ""));
            if (!members.isEmpty())
                teams.add(LobbyWords.teamLabel(name) + " (" + players + "/" + room(d.mapInfo(), name) + "): " + String.join(", ", members));
        }
        if (!teams.isEmpty()) parts.add(String.join(" | ", teams));
        if (!d.spectators.isEmpty()) parts.add("watching: " + String.join(", ", d.spectators));
        blocking(checks.settingErrors(), checks.botErrors(), checks.notReady()).stream().findFirst().ifPresent(parts::add);
        return String.join(" · ", parts);
    }

    /** How many players a team holds: none when the map has no such team. */
    private static int room(LobbyMap map, String team) { return map.teams().contains(team) ? map.perTeam() : 0; }
}
