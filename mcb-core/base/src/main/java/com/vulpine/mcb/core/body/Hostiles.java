package com.vulpine.mcb.core.body;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/** The one list of mobs that attack a player on sight: what a body flees, guards against and fights. */
public final class Hostiles {
    /** Full entity type ids. */
    public static final Set<String> HOSTILE = Arrays.stream((
            "zombie husk drowned zombie_villager frostbite skeleton stray bogged creeper spider "
            + "cave_spider witch slime magma_cube phantom pillager vindicator evoker "
            + "ravager vex silverfish endermite blaze ghast hoglin zoglin piglin_brute "
            + "wither_skeleton guardian elder_guardian breeze warden").split(" "))
            .map(name -> "minecraft:" + name).collect(Collectors.toUnmodifiableSet());

    /** Mobs that leave a player be until they are wronged: fought only while they are after a player, or by order. */
    public static final Set<String> WHEN_ANGRY = Set.of("minecraft:enderman", "minecraft:piglin", "minecraft:zombified_piglin");

    private Hostiles() {
    }

    public static boolean isHostile(Object type) {
        return HOSTILE.contains(type);
    }
}
