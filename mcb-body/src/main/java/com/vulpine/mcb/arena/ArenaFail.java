package com.vulpine.mcb.arena;

import java.util.List;

/**
 * A refused arena request or an arena rule that stops an action. {@link #reason} is the short code the bridge
 * reports (bad_plan, bad_request, name_exists, overlap, out_of_world, arena_protected, ...); the detail says where.
 * {@link #issues} lists every message when one refusal has several (an illegal kit breaks more than one rule).
 */
public final class ArenaFail extends RuntimeException {
    public final String reason;
    public final String detail;
    public final List<String> issues;

    public ArenaFail(String reason) { this(reason, null); }

    /** A refusal told as {@code reason: detail}. */
    public static ArenaFail told(String message, List<String> issues) {
        int colon = message.indexOf(": ");
        return colon < 0 ? new ArenaFail(message, null, issues)
                : new ArenaFail(message.substring(0, colon), message.substring(colon + 2), issues);
    }

    public ArenaFail(String reason, String detail) { this(reason, detail, List.of()); }

    public ArenaFail(String reason, String detail, List<String> issues) {
        super(detail == null ? reason : reason + ": " + detail);
        this.reason = reason;
        this.detail = detail;
        this.issues = List.copyOf(issues);
    }
}
