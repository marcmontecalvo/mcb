package com.vulpine.mcb.core.world;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * A blockstate {@code name[prop=value,...]}. The canonical text is namespaced (a bare name
 * gets {@code minecraft:}) with properties sorted by name, so two states compare equal as
 * strings exactly when they are the same state: the form {@link WorldView} returns and
 * templates are compared in.
 */
public record BlockState(String name, Map<String, String> properties) {
    public static final String AIR = "minecraft:air";

    private static final Pattern NAME = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Pattern TOKEN = Pattern.compile("[a-z0-9_]+");
    /** States by their canonical text, as many as the game has: a plan asks about the same few hundred millions of times. */
    private static final Map<String, BlockState> PARSED = new ConcurrentHashMap<>();

    public BlockState {
        Objects.requireNonNull(name, "name");
        if (name.indexOf(':') < 0) name = "minecraft:" + name;
        if (!NAME.matcher(name).matches()) throw new IllegalArgumentException("bad block name: " + name);
        SortedMap<String, String> sorted = new TreeMap<>();
        for (var e : properties.entrySet()) {
            if (!TOKEN.matcher(e.getKey()).matches() || !TOKEN.matcher(e.getValue()).matches()) {
                throw new IllegalArgumentException("bad property " + e.getKey() + "=" + e.getValue() + " on " + name);
            }
            sorted.put(e.getKey(), e.getValue());
        }
        properties = Collections.unmodifiableSortedMap(sorted);
    }

    public static BlockState parse(String text) {
        BlockState known = PARSED.get(text);
        if (known != null) return known;
        BlockState parsed = read(text);
        if (parsed.toString().equals(text)) PARSED.put(text, parsed);
        return parsed;
    }

    private static BlockState read(String text) {
        String s = text.strip();
        int open = s.indexOf('[');
        if (open < 0) {
            if (s.indexOf(']') >= 0) throw bad(text);
            return new BlockState(s, Map.of());
        }
        if (!s.endsWith("]") || s.indexOf('[', open + 1) >= 0) throw bad(text);
        String body = s.substring(open + 1, s.length() - 1).strip();
        Map<String, String> props = new TreeMap<>();
        if (!body.isEmpty()) {
            for (String part : body.split(",", -1)) {
                int eq = part.indexOf('=');
                if (eq < 0) throw bad(text);
                String key = part.substring(0, eq).strip();
                String value = part.substring(eq + 1).strip();
                if (props.put(key, value) != null) throw new IllegalArgumentException("duplicate property " + key + ": " + text);
            }
        }
        try {
            return new BlockState(s.substring(0, open).strip(), props);
        } catch (IllegalArgumentException e) {
            throw bad(text);
        }
    }

    public static String canonical(String text) {
        return PARSED.containsKey(text) ? text : parse(text).toString();
    }

    public static String name(String text) {
        return parse(text).name();
    }

    /** The property's value, or null when the state has no such property. */
    public static String property(String text, String key) {
        return parse(text).property(key);
    }

    /** True for every kind of air; false for null (an unloaded cell is not known to be air). */
    public static boolean isAir(String text) {
        if (text == null) return false;
        String n = name(text);
        return n.equals(AIR) || n.equals("minecraft:cave_air") || n.equals("minecraft:void_air");
    }

    public String property(String key) {
        return properties.get(key);
    }

    public BlockState with(String key, String value) {
        Map<String, String> next = new TreeMap<>(properties);
        next.put(key, value);
        return new BlockState(name, next);
    }

    @Override
    public String toString() {
        if (properties.isEmpty()) return name;
        StringBuilder b = new StringBuilder(name).append('[');
        properties.forEach((k, v) -> b.append(k).append('=').append(v).append(','));
        b.setCharAt(b.length() - 1, ']');
        return b.toString();
    }

    private static IllegalArgumentException bad(String text) {
        return new IllegalArgumentException("bad blockstate: \"" + text + "\"");
    }
}
