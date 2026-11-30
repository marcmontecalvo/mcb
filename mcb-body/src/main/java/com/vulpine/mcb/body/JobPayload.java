package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Cell;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Reading job requests (JSON as plain Java maps): every malformed field is {@code bad_request: <field>}. */
final class JobPayload {
    private JobPayload() {}

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.:-]{1,80}");

    static IllegalArgumentException bad(String why) {
        return new IllegalArgumentException("bad_request: " + why);
    }

    static String id(Map<String, Object> map, String key) {
        if (!(map.get(key) instanceof String s) || !ID.matcher(s).matches()) throw bad(key);
        return s;
    }

    static String text(Map<String, Object> map, String key) {
        if (!(map.get(key) instanceof String s) || s.isEmpty() || s.length() > 512) throw bad(key);
        return s;
    }

    static List<String> ids(Map<String, Object> map, String key) {
        var raw = map.get(key);
        if (raw == null) return List.of();
        if (!(raw instanceof List<?> list) || list.size() > 64) throw bad(key);
        var out = new ArrayList<String>();
        for (var item : list) {
            if (!(item instanceof String s) || !ID.matcher(s).matches() || out.contains(s)) throw bad(key);
            out.add(s);
        }
        return out;
    }

    /** An {@code [x, y, z]} of whole numbers. */
    static Cell cell(Object raw, String field) {
        if (!(raw instanceof List<?> a) || a.size() != 3) throw bad(field);
        int[] v = new int[3];
        for (int i = 0; i < 3; i++) {
            if (!(a.get(i) instanceof Number n)) throw bad(field);
            double d = n.doubleValue();
            if (d != Math.rint(d) || Math.abs(d) > 30_000_000) throw bad(field);
            v[i] = (int) d;
        }
        return new Cell(v[0], v[1], v[2]);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(Object raw, String field) {
        if (!(raw instanceof Map<?, ?> m)) throw bad(field);
        return (Map<String, Object>) m;
    }

    static List<?> list(Object raw, String field, int max) {
        if (!(raw instanceof List<?> l) || l.size() > max) throw bad(field);
        return l;
    }

    static List<Object> cellList(Cell c) {
        return List.of(c.x(), c.y(), c.z());
    }
}
