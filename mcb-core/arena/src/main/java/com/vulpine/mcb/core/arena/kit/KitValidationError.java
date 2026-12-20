package com.vulpine.mcb.core.arena.kit;

import java.util.List;

/** A kit spec that broke one or more rules: every message is kept, joined with "; " in the exception message. */
public final class KitValidationError extends KitError {
    public static final String CODE = "invalid_kit";

    private final List<Issue> issues;

    public KitValidationError(List<Issue> issues) {
        super(CODE, String.join("; ", issues.stream().map(Issue::message).toList()));
        this.issues = List.copyOf(issues);
    }

    public List<Issue> issues() {
        return issues;
    }
}
