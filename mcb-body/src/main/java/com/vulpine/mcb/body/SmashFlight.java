package com.vulpine.mcb.body;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
    /** Blocks above a blow past which the body was thrown up by it, not carried on by its own motion. */
    private static final double THROWN = 1;
    /** The rises off the blows after the first, each with the blow it ended in. */
    private final List<Map<String, Object>> bounces = new ArrayList<>();
    /** Ticks the launch waited for the throw, by what held it. */
    private final Map<String, Integer> waited = new LinkedHashMap<>();
    /** The feet at the last blow, the highest since, and now. */
    private double blowY, blowTop, y;

    /**
     * @param tick the fight tick it began on
     * @param gap how far the target stood on the flat
     * @param y the body's feet
     * @param health the body's health
     */
    SmashFlight(int tick, WindLift.Method method, double gap, double y, double health) {
        this.began = tick; this.last = tick; this.method = method; this.gap = gap; this.endGap = gap;
        this.from = y; this.top = y; this.y = y; this.health = health;
    }

    /** One tick the charge did not go, and why ({@link WindLogic.Launch#held}; null: it went). */
    void held(String why) { if (why != null) waited.merge(why, 1, Integer::sum); }

    /** The charge went on this tick. */
    void threw(int tick) { threw = tick; }

    /** One tick of it: the body's feet, the flat distance to the target, the feet above the target's, and the body's health. */
    void seen(int tick, double y, double gap, double up, double health) {
        last = tick;
        endGap = gap;
        endUp = up;
        this.y = y;
        if (struck) blowTop = Math.max(blowTop, y); else top = Math.max(top, y);
        hurt += FightLogic.dealt(this.health, health);
        this.health = health;
    }

    /** A blow landed after falling {@code fall} blocks and dealt this much; one after the first ends a bounce off the last (Wind Burst). */
    void struck(double fall, double dealt) {
        if (struck) {
            var bounce = bounce();
            bounce.put("fall", tenth(fall));
            bounce.put("dealt", tenth(dealt));
            bounces.add(bounce);
        } else {
            struck = true;
            this.fall = fall;
            this.dealt = dealt;
        }
        blowY = y;
        blowTop = y;
    }

    private Map<String, Object> bounce() {
        var out = new LinkedHashMap<String, Object>();
        out.put("rise", tenth(blowTop - blowY));
        return out;
    }

    /** The row of a smash given up before its launch: why, on which tick, and how far the target stood on the flat. */
    static Map<String, Object> refused(int tick, String why, double gap) {
        var out = new LinkedHashMap<String, Object>();
        out.put("tick", tick);
        out.put("gave_up", why);
        out.put("gap", tenth(gap));
        return out;
    }

    /**
     * {@code threw} counts from the start and is left out when nothing was thrown, {@code waited} are the ticks before it, {@code fall} and {@code dealt} when
     * nothing was struck; {@code bounces} are the rises a Wind Burst mace gave, each with its blow unless it struck nothing.
     */
    Map<String, Object> row() {
        var out = new LinkedHashMap<String, Object>();
        out.put("tick", began);
        out.put("lift", method.key());
        out.put("gap", tenth(gap));
        if (threw >= 0) out.put("threw", threw - began);
        if (!waited.isEmpty()) out.put("waited", new LinkedHashMap<>(waited));
        out.put("rise", tenth(top - from));
        if (struck) {
            out.put("fall", tenth(fall));
            out.put("dealt", tenth(dealt));
        }
        var rises = new ArrayList<>(bounces);
        if (struck && blowTop - blowY > THROWN) rises.add(bounce());
        if (!rises.isEmpty()) out.put("bounces", rises);
        out.put("hurt", tenth(hurt));
        out.put("ticks", last - began);
        out.put("end_gap", tenth(endGap));
        out.put("end_up", tenth(endUp));
        return out;
    }

    private static double tenth(double v) { return Math.round(v * 10) / 10.0; }
}
