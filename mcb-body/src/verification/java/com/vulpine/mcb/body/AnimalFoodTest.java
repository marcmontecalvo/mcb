package com.vulpine.mcb.body;

import com.google.gson.JsonParser;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.world.Cell;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

import java.io.InputStreamReader;
import java.util.List;

/** What mcb-core knows of animals by heart (their food, their eggs) against the game's own tags and items. */
public final class AnimalFoodTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var here = new Cell(0, 0, 0);
        for (String kind : List.of("cow", "sheep", "goat", "pig", "chicken", "rabbit", "bee")) {
            var feed = new Animal("minecraft:" + kind, here, null).feed();
            check(!feed.isEmpty(), kind + " eats nothing");
            var tag = AnimalFoodTest.class.getResourceAsStream("/data/minecraft/tags/item/" + kind + "_food.json");
            check(tag != null, "no food tag for " + kind);
            var values = JsonParser.parseReader(new InputStreamReader(tag)).getAsJsonObject().getAsJsonArray("values").toString();
            for (String item : feed) check(values.contains('"' + item + '"'), kind + " does not eat " + item);
        }
        // every kind the converter carries over has an egg (src/mclab/entity_data.py, _ANIMALS)
        for (String kind : """
                allay armadillo axolotl bee camel cat chicken cod copper_golem cow dolphin donkey fox frog glow_squid goat happy_ghast
                horse iron_golem llama mooshroom mule nautilus ocelot panda parrot pig polar_bear pufferfish rabbit salmon sheep
                skeleton_horse sniffer snow_golem squid strider tadpole tropical_fish turtle villager wolf""".split("\\s+")) {
            check(BuiltInRegistries.ITEM.containsKey(Identifier.parse(new Animal("minecraft:" + kind, here, null).egg())), "no egg for " + kind);
        }
        System.out.println("AnimalFoodTest: " + checks + " checks");
    }
}
