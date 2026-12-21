package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.lobby.LobbyState.Phase;
import java.util.List;

/**
 * What changing from one lobby state to the next does to the players: {@code results} see the match results, everyone's
 * menu closes, everyone's match gear goes, and {@code readyAgain} are told to ready up again because of {@code reason}.
 */
public record LobbyEvents(List<String> results, boolean closeMenus, boolean stripGear, List<String> readyAgain, String reason) {
    public static final LobbyEvents NONE = new LobbyEvents(List.of(), false, false, List.of(), "");
    /** The title those players see over {@link #reason}. */
    public static final String READY_AGAIN = "Ready up again";
    private static final int REASON = 80;

    /** @param before null for the first state seen, which is not an event */
    public static LobbyEvents between(LobbyState before, LobbyState after) {
        if (before == null) return NONE;
        var phase = after.phase();
        boolean changed = before.phase() != phase, idle = phase == Phase.OPEN || phase == Phase.RECAP;
        List<String> lost = before.revision() != after.revision() && phase == Phase.OPEN && before.phase() != Phase.RUNNING
                ? after.humans().stream().filter(name -> before.isReady(name) && !after.isReady(name)).toList() : List.of();
        // a menu left open would hide the countdown's titles, and the match
        return new LobbyEvents(changed && phase == Phase.RECAP ? after.people() : List.of(), changed && !idle,
                before.phase() == Phase.RUNNING && idle, lost, lost.isEmpty() ? "" : reason(after.lastChangeReason().strip()));
    }

    /** Why they have to, without repeating the title. */
    private static String reason(String text) {
        var ending = READY_AGAIN + ".";
        if (text.endsWith(ending)) text = text.substring(0, text.length() - ending.length()).strip();
        return text.isEmpty() ? "The lobby changed." : LobbyWords.cut(text, REASON);
    }
}
