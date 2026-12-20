package com.vulpine.mcb.core.arena.plan;

import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** What the validator and the walkers know about block ids: classes, light and the ban list. */
public final class Blocks {
    private static final Pattern BLOCK = Pattern.compile(
            "minecraft:[a-z0-9_]+(\\[[a-z_]+=[a-z0-9_]+(,[a-z_]+=[a-z0-9_]+)*])?");

    private static final Set<String> BANNED_EXACT = Set.of((
            "sand red_sand suspicious_sand suspicious_gravel gravel anvil chipped_anvil damaged_anvil "
            + "dragon_egg scaffolding water lava bubble_column fire soul_fire tnt repeater comparator lever "
            + "observer piston sticky_piston piston_head moving_piston target daylight_detector tripwire "
            + "tripwire_hook note_block jukebox chest trapped_chest ender_chest barrel hopper dropper "
            + "dispenser furnace blast_furnace smoker crafter spawner trial_spawner vault ominous_vault "
            + "wheat carrots potatoes beetroots melon_stem pumpkin_stem attached_melon_stem "
            + "attached_pumpkin_stem nether_wart sweet_berry_bush cocoa torchflower_crop pitcher_crop "
            + "bamboo sugar_cane cactus kelp kelp_plant vine ice packed_ice blue_ice frosted_ice snow "
            + "snow_block powder_snow grass_block mycelium dirt_path farmland magma_block campfire "
            + "soul_campfire cobweb sculk sculk_sensor sculk_shrieker sculk_catalyst sculk_vein "
            + "turtle_egg frogspawn sea_pickle cake end_portal end_portal_frame nether_portal end_gateway "
            + "command_block chain_command_block repeating_command_block structure_block jigsaw barrier "
            + "fire_coral bell composter cauldron lava_cauldron water_cauldron brewing_stand lectern").split(" "));
    private static final String[] BANNED_SUFFIX = {
        "_concrete_powder", "_door", "_trapdoor", "_button", "_pressure_plate", "_bed", "_carpet", "_leaves",
        "_shulker_box", "_sapling", "_fence_gate", "_sign", "_hanging_sign", "_bush", "_roots", "_fungus"};
    private static final String[] BANNED_PREFIX = {"redstone", "potted_"};

    private static final Map<String, Integer> EMISSION = Map.ofEntries(
            Map.entry("lantern", 15), Map.entry("soul_lantern", 10), Map.entry("sea_lantern", 15),
            Map.entry("glowstone", 15), Map.entry("shroomlight", 15), Map.entry("ochre_froglight", 15),
            Map.entry("verdant_froglight", 15), Map.entry("pearlescent_froglight", 15),
            Map.entry("jack_o_lantern", 15), Map.entry("torch", 14), Map.entry("wall_torch", 14),
            Map.entry("soul_torch", 10), Map.entry("soul_wall_torch", 10), Map.entry("end_rod", 14),
            Map.entry("beacon", 15), Map.entry("crying_obsidian", 10));

    private Blocks() {}

    /** The id without its states and without the minecraft: namespace. */
    public static String baseName(String block) {
        int bracket = block.indexOf('[');
        String base = bracket < 0 ? block : block.substring(0, bracket);
        return base.startsWith("minecraft:") ? base.substring("minecraft:".length()) : base;
    }

    public static boolean isBlockFormat(String block) {
        return BLOCK.matcher(block).matches();
    }

    public static boolean isBanned(String base) {
        if (BANNED_EXACT.contains(base)) return true;
        for (String suffix : BANNED_SUFFIX) if (base.endsWith(suffix)) return true;
        for (String prefix : BANNED_PREFIX) if (base.startsWith(prefix)) return true;
        return false;
    }

    /** Wall signs and buttons: only the lobby room may use them (its menu stations). */
    public static boolean isLobbyStationBlock(String base) {
        return base.endsWith("_wall_sign") || base.endsWith("_button");
    }

    public static boolean isGlass(String base) {
        return base.endsWith("glass") || base.endsWith("glass_pane");
    }

    /** Blocks a body walks through: air, wall banners, wall signs and buttons; all else is solid. */
    public static boolean isPassable(String base) {
        return base.equals("air") || base.equals("cave_air") || base.equals("void_air")
                || base.endsWith("wall_banner") || base.endsWith("_wall_sign") || base.endsWith("_button");
    }

    public static int emission(String base) {
        return EMISSION.getOrDefault(base, 0);
    }

    /** Python's repr of a string: single quotes unless the text has only single quotes inside. */
    public static String repr(String text) {
        char quote = text.indexOf('\'') >= 0 && text.indexOf('"') < 0 ? '"' : '\'';
        StringBuilder out = new StringBuilder().append(quote);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == quote || c == '\\') out.append('\\').append(c);
            else if (c == '\n') out.append("\\n");
            else if (c == '\r') out.append("\\r");
            else if (c == '\t') out.append("\\t");
            else if (c < 0x20 || c == 0x7f) out.append(String.format("\\x%02x", (int) c));
            else out.append(c);
        }
        return out.append(quote).toString();
    }
}
