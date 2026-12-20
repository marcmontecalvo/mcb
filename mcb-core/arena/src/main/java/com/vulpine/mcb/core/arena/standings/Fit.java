package com.vulpine.mcb.core.arena.standings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The one fit of sections into a sidebar's lines, for the match board, the series board and the lobby's. */
public final class Fit {
    private Fit() {}

    /** A sidebar holds fifteen lines. */
    public static final int BOARD_LINES = 15;

    /**
     * The sections into {@code max} lines: every head stays; members share what is left (round robin, in their order),
     * and a section that cannot show them all ends with "+n more".
     */
    public static List<Line> fit(List<Section> sections, int max) {
        int heads = 0, total = 0;
        for (var s : sections) { if (s.head() != null) heads++; total += s.members().size(); }
        var out = new ArrayList<Line>();
        int[] quota = new int[sections.size()];
        if (heads + total <= max) {
            for (int i = 0; i < quota.length; i++) quota[i] = sections.get(i).members().size();
        } else {
            int folded = 0;
            for (int pass = 0; pass <= sections.size(); pass++) {
                deal(sections, quota, Math.max(0, max - heads - folded));
                int now = 0;
                for (int i = 0; i < quota.length; i++) if (quota[i] < sections.get(i).members().size()) now++;
                if (now == folded) break;
                folded = now;
            }
        }
        for (int i = 0; i < sections.size(); i++) {
            var s = sections.get(i);
            if (s.head() != null) out.add(s.head());
            out.addAll(s.members().subList(0, quota[i]));
            int rest = s.members().size() - quota[i];
            if (rest > 0) out.add(new Line("  +" + rest + " more", "", "gray", false, false));
        }
        return out.size() > max ? out.subList(0, max) : out;
    }

    private static void deal(List<Section> sections, int[] quota, int free) {
        Arrays.fill(quota, 0);
        boolean any = true;
        while (free > 0 && any) {
            any = false;
            for (int i = 0; i < quota.length && free > 0; i++) {
                if (quota[i] < sections.get(i).members().size()) { quota[i]++; free--; any = true; }
            }
        }
    }
}
