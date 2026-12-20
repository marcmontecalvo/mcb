package com.vulpine.mcb.core.arena.plan;

/** A plan that could not even be read: wrong JSON shape, missing or mistyped fields, or beyond a hard cap. */
public final class PlanFormatException extends RuntimeException {
    public PlanFormatException(String detail) {
        super(detail);
    }
}
