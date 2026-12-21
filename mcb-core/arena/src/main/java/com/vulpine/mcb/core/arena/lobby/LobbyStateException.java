package com.vulpine.mcb.core.arena.lobby;

/** A lobby state that cannot be drawn: the message names the field. */
public final class LobbyStateException extends IllegalArgumentException {
    private static final long serialVersionUID = 1L;

    public LobbyStateException(String message) { super(message); }
}
