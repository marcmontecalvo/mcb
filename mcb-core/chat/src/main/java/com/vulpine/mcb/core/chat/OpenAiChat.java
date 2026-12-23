package com.vulpine.mcb.core.chat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** An OpenAI-style chat request and its answer, as JSON. Sending it is the mod's part. */
public final class OpenAiChat {
    private static final int MAX_TOKENS = 400;
    private static final double TEMPERATURE = 0.4;
    /** A model's thinking, also when it was cut off before it closed the tag. */
    private static final Pattern THINK = Pattern.compile("<think>.*?(?:</think>|\\z)", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    private OpenAiChat() {}

    public static JsonObject request(ChatSetup.Endpoint endpoint, JsonArray messages, JsonArray tools) {
        var body = new JsonObject();
        body.addProperty("model", endpoint.model());
        body.add("messages", messages);
        body.addProperty("max_tokens", MAX_TOKENS);
        body.addProperty("temperature", TEMPERATURE);
        if (tools != null && !tools.isEmpty()) {
            var offered = new JsonArray();
            for (var tool : tools) offered.add(function(tool.getAsJsonObject()));
            body.add("tools", offered);
            body.addProperty("tool_choice", "auto");
        }
        if (endpoint.thinking() != null) {
            var kwargs = new JsonObject();
            kwargs.addProperty("enable_thinking", endpoint.thinking());
            body.add("chat_template_kwargs", kwargs);
        }
        if (endpoint.effort() != null) body.addProperty("reasoning_effort", endpoint.effort());
        return body;
    }

    private static JsonObject function(JsonObject tool) {
        var function = new JsonObject();
        function.add("name", tool.get("name"));
        function.add("description", tool.get("description"));
        function.add("parameters", tool.get("input_schema"));
        var out = new JsonObject();
        out.addProperty("type", "function");
        out.add("function", function);
        return out;
    }

    /** @throws ModelError when the answer is not one, without quoting it */
    public static ModelReply parse(String body, ChatSetup.Endpoint endpoint) {
        JsonElement answer;
        try {
            answer = JsonParser.parseString(body);
        } catch (JsonParseException error) {
            throw new ModelError("provider response was not JSON");
        }
        // Gson reads a bare word (an HTML error page) as a string.
        if (answer.isJsonPrimitive()) throw new ModelError("provider response was not JSON");
        try {
            var root = answer.getAsJsonObject();
            var message = root.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message");
            String text = string(message.get("content"));
            String model = string(root.get("model"));
            return new ModelReply(text == null ? "" : THINK.matcher(text).replaceAll("").strip(),
                    calls(message.get("tool_calls")), model == null ? endpoint.model() : model);
        } catch (IllegalStateException | ClassCastException | NullPointerException | IndexOutOfBoundsException error) {
            throw new ModelError("malformed response");
        }
    }

    private static String string(JsonElement value) {
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    private static List<ModelReply.Call> calls(JsonElement raw) {
        var out = new ArrayList<ModelReply.Call>();
        if (raw == null || !raw.isJsonArray()) return out;
        int number = -1;
        for (var item : raw.getAsJsonArray()) {
            number++;
            if (!item.isJsonObject() || !(item.getAsJsonObject().get("function") instanceof JsonObject function)) continue;
            String name = string(function.get("name"));
            if (name == null || name.isEmpty()) continue;
            String id = string(item.getAsJsonObject().get("id"));
            out.add(call(id == null || id.isEmpty() ? "call_" + number : id, name, function.get("arguments")));
        }
        return out;
    }

    /** A model sends an object, a string holding one, or garbage, which goes back to it as an error. */
    private static ModelReply.Call call(String id, String name, JsonElement raw) {
        var none = new JsonObject();
        JsonElement args = raw == null || raw.isJsonNull() ? none : raw;
        if (args.isJsonPrimitive() && args.getAsJsonPrimitive().isString()) {
            try {
                args = args.getAsString().isBlank() ? none : JsonParser.parseString(args.getAsString());
            } catch (JsonParseException error) {
                return new ModelReply.Call(id, name, none, "arguments were not valid JSON; send one JSON object");
            }
        }
        return args.isJsonObject() ? new ModelReply.Call(id, name, args.getAsJsonObject(), null)
                : new ModelReply.Call(id, name, none, "arguments must be a JSON object");
    }
}
