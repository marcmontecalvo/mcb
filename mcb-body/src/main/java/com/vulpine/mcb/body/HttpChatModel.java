package com.vulpine.mcb.body;

import com.google.gson.JsonArray;
import com.vulpine.mcb.core.chat.ChatModel;
import com.vulpine.mcb.core.chat.ChatSetup;
import com.vulpine.mcb.core.chat.ModelError;
import com.vulpine.mcb.core.chat.ModelReply;
import com.vulpine.mcb.core.chat.OpenAiChat;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.UnaryOperator;

/**
 * The bots' language model over HTTP, off the server thread. Its key comes from this process's environment (the setup
 * only names the variable), and a failure says what went wrong without the key, the address or the answer's text.
 */
final class HttpChatModel implements ChatModel, AutoCloseable {
    static final int MAX_RESPONSE_BYTES = 1_048_576;
    /** The desk gives up at the deadline; the request itself ends a little later. */
    private static final long SPARE_MS = 1_000;

    private final UnaryOperator<String> keys;
    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER).build();

    /** @param keys the value of an environment variable, or null */
    HttpChatModel(UnaryOperator<String> keys) { this.keys = keys; }

    @Override public CompletableFuture<ModelReply> ask(ChatSetup.Endpoint endpoint, JsonArray messages, JsonArray tools) {
        HttpRequest request;
        try {
            var builder = HttpRequest.newBuilder(URI.create(endpoint.url()))
                    .timeout(Duration.ofMillis(endpoint.deadlineMs() + SPARE_MS))
                    .header("Content-Type", "application/json")
                    // Written out here: the desk goes on adding to the messages.
                    .POST(HttpRequest.BodyPublishers.ofString(OpenAiChat.request(endpoint, messages, tools).toString()));
            if (endpoint.keyEnv() != null) {
                String key = keys.apply(endpoint.keyEnv());
                if (key == null || key.isEmpty()) throw new ModelError("configured credential is unavailable");
                builder.header("Authorization", "Bearer " + key);
            }
            request = builder.build();
        } catch (ModelError error) {
            return CompletableFuture.failedFuture(error);
        } catch (IllegalArgumentException error) { // its message may quote the address or the key
            return CompletableFuture.failedFuture(new ModelError("request failed"));
        }
        var sent = client.sendAsync(request, HttpResponse.BodyHandlers.limiting(
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8), MAX_RESPONSE_BYTES));
        var reply = sent.handle((response, error) -> {
            if (error != null) throw failure(error);
            if (response.statusCode() / 100 != 2) throw new ModelError("provider HTTP " + response.statusCode());
            return OpenAiChat.parse(response.body(), endpoint);
        });
        reply.whenComplete((answer, error) -> { if (reply.isCancelled()) sent.cancel(true); });
        return reply;
    }

    private static ModelError failure(Throwable error) {
        var cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        String kind = cause.getClass().getSimpleName();
        if (cause instanceof ConnectException) return new ModelError("provider unreachable (" + kind + ")");
        return new ModelError(cause instanceof IOException ? "provider transport error (" + kind + ")" : "request failed");
    }

    @Override public void close() { client.shutdownNow(); }
}
