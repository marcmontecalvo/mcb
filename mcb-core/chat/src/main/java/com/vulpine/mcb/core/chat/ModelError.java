package com.vulpine.mcb.core.chat;

/** The model could not answer. The message is said in chat, so it never holds a key, a prompt or a reply's text. */
public final class ModelError extends RuntimeException {
    public ModelError(String message) { super(message, null, false, false); }
}
