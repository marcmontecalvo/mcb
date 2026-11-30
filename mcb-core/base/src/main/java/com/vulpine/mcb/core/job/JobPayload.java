package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Reading job requests (JSON as plain Java): every malformed field is {@code bad_request: <field>}. */
public final class JobPayload {
    /** Cells, bodies and other ids listed in one request. */
    private static final int MAX_IDS = 64;
    private static final int MAX_TEXT = 512;
    /** The vanilla world border. */
    private static final int MAX_COORDINATE = 30_000_000;
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.:-]{1,80}");

    private JobPayload() {}

    public static IllegalArgumentException bad(String why) {
        return new IllegalArgumentException("bad_request: " + why);
    }

    /** A name: letters, digits and {@code _.:-}, up to 80 of them. */
    public static String id(Map<String, Object> map, String key) {
        if (!(map.get(key) instanceof String s) || !ID.matcher(s).matches()) throw bad(key);
        return s;
    }

    /** Any text that is not empty. */
    public static String text(Map<String, Object> map, String key) {
        if (!(map.get(key) instanceof String s) || s.isEmpty() || s.length() > MAX_TEXT) throw bad(key);
        return s;
    }

    /** Distinct names; none when the key is absent. */
    public static List<String> ids(Map<String, Object> map, String key) {
        Object raw = map.get(key);
        if (raw == null) return List.of();
        if (!(raw instanceof List<?> list) || list.size() > MAX_IDS) throw bad(key);
        List<String> out = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String s) || !ID.matcher(s).matches() || out.contains(s)) throw bad(key);
            out.add(s);
        }
        return out;
    }

    /** An {@code [x, y, z]} of whole numbers. */
    public static Cell cell(Object raw, String field) {
        if (!(raw instanceof List<?> a) || a.size() != 3) throw bad(field);
        int[] v = new int[3];
        for (int i = 0; i < 3; i++) v[i] = whole(a.get(i), field, -MAX_COORDINATE, MAX_COORDINATE);
        return new Cell(v[0], v[1], v[2]);
    }

    /** A number from {@code low} to {@code high}. */
    public static double number(Object raw, String field, double low, double high) {
        if (!(raw instanceof Number n)) throw bad(field);
        double d = n.doubleValue();
        if (!(d >= low && d <= high)) throw bad(field);
        return d;
    }

    /** A whole number from {@code low} to {@code high}. */
    public static int whole(Object raw, String field, int low, int high) {
        double d = number(raw, field, low, high);
        if (d != Math.rint(d)) throw bad(field);
        return (int) d;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> object(Object raw, String field) {
        if (!(raw instanceof Map<?, ?> m)) throw bad(field);
        return (Map<String, Object>) m;
    }

    public static List<?> list(Object raw, String field, int max) {
        if (!(raw instanceof List<?> l) || l.size() > max) throw bad(field);
        return l;
    }

    public static List<Object> cellList(Cell c) {
        return List.of(c.x(), c.y(), c.z());
    }
}
