package com.vulpine.mcb.core.item;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What a sign says on both sides and whether wax keeps it so. As a wish, a null side may say anything; as what a sign
 * says now, a null side is blank.
 */
public record SignText(Side front, Side back, boolean waxed) {
    public static final SignText BLANK = new SignText(null, null, false);

    /** One side: four lines, a dye color, and whether it glows. */
    public record Side(List<String> lines, String color, boolean glow) {
        public static final int LINES = 4;
        private static final Side BLANK = new Side(List.of(), "black", false);

        public Side {
            if (lines.size() > LINES) throw new IllegalArgumentException("a sign has " + LINES + " lines, not " + lines.size());
            List<String> all = new ArrayList<>(lines);
            while (all.size() < LINES) all.add("");
            lines = List.copyOf(all);
        }
    }

    public Side side(boolean ofFront) {
        return ofFront ? front : back;
    }

    /** The same with one side replaced. */
    public SignText with(boolean ofFront, Side side) {
        return ofFront ? new SignText(side, back, waxed) : new SignText(front, side, waxed);
    }

    public SignText wax() {
        return new SignText(front, back, true);
    }

    /** A sign that says {@code now} says all this one asks for. */
    public boolean in(SignText now) {
        return has(true, now) && has(false, now) && (now.waxed || !waxed);
    }

    /** The same for one side. */
    public boolean has(boolean ofFront, SignText now) {
        Side wanted = side(ofFront);
        return wanted == null || wanted.equals(now.side(ofFront));
    }

    /** The side to stand at next to get a sign that says {@code now} there; wax goes on from the one that has words. */
    public boolean nextIsFront(SignText now) {
        return !has(true, now) || has(false, now) && (front != null || back == null);
    }

    /** The dyes, ink and wax it takes from {@code now} on. */
    public Map<String, Integer> cost(SignText now) {
        Map<String, Integer> out = dyes(true, now);
        dyes(false, now).forEach((item, n) -> out.merge(item, n, Integer::sum));
        if (waxed && !now.waxed) out.put("minecraft:honeycomb", 1);
        return out;
    }

    /** What one visit to a side takes: its dye and ink, and the wax when the other side is right already. */
    public Map<String, Integer> cost(boolean ofFront, SignText now) {
        Map<String, Integer> out = dyes(ofFront, now);
        if (waxed && !now.waxed && has(!ofFront, now)) out.put("minecraft:honeycomb", 1);
        return out;
    }

    private Map<String, Integer> dyes(boolean ofFront, SignText now) {
        Map<String, Integer> out = new TreeMap<>();
        Side wanted = side(ofFront), is = now.side(ofFront) == null ? Side.BLANK : now.side(ofFront);
        if (wanted == null) return out;
        if (!wanted.color.equals(is.color)) out.put("minecraft:" + wanted.color + "_dye", 1);
        if (wanted.glow != is.glow) out.put(wanted.glow ? "minecraft:glow_ink_sac" : "minecraft:ink_sac", 1);
        return out;
    }
}
