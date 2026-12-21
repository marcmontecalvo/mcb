package com.vulpine.mcb.core.combat;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * How high a wind charge thrown at the body's own feet lifts it, per way of launching, and how long the charge's item
 * cooldown lasts. The committed table ({@code knowledge/measured/wind_lift-26.3.json}) is written by
 * {@code scripts/combat-trial.py --measure wind-lift}; until a live run has replaced the estimates it says
 * {@link #measured()} is false.
 *
 * @param measured whether the numbers come from live throws
 * @param cooldownTicks ticks before the next charge can be thrown
 * @param peaks the greatest height the feet reach above where they left the ground, by launch
 */
public record WindLift(boolean measured, int cooldownTicks, Map<Method, Double> peaks) {
    /** How the body gets off the ground as it throws. */
    public enum Method {
        /** Throws standing still. */
        STAND,
        /** Throws at the top of a standing jump. */
        JUMP,
        /** Throws at the top of a sprinting jump. */
        SPRINT_JUMP;

        /** The key a table file names this launch by. */
        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** The launch the planner prices a smash with: the jump, which the body does on any ground. */
    public static final Method PLANNED = Method.JUMP;

    private static final String RESOURCE = "wind_lift.json";

    public WindLift {
        if (cooldownTicks < 0) throw new IllegalArgumentException("a cooldown is not negative: " + cooldownTicks);
        Map<Method, Double> copy = new EnumMap<>(Method.class);
        for (Method m : Method.values()) {
            Double peak = peaks.get(m);
            if (peak == null || !(peak > 0)) throw new IllegalArgumentException("the table needs a positive peak for " + m.key() + ": " + peak);
            copy.put(m, peak);
        }
        peaks = Map.copyOf(copy);
    }

    /** The greatest height the feet reach above the throw's start by {@code method}. */
    public double peak(Method method) {
        return peaks.get(method);
    }

    /** The height the planner counts on: {@link #PLANNED}'s. */
    public double planningPeak() {
        return peak(PLANNED);
    }

    /** The committed table. */
    public static WindLift vanilla() {
        try (InputStream in = WindLift.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("the wind-lift table is missing from the build: " + RESOURCE);
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("cannot read the wind-lift table", e);
        }
    }

    /** A table from its JSON text. */
    public static WindLift parse(String json) {
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) throw new IllegalArgumentException("a wind-lift table is a JSON object");
            root = parsed.getAsJsonObject();
        } catch (JsonParseException e) {
            throw new IllegalArgumentException("not a wind-lift table: " + e.getMessage(), e);
        }
        JsonObject peaks = root.has("peaks") && root.get("peaks").isJsonObject() ? root.getAsJsonObject("peaks") : new JsonObject();
        Map<Method, Double> read = new EnumMap<>(Method.class);
        for (Method m : Method.values()) if (peaks.has(m.key())) read.put(m, peaks.get(m.key()).getAsDouble());
        boolean measured = root.has("measured") && root.get("measured").getAsBoolean();
        int cooldown = root.has("cooldown_ticks") ? root.get("cooldown_ticks").getAsInt() : -1;
        return new WindLift(measured, cooldown, read);
    }
}
