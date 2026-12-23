package com.vulpine.mcb.core.job;

/** What a guarding body looks after ({@link Job#ward}): where it stands now, feet, and what to call it. */
public record Ward(double x, double y, double z, String name) {
}
