package com.vulpine.mcb.core.item;

/** Item and block ids more than one unit names. Ids are namespaced everywhere in mcb-core. */
public final class ItemIds {
    public static final String SCAFFOLDING = "minecraft:scaffolding";
    public static final String WIND_CHARGE = "minecraft:wind_charge", WATER_BUCKET = "minecraft:water_bucket", BUCKET = "minecraft:bucket";
    public static final String DIRT = "minecraft:dirt";
    public static final String SHULKER_BOX = "minecraft:shulker_box";
    public static final String CRAFTING_TABLE = "minecraft:crafting_table";
    public static final String FURNACE = "minecraft:furnace";
    public static final String FLOWER_POT = "minecraft:flower_pot";

    private ItemIds() {}

    /** {@code id} with the vanilla namespace when it has none. */
    public static String namespaced(String id) {
        return id.indexOf(':') < 0 ? "minecraft:" + id : id;
    }
    public static final String ELYTRA = "minecraft:elytra";
    /** A trident, and the enchantment that throws who holds it. */
    public static final String TRIDENT = "minecraft:trident", RIPTIDE = "minecraft:riptide";
    /** A firework rocket. */
    public static final String ROCKET = "minecraft:firework_rocket";
}
