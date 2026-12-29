package com.vulpine.mcb.core.arena;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * One wave of a match as it is written in a preset or a request: which mobs and how many, how long after the last wave, and
 * how many may be alive at once (null for the arena's own limit). The lobby and the match read waves through this one check.
 */
public record WaveSpec(Map<String, Integer> mobs, int delayTicks, Integer mobCap) {
    public static final int MAX_WAVES = 50, MAX_PER_TYPE = 64, MAX_PER_WAVE = 256, MAX_DELAY = 72_000;
    /** The most wave mobs a wave's {@code mob_cap} lets be alive at once (a horde past the arena's own capacity). */
    public static final int MAX_MOB_CAP = 128;
    /** Mobs that never enter an arena: the dragon ignores its walls. */
    public static final Set<String> FORBIDDEN = Set.of("minecraft:ender_dragon");
    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Set<String> FIELDS = Set.of("mobs", "delay_ticks", "mob_cap");

    public WaveSpec {
        mobs = Collections.unmodifiableMap(new LinkedHashMap<>(mobs));
    }

    /** What is wrong with a wave, in words for whoever wrote it. */
    public static final class Bad extends RuntimeException {
        /** True when the wave names a mob that is never allowed. */
        public final boolean forbidden;

        Bad(String message, boolean forbidden) {
            super(message);
            this.forbidden = forbidden;
        }
    }

    /** The waves of a match, at least one. */
    public static List<WaveSpec> parseAll(JsonArray waves) {
        if (waves.isEmpty()) throw bad("a match needs at least one wave");
        if (waves.size() > MAX_WAVES) throw bad("at most " + MAX_WAVES + " waves");
        var out = new ArrayList<WaveSpec>();
        for (int i = 0; i < waves.size(); i++) out.add(parse(waves.get(i), "waves[" + i + "]"));
        return List.copyOf(out);
    }

    /** One wave; {@code where} names it in a refusal ("waves[2]"). */
    public static WaveSpec parse(JsonElement element, String where) {
        if (!element.isJsonObject()) throw bad(where + " must be an object");
        var wave = element.getAsJsonObject();
        for (var key : new TreeSet<>(wave.keySet()))
            if (!FIELDS.contains(key)) throw bad(where + " has unknown field " + key);
        if (!(wave.get("mobs") instanceof JsonObject named) || named.isEmpty())
            throw bad(where + ".mobs must name mob types and counts");
        var mobs = new LinkedHashMap<String, Integer>();
        int total = 0;
        for (var mob : named.entrySet()) {
            var id = mob.getKey();
            if (!ID.matcher(id).matches()) throw bad(where + ".mobs " + id + " is not a namespaced id");
            if (FORBIDDEN.contains(id)) throw new Bad(id + " is not allowed", true);
            int count = whole(mob.getValue(), where + ".mobs." + id, 1, MAX_PER_TYPE);
            total += count;
            mobs.put(id, count);
        }
        if (total > MAX_PER_WAVE) throw bad(where + " holds more than " + MAX_PER_WAVE + " mobs");
        int delay = wave.has("delay_ticks") ? whole(wave.get("delay_ticks"), where + ".delay_ticks", 0, MAX_DELAY) : 0;
        Integer cap = null;
        if (wave.has("mob_cap")) cap = whole(wave.get("mob_cap"), where + ".mob_cap", 1, MAX_MOB_CAP);
        return new WaveSpec(mobs, delay, cap);
    }

    /** The wave as {@link #parse} reads it. */
    public JsonObject json() {
        var out = new JsonObject();
        var named = new JsonObject();
        mobs.forEach(named::addProperty);
        out.add("mobs", named);
        out.addProperty("delay_ticks", delayTicks);
        if (mobCap != null) out.addProperty("mob_cap", mobCap);
        return out;
    }

    private static int whole(JsonElement value, String where, int least, int most) {
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            double number = value.getAsDouble();
            if (number == Math.rint(number) && number >= least && number <= most) return (int) number;
        }
        throw bad(where + " must be " + least + ".." + most);
    }

    private static Bad bad(String message) { return new Bad(message, false); }
}
