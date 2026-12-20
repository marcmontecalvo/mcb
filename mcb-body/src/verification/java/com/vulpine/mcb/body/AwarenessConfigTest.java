package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

/** Configuration admission runs without starting a Minecraft server. */
public final class AwarenessConfigTest {
    private static void reject(JsonObject value) {
        try {
            AwarenessConfig.parse(value);
            throw new AssertionError("Invalid awareness admitted: " + value);
        } catch (IllegalArgumentException | IllegalStateException expected) { }
    }

    public static void main(String[] args) {
        // One awareness: the radii bound the route reader and the entity sensor; the body reads the live world.
        var standard = AwarenessConfig.standard();
        if (standard.horizontalRadius() != 64 || standard.verticalRadius() != 48 || standard.entityRadius() != 64
                || standard.entityVerticalRadius() != 64 || !standard.entityVisibility().equals("visible"))
            throw new AssertionError("standard awareness: 64/48 route reader, 64/64 visible entities");
        var gson = new Gson();
        var json = gson.toJsonTree(standard.payload()).getAsJsonObject();
        if (json.get("schema_version").getAsInt() != 2) throw new AssertionError("awareness schema 2");
        for (String gone : new String[] {"preset", "update_interval_ticks", "extra_scan_cells_per_update",
                "extra_scan_budget_ms"})
            if (json.has(gone)) throw new AssertionError("the payload carries no " + gone);
        if (!AwarenessConfig.parse(json).equals(standard)) throw new AssertionError("round trip");

        var changed = json.deepCopy(); changed.addProperty("extra", 1); reject(changed);
        changed = json.deepCopy(); changed.addProperty("preset", "sections"); reject(changed);
        changed = json.deepCopy(); changed.remove("entity_visibility"); reject(changed);
        changed = json.deepCopy(); changed.addProperty("schema_version", 1); reject(changed);
        for (String key : new String[] {"schema_version", "horizontal_radius_blocks", "vertical_radius_blocks",
                "entity_radius_blocks", "entity_vertical_radius_blocks"}) {
            changed = json.deepCopy(); changed.addProperty(key, 0); reject(changed);
            changed = json.deepCopy(); changed.addProperty(key, 1.5); reject(changed);
            changed = json.deepCopy(); changed.addProperty(key, "5"); reject(changed);
            changed = json.deepCopy(); changed.addProperty(key, true); reject(changed);
            if (!key.equals("schema_version")) {
                changed = json.deepCopy(); changed.addProperty(key, 65); reject(changed);
                changed = json.deepCopy(); changed.addProperty(key, 1); AwarenessConfig.parse(changed);
            }
        }
        // -1 reads the full dimension height, for the route reader only.
        changed = json.deepCopy(); changed.addProperty("vertical_radius_blocks", -1);
        if (AwarenessConfig.parse(changed).verticalRadius() != -1) throw new AssertionError("full height");
        changed = json.deepCopy(); changed.addProperty("entity_vertical_radius_blocks", -1); reject(changed);
        changed = json.deepCopy(); changed.addProperty("entity_visibility", "unoccluded");
        AwarenessConfig.parse(changed);
        changed.addProperty("entity_visibility", "bad"); reject(changed);

        // The route reader's box: inclusive radii around the body; -1 reads every height.
        if (!standard.reaches(64, 48, -64) || standard.reaches(65, 0, 0) || standard.reaches(0, 49, 0)
                || standard.reaches(0, 0, -65)) throw new AssertionError("route reader: inclusive 64/48 box");
        var fullHeight = new AwarenessConfig(4, -1, 8, 4, "visible");
        if (!fullHeight.reaches(4, 400, -4) || fullHeight.reaches(5, 0, 0))
            throw new AssertionError("full height: any y, the radius still bounds x and z");

        // Entity sight: an entity is seen when any sampled point of its box is: the centre, then just under the
        // top, as a player sees any part of it (live trial 20261123T203045Z: a porkchop sunk in a snow layer 3
        // blocks off went unseen for 4 s with the centre ray alone).
        double[] both = standard.sightHeights(77.0, 77.25);
        if (both.length != 2 || both[0] != 77.125 || !(both[1] > 77.125 && both[1] < 77.25))
            throw new AssertionError("sight: centre, then just under the top");
        double[] zombie = standard.sightHeights(64.0, 65.95);
        if (!(zombie[1] > 65.8 && zombie[1] < 65.95)) throw new AssertionError("a tall box's top: its head");
        // A mob in its death animation (health 0, 20 more ticks in the world) is out of view: reported, it was
        // fought again after every kill (matrix 20261123T211141Z). Its drops are item entities, still seen.
        if (standard.sensed(true, false)) throw new AssertionError("a dying mob is out of view");
        if (!standard.sensed(true, true) || !standard.sensed(false, true))
            throw new AssertionError("live mobs and items seen");
        System.out.println("Awareness configuration: the standard profile, its bounds and types verified");
    }
}
