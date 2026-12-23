package com.vulpine.mcb.core.chat;

import com.google.gson.JsonArray;
import java.util.concurrent.CompletableFuture;

/** The language model, asked without waiting. A failure is a {@link ModelError}; cancelling gives the request up. */
public interface ChatModel {
    /** @param tools the tools on offer ({name, description, input_schema}), or null for none */
    CompletableFuture<ModelReply> ask(ChatSetup.Endpoint endpoint, JsonArray messages, JsonArray tools);
}
