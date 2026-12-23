package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.LinkedHashMap;
import java.util.regex.Pattern;

/** What a state costs in items and which tools a template needs (schematic.state_materials, build_plan._cost). */
public final class Materials {
    public static final String POT = "minecraft:flower_pot";
    /**
     * Cells with no item: place dirt, then Use a tool of this kind ("#kind" is resolved against the
     * inventory by the caller) on it.
     */
    public static final Map<String, String> TOOL_USES = Map.of("minecraft:farmland", "#hoe", "minecraft:dirt_path", "#shovel");
    public static final Set<String> TOOL_BASES = Set.of("minecraft:dirt", "minecraft:grass_block");

    private static final Map<String, String> NO_ITEM = Map.of(
        "minecraft:piston_head", "pistons are placed, not built",
        "minecraft:moving_piston", "transient block",
        "minecraft:end_portal", "no item; unbuildable",
        "minecraft:end_gateway", "no item; unbuildable",
        "minecraft:bubble_column", "created by soul sand/magma under water");
    /** Block id to item id where they differ (used when the pack does not list the block). */
    private static final Map<String, String> ITEM_OF = Map.ofEntries(
        Map.entry("redstone_wire", "redstone"), Map.entry("tripwire", "string"),
        Map.entry("wheat", "wheat_seeds"), Map.entry("carrots", "carrot"), Map.entry("potatoes", "potato"),
        Map.entry("beetroots", "beetroot_seeds"), Map.entry("melon_stem", "melon_seeds"),
        Map.entry("pumpkin_stem", "pumpkin_seeds"), Map.entry("cocoa", "cocoa_beans"),
        Map.entry("sweet_berry_bush", "sweet_berries"), Map.entry("kelp_plant", "kelp"),
        Map.entry("tall_seagrass", "seagrass"), Map.entry("bamboo_sapling", "bamboo"),
        Map.entry("cave_vines", "glow_berries"), Map.entry("cave_vines_plant", "glow_berries"),
        Map.entry("weeping_vines_plant", "weeping_vines"), Map.entry("twisting_vines_plant", "twisting_vines"),
        Map.entry("water_cauldron", "cauldron"), Map.entry("lava_cauldron", "cauldron"),
        Map.entry("powder_snow_cauldron", "cauldron"), Map.entry("redstone_ore", "redstone_ore"),
        Map.entry("lit_redstone_ore", "redstone_ore"), Map.entry("water", "water_bucket"),
        Map.entry("lava", "lava_bucket"), Map.entry("farmland", "dirt"), Map.entry("dirt_path", "dirt"));
    private static final Pattern WALL_ITEM =
        Pattern.compile("(^|_)wall_(?=(torch|sign|hanging_sign|banner|head|skull|fan)$)");
    /** Blocks whose upper half costs nothing (the lower half carries the item). */
    private static final Pattern LOWER_HALF = Pattern.compile(
        "_door$|^(tall_grass|large_fern|sunflower|lilac|rose_bush|peony|tall_seagrass|pitcher_plant)$");
    private static final Map<String, String> POTTED_PLANT =
        Map.of("azalea_bush", "azalea", "flowering_azalea_bush", "flowering_azalea");
    private static final Map<String, String> HOW = Map.of(
        "farmland", "use hoe on dirt", "dirt_path", "use shovel on grass_block or dirt");

    private Materials() {}

    /** Item id for a block id; null if the pack lists the block without an item. */
    private static String itemFor(String name, String shortName, BlockFacts facts) {
        if (facts.has(name)) return facts.of(name).item();
        String s = WALL_ITEM.matcher(shortName).replaceAll("$1");
        return "minecraft:" + ITEM_OF.getOrDefault(s, s);
    }

