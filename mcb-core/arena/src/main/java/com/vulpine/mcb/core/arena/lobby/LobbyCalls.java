package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonObject;

/**
 * What the companion host and the dashboard ask of the lobby, by its {@code do}:
 * <ul>
 * <li>{@code fleet}: the host's report, answered with its work ({@link LobbyHost#report});</li>
 * <li>{@code complete} and {@code fail}: how {@code match} went, answered with {@code accepted};</li>
 * <li>{@code state}: the whole lobby;</li>
 * <li>{@code act}: what {@code player} does. A refusal is an answer too: {@code {"ok": false, "code", "message", "revision"}}.</li>
 * </ul>
 * A call that makes no sense throws {@link LobbyRefusal}.
 */
public final class LobbyCalls {
    private LobbyCalls() { }

    public static JsonObject answer(LobbyHost host, JsonObject request) {
        var ask = new Ask(request);
        var what = ask.text("do");
        return switch (what) {
            case "fleet" -> host.report(request);
            case "complete" -> accepted(host.complete(needed(ask, "match"), object(request, "recap")));
            case "fail" -> accepted(host.fail(needed(ask, "match"), needed(ask, "detail")));
            case "state" -> {
                var out = new JsonObject();
                out.add("lobby", host.lobby().snapshot());
                yield out;
            }
            case "act" -> act(host.lobby(), needed(ask, "player"), object(request, "payload"), ask.flag("operator"));
            default -> throw new LobbyRefusal("do must be fleet, complete, fail, state or act");
        };
    }

    private static JsonObject act(Lobby lobby, String player, JsonObject payload, boolean operator) {
        try {
            return lobby.act(player, payload, operator);
        } catch (LobbyRefusal refusal) {
            var out = new JsonObject();
            out.addProperty("ok", false);
            out.addProperty("code", refusal.code());
            out.addProperty("message", refusal.getMessage());
            out.addProperty("revision", lobby.revision());
            return out;
        }
    }

    private static JsonObject accepted(boolean accepted) {
        var out = new JsonObject();
        out.addProperty("accepted", accepted);
        return out;
    }

    private static String needed(Ask ask, String field) {
        var text = ask.text(field);
        if (text.isEmpty()) throw new LobbyRefusal(field + " is missing");
        return text;
    }

    private static JsonObject object(JsonObject request, String field) {
        if (request.get(field) instanceof JsonObject o) return o;
        throw new LobbyRefusal(field + " must be an object");
    }
}
