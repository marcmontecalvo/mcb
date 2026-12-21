package com.vulpine.mcb.core.arena.lobby;

/** The lobby says no: the message is for whoever asked, the code for whoever asks by machine (the dashboard). */
public final class LobbyRefusal extends RuntimeException {
    public static final String INVALID = "invalid_action";
    public static final String NOT_ALLOWED = "permission_denied";
    public static final String STALE = "stale_revision";
    public static final String FROZEN = "frozen";
    static final String RUNNING = "match_running";
    static final String FULL = "over_capacity";

    private final String code;

    LobbyRefusal(String message) { this(INVALID, message); }

    LobbyRefusal(String code, String message) {
        super(message, null, false, false);
        this.code = code;
    }

    public String code() { return code; }

    /** Text as it was typed, in quotes: 'x', or "it's" when it holds an apostrophe itself. */
    static String quoted(Object text) {
        var s = String.valueOf(text);
        return s.contains("'") && !s.contains("\"") ? '"' + s + '"' : "'" + s.replace("'", "\\'") + "'";
    }
}
