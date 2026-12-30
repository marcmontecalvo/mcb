package com.vulpine.mcb.core.world;

import java.util.Collections;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * A living thing in the world: feet position and box size. bodyId is the bot id when it is one of
 * our bodies (else null); player is true for people; named for a name-tagged mob.
 *
 * @param traits what else the game says of it that decides whether it may be hunted or sheared:
 *     {@link #BABY}, {@link #TAMED}, {@link #SHEARABLE}, {@link #LEASHED}, {@link #ANGRY}, and a sheep's color as its dye
 * @param velocity how it moves, or null when the body does not know
 * @param armor what it wears; {@link Armor#NONE} when the body does not know
 * @param health health as a fraction of its maximum (0 to 1), or {@link #HEALTH_UNKNOWN} when the body does not read it
 */
public record Entity(String uuid, String type, double x, double y, double z, double width, double height,
                     String bodyId, boolean player, boolean named, Set<String> traits, Velocity velocity, Armor armor,
                     double health) {
    /** Health is not known. */
    public static final double HEALTH_UNKNOWN = -1.0;

    /** Where it is heading, in blocks a second. */
    public record Velocity(double x, double y, double z) {
    }

    /** Not grown: it drops nothing and gives nothing. */
    public static final String BABY = "baby";
    /** Somebody's pet. */
    public static final String TAMED = "tamed";
    /** Ready to be sheared now (a sheep with its wool on). */
    public static final String SHEARABLE = "shearable";
    /** On somebody's lead, or tied to a fence. */
    public static final String LEASHED = "leashed";
    /** After a player, one of the bodies or a person: anyone sees it come with its weapon raised. */
    public static final String ANGRY = "angry";
    /** An ender dragon sitting on its portal: arrows do nothing to it. */
    public static final String PERCHED = "perched";

    /**
     * The type of a cloud lying on the ground that hurts who stands in it (dragon's breath, a harming potion's); its width
     * is the cloud's across. Clouds that do no harm are not listed.
     */
    public static final String HARMFUL_CLOUD = "minecraft:area_effect_cloud";

    public Entity {
        SortedSet<String> sorted = new TreeSet<>(traits);
        traits = Collections.unmodifiableSortedSet(sorted);
        armor = armor == null ? Armor.NONE : armor;
    }

    /** With armor and no known health. */
    public Entity(String uuid, String type, double x, double y, double z, double width, double height,
                  String bodyId, boolean player, boolean named, Set<String> traits, Velocity velocity, Armor armor) {
        this(uuid, type, x, y, z, width, height, bodyId, player, named, traits, velocity, armor, HEALTH_UNKNOWN);
    }

    /** With a velocity and no known armor. */
    public Entity(String uuid, String type, double x, double y, double z, double width, double height,
                  String bodyId, boolean player, boolean named, Set<String> traits, Velocity velocity) {
        this(uuid, type, x, y, z, width, height, bodyId, player, named, traits, velocity, Armor.NONE);
    }

    /** With traits and no known velocity. */
    public Entity(String uuid, String type, double x, double y, double z, double width, double height,
                  String bodyId, boolean player, boolean named, Set<String> traits) {
        this(uuid, type, x, y, z, width, height, bodyId, player, named, traits, null);
    }

    /** A thing with no traits. */
    public Entity(String uuid, String type, double x, double y, double z, double width, double height,
                  String bodyId, boolean player, boolean named) {
        this(uuid, type, x, y, z, width, height, bodyId, player, named, Set.of());
    }

    public boolean has(String trait) {
        return traits.contains(trait);
    }

    /** The cell its feet are in. */
    public Cell cell() {
        return new Cell((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }
}
