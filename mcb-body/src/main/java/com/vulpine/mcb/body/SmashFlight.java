package com.vulpine.mcb.body;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What one smash launch did, for the fight's {@code smash_log} (pure, checked by SmashFlightTest): the one place that
 * tells a launch that did not rise from a blow that came too soon, or a mob that got its hits in first.
 */
final class SmashFlight {
    private final int began;
    private final WindLift.Method method;
    private final double gap, from;
    private double health, top, hurt, endGap, endUp, fall, dealt;
    private int threw = -1, last;
    private boolean struck;

    /**
     * @param tick the fight tick it began on
     * @param gap how far the target stood on the flat
     * @param y the body's feet
     * @param health the body's health
     */
    SmashFlight(int tick, WindLift.Method method, double gap, double y, double health) {
        this.began = tick; this.last = tick; this.method = method; this.gap = gap; this.endGap = gap;
        this.from = y; this.top = y; this.health = health;
    }

    /** The charge went on this tick. */
    void threw(int tick) { threw = tick; }

    /** One tick of it: the body's feet, the flat distance to the target, the feet above the target's, and the body's health. */
    void seen(int tick, double y, double gap, double up, double health) {
        last = tick;
        endGap = gap;
        endUp = up;
        top = Math.max(top, y);
        hurt += FightLogic.dealt(this.health, health);
        this.health = health;
    }

    /** The blow landed after falling {@code fall} blocks and dealt this much. */
    void struck(double fall, double dealt) {
        struck = true;
        this.fall = fall;
        this.dealt = dealt;
    }

    /** The row of a smash given up before its launch: why, on which tick, and how far the target stood on the flat. */
    static Map<String, Object> refused(int tick, String why, double gap) {
        var out = new LinkedHashMap<String, Object>();
        out.put("tick", tick);
        out.put("gave_up", why);
        out.put("gap", tenth(gap));
        return out;
    }

    /** {@code threw} counts from the start and is left out when nothing was thrown, {@code fall} and {@code dealt} when nothing was struck. */
    Map<String, Object> row() {
        var out = new LinkedHashMap<String, Object>();
        out.put("tick", began);
        out.put("lift", method.key());
        out.put("gap", tenth(gap));
        if (threw >= 0) out.put("threw", threw - began);
        out.put("rise", tenth(top - from));
        if (struck) {
            out.put("fall", tenth(fall));
            out.put("dealt", tenth(dealt));
        }
        out.put("hurt", tenth(hurt));
        out.put("ticks", last - began);
        out.put("end_gap", tenth(endGap));
        out.put("end_up", tenth(endUp));
        return out;
    }

    private static double tenth(double v) { return Math.round(v * 10) / 10.0; }
}
