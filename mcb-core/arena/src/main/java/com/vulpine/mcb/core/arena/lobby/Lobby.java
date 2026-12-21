package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Caller;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Phase;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;

/**
 * The arena's lobby: who plays on which team, the host's settings, everyone's ready, the countdown and the results. Clicks,
 * chat commands and the dashboard all go through {@link #act}; {@link #tick} moves time on. It lives as long as the server.
 */
public final class Lobby {
    private final LobbyData d;
    private final LobbyChecks checks;
    private final LobbySeats seats;
    private final LobbyKits kits;
    private final LobbySettings settings;
    private final LobbyBots bots;
    private final LobbyMobs mobs;
    private final LobbyRounds rounds;
    private final DoubleSupplier clock;

    /** {@code launch} gets each match to run, {@code clock} counts seconds. */
    public Lobby(List<LobbyMap> maps, List<String> wavePresets, KitShelf shelf, Fleet fleet, Consumer<JsonObject> launch,
                 DoubleSupplier clock) {
        d = new LobbyData(maps, wavePresets);
        checks = new LobbyChecks(d);
        seats = new LobbySeats(d, checks);
        kits = new LobbyKits(d, shelf);
        settings = new LobbySettings(d, kits);
        bots = new LobbyBots(d, checks, fleet, clock);
        mobs = new LobbyMobs(d, checks);
        rounds = new LobbyRounds(d, checks, seats, bots, clock, launch);
        this.clock = clock;
    }

    public void tick() { rounds.tick(); }

    public long revision() { return d.revision; }

    Phase phase() { return d.phase; }

    public boolean running() { return d.phase == Phase.RUNNING; }

    public JsonObject snapshot() { return LobbySnapshot.of(d, checks, clock.getAsDouble()); }

    public String statusText() { return LobbySnapshot.text(d, checks, LobbyState.parse(snapshot())); }

    /** The match is over, with its results; or it never started. */
    public void complete(JsonObject recap) { rounds.complete(recap); }

    public void fail(String detail) { rounds.fail(detail); }

    /** What the bots are called now. */
    public void names(BotNames names) {
        bots.names = names;
        for (var bot : d.bots.values()) bot.name = names.nameFor(bot.id);
    }

    public BotNames names() { return bots.names; }

    // ---- actions

    /**
     * Does what {@code actor} asks: {@code {"action": "join", "team": "red"}}. The answer has {@code ok}, a {@code message}
     * for them and what was made, if anything; a {@link LobbyRefusal} says why not. {@code operator} is the server's own.
     */
    public JsonObject act(String actor, JsonObject payload, boolean operator) {
        var ask = new Ask(payload);
        var name = ask.text("action").isEmpty() ? "status" : ask.id("action");
        var caller = new Caller(actor, operator, ask.revision("expected_revision"));
        var out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("message", switch (name) {
            case "status" -> statusText();
            case "menu" -> "";
            case "settings" -> settings.form(caller, ask) ? d.reason : "Nothing changed.";
            case "watch", "spectate" -> watch(caller, ask);
            case "ready" -> ready(caller, ask);
            case "unready" -> unready(caller.player());
            case "ready_toggle" -> toggleReady(caller, ask);
            case "bot_add" -> addBot(caller, ask, out);
            case "bot_retry" -> retryBot(caller, ask);
            case "launch_automated" -> {
                out.add("match", rounds.launchAutomated(actor));
                yield "Automated match started.";
            }
            default -> {
                if (!seat(name, caller, ask) && !setting(name, caller, ask) && !kit(name, caller, ask, out)
                        && !bot(name, caller, ask) && !mob(name, caller, ask, out))
                    throw new LobbyRefusal("Unknown lobby action: " + LobbyRefusal.quoted(name));
                yield d.reason;
            }
        });
        return out;
    }

    /** Where someone sits, and what the whole lobby does next. */
    private boolean seat(String name, Caller caller, Ask ask) {
        switch (name) {
            case "play" -> rounds.play(player(caller));
            case "rematch", "play_again" -> rounds.playAgain(player(caller));
            case "change_teams", "teams" -> rounds.changeTeams(player(caller));
            case "join" -> {
                var team = ask.id("team");
                if (team.isEmpty()) throw new LobbyRefusal("Specify a team to join (e.g. red, blue, green, yellow).");
                seats.join(player(caller), team);
            }
            case "leave" -> seats.leave(player(caller));
            case "reopen" -> rounds.reopen(caller);
            case "host", "transfer_host" -> seats.transferHost(caller, ask.text("target", "player"));
            default -> { return false; }
        }
        return true;
    }

