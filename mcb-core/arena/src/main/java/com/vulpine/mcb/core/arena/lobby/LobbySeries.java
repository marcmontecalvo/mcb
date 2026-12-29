package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.WaveSpec;
import com.vulpine.mcb.core.arena.kit.KitJson;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.function.Function;

/**
 * The match a lobby settled on ({@link LobbySnapshot#match}) as the series that plays it: an {@code arena_series} start of
 * one match, with its {@code arena_start} request inside. The lobby's players readied up already, so nobody is waited for.
 */
final class LobbySeries {
    private static final String TEAMS = "teams", RACE = "race", KEEP = "keep";
    private static final int TIMEOUT_S = 600;

    private final JsonObject config;
    private final Ask ask;
    private final KitShelf shelf;
    private final Function<String, List<WaveSpec>> presets;

    LobbySeries(JsonObject config, KitShelf shelf, Function<String, List<WaveSpec>> presets) {
        this.config = config;
        this.ask = new Ask(config);
        this.shelf = shelf;
        this.presets = presets;
    }

    String map() { return ask.text("map"); }

    /** IllegalArgumentException for settings no match can be made of. */
    JsonObject request(String id, Cell exit) {
        var out = new JsonObject();
        out.addProperty("do", "start");
        out.addProperty("id", id);
        var match = match(exit);
        out.add("match", match);
        var kit = ask.text("kit");
        if (!match.has("kits") && !kit.isEmpty() && !LobbyState.key(kit.strip()).equals(KEEP))
            out.add("kit", Loadout.of(kit, ask.text("weapon_material"), ask.text("armor_material")));
        var bots = new JsonArray();
        config.getAsJsonArray("bots").forEach(bot -> bots.add(bot.getAsJsonObject().get("name")));
        out.add("bots", bots);
        out.addProperty("matches", 1);
        out.addProperty("timeout_s", TIMEOUT_S);
        return out;
    }

    private JsonObject match(Cell exit) {
        var mode = ask.text("mode");
        boolean battle = mode.equals(TEAMS);  // respawns and allied mobs belong to Team Battle only
        var out = new JsonObject();
        out.addProperty("name", map());
        out.addProperty("mode", mode);
        var waves = waves();
        if (!waves.isEmpty()) out.add("waves", waves);
        var who = battle || mode.equals(RACE) ? "teams" : "participants";
        out.add(who, config.get(who).deepCopy());
        out.add("exit", cell(exit));
        out.addProperty("respawn_mode", battle ? ask.text("respawn_mode") : LobbySettings.ONE_LIFE.mode());
        out.addProperty("respawn_count", battle ? ask.whole(0, "respawn_count") : 0);
        if (battle && !config.getAsJsonArray("mob_groups").isEmpty()) out.add("team_mobs", allies());
        var kits = kits();
        if (kits != null) out.add("kits", kits);
        return out;
    }

    private static JsonArray cell(Cell c) {
        var out = new JsonArray();
        out.add(c.x());
        out.add(c.y());
        out.add(c.z());
        return out;
    }

    private JsonArray waves() {
        var preset = ask.text("waves_preset");
        if (preset.isEmpty()) return config.getAsJsonArray("waves").deepCopy();
        var out = new JsonArray();
        for (var wave : presets.apply(preset)) out.add(wave.json());
        return out;
    }

    private JsonObject allies() {
        var out = new JsonObject();
        for (var el : config.getAsJsonArray("mob_groups")) {
            var group = new Ask(el.getAsJsonObject());
            var mobs = new JsonObject();
            mobs.addProperty("type", group.text("mob"));
            mobs.addProperty("count", group.whole(1, "count"));
            if (!group.text("kit").isEmpty()) mobs.addProperty("kit", group.text("kit"));
            if (!out.has(group.text("team"))) out.add(group.text("team"), new JsonArray());
            out.getAsJsonArray(group.text("team")).add(mobs);
        }
        return out;
    }

    /** Library kits, which the match hands out itself; null when everyone gets the one loadout, or keeps what they carry. */
    private JsonObject kits() {
        var rule = ask.text("kit_mode");
        var kit = LobbyState.key(ask.text("kit").strip());
        boolean uniform = rule.equals(KitNames.UNIFORM);
        if (uniform && !kit.equals(KitJson.RANDOM_SENTINEL) && (kit.isEmpty() || shelf.find(kit) == null)) return null;
        var out = new JsonObject();
        out.addProperty("mode", rule);
        if (uniform) out.addProperty("kit", kit);  // under any other rule it is the loadout nobody gets
        var teams = new JsonObject();
        for (var seat : config.getAsJsonObject("kit_overrides").entrySet())
            if (seat.getKey().startsWith(LobbyData.TEAM_KIT)) teams.add(seat.getKey().substring(LobbyData.TEAM_KIT.length()), seat.getValue());
        config.getAsJsonObject("team_kits").entrySet().forEach(team -> teams.add(team.getKey(), team.getValue()));
        if (!teams.isEmpty()) out.add("team_kits", teams);
        var picks = config.getAsJsonObject("player_kits");
        if (!picks.isEmpty()) out.add("player_choices", picks.deepCopy());
        var pool = config.getAsJsonArray("kit_pool");
        if (!pool.isEmpty()) out.add("pool", pool.deepCopy());
        if (ask.flag("reroll_on_respawn")) out.addProperty("reroll_on_respawn", true);
        return out;
    }

    /** What was played, for the match's record; its runs and summary follow. */
    JsonObject record(JsonObject request) {
        var match = request.getAsJsonObject("match");
        var out = new JsonObject();
        out.add("arena", match.get("name"));
        out.addProperty("label", "lobby-rev-" + ask.text("revision"));
        for (var key : List.of("mode", "respawn_mode", "respawn_count")) out.add(key, match.get(key));
        out.add("waves", match.has("waves") ? match.get("waves") : new JsonArray());
        out.add("participants", config.get("participants"));
        if (match.has("teams")) out.add("teams", match.get("teams"));
        out.add("solo", new JsonArray());
        out.add("exit", match.get("exit"));
        out.add("ops", new JsonObject());
        if (request.has("kit")) {
            var items = new JsonArray();
            request.getAsJsonArray("kit").forEach(item -> items.add(item.getAsJsonObject().get("item")));
            out.add("kit", items);
        }
        out.addProperty("repeat", 1);
        var bots = new JsonObject();
        for (var bot : config.getAsJsonArray("bots")) bots.add(new Ask(bot.getAsJsonObject()).text("name"), bot.getAsJsonObject().get("bot_id"));
        out.add("bots", bots);
        for (var key : List.of("team_mobs", "kits")) if (match.has(key)) out.add(key, match.get(key));
        return out;
    }
}
