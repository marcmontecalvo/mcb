package com.vulpine.mcb.core.build;

/**
 * The phases of a build, in order; the job's phase is the earliest one with work left. This piece
 * runs STRUCTURE and DETAILS; MATERIALS, SITE and CLEANUP plug in through {@link TaskSource} when
 * their pieces land (until then a job with only cleanup left reads CLEANUP and ends blocked). ANIMALS comes when all else
 * is done: one body brings them, the others stand by.
 */
public enum Phase {
    MATERIALS, SITE, STRUCTURE, DETAILS, CLEANUP, ANIMALS, DONE;

    public String text() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
