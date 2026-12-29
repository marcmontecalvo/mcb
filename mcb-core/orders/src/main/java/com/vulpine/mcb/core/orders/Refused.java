package com.vulpine.mcb.core.orders;

/** An order that is not carried out, or a job that fell short; the message is for the player or model that asked. */
public final class Refused extends RuntimeException {
    public Refused(String message) { super(message, null, false, false); }

    /** The bot has no body to do it with. */
    public static Refused away() { return new Refused("The bot is not in the world right now"); }
}
