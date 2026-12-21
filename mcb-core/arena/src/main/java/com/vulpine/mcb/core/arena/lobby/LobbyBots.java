package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.lobby.LobbyData.Bot;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Caller;
import java.util.List;
import java.util.function.DoubleSupplier;

/** The bots with a seat: the host adds, renames, moves and removes them, and the fleet says which of them are in the game. */
final class LobbyBots {
    /** How long a missing bot may take before the lobby asks for it again. */
    private static final double ASK_AGAIN = 15;

    private final LobbyData d;
    private final LobbyChecks checks;
    private final Fleet fleet;
    private final DoubleSupplier clock;
    BotNames names = new BotNames(java.util.Map.of());

    LobbyBots(LobbyData data, LobbyChecks checks, Fleet fleet, DoubleSupplier clock) {
        d = data;
        this.checks = checks;
        this.fleet = fleet;
        this.clock = clock;
    }

    /** Sits a new bot on {@code team}, or on the team that needs it most when none is named. */
    Bot add(Caller caller, String team, String name) {
        d.requireHostChange(caller);
        d.leaveRecap();
        var seat = LobbyState.key(team.strip());
        if (seat.isEmpty() || seat.equals("auto")) seat = checks.openTeam(null);
        if (seat == null) throw checks.allFull();
        checks.requireSeat(seat, null);
        var id = BotNames.nextId(d.bots.keySet());
        if (!name.isEmpty()) {
            var wanted = LobbyData.playerName(name);
            requireNoHuman(wanted);
            names = names.rename(id, wanted);
        }
        var bot = new Bot(id, names.nameFor(id), seat);
        start(bot);
        d.bots.put(id, bot);
        d.bump(bot.name + " (bot) joined the " + LobbyWords.teamLabel(seat) + ".");
        return bot;
    }

    /** Asks again for a bot that failed to start. */
    Bot retry(Caller caller, String who) {
        d.requireHostChange(caller);
        var bot = find(who);
        start(bot);
        return bot;
    }

    void rename(Caller caller, String who, String name) {
        var wanted = LobbyData.playerName(name);
        d.requireHostChange(caller);
        var bot = find(who);
        requireNoHuman(wanted);
        names = names.rename(bot.id, wanted);
        var old = bot.name;
        bot.name = names.nameFor(bot.id);
        var refused = fleet.restart(bot.id, bot.name);
        if (refused == null) reconcile();
        else fail(bot, refused);
        d.bump(caller.name() + " renamed " + old + " to " + bot.name + ".");
    }

    void move(Caller caller, String who, String team) {
        d.requireHostChange(caller);
        var bot = find(who);
        var wanted = LobbyState.key(team.strip());
        if (wanted.equals(bot.team)) return;
        checks.requireSeat(wanted, bot.id);
        var old = bot.team;
        bot.team = wanted;
        d.bump(caller.name() + " moved " + bot.name + " from " + old + " to " + wanted + ".");
    }

    /** Takes a bot out of the lobby and the game: the one named, or the last that came. */
    void remove(Caller caller, String who) {
        d.requireHostChange(caller);
        if (d.bots.isEmpty()) throw new LobbyRefusal("There are no bots in the lobby.");
        var bot = who.isEmpty() ? List.copyOf(d.bots.values()).getLast() : find(who);
        fleet.remove(bot.id);
        d.bots.remove(bot.id);
        d.bump(caller.name() + " removed bot " + bot.name + ".");
    }

    /** Brings every seat up to date with the fleet, and asks again for a bot that went missing. */
    void reconcile() {
        for (var bot : d.bots.values()) {
            bot.name = names.nameFor(bot.id);
            var row = row(bot.id);
            if (row != null) show(bot, row);
            else if (!bot.status.equals(Bot.FAILED)) askAgain(bot);
        }
    }

    private void askAgain(Bot bot) {
        bot.status = Bot.CONNECTING;
        double now = clock.getAsDouble();
        if (now < bot.askedAt + ASK_AGAIN) return;
        bot.askedAt = now;
        bot.error = fleet.add(bot.id, bot.name);
        var row = row(bot.id);
        if (row != null) show(bot, row);
    }

    private void start(Bot bot) {
        var refused = row(bot.id) == null || bot.status.equals(Bot.FAILED) ? fleet.add(bot.id, bot.name) : null;
        if (refused != null) {
            fail(bot, refused);
            return;
        }
        bot.status = Bot.CONNECTING;
        bot.error = null;
        var row = row(bot.id);
        if (row != null) show(bot, row);
    }

    private static void show(Bot bot, Fleet.Row row) {
        if (row.failure() != null) {
            fail(bot, row.failure());
        } else if (row.ready()) {
            bot.status = Bot.CONNECTED;
            bot.error = null;
        } else if (!bot.status.equals(Bot.FAILED)) {
            bot.status = Bot.CONNECTING;
        }
    }

    private static void fail(Bot bot, String why) {
        bot.status = Bot.FAILED;
        bot.error = why;
    }

    private Fleet.Row row(String id) {
        for (var row : fleet.rows()) if (row.id().equals(id)) return row;
        return null;
    }

    private void requireNoHuman(String name) {
        if (d.human(name) != null) throw new LobbyRefusal(name + " is already a human player's name.");
    }

    /** A bot by its id or its name. */
    private Bot find(String who) {
        var wanted = who.strip();
        for (var bot : d.bots.values()) if (LobbyState.same(bot.id, wanted) || LobbyState.same(bot.name, wanted)) return bot;
        var id = names.idFor(wanted);
        if (id != null && d.bots.containsKey(id)) return d.bots.get(id);
        throw new LobbyRefusal("unknown_bot", "No bot " + LobbyRefusal.quoted(who) + " in the lobby.");
    }
}
