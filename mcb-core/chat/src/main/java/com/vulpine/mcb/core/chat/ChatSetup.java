package com.vulpine.mcb.core.chat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Who chats here and how: the host's whole say, sent again whenever any of it changes.
 *
 * @param commanders who may give orders, by uuid or name in lower case; {@code anyone} lets everybody
 * @param captains   the teams whose unaddressed lines the host's team coordinator answers
 * @param tools      what the model may ask for ({name, description, input_schema})
 * @param untrusted  the tools somebody who may not command still gets
 */
public record ChatSetup(List<Bot> bots, String prompt, boolean anyone, Set<String> commanders, Set<String> captains,
        JsonArray tools, JsonArray untrusted) {
    /** Where a bot's model is. The key itself is never sent: {@code keyEnv} names the server's variable that holds it. */
    public record Endpoint(String url, String model, String keyEnv, Boolean thinking, String effort, long deadlineMs) {}

    /** One bot. {@code model} is null when it has none, and {@code modelError} then says why. */
    public record Bot(String id, String name, String soul, Mode mode, Endpoint model, String modelError, int rounds,
            int history, int room) {}

    /** Who answers a bot's chat: this unit, somebody outside, or nobody. */
    public enum Mode { TALKER, EXTERNAL, OFF }

    /** @throws IllegalArgumentException when it is not a setup; nothing has changed then */
    public static ChatSetup parse(JsonObject from) {
        try {
            var bots = new ArrayList<Bot>();
            for (var bot : from.getAsJsonArray("bots")) bots.add(bot(bot.getAsJsonObject()));
            var tools = from.getAsJsonArray("tools");
            var open = strings(from.getAsJsonArray("untrusted"), false);
            var untrusted = new JsonArray();
            for (var tool : tools)
                if (open.contains(tool.getAsJsonObject().get("name").getAsString())) untrusted.add(tool);
            return new ChatSetup(List.copyOf(bots), from.get("prompt").getAsString(), from.get("anyone").getAsBoolean(),
                    strings(from.getAsJsonArray("commanders"), true), strings(from.getAsJsonArray("captains"), false),
                    tools, untrusted);
        } catch (IllegalStateException | ClassCastException | NullPointerException | UnsupportedOperationException error) {
            throw new IllegalArgumentException("not a chat setup", error);
        }
    }

    private static Bot bot(JsonObject from) {
        var model = from.get("model");
        return new Bot(from.get("id").getAsString(), from.get("name").getAsString(), text(from, "soul", ""),
                Mode.valueOf(from.get("mode").getAsString().toUpperCase(Locale.ROOT)),
                model == null || model.isJsonNull() ? null : endpoint(model.getAsJsonObject()),
                text(from, "model_error", "no model configured"),
                number(from, "rounds", 4), number(from, "history", 6), number(from, "room", 12));
    }

    private static Endpoint endpoint(JsonObject from) {
        var thinking = from.get("enable_thinking");
        return new Endpoint(from.get("url").getAsString(), from.get("model").getAsString(), text(from, "key_env", null),
                thinking == null || thinking.isJsonNull() ? null : thinking.getAsBoolean(),
                text(from, "reasoning_effort", null), number(from, "deadline_ms", 20_000));
    }

    private static Set<String> strings(JsonArray from, boolean lower) {
        var out = new HashSet<String>();
        for (JsonElement value : from) {
            String text = value.getAsString();
            if (!text.isEmpty()) out.add(lower ? text.toLowerCase(Locale.ROOT) : text);
        }
        return Set.copyOf(out);
    }

    private static String text(JsonObject from, String key, String otherwise) {
        var value = from.get(key);
        return value == null || value.isJsonNull() ? otherwise : value.getAsString();
    }

    private static int number(JsonObject from, String key, int otherwise) {
        var value = from.get(key);
        return value == null || value.isJsonNull() ? otherwise : value.getAsInt();
    }
}
