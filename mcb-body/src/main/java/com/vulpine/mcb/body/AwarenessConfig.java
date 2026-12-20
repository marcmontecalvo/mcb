package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import java.util.Map;
import java.util.Set;

/**
 * The body's one awareness (schema 2; Python counterpart {@code mclab.awareness.Awareness}). The body plans and
 * acts on the live world: the radii bound only the route reader ({@code horizontalRadius}, {@code verticalRadius},
 * -1 for the full dimension height) and the entity sensor. Nothing is scanned into the observation.
 */
public record AwarenessConfig(int horizontalRadius, int verticalRadius, int entityRadius,
                              int entityVerticalRadius, String entityVisibility) {
    public static final int SCHEMA_VERSION = 2;

    public AwarenessConfig {
        if (horizontalRadius < 1 || horizontalRadius > 64
                || verticalRadius < -1 || verticalRadius == 0 || verticalRadius > 64
                || entityRadius < 1 || entityRadius > 64
                || entityVerticalRadius < 1 || entityVerticalRadius > 64
                || !Set.of("visible", "unoccluded").contains(entityVisibility))
            throw new IllegalArgumentException("invalid_awareness_config");
    }

    public static AwarenessConfig standard() {
        return new AwarenessConfig(64, 48, 64, 64, "visible");
    }

    /** Whether the route reader reads a cell this far (in blocks) from the body's block: an inclusive box. */
    public boolean reaches(long dx, long dy, long dz) {
        return Math.abs(dx) <= horizontalRadius && Math.abs(dz) <= horizontalRadius
                && (verticalRadius == -1 || Math.abs(dy) <= verticalRadius);
    }

    /** How far under an entity box's top the second sight ray aims (inside the box, never past it). */
    static final double SIGHT_TOP_INSET = 0.02;

    /**
     * The heights (at the box's horizontal centre) a "visible" entity is looked for: seen when any ray is clear.
     * The centre, then just under the top, as a player sees any part of it: a drop sunk in a snow layer or grass
     * has its centre at the cover's surface.
     */
    public double[] sightHeights(double minY, double maxY) {
        double centre = (minY + maxY) / 2;
        return new double[] {centre, Math.max(centre, maxY - SIGHT_TOP_INSET)};
    }

    /**
     * Whether the entity sensor reports an entity. A living one at health 0 stays in the world for its 20-tick
     * death animation; it is left out of view, since reported it was fought again as a target the body could
     * not find (matrix 20261123T211141Z: two extra fight requests after every kill). Its drops are item
     * entities of their own, still seen for looting.
     */
    public boolean sensed(boolean living, boolean alive) {
        return !living || alive;
    }

    public Map<String,Object> payload() {
        return Map.of("schema_version", SCHEMA_VERSION,
                "horizontal_radius_blocks", horizontalRadius,
                "vertical_radius_blocks", verticalRadius,
                "entity_radius_blocks", entityRadius,
                "entity_vertical_radius_blocks", entityVerticalRadius,
                "entity_visibility", entityVisibility);
    }

    private static int integer(JsonObject value, String key) {
        var item = value.getAsJsonPrimitive(key);
        if (!item.isNumber()) throw new IllegalArgumentException("invalid_awareness_" + key);
        try { return item.getAsBigDecimal().intValueExact(); }
        catch (ArithmeticException error) { throw new IllegalArgumentException("invalid_awareness_" + key); }
    }

    private static String string(JsonObject value, String key) {
        var item = value.getAsJsonPrimitive(key);
        if (!item.isString()) throw new IllegalArgumentException("invalid_awareness_" + key);
        return item.getAsString();
    }

    public static AwarenessConfig parse(JsonObject value) {
        if (!value.keySet().equals(standard().payload().keySet())
                || integer(value, "schema_version") != SCHEMA_VERSION)
            throw new IllegalArgumentException("awareness_schema");
        return new AwarenessConfig(integer(value, "horizontal_radius_blocks"),
                integer(value, "vertical_radius_blocks"), integer(value, "entity_radius_blocks"),
                integer(value, "entity_vertical_radius_blocks"), string(value, "entity_visibility"));
    }
}
