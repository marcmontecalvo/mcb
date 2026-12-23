package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;

/**
 * What a settled edit means for the job: the counts, the claims, and what the cell is set aside for
 * when it failed. Separate from {@link Worker} so the worker holds the body's own state only.
 */
final class Edits {
    /** {@code ok}: the edit counts as done; {@code landed}: it changed the cell (the worker remembers it); {@code refetch}: it ran out of items. */
    record Outcome(boolean ok, boolean landed, boolean refetch) {}

    private Edits() {}

    /**
     * Whether a use the body called done did what it was for. A scoop is for the bucket, whatever the cell
     * holds afterwards; a pour is for the water, and the plant that stands in it may still be to come.
     */
    private static boolean took(Crew crew, BuildTask use, Verdict after) {
        // bone meal works by chance: the body says whether it was used up
        if (use.tend()) return after == Verdict.OK || use.item().equals(Tend.BONE_MEAL) || !use.state().equals(crew.board.world().state(use.cell()));
        return use.scoop() || (use.bucket() ? after != Verdict.POUR : after == Verdict.OK);
    }

    /** Whether all this fill or write was for is in the slots, on the sign, or hung or stood there, after it. */
    private static boolean landed(BuildTask fill, Action a) {
        BuildTask.Writing w = fill.sign();
        if (fill.fixture() != null) return fill.fixture().in(a.fixture().orElse(null));
        if (w == null) return fill.slots().stream().allMatch(s -> s.in(a.inside().orElse(List.of())));
        if (w.text() == null) return a.sign().isPresent();
        return a.sign().filter(now -> w.text().has(w.front(), now) && w.text().cost(w.front(), now).isEmpty()).isPresent();
    }

    /** Counts the edit; a failed one first asks the board whether the cell is done anyway. */
    static Outcome settle(Crew crew, WorkerStats stats, WayOut wayOut, Body body, String id, BuildTask task, Action a,
                          boolean ok, long tick) {
        Cell c = task.cell();
        crew.claims().release(ClaimKey.cell(c), id);
        crew.claims().release(Scout.cover(c), id);
        // A use is for its effect: one the body called done that left the cell as it was (the sim's
        // flower pot takes no plant) would otherwise be offered again every tick, forever.
        // the board may not have heard of what the use did, or of what another body did to the door meanwhile
        if (task.kind() == BuildTask.Kind.USE) crew.board.reread(c);
        boolean fill = task.kind() == BuildTask.Kind.FILL;
        // what went in before it failed is in
        if (fill) a.inside().ifPresent(slots -> crew.board.inside(c, slots));
        if (fill) a.sign().ifPresent(now -> crew.board.says(c, now));
        if (fill && task.fixture() != null) a.fixture().ifPresent(now -> crew.hung(task.fixture(), now));
        int index = crew.board.index(c);
        boolean noEffect = ok && task.kind() == BuildTask.Kind.USE && index >= 0 && !took(crew, task,
            States.classify(crew.board.target(index), crew.board.world().state(c), false))
            || ok && fill && !landed(task, a);
        if (ok && !noEffect) {
            if (task.tend()) crew.tended(task);
            switch (task.kind()) {
                case PLACE, SCAFFOLD -> stats.placed();
                case BREAK -> stats.broken();
                case USE -> stats.used++;
                case FILL -> stats.filled++;
            }
            if (task.kind() != BuildTask.Kind.BREAK && !fill) wayOut.placed(c);
            if (crew.board.verdict(c) == Verdict.OK) crew.deferrals.done(c);
            return new Outcome(true, true, false);
        }
        // a block that was to come out and is still there has not been done by anyone
        boolean takingOut = crew.openings.opens(c) || crew.breakOuts.holds(c);
        if (!noEffect && task.kind() != BuildTask.Kind.SCAFFOLD && !takingOut && !task.scoop()
            && (fill ? crew.board.done(c) : crew.board.verdict(c) == Verdict.OK)) {
            stats.already++; // a person or another body did it: done, not a failure
            crew.deferrals.done(c);
            return new Outcome(true, false, false);
        }
        String reason = noEffect ? "no_effect" : a.reason();
        stats.failure(reason);
        switch (reason) {
            // the board already shows what is there now; the next plan has the new truth
            case "occupied", "nothing_to_break", "cancelled", "busy", "missing_item" -> { }
            default -> crew.deferrals.avoid(c, body.pose().cell(), tick); // reach, sight, someone in the way
        }
        if (!reason.equals("cancelled") && !reason.equals("busy")) {
            crew.deferrals.failed(c, reason, tick);
            // a scaffold that cannot go in ends its plan: the cell it was for waits for a change nearby
            ScaffoldPlans.Plan plan = task.kind() == BuildTask.Kind.SCAFFOLD ? crew.scaffolding.failedAt(c) : null;
            if (plan != null) crew.deferrals.noStance(plan.target(), tick);
        }
        return new Outcome(false, false, reason.equals("missing_item"));
    }
}
