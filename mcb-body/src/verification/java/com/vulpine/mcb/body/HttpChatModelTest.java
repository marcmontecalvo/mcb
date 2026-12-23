package com.vulpine.mcb.body;

import com.google.gson.JsonArray;
import com.sun.net.httpserver.HttpServer;
import com.vulpine.mcb.core.chat.ChatSetup;
import com.vulpine.mcb.core.chat.ModelError;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** The model's HTTP side against a local server: the key, the answers and every way it can fail. */
public final class HttpChatModelTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static ChatSetup.Endpoint at(int port, String path, String key) {
        return new ChatSetup.Endpoint("http://127.0.0.1:" + port + path, "m", key, null, null, 5_000);
    }

    private static String failure(HttpChatModel model, ChatSetup.Endpoint endpoint) throws Exception {
        try {
            model.ask(endpoint, new JsonArray(), null).orTimeout(20, TimeUnit.SECONDS).join();
        } catch (CompletionException error) {
            check(error.getCause() instanceof ModelError, "a ModelError, not " + error.getCause());
            return error.getCause().getMessage();
        }
        throw new AssertionError("it answered");
    }

    public static void main(String[] args) throws Exception {
        var seen = new AtomicReference<String>();
        var redirected = new AtomicReference<>(false);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 4);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            seen.set(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.getRequestBody().readAllBytes();
            byte[] body = switch (path) {
                case "/ok" -> "{\"model\":\"m2\",\"choices\":[{\"message\":{\"content\":\"Hi\"}}]}".getBytes(StandardCharsets.UTF_8);
                case "/big" -> new byte[HttpChatModel.MAX_RESPONSE_BYTES + 1];
                default -> "secret text".getBytes(StandardCharsets.UTF_8);
            };
            if (path.equals("/away")) exchange.getResponseHeaders().set("Location", "/landed");
            if (path.equals("/landed")) redirected.set(true);
            exchange.sendResponseHeaders(path.equals("/away") ? 302 : path.equals("/down") ? 503 : 200, body.length);
            try (var out = exchange.getResponseBody()) { out.write(body); } catch (java.io.IOException gone) { /* it had enough */ }
        });
        server.start();
        int port = server.getAddress().getPort();
        try (var model = new HttpChatModel(name -> name.equals("KEY") ? "s3cret" : null)) {
            var reply = model.ask(at(port, "/ok", "KEY"), new JsonArray(), null).get(20, TimeUnit.SECONDS);
            check(reply.text().equals("Hi") && reply.model().equals("m2"), "the answer");
            check("Bearer s3cret".equals(seen.get()), "the key goes in the header");
            model.ask(at(port, "/ok", null), new JsonArray(), null).get(20, TimeUnit.SECONDS);
            check(seen.get() == null, "no key, no header");
            check(failure(model, at(port, "/ok", "NONE")).equals("configured credential is unavailable"), "a key that is not there");
            check(failure(model, at(port, "/down", null)).equals("provider HTTP 503"), "a refusal");
            check(failure(model, at(port, "/away", null)).equals("provider HTTP 302") && !redirected.get(), "a redirect is not followed");
            check(failure(model, at(port, "/text", null)).equals("provider response was not JSON"), "not JSON");
            check(failure(model, at(port, "/big", null)).startsWith("provider transport error"), "too long an answer");
            server.stop(0);
            check(failure(model, at(port, "/ok", null)).equals("provider unreachable (ConnectException)"), "nobody there");
            check(failure(model, new ChatSetup.Endpoint("not a url", "m", null, null, null, 1)).equals("request failed"), "a bad address");
        }
        System.out.println("HttpChatModelTest ok");
    }
}