    /** The items ONE cell of this state costs, plus a flag when it cannot simply be placed. */
    public static StateMaterials stateMaterials(String state, BlockFacts facts) {
        BlockState s = States.parse(state);
        String name = s.name();
        String shortName = name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name;
        LinkedHashMap<String, Integer> items = new LinkedHashMap<>();
        if (States.AIR.contains(name)) return new StateMaterials(items, null);
        if (NO_ITEM.containsKey(name)) return flagged(items, NO_ITEM.get(name));
        Tend.Next first = Tend.next(s, States.parse(BlockState.AIR), true);
        if (first != null) {
            if (first.act() != Tend.Act.PUT) return new StateMaterials(items, null); // struck, or the upper half of a plant
            String put = States.parse(first.what()).name();
            String item = itemFor(put, put.substring(put.indexOf(':') + 1), facts);
            if (item == null) return flagged(items, "no item for this block");
            items.put(item, 1);
            // more of the same is that item, whatever the block is called
            Tend.extra(state).forEach((more, n) -> items.merge(more.equals(put) ? item : more, n, Integer::sum));
            return new StateMaterials(items, null);
        }
        if (shortName.equals("water") || shortName.equals("lava")) { // only source blocks hold a bucket
            if (s.properties().getOrDefault("level", "0").equals("0")) items.put("minecraft:" + ITEM_OF.get(shortName), 1);
            return new StateMaterials(items, null);
        }
        if ("upper".equals(s.property("half")) && LOWER_HALF.matcher(shortName).find()) return new StateMaterials(items, null);
        if ("head".equals(s.property("part")) && shortName.endsWith("_bed")) return new StateMaterials(items, null);
        if (shortName.startsWith("potted_")) { // Litematica counts the pot and the plant
            String plant = shortName.substring(7);
            items.put(POT, 1);
            items.put("minecraft:" + POTTED_PLANT.getOrDefault(plant, plant), 1);
            return new StateMaterials(items, null);
        }
        String item = itemFor(name, shortName, facts);
        if (item == null) return flagged(items, "no item for this block");
        StateMaterials.Flag flag = null;
        if (HOW.containsKey(shortName)) { // farmland / dirt_path: counts dirt, but cannot be placed
            item = "minecraft:dirt";
            flag = new StateMaterials.Flag("no_item", HOW.get(shortName));
        }
        int count = 1;
        if ("double".equals(s.property("type")) && shortName.endsWith("_slab")) {
            count = 2;
        }
        items.merge(item, count, Integer::sum);
        return new StateMaterials(items, flag);
    }

    private static StateMaterials flagged(LinkedHashMap<String, Integer> items, String how) {
        return new StateMaterials(items, new StateMaterials.Flag("no_item", how));
    }

    /** (item, count) to place this state; null for air, upper halves, and blocks with no item. */
    public static ItemCount itemForState(String state, BlockFacts facts) {
        // A fluid is a bucket only at its source: flowing water or lava comes from the source, not from an item.
        if (States.parse(state).name().equals("minecraft:piston_head")) return null;
        Map<String, Integer> items = stateMaterials(state, facts).items();
        if (items.isEmpty()) return null;
        // A potted plant places the pot first; the plant is used on it afterwards.
        String item = items.containsKey(POT) ? POT : items.keySet().iterator().next();
        return new ItemCount(item, items.get(item));
    }

    /** Everything the inventory must hold to finish this cell. */
    public static LinkedHashMap<String, Integer> cost(String state, BlockFacts facts) {
        ItemCount one = itemForState(state, facts);
        LinkedHashMap<String, Integer> out = new LinkedHashMap<>();
        if (one == null) return out;
        return stateMaterials(state, facts).items();
    }

    /** The same for a cell with {@code data} (or null): placed from its exact item where it has one. */
    public static LinkedHashMap<String, Integer> cost(String state, CellData data, BlockFacts facts) {
        LinkedHashMap<String, Integer> plain = cost(state, facts);
        if (data == null || data.item() == null || !plain.containsKey(ItemKey.id(data.item()))) return plain;
        LinkedHashMap<String, Integer> out = new LinkedHashMap<>();
        plain.forEach((item, n) -> out.put(item.equals(ItemKey.id(data.item())) ? data.item() : item, n));
        return out;
    }

    /** What a build uses on this cell: its {@link #cost}, and for a wet one the buckets, the empty one that fetches more water too. */
    public static Set<String> uses(String state, BlockFacts facts) {
        Set<String> out = new TreeSet<>(cost(state, facts).keySet());
        String tool = Tend.tool(state);
        if (tool != null && !tool.startsWith("#")) out.add(tool);
        if (States.isWet(state)) {
            String full = States.bucketFor(state);
            out.add(full);
            if (full.equals("minecraft:water_bucket")) out.add("minecraft:bucket");
        }
        return out;
    }

    /** The first held tool of this kind ("hoe": any item ending "_hoe"), in item-id order; null if none. */
    public static String heldTool(Map<String, Integer> inventory, String kind) {
        for (String item : new TreeSet<>(inventory.keySet())) {
            if (inventory.get(item) > 0 && item.endsWith("_" + kind)) return item;
        }
        return null;
    }

    /**
     * Tools the template's no-item cells need (a hoe for farmland, a shovel for paths) that the inventory
     * lacks; the cheapest (wooden) tool stands for any.
     */
    public static LinkedHashMap<String, Integer> toolNeeds(Template template, Map<String, Integer> inventory) {
        Set<String> kinds = new TreeSet<>();
        for (String state : template.cells().counts().keySet()) {
            String use = TOOL_USES.get(States.parse(state).name());
            if (use != null) kinds.add(use.substring(1));
        }
        LinkedHashMap<String, Integer> out = new LinkedHashMap<>();
        for (String kind : kinds) if (heldTool(inventory, kind) == null) out.put("minecraft:wooden_" + kind, 1);
        return out;
    }
}
