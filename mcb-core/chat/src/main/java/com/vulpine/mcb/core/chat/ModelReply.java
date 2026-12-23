package com.vulpine.mcb.core.chat;

import com.google.gson.JsonObject;
import java.util.List;

/** One answer of the model: text, tools it wants run, and the model that gave it. */
public record ModelReply(String text, List<Call> calls, String model) {
    /** A tool call; {@code error} says what is wrong with its arguments, else null. */
    public record Call(String id, String name, JsonObject args, String error) {}
}
