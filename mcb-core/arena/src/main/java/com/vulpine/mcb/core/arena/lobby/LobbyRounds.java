package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Human;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Phase;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;

/** From everyone's ready through the countdown and the match to its results, and round again. */
final class LobbyRounds {
    /** Seconds between the last ready and the match. */
    static final double COUNTDOWN = 5;

    private final LobbyData d;
    private final LobbyChecks checks;
    private final LobbySeats seats;
    private final LobbyBots bots;
    private final DoubleSupplier clock;
    private final Consumer<JsonObject> launch;

    LobbyRounds(LobbyData data, LobbyChecks checks, LobbySeats seats, LobbyBots bots, DoubleSupplier clock, Consumer<JsonObject> launch) {
        d = data;
        this.checks = checks;
        this.seats = seats;
        this.bots = bots;
        this.clock = clock;
        this.launch = launch;
    }

    // ---- ready and countdown

    /** Someone is ready for the lobby as they see it; the countdown starts with the last one. */
    void ready(String player, Object revision) {
        if (d.phase == Phase.RUNNING) throw new LobbyRefusal(LobbyRefusal.RUNNING, "A match is already running.");
        var seated = d.human(player);
        if (seated == null && d.watching(player))
            throw new LobbyRefusal("spectator_cannot_ready", "Spectators do not vote to start. Join a team first.");
        if (seated == null) throw new LobbyRefusal("not_participant", "Join a team before readying up.");
        d.requireRevision(revision);
        d.leaveRecap();
        d.ready.put(LobbyState.key(player), d.revision);
        bots.reconcile();
        maybeCountdown();
    }

    void unready(String player) {
        if (d.human(player) == null) throw new LobbyRefusal("You are not a seated participant.");
        d.ready.remove(LobbyState.key(player));
        d.cancelCountdown("Countdown cancelled: " + player + " unreadied.");
    }

    boolean isReady(String player) {
        var seated = d.human(player);
        return seated != null && d.ready(seated);
    }

    /** The host stops the countdown to change something. */
    void reopen(LobbyData.Caller caller) {
        d.requireHost(caller);
        if (d.phase != Phase.COUNTDOWN) throw new LobbyRefusal("Lobby is not in countdown.");
        d.open();
        d.bump(caller.name() + " reopened the lobby.");
    }

    private void maybeCountdown() {
        if (d.phase != Phase.OPEN || !checks.canStart()) return;
        d.phase = Phase.COUNTDOWN;
        d.startError = null;
        d.countdownRevision = d.revision;
        d.countdownEnds = clock.getAsDouble() + COUNTDOWN;
        d.reason = "Everyone is ready. Starting the countdown!";
    }

    void tick() {
        if (d.phase == Phase.OPEN && !d.bots.isEmpty()) {
            bots.reconcile();
            maybeCountdown();
        } else if (d.phase == Phase.COUNTDOWN && clock.getAsDouble() >= d.countdownEnds) {
            bots.reconcile();
            if (d.countdownRevision != d.revision || !checks.canStart())
                d.cancelCountdown("Countdown cancelled: lobby state changed before launch.");
            else start("Match started on " + d.map + " (" + d.mode + ").");
        }
    }

    // ---- the match

    private JsonObject start(String why) {
        var match = LobbySnapshot.match(d);
        d.phase = Phase.RUNNING;
        d.reason = why;
        launch.accept(match.deepCopy());
        return match;
    }

    /** Starts a match of bots alone, which nobody can be ready for. */
    JsonObject launchAutomated(String actor) {
        d.requireNotFrozen();
        if (!d.humans.isEmpty())
            throw new LobbyRefusal("Automated launch is only for zero-human matches; use ready check with humans.");
        bots.reconcile();
        var errors = new ArrayList<>(checks.settingErrors());
        errors.addAll(checks.botErrors());
        if (!errors.isEmpty()) throw new LobbyRefusal(String.join("; ", errors));
        return start("Automated match started by " + actor + " on " + d.map + ".");
    }

    /** The match is over: its results show, and whoever waited for a seat gets one while there are any. */
    void complete(JsonObject recap) {
        d.phase = Phase.RECAP;
        d.countdownRevision = null;
        d.ready.clear();
        d.lastRecap = recap.deepCopy();
        d.startError = null;
        d.lastKits = recap.get("kit_assignment") instanceof JsonObject kits ? kits.deepCopy() : null;
        var joined = new ArrayList<String>();
        var waiting = new ArrayList<String>();
        for (var name : List.copyOf(d.queued)) {
            if (d.human(name) != null) continue;
            var team = checks.openTeam(null);
            if (team == null) {
                waiting.add(name);
                continue;
            }
            d.humans.add(new Human(name, team));
            d.stopWatching(name);
            joined.add(name + "->" + team);
        }
        d.queued.clear();
        if (!joined.isEmpty()) d.revision++;
        d.reason = (joined.isEmpty() ? "Match complete. Click Play Again or Change Teams."
                : "Match complete. Queued players joined: " + String.join(", ", joined) + ".")
            + (waiting.isEmpty() ? "" : " (Full; still spectating: " + String.join(", ", waiting) + ".)");
    }

    /** The match never got going; {@code detail} says why. */
    void fail(String detail) {
        d.open();
        d.ready.clear();
        d.startError = LobbyChecks.blank(detail) ? "unknown error" : detail.strip();
        d.reason = "Match failed to start: " + d.startError + ". Ready up again.";
    }

    // ---- after the match

    void play(String player) {
        if (d.phase == Phase.RECAP) playAgain(player);
        else if (d.phase == Phase.RUNNING) seats.watch(player, true);
        else seats.playOpenTeam(player);
    }

    /** The same game again; whoever asks is ready for it. */
    void playAgain(String player) {
        requireOver();
        if (d.phase == Phase.RECAP) {
            d.phase = Phase.OPEN;
            d.ready.clear();
            d.reason = player + " started Play Again. Ready up!";
        }
        if (d.human(player) == null) return;
        d.ready.put(LobbyState.key(player), d.revision);
        bots.reconcile();
        maybeCountdown();
    }

    void changeTeams(String player) {
        requireOver();
        if (d.phase == Phase.COUNTDOWN) throw new LobbyRefusal(LobbyRefusal.FROZEN, "Lobby is frozen during countdown.");
        d.open();
        d.ready.clear();
        d.reason = player + " opened Change Teams. Adjust sides and ready up.";
    }

    private void requireOver() { if (d.phase == Phase.RUNNING) throw new LobbyRefusal("Match is still running."); }
}