    private boolean setting(String name, Caller caller, Ask ask) {
        switch (name) {
            case "map" -> settings.map(caller, ask.text("map"));
            case "cycle_map" -> settings.cycleMap(caller);
            case "mode" -> settings.mode(caller, ask.text("mode"));
            case "cycle_mode" -> settings.cycleMode(caller);
            case "waves", "hazards" -> settings.waves(caller, ask);
            case "respawns" -> {
                var mode = ask.text("respawn_mode", "mode");
                settings.respawns(caller, mode.isEmpty() ? LobbySettings.ONE_LIFE.mode() : mode, ask.whole(0, "respawn_count", "count"));
            }
            case "cycle_respawns" -> settings.cycleRespawns(caller);
            case "uneven" -> settings.uneven(caller, ask.flag("allow", "value", "enabled"));
            case "toggle_uneven" -> settings.uneven(caller, !d.allowUneven);
            default -> { return false; }
        }
        return true;
    }

    private boolean kit(String name, Caller caller, Ask ask, JsonObject out) {
        switch (name) {
            case "kit" -> kits.kit(caller, ask);
            case "kit_mode" -> kits.mode(caller, ask.text("mode"));
            case "kit_pool" -> kits.pool(caller, ask);
            case "kit_reroll" -> kits.reroll(caller, ask.flag("enabled", "value"));
            case "kit_pick" -> kits.pick(caller, ask.text("kit"), ask.optional("target"));
            case "kit_clone_tweak" -> out.add("kit",
                com.vulpine.mcb.core.arena.kit.KitJson.kit(kits.copy(caller, ask), false));
            default -> { return false; }
        }
        return true;
    }

    private boolean bot(String name, Caller caller, Ask ask) {
        switch (name) {
            case "bot_rename" -> bots.rename(caller, ask.text("bot"), ask.text("name", "to"));
            case "bot_move" -> bots.move(caller, ask.text("bot"), ask.text("team"));
            case "bot_remove" -> bots.remove(caller, ask.text("bot"));
            default -> { return false; }
        }
        return true;
    }

    private boolean mob(String name, Caller caller, Ask ask, JsonObject out) {
        switch (name) {
            case "mob_add" -> out.add("group", LobbySnapshot.group(
                mobs.add(caller, ask.text("team"), ask.text("mob"), ask.whole(1, "count"), ask.optional("kit"))));
            case "mob_move" -> mobs.move(caller, ask.text("group_id"), ask.text("team"));
            case "mob_remove" -> mobs.remove(caller, ask.text("group_id"));
            default -> { return false; }
        }
        return true;
    }

    private String watch(Caller caller, Ask ask) {
        boolean queue = ask.first("queue_next").isJsonNull() ? d.phase == Phase.COUNTDOWN || d.phase == Phase.RUNNING : ask.flag("queue_next");
        var player = player(caller);
        seats.watch(player, queue);
        return player + (queue ? " is watching (queued for next round)." : " is watching.");
    }

    private String ready(Caller caller, Ask ask) {
        var player = caller.player();
        rounds.ready(player, ask.revision("seen_revision", "expected_revision"));
        return d.phase == Phase.COUNTDOWN ? d.reason : player + " is ready.";
    }

    private String toggleReady(Caller caller, Ask ask) {
        var player = caller.player();
        if (!rounds.isReady(player)) return ready(caller, ask);
        return unready(player);
    }

    private String unready(String player) {
        rounds.unready(player);
        return player + " is not ready.";
    }

    private String addBot(Caller caller, Ask ask, JsonObject out) {
        var bot = bots.add(caller, ask.text("team"), ask.text("name"));
        out.add("bot", LobbySnapshot.slot(bot));
        return d.reason + (bot.error == null ? "" : " (Warning: " + bot.name + " failed: " + bot.error + ")");
    }

    private String retryBot(Caller caller, Ask ask) {
        var bot = bots.retry(caller, ask.text("bot"));
        return "Retried " + bot.name + ": " + bot.status + ".";
    }

    /** The player who asks, once their name and the screen they clicked on hold up. */
    private String player(Caller caller) {
        var player = caller.player();
        d.requireRevision(caller.revision());
        return player;
    }
}
