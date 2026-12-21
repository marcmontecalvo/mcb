package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.kit.StoredKit;
import java.util.List;
import java.util.Map;

/**
 * The lobby as the mod keeps it: the last state it was sent and the host's unsaved settings, which live here and not with
 * the host's connection, so they are still there when the host comes back. Every menu is drawn from these two when it is shown.
 */
public final class LobbyDesk {
    /** Which screen a click came from, in every action the menu dispatches. */
    public static final String MENU_SCREEN = "menu_screen";

    private LobbyState state;
    private SettingsDraft draft = SettingsDraft.NONE;

    /** The current state, or null before the first one arrives. */
    public LobbyState state() { return state; }

    /** Takes the next state and says what changing to it does to the players. The unsaved settings go with the host's role. */
    public LobbyEvents update(LobbyState next) {
        var events = LobbyEvents.between(state, next);
        if (state != null && !LobbyState.same(state.host(), next.host())) draft = SettingsDraft.NONE;
        state = next;
        return events;
    }

    /** {@code player}'s game menu now, with the kits of {@code library}; null before the first state. */
    public Menu menu(String player, List<StoredKit> library) {
        return state == null ? null : MenuScreens.menuFor(state, player, library, draft);
    }

    /**
     * Answers a click that only touches the unsaved settings: the screen to show next, or null when the action is the
     * lobby's to answer. A click from anyone but the host (an old menu still open) changes nothing.
     */
    public String draft(String player, Map<String, ?> payload) {
        boolean cancel = SettingsDraft.CANCEL.equals(payload.get("action"));
        if (!cancel && !SettingsDraft.CHANGE.equals(payload.get("action"))) return null;
        if (hostedBy(player)) draft = cancel ? SettingsDraft.NONE : draft.with(payload);
        var then = screen(payload.get("then"));
        if (then != null) return then;
        if (cancel) return "home";
        var from = screen(payload.get(MENU_SCREEN));
        return from != null ? from : "settings";
    }

    /** {@code player} saved their settings: there is nothing unsaved left. */
    public void saved(String player) {
        if (hostedBy(player)) draft = SettingsDraft.NONE;
    }

    private boolean hostedBy(String player) { return state != null && state.hostedBy(player); }

    private static String screen(Object value) { return value instanceof String s && !s.isBlank() ? s : null; }
}
