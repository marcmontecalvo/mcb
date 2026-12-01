package com.vulpine.mcb.body;

import com.vulpine.mcb.body.CompanionStop.Companion;
import java.util.List;

/** Whom a player's /mcb stop means: one companion by name, all of them when asked for all, the only one when bare. */
public final class CompanionStopTest {
    private static final Companion FERN = new Companion("id-1", "Fern"), MOSS = new Companion("id-2", "Moss");

    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static void expect(List<Companion> here, String wanted, List<Companion> stopped, boolean asked, String reply) {
        var stop = CompanionStop.of(here, wanted);
        check(stop.stopped().equals(stopped) && stop.asked() == asked && stop.reply().equals(reply), wanted + " of " + here + ": " + stop);
    }

    public static void main(String[] args) {
        var both = List.of(FERN, MOSS);
        expect(both, "Moss", List.of(MOSS), false, "Stopped Moss.");
        expect(both, "moss", List.of(MOSS), false, "Stopped Moss.");
        expect(both, "all", both, false, "Stopped Fern, Moss.");
        expect(both, null, List.of(), true, "Which companion? /mcb stop <Fern|Moss> or /mcb stop all.");
        expect(List.of(FERN), null, List.of(FERN), false, "Stopped Fern.");
        // a companion without a body here may still have queued work: the companion service answers
        expect(both, "Reed", List.of(), false, "Sent.");
        expect(List.of(), null, List.of(), false, "Sent.");
        expect(List.of(), "all", List.of(), false, "Sent.");
        check(CompanionStop.of(both, "all").names().equals(List.of("Fern", "Moss")), "names");
        System.out.println("CompanionStopTest ok");
    }
}
