package com.vulpine.mcb.core.arena.lobby;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.WavePresets;

/**
 * The lobby, the match it plays and the companion host that starts its bots. The host reports about once a second:
 * {@code {"lobby": id, "done": 3, "bots": [{"id", "ready", "error"}], "names": {id: name}}}, with the lobby it last heard from
 * and the last order it finished there. The answer is the work still to do. Orders go out until the host says they are done,
 * so a lost answer or a restarted host loses nothing. The match needs no host: the server plays it ({@link LobbyMatch}).
 */
public final class LobbyHost implements Fleet {
    /** Seconds without a report after which the host counts as gone. */
    static final double GONE = 15;
    static final String NO_HOST = "The companion host isn't running, so no bot can start.";

    private record Order(long seq, String what, String bot, String name) { }

    private final String id;
    private final DoubleSupplier clock;
    private final Lobby lobby;
    private final MatchStage stage;
    private final KitShelf shelf;
    private final WavePresets presets;
    private final Supplier<String> matchIds;
    /** The latest order for each bot; an earlier one it replaces no longer matters. */
    private final Map<String, Order> orders = new LinkedHashMap<>();
    private List<Row> reported = List.of();
    private double heardAt = Double.NEGATIVE_INFINITY;
    private long lastOrder;
    /** The match being played; null between matches. */
    private LobbyMatch match;

    /** {@code id} is this lobby's own: every server start opens another lobby. {@code matchIds} names each match, once. */
    public LobbyHost(String id, List<LobbyMap> maps, WavePresets presets, KitShelf shelf, MatchStage stage,
                     Supplier<String> matchIds, DoubleSupplier clock) {
        this.id = id;
        this.clock = clock;
        this.stage = stage;
        this.shelf = shelf;
        this.presets = presets;
        this.matchIds = matchIds;
        lobby = new Lobby(maps, presets.names(), shelf, this, this::launch, clock);
    }

    public Lobby lobby() { return lobby; }

    /** Keeps the lobby and its match going; a match that is over leaves its results, or why there was none. */
    public void tick() {
        lobby.tick();
        if (match == null) return;
        match.tick();
        if (!match.over()) return;
        var ended = match;
        match = null;
        if (ended.recap() != null) lobby.complete(ended.recap());
        else lobby.fail(ended.failure());
    }

    private void launch(JsonObject config) { match = new LobbyMatch(matchIds.get(), config, stage, shelf, presets::waves); }

    // ---- bots

    @Override public List<Row> rows() {
        if (!here()) return List.of();
        var rows = new ArrayList<Row>();
        for (var row : reported) if (!orders.containsKey(row.id())) rows.add(row);
        for (var order : orders.values()) if (!order.what.equals("remove")) rows.add(new Row(order.bot, false, null));
        return rows;
    }

    @Override public String add(String bot, String name) { return order("add", bot, name); }

    @Override public String restart(String bot, String name) { return order("restart", bot, name); }

    @Override public void remove(String bot) { order("remove", bot, null); }

    private String order(String what, String bot, String name) {
        boolean here = here();
        // A bot taken out goes even when the host only comes back later; one asked for is asked for again by then.
        if (!here && !what.equals("remove")) return NO_HOST;
        orders.remove(bot);
        orders.put(bot, new Order(++lastOrder, what, bot, name));
        return null;
    }

    private boolean here() { return clock.getAsDouble() - heardAt <= GONE; }

    // ---- the host's side

    /** Takes the host's report and answers with its work: {@code {"lobby", "orders": [...]}}. */
    public JsonObject report(JsonObject report) {
        var ask = new Ask(report);
        var last = ask.whole(0, "done");
        if (last == null) throw new LobbyRefusal("done must be a whole number");
        long done = id.equals(ask.text("lobby")) ? last : 0;
        var rows = rows(report);
        var names = names(report);
        heardAt = clock.getAsDouble();
        reported = rows;
        orders.values().removeIf(order -> order.seq <= done);
        if (names != null && orders.isEmpty() && !names.equals(lobby.names())) lobby.names(names);
        return work();
    }

    /** What the host has not taken up yet, or null: a changed answer is worth telling it, so it reports at once. */
    public String waiting() { return orders.isEmpty() ? null : String.valueOf(lastOrder); }

    private JsonObject work() {
        var out = new JsonObject();
        out.addProperty("lobby", id);
        var list = new JsonArray();
        for (var order : orders.values()) {
            var o = new JsonObject();
            o.addProperty("seq", order.seq);
            o.addProperty("do", order.what);
            o.addProperty("id", order.bot);
            o.addProperty("name", order.name);
            list.add(o);
        }
        out.add("orders", list);
        return out;
    }

    private static List<Row> rows(JsonObject report) {
        if (!(report.get("bots") instanceof JsonArray bots)) throw new LobbyRefusal("bots must be a list");
        var rows = new ArrayList<Row>();
        for (var el : bots) {
            if (!(el instanceof JsonObject o)) throw new LobbyRefusal("each bot must be an object");
            var row = new Ask(o);
            if (row.text("id").isEmpty()) throw new LobbyRefusal("each bot needs an id");
            rows.add(new Row(row.text("id"), row.flag("ready"), row.optional("error")));
        }
        return List.copyOf(rows);
    }

    private static BotNames names(JsonObject report) {
        if (!(report.get("names") instanceof JsonObject names)) return null;
        var out = new LinkedHashMap<String, String>();
        var ask = new Ask(names);
        for (var bot : names.keySet()) out.put(bot, ask.text(bot));
        return new BotNames(out);
    }
}
