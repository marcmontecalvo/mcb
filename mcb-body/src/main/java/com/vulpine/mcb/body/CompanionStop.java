package com.vulpine.mcb.body;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Which companions a player's /mcb stop means. One by name, every one for {@link #ALL}, and the only one when it says
 * nothing; with several here a bare stop asks instead of guessing. Pure: the hub does the stopping.
 *
 * @param stopped the companions to stop here
 * @param asked whether the player was asked which one they mean, so nothing is stopped anywhere
 * @param reply what the player is told at once
 */
record CompanionStop(List<CompanionStop.Companion> stopped, boolean asked, String reply) {
    static final String ALL = "all";

    /** A companion's body: the id the bridge knows it by and the name players do. */
    record Companion(String id, String name) {}

    /** {@code wanted} is a companion's name in any case, {@link #ALL}, or null for a bare stop. */
    static CompanionStop of(List<Companion> here, String wanted) {
        if (wanted == null && here.size() > 1) {
            var names = here.stream().map(Companion::name).collect(Collectors.joining("|", "<", ">"));
            return new CompanionStop(List.of(), true, "Which companion? /mcb stop " + names + " or /mcb stop all.");
        }
        var stopped = wanted == null || wanted.equals(ALL) ? List.copyOf(here)
                : here.stream().filter(companion -> companion.name().equalsIgnoreCase(wanted)).toList();
        // None has a body here: the companion service may still hold its work, and answers.
        if (stopped.isEmpty()) return new CompanionStop(stopped, false, "Sent.");
        return new CompanionStop(stopped, false, "Stopped " + String.join(", ", names(stopped)) + ".");
    }

    List<String> names() { return names(stopped); }

    private static List<String> names(List<Companion> companions) {
        return companions.stream().map(Companion::name).toList();
    }
}
