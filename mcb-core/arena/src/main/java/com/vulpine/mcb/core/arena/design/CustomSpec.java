package com.vulpine.mcb.core.arena.design;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/**
 * What the custom arena form asks for, checked: {@link CustomArena} lays it out. The form's choices, limits and defaults
 * ({@link #options}) live here too, so what the form offers is what this accepts.
 *
 * @param description null when the form left it blank
 */
record CustomSpec(String name, String description, int width, int depth, int height, String floor, String wall,
                  String cover, int perTeam, int mobs, long seed) {
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,31}");
    private static final String NAMESPACE = "minecraft:";
    static final List<String> BLOCKS = List.of("stone_bricks", "polished_andesite", "smooth_stone", "deepslate_bricks",
            "polished_blackstone_bricks", "quartz_bricks", "cut_sandstone", "nether_bricks", "oak_planks", "spruce_planks",
            "terracotta");
    static final List<String> COVERS = List.of("open", "pillars", "walls", "mixed");
    static final Set<String> FIELDS = Set.of("name", "description", "width", "depth", "height", "floor", "wall", "cover",
            "per_team", "mobs", "seed");

    private record Range(int low, int high, int usual) {}

    private static final Map<String, Range> LIMITS = limits();

    private static Map<String, Range> limits() {
        Map<String, Range> out = new LinkedHashMap<>();
        out.put("width", new Range(20, 60, 36));
        out.put("depth", new Range(16, 40, 24));
        out.put("height", new Range(11, 24, 12));
        out.put("per_team", new Range(1, PlanLimits.MAX_PER_TEAM, 8));
        out.put("mobs", new Range(0, 60, 6));
        return out;
    }

    /** The form's palettes, cover styles, limits and defaults. */
    static JsonObject options() {
        JsonObject limits = new JsonObject();
        LIMITS.forEach((key, range) -> {
            JsonArray pair = new JsonArray();
            pair.add(range.low());
            pair.add(range.high());
            limits.add(key, pair);
        });
        JsonObject defaults = new JsonObject();
        defaults.addProperty("name", "");
        defaults.addProperty("description", "");
        for (String key : List.of("width", "depth", "height")) defaults.addProperty(key, LIMITS.get(key).usual());
        defaults.addProperty("floor", "stone_bricks");
        defaults.addProperty("wall", "deepslate_bricks");
        defaults.addProperty("cover", "mixed");
        for (String key : List.of("per_team", "mobs")) defaults.addProperty(key, LIMITS.get(key).usual());

        JsonObject out = new JsonObject();
        out.add("floors", array(BLOCKS));
        out.add("walls", array(BLOCKS));
        out.add("covers", array(COVERS));
        out.add("limits", limits);
        out.add("defaults", defaults);
        return out;
    }

    private static JsonArray array(List<String> values) {
        JsonArray out = new JsonArray();
        values.forEach(out::add);
        return out;
    }

    /** The form as sent; a value it cannot take is an {@link IllegalArgumentException} that says why. */
    static CustomSpec of(JsonObject form) {
        String name = text(form.get("name"));
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException(
                    "name must be lowercase letters, digits and underscores, starting with a letter (32 max)");
        }
        if (reserved().contains(name)) throw new IllegalArgumentException("'" + name + "' is a built-in arena name");
        int width = whole(form, "width"), depth = whole(form, "depth"), height = whole(form, "height");
        int perTeam = whole(form, "per_team"), mobs = whole(form, "mobs");
        String floor = block(form, "floor", "stone_bricks"), wall = block(form, "wall", "deepslate_bricks");
        String cover = form.has("cover") ? text(form.get("cover")) : "mixed";
        if (cover == null || !COVERS.contains(cover)) {
            throw new IllegalArgumentException("cover must be one of: " + String.join(", ", COVERS));
        }
        String description = text(form.get("description"));
        return new CustomSpec(name, description == null || description.isEmpty() ? null : description,
                width, depth, height, floor, wall, cover, perTeam, mobs, seed(form.get("seed"), name));
    }

    /** Names a custom arena may not take: the designs, the lobby, and {@code waves}, the presets' folder. */
    private static List<String> reserved() {
        List<String> out = new ArrayList<>(Designs.NAMES);
        out.add(PlanLimits.LOBBY);
        out.add("waves");
        return out;
    }

    private static String text(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : null;
    }

    private static int whole(JsonObject form, String key) {
        Range range = LIMITS.get(key);
        if (!form.has(key)) return range.usual();
        double value = number(form.get(key), key);
        if (value < range.low() || value > range.high()) {
            throw new IllegalArgumentException(key + " must be " + range.low() + ".." + range.high());
        }
        return (int) value;
    }

    private static double number(JsonElement value, String key) {
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            double number = value.getAsDouble();
            if (number == Math.rint(number)) return number;
        }
        throw new IllegalArgumentException(key + " must be a whole number");
    }

    /** The seed the form gave, else one made from the name: the same form always makes the same arena. */
    private static long seed(JsonElement value, String name) {
        if (value == null || value.isJsonNull()) {
            CRC32 crc = new CRC32();
            crc.update(name.getBytes(StandardCharsets.UTF_8));
            return crc.getValue();
        }
        number(value, "seed");
        return value.getAsLong();
    }

    private static String block(JsonObject form, String key, String usual) {
        String value = form.has(key) ? text(form.get(key)) : usual;
        if (value != null && value.startsWith(NAMESPACE)) value = value.substring(NAMESPACE.length());
        if (value == null || !BLOCKS.contains(value)) {
            throw new IllegalArgumentException(key + " must be one of: " + String.join(", ", BLOCKS));
        }
        return NAMESPACE + value;
    }
}
