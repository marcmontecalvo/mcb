package com.vulpine.mcb.core.reach;

/**
 * Can this body do it from here, and if not why. Reasons are the executor's own failure reasons
 * (BodyBuild, BreakTask) so a caller handles a predicted refusal and a real one alike:
 * {@code out_of_reach}, {@code no_line_of_sight}, {@code state_unreachable} (faces in sight, none
 * gives the state), {@code no_support_face}, {@code occupied}, {@code nothing_to_break},
 * {@code nothing_to_use}, {@code unbreakable}, plus {@code unknown} (a cell the check needs is not
 * loaded), {@code unplaceable} (no click of the executor can make this state), {@code crowded}
 * (the body's box is in the target) and {@code avoided} (the body stands in a cell the goal
 * excludes). {@code click} is set for an accepted place, {@code hit} for any accepted check.
 */
public record Verdict(boolean ok, String reason, Click click, Vec hit) {
    public static Verdict placed(Click click) {
        return new Verdict(true, "ok", click, click.hit());
    }

    public static Verdict hitAt(Vec hit) {
        return new Verdict(true, "ok", null, hit);
    }

    public static Verdict no(String reason) {
        return new Verdict(false, reason, null, null);
    }
}
