package com.vulpine.mcb.core.arena.design;

/** A design could not be produced: an unknown name, a parameter it does not take, or a layout that does not fit. */
public final class DesignException extends RuntimeException {
    private final String reason;
    private final String detail;

    public DesignException(String reason, String detail) {
        super(reason + ": " + detail);
        this.reason = reason;
        this.detail = detail;
    }

    /** A short machine-readable code: {@code unknown_design}, {@code bad_params} or {@code design_failed}. */
    public String reason() {
        return reason;
    }

    public String detail() {
        return detail;
    }
}
