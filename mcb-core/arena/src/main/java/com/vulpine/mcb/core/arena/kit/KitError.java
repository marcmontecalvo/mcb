package com.vulpine.mcb.core.arena.kit;

/** A refused kit operation, with the machine code the ops and the dashboard report (not_found, duplicate_id...). */
public class KitError extends RuntimeException {
    private final String code;

    public KitError(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
