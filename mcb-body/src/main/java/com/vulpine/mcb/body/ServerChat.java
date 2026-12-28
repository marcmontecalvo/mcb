package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.chat.ChatDesk;
import com.vulpine.mcb.core.chat.ChatSetup;
import com.vulpine.mcb.core.chat.Speaker;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.LoggerFactory;

/**
 * The bots' chat in the live game: puts what players and bots say to the {@link ChatDesk} and does what it asks. The
 * Python host sets it up and runs the tools (POST /chat, docs/BRIDGE_PROTOCOL.md). A fault here is logged and never
 * reaches the game's own chat. Server thread, except {@link #post}.
 */
final class ServerChat implements AutoCloseable {
    /** What the desk needs of the hub. */
    interface Game extends ChatDesk.World {
        void onServerThread(Runnable task);
    }

    private final Game game;
    private final HttpChatModel model = new HttpChatModel(System::getenv);
    private final ChatDesk desk;

    ServerChat(Game game) {
        this.game = game;
        desk = new ChatDesk(game, model, () -> System.nanoTime() / 1_000_000);
    }

    /**
     * One POST /chat: {@code setup} replaces who chats and how, {@code tool} answers a {@code chat_tool} event,
     * {@code news} is a job record worth a line. @throws RuntimeException for a bad one, before anything changes
     */
    void post(JsonObject request) {
        switch (request.get("kind").getAsString()) {
            case "setup" -> {
                var setup = ChatSetup.parse(request);
                game.onServerThread(() -> desk.setup(setup));
            }
            case "tool" -> {
                String call = request.get("call_id").getAsString();
                var result = request.getAsJsonObject("result");
                game.onServerThread(() -> desk.toolDone(call, result));
            }
            case "news" -> {
                String bot = request.get("bot").getAsString();
                String type = request.get("type").getAsString();
                var job = request.getAsJsonObject("job");
                game.onServerThread(() -> guarded("news", () -> desk.news(bot, type, job)));
            }
            default -> throw new IllegalArgumentException("unknown_kind");
        }
    }

    /**
     * A player's line: {@code emit} records it with what it means ({@code data} gains the bots it is for and those it
     * stops), then the bots act on it.
     */
    void heard(ServerPlayer player, String source, String text, Map<String, Object> data, Runnable emit) {
        guarded("hear", () -> {
            var line = desk.route(new Speaker(source, player.getName().getString(), player.getUUID().toString(),
                    List.of(player.getX(), player.getY(), player.getZ())), text);
            data.put("named", line.named());
            data.put("engaged", line.engaged());
            if (line.call() != null) data.put("order", line.call().mode());
            data.put("stopped", line.stopped());
            data.put("team", line.team());
            emit.run();
            desk.hear(line);
        });
    }

    void said(String speaker, String text, String to) { guarded("said", () -> desk.said(speaker, text, to)); }

    void teamSaid(String team, String speaker, String text) { guarded("team", () -> desk.teamSaid(team, speaker, text)); }

    void tick() { guarded("tick", desk::tick); }

    @Override public void close() {
        desk.close();
        model.close();
    }

    private static void guarded(String what, Runnable task) {
        try {
            task.run();
        } catch (RuntimeException error) {
            LoggerFactory.getLogger("mcb-body").error("The bots' chat failed in {}", what, error);
        }
    }

    /**
     * A bot's status for its model, the most telling first: the text is cut at its end.
     *
     * @param snapshot  the body's /state
     * @param job       its job's snapshot, or null
     * @param defending what it fights off, or null
     */
    static Map<String, Object> status(Map<String, Object> snapshot, Map<String, Object> job, boolean sleeping, boolean chore, Object defending) {
        var out = new LinkedHashMap<String, Object>();
        out.put("state", snapshot.get("state"));
        out.put("job", job == null ? "idle" : pick(job, "kind", "status", "state"));
        if (sleeping) out.put("sleeping", true);
        if (chore) out.put("chore", "emptying a farm, unasked");
        if (defending != null) out.put("defending", defending);
        if (snapshot.get("body") instanceof Map<?, ?> body && body.get("position") instanceof List<?> at) {
            var position = new ArrayList<Double>();
            for (var axis : at) position.add(Math.round(((Number) axis).doubleValue() * 10) / 10.0);
            out.put("position", position);
            out.put("health", body.get("health"));
            out.put("food", body.get("food"));
            var items = new LinkedHashMap<String, Integer>();
            if (body.get("inventory") instanceof List<?> stacks) {
                for (var stack : stacks) {
                    if (stack instanceof Map<?, ?> held && held.get("item") instanceof String item && held.get("count") instanceof Integer count)
                        items.merge(item.startsWith("minecraft:") ? item.substring(10) : item, count, Integer::sum);
                }
            }
            out.put("inventory", items);
            out.put("visible_entities", snapshot.get("visible_entities"));
        }
        return out;
    }

    /** The words people use for a foe who carries these things: what is in hand, and "archer" for one with a bow. */
    static List<String> words(String held, java.util.Collection<String> carried) {
        var out = new java.util.LinkedHashSet<String>();
        if (!held.equals("air")) {
            out.add(held.replace('_', ' '));
            out.add(held.substring(held.lastIndexOf('_') + 1));
        }
        if (carried.contains("bow") || carried.contains("crossbow")) out.addAll(List.of("archer", "bow", "shooter", "sniper"));
        return List.copyOf(out);
    }

    private static Map<String, Object> pick(Map<String, Object> from, String... keys) {
        var out = new LinkedHashMap<String, Object>();
        for (String key : keys) if (from.get(key) != null) out.put(key, from.get(key));
        return out;
    }
}
