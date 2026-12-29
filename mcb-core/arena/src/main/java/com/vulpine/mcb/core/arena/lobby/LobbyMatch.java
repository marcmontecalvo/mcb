package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.WaveSpec;
import com.vulpine.mcb.core.arena.series.Field;
import java.util.List;
import java.util.function.Function;

/**
 * One match of the lobby, from its settings to its results: waits until the arena stands (building it when it does not), has
 * the server's series play it and hands back the recap the results screen shows, or why there was no match.
 */
final class LobbyMatch {
    /** What the results screen shows of a match's row. */
    private static final List<String> RECAP = List.of("winner", "outcome", "reason", "seconds", "players", "team_kills",
        "allied_team_kills", "kit_assignment");
    private static final List<String> NEVER_PLAYED = List.of("not_started", "refused", "error");

    private final String id;
    private final MatchStage stage;
    private final LobbySeries settings;
    private boolean built;
    private JsonObject request;
    private JsonObject recap;
    private String failure;

    LobbyMatch(String id, JsonObject config, MatchStage stage, KitShelf shelf, Function<String, List<WaveSpec>> presets) {
        this.id = id;
        this.stage = stage;
        settings = new LobbySeries(config, shelf, presets);
    }

    boolean over() { return recap != null || failure != null; }

    /** The results; null while the match is played or when there was none. */
    JsonObject recap() { return recap; }

    /** Why there was no match; null when there was one, or still may be. */
    String failure() { return failure; }

    void tick() {
        if (over()) return;
        try {
            if (request != null) look();
            else if (standing()) begin();
        } catch (Field.Refused | IllegalArgumentException refused) {
            failure = refused.getMessage();
        } catch (RuntimeException error) {
            stage.fault(id, error);
            failure = "internal: " + error;
        }
    }

    /** Whether the arena stands; one that does not is built, once: a second try would end the same way. */
    private boolean standing() {
        var map = settings.map();
        var state = stage.arena(map);
        if ("built".equals(state)) return true;
        if (state == null || state.equals("incomplete")) {
            if (built) throw new Field.Refused("arena_build_aborted: " + map + " could not be built");
            if (state == null) {
                built = true;
                stage.build(map);
            } else {
                stage.clear(map);  // a build that a restart cut short starts over on clear ground
            }
        }
        return false;
    }

    private void begin() {
        var asked = settings.request(id, stage.exit());
        stage.series(asked);
        request = asked;
    }

    private void look() {
        var ask = new JsonObject();
        ask.addProperty("do", "status");
        ask.addProperty("id", id);
        var now = stage.series(ask);
        var rows = now.getAsJsonArray("rows");
        if (!rows.isEmpty()) finish(rows.get(0).getAsJsonObject(), now);
        else if (!now.get("state").getAsString().equals("running")) failure = why(now, "state");
    }

    private void finish(JsonObject row, JsonObject now) {
        var record = settings.record(request);
        record.add("runs", now.get("rows"));
        record.add("summary", now.get("summary"));
        var file = stage.keep(id, record);
        if (NEVER_PLAYED.contains(new Ask(row).text("outcome"))) {
            failure = why(row, "outcome");
            return;
        }
        recap = new JsonObject();
        for (var key : RECAP) if (row.has(key) && !row.get(key).isJsonNull()) recap.add(key, row.get(key).deepCopy());
        if (file != null) recap.addProperty("record_path", file);
    }

    /** The error something ended with, else what it says of itself. */
    private static String why(JsonObject ended, String otherwise) { return new Ask(ended).text("error", otherwise); }
}
