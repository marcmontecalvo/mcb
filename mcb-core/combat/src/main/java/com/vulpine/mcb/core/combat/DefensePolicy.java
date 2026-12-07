package com.vulpine.mcb.core.combat;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * The adjustable defence settings (the {@code defense} of a bot's config, and the defense intent).
 *
 * @param floorHealth three hearts by default: at or below, escape and never fight
 * @param threatRadius how near a hostile counts as a threat
 * @param allyRadius how far an ally may be and still be defended
 * @param baseRadius how far from the base the bot still defends
 */
public record DefensePolicy(double floorHealth, double threatRadius, double allyRadius, double baseRadius) {
    /** Inclusive (low, high) of each setting, by name. */
    public static final Map<String, double[]> BOUNDS = Map.of(
            "floor_health", new double[] {1, 19},
            "threat_radius", new double[] {2, 32},
            "ally_radius", new double[] {0, 64},
            "base_radius", new double[] {0, 256});

    public static final DefensePolicy DEFAULT = new DefensePolicy(6, 12, 32, 64);

    public DefensePolicy {
        check("floor_health", floorHealth);
        check("threat_radius", threatRadius);
        check("ally_radius", allyRadius);
        check("base_radius", baseRadius);
    }

    private static void check(String name, double value) {
        double[] range = BOUNDS.get(name);
        if (!(value >= range[0] && value <= range[1])) {
            throw new IllegalArgumentException("defense " + name + " must be a number from " + fmt(range[0]) + " to " + fmt(range[1]));
        }
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : Double.toString(v);
    }

    /** The settings of a config map; null or empty is the default. Unknown names and bad values are refused. */
    public static DefensePolicy parse(Map<String, Object> raw) {
        return DEFAULT.with(raw);
    }

    /** These settings with {@code changes} replacing some of them. */
    public DefensePolicy with(Map<String, Object> changes) {
        if (changes == null || changes.isEmpty()) return this;
        TreeSet<String> unknown = new TreeSet<>(changes.keySet());
        unknown.removeAll(BOUNDS.keySet());
        if (!unknown.isEmpty()) throw new IllegalArgumentException("unknown defense settings: " + String.join(", ", unknown));
        return new DefensePolicy(
                number("floor_health", changes, floorHealth), number("threat_radius", changes, threatRadius),
                number("ally_radius", changes, allyRadius), number("base_radius", changes, baseRadius));
    }

    private static double number(String name, Map<String, Object> changes, double current) {
        if (!changes.containsKey(name)) return current;
        Object v = changes.get(name);
        if (!(v instanceof Number n) || v instanceof Boolean) {
            double[] range = BOUNDS.get(name);
            throw new IllegalArgumentException("defense " + name + " must be a number from " + fmt(range[0]) + " to " + fmt(range[1]));
        }
        return n.doubleValue();
    }

    /** The four settings by name, as the config and the wire carry them. */
    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("floor_health", floorHealth);
        out.put("threat_radius", threatRadius);
        out.put("ally_radius", allyRadius);
        out.put("base_radius", baseRadius);
        return out;
    }

    /** Whether it differs from {@code other}. */
    public boolean changed(DefensePolicy other) {
        return !equals(other);
    }
}
