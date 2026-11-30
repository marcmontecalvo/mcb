package com.vulpine.mcb.core.build.rules;

/** One square work zone of a template's footprint, in zone units. */
public record Zone(int x, int z) {
    /** "x:z": the form used in claims and events. */
    public String text() {
        return x + ":" + z;
    }

    @Override
    public String toString() {
        return text();
    }
}
