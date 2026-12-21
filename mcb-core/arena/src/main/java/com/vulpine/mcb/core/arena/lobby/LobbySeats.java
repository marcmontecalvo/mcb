package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.lobby.LobbyData.Caller;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Human;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Phase;

/** Where each player sits: on a team, among the watchers or gone, and who is host. */
final class LobbySeats {
    private final LobbyData d;
    private final LobbyChecks checks;

    LobbySeats(LobbyData data, LobbyChecks checks) {
        d = data;
        this.checks = checks;
    }

    /** Sits a newcomer on the team that needs them most; someone who already has a seat keeps it. */
    void playOpenTeam(String player) {
        d.requireNotFrozen();
        if (d.human(player) != null) {
            d.hostIfNone(player);
            return;
        }
        var team = checks.openTeam(null);
        if (team == null) throw checks.allFull();
        join(player, team);
    }

    /** Sits a player on {@code team}, from another team or from among the watchers. */
    void join(String player, String team) {
        d.requireNotFrozen();
        d.leaveRecap();
        var seated = d.human(player);
        checks.requireSeat(team, seated == null ? null : seated.name);
        d.hostIfNone(player);
        d.stopWatching(player);
        if (seated == null) {
            d.humans.add(new Human(player, team));
            d.bump(player + " joined the " + LobbyWords.teamLabel(team) + ".");
        } else if (!seated.team.equals(team)) {
            var old = seated.team;
            seated.team = team;
            d.bump(player + " moved from the " + LobbyWords.teamLabel(old) + " to the " + LobbyWords.teamLabel(team) + ".");
        }
    }

    /** Someone who only comes to watch changes nothing for the players; a player who stands up does. */
    void watch(String player, boolean queueNext) {
        var seated = d.human(player);
        if (seated != null) {
            if (d.phase == Phase.RUNNING) throw new LobbyRefusal(LobbyRefusal.RUNNING, "You are in the running match.");
            d.cancelCountdown("Countdown cancelled: " + player + " switched to spectator.");
            d.humans.remove(seated);
            if (!d.watching(player)) d.spectators.add(player);
            d.bump(player + " moved to spectator.");
            return;
        }
        if (!d.watching(player)) d.spectators.add(player);
        if (d.phase == Phase.OPEN) d.hostIfNone(player);
        if (queueNext && !LobbyData.holds(d.queued, player)) d.queued.add(player);
    }

    /** Out of the lobby; the next in line becomes host when the host goes. */
    void leave(String player) {
        var seated = d.human(player);
        boolean wasHost = d.host != null && LobbyState.same(d.host, player);
        if (seated != null) {
            d.cancelCountdown("Countdown cancelled: " + player + " left the lobby.");
            d.humans.remove(seated);
            d.ready.remove(LobbyState.key(player));
            d.bump(player + " left the lobby.");
        } else {
            d.stopWatching(player);
        }
        if (!wasHost) return;
        var people = d.people();
        if (people.isEmpty()) {
            d.host = null;
            if (d.phase == Phase.COUNTDOWN) d.open();
            d.reason = "Host " + player + " left; lobby is open for a new host.";
            return;
        }
        d.host = people.getFirst();
        boolean readyAgain = seated != null && d.reason.endsWith(LobbyData.READY_AGAIN);
        d.reason = "Host " + player + " left; " + d.host + " is now host." + (readyAgain ? " " + LobbyData.READY_AGAIN : "");
    }

    /** Hands the host's part to someone else in the lobby; everyone who is ready stays ready. */
    void transferHost(Caller caller, String target) {
        var player = caller.player();
        var wanted = LobbyData.playerName(target);
        d.requireRevision(caller.revision());
        d.requireHost(new Caller(player, false, null));
        var next = d.people().stream().filter(p -> LobbyState.same(p, wanted)).findFirst()
            .orElseThrow(() -> new LobbyRefusal("unknown_player", wanted + " is not in the lobby."));
        d.host = next;
        d.reason = player + " transferred host to " + next + ".";
    }
}
