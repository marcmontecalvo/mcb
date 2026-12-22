package com.vulpine.mcb.core.arena.kit;

/**
 * The caps a kit is held to. The named profiles share one rule set: the {@link #LIBRARY} profile for kits people build
 * and save (what the Python library enforced), the {@link #GIVE_LIST} profile for a raw give list sent to a body (what
 * the mod's old {@code KitPolicy} enforced, looser on weapons and potions because the list is already stacked) and the
 * {@link #ROLE_PRESET} profile for the shipped role kits.
 */
public record Limits(String name, int maxGive, int maxEnchantments, int maxWeapons, int maxArrows, int maxFood,
        int maxGoldenApples, int maxPotions, int ammoEntryMax, int foodEntryMax, int goldenAppleEntryMax,
        int potionEntryMax, int maxWindCharges, int windChargeEntryMax, int maxFireworkRockets, int maxEnderPearls, boolean countSlots) {
    public static final int MAX_NAME_LEN = 40;
    public static final int MAX_DESCRIPTION_LEN = 200;

    /** A saved kit: four weapons, six potion bottles, one stack of 16 wind charges, entries counted as compiled inventory slots. */
    public static final Limits LIBRARY = new Limits("library kit", 36, 4, 4, 128, 64, 8, 6, 128, 64, 8, 6, 16, 16, 64, 16, true);

    /** A give list: six weapons, sixteen potion bottles, one entry is one stack of up to 64. */
    public static final Limits GIVE_LIST = new Limits("give list", 36, 4, 6, 128, 64, 8, 16, 64, 64, 64, 64, 16, 16, 64, 16, false);

    /**
     * A shipped role preset: the give list's shape and legality (catalog items, potions, enchantment fit, one stack per
     * entry) with no aggregate caps, because a role kit is authored data that went straight to the bots (the raid medic
     * carries 192 arrows and 17 potion bottles).
     */
    public static final Limits ROLE_PRESET = new Limits("role preset", 36, 4, Integer.MAX_VALUE, Integer.MAX_VALUE,
            Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, 64, 64, 64, 64, Integer.MAX_VALUE, 64,
            Integer.MAX_VALUE, Integer.MAX_VALUE, false);
}
