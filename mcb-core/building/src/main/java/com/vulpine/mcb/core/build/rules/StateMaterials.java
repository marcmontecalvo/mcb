package com.vulpine.mcb.core.build.rules;

import java.util.LinkedHashMap;

/**
 * What ONE cell of a state costs in items (in the order Python's Counter filled them) and, when the
 * cell cannot be built by placing its own item, why ({@code flag}).
 */
public record StateMaterials(LinkedHashMap<String, Integer> items, Flag flag) {
    /** {@code reason} is always "no_item"; {@code how} says what to do instead. */
    public record Flag(String reason, String how) {}
}
