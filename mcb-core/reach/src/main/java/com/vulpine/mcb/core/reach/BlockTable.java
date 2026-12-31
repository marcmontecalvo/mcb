package com.vulpine.mcb.core.reach;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.tend.Lanterns;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Block facts that are not movement geometry, from one table: the KnowledgeDump pack
 * (knowledge/&lt;pack&gt;/blocks.json, tags.json, items.json). mcb-body hands it the pack it dumped;
 * tests and the simulator load the committed one. Every answer is per blockstate string.
 */
public final class BlockTable {
    public enum Fluid { NONE, WATER, FLOWING_WATER, LAVA, FLOWING_LAVA }

    public enum SupportKind { NONE, BELOW, ABOVE, FACING_OPPOSITE, ANY_FACE }

    /** What the block rests on: {@code side} is the face of the block's cell the support lies on (DOWN: the cell below), null when none or unresolved. */
    public record Support(SupportKind kind, Face side) {
        public Cell cell(Cell at) { return side == null ? null : side.step(at); }
    }

    /** The block's pack entry, with the lookups that depend only on its name. */
    private record Facts(String item, boolean gravity, boolean fullCube, String needsSupport, ToolRules.Profile profile) {}

    /** Everything derived for one blockstate string, computed once. */
    private record Entry(boolean known, Facts facts, Support support, boolean replaceable, Fluid fluid, boolean liquid, boolean sweptOnPlace) {}

    // Unknown ids must not look placeable-over, falling or supported: that would invent edits.
    private static final Facts UNKNOWN = new Facts(null, false, false, null, new ToolRules.Profile(1.0, false, 0, List.of()));
    private static final Support NO_SUPPORT = new Support(SupportKind.NONE, null);
    private static final Set<String> WET_PLANTS = Set.of("minecraft:bubble_column", "minecraft:kelp", "minecraft:kelp_plant", "minecraft:seagrass", "minecraft:tall_seagrass");
    /**
     * Full cubes that must never be placed as footholds: containers and stations hold goods, TNT and magma hurt,
     * spawners/command blocks are special, ores/metal blocks are worth more than a step, and obsidian does not come out
     * again without a diamond pickaxe.
     */
    private static final Set<String> NOT_FOOTHOLDS = Set.of(
        "minecraft:chest", "minecraft:trapped_chest", "minecraft:ender_chest", "minecraft:barrel",
        "minecraft:crafting_table", "minecraft:furnace", "minecraft:blast_furnace", "minecraft:smoker",
        "minecraft:smithing_table", "minecraft:cartography_table", "minecraft:fletching_table", "minecraft:loom",
        "minecraft:tnt", "minecraft:magma_block", "minecraft:bookshelf", "minecraft:chiseled_bookshelf",
        "minecraft:jukebox", "minecraft:note_block", "minecraft:dispenser", "minecraft:dropper",
        "minecraft:observer", "minecraft:spawner", "minecraft:trial_spawner", "minecraft:vault",
        "minecraft:command_block", "minecraft:chain_command_block", "minecraft:repeating_command_block",
        "minecraft:obsidian", "minecraft:crying_obsidian", "minecraft:lodestone", "minecraft:respawn_anchor", "minecraft:beacon", "minecraft:ancient_debris",
        "minecraft:diamond_block", "minecraft:emerald_block", "minecraft:gold_block", "minecraft:iron_block",
        "minecraft:netherite_block", "minecraft:lapis_block", "minecraft:redstone_block", "minecraft:coal_block",
        "minecraft:amethyst_block");

    private final Map<String, Facts> blocks;
    private final Set<String> replaceableBlocks;
    private final ToolRules tools;
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    private BlockTable(Map<String, Facts> blocks, Set<String> replaceableBlocks, ToolRules tools) {
        this.blocks = blocks;
        this.replaceableBlocks = replaceableBlocks;
        this.tools = tools;
    }

    public static BlockTable fromPack(String blocksJson, String tagsJson, String itemsJson) {
        JsonObject tags = obj(tagsJson).has("blocks") ? obj(tagsJson).getAsJsonObject("blocks") : new JsonObject();
        Set<String> stone = tagged(tags, "#minecraft:needs_stone_tool");
        Set<String> iron = tagged(tags, "#minecraft:needs_iron_tool");
        Set<String> diamond = tagged(tags, "#minecraft:needs_diamond_tool");
        var facts = new java.util.HashMap<String, Facts>();
        var all = obj(blocksJson).getAsJsonObject("blocks");
        for (var e : all.entrySet()) {
            String id = e.getKey();
            JsonObject b = e.getValue().getAsJsonObject();
            int tier = diamond.contains(id) ? 3 : iron.contains(id) ? 2 : stone.contains(id) ? 1 : 0;
            var kinds = new java.util.ArrayList<String>();
            if (b.has("mineable")) b.getAsJsonArray("mineable").forEach(k -> kinds.add(k.getAsString()));
            var profile = new ToolRules.Profile(number(b, "hardness", 1.0), flag(b, "needs_correct_tool"), tier, List.copyOf(kinds));
            facts.put(id, new Facts(text(b, "item"), flag(b, "gravity"), flag(b, "full_cube"), text(b, "needs_support"), profile));
        }
        return new BlockTable(Map.copyOf(facts), tagged(tags, "#minecraft:replaceable"), new ToolRules(obj(itemsJson)));
    }

    private static final class Vanilla {
        static final BlockTable TABLE = fromPack(text("blocks.json"), text("tags.json"), text("items.json"));

        /** The pack base builds into its jar, so reach and {@code GamePack.vanilla()} read the same files. */
        private static String text(String name) {
            try (InputStream in = GamePack.class.getResourceAsStream("pack/" + name)) {
                if (in == null) throw new IllegalStateException("pack/" + name + " is missing from base's jar");
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException("pack/" + name, e);
            }
        }
    }

    /** The table of the game version this project runs (base's own pack), loaded on first use. */
    public static BlockTable vanilla() {
        return Vanilla.TABLE;
    }

    /** Reads blocks.json, tags.json and items.json from a KnowledgeDump pack folder. */
    public static BlockTable fromPackDir(Path dir) {
        try {
            return fromPack(Files.readString(dir.resolve("blocks.json"), StandardCharsets.UTF_8),
                    Files.readString(dir.resolve("tags.json"), StandardCharsets.UTF_8),
                    Files.readString(dir.resolve("items.json"), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("knowledge pack " + dir, e);
        }
    }

    public boolean known(String state) { return entry(state).known(); }

    /** The block's own item (wall_torch gives torch), or null (air, fluids, fire). */
    public String item(String state) { return entry(state).facts().item(); }

    public boolean gravity(String state) { return entry(state).facts().gravity(); }

    public Support support(String state) { return entry(state).support(); }

    /** BlockState.canBeReplaced for a block item other than its own (a placed block goes in). */
    public boolean replaceable(String state) { return entry(state).replaceable(); }

    public Fluid fluid(String state) { return entry(state).fluid(); }

    /** A bare fluid block (water, lava, bubble column): nothing to click or break. */
    public boolean liquid(String state) { return entry(state).liquid(); }

    public boolean fullCube(String state) { return entry(state).facts().fullCube(); }

    /** Destroy time; negative = unbreakable (bedrock). */
    public double hardness(String state) { return entry(state).facts().profile().hardness(); }

    /** Replaceable, dry and broken at once: BodyBuild.place punches it out before its face search. */
    public boolean sweptOnPlace(String state) { return entry(state).sweptOnPlace(); }

    /** Tool kinds from the mineable tags (axe, hoe, pickaxe, shovel). */
    public List<String> toolKinds(String state) { return entry(state).facts().profile().kinds(); }

    /** The block drops when broken with {@code tool} (null = hand): BreakTask's wrong_tool check. */
    public boolean harvestable(String state, String tool) { return tools.harvestable(entry(state).facts().profile(), tool); }

    /** Vanilla break time in ticks with {@code tool} (null = hand); 0 = instant, -1 = unbreakable. */
    public int breakTicks(String state, String tool, boolean onGround, boolean inWater) {
        return tools.breakTicks(entry(state).facts().profile(), tool, onGround, inWater);
    }

    /** BreakTask.bestTool: harvesting tools first, then the fastest; null = hand. */
    public String bestTool(String state, Inventory inventory) { return tools.best(entry(state).facts().profile(), inventory); }

    /** Lowest-tier carried tool that harvests this block (most worn first within a tier); null when none matches or instant-break. */
    public String lowestTool(String state, Inventory inventory) { return tools.lowest(entry(state).facts().profile(), inventory); }

    /** A carried item that places as a full cube that stays put and is not worth more than a step. */
    public boolean foothold(String item) {
        if (item == null || ItemKey.exact(item) || !known(item) || !fullCube(item) || gravity(item)) return false;
        if (NOT_FOOTHOLDS.contains(item)) return false;
        return !(item.endsWith("shulker_box") || item.endsWith("_ore") || item.contains("raw_") || item.contains("copper"));
    }

    private Entry entry(String state) {
        Entry cached = entries.get(state);
        if (cached != null) return cached;
        Entry made = derive(BlockState.parse(state));
        entries.put(state, made);
        return made;
    }

    private Entry derive(BlockState s) {
        Facts facts = blocks.get(s.name());
        boolean known = facts != null;
        if (!known) facts = UNKNOWN;
        Fluid fluid = fluid(s);
        boolean liquid = s.name().equals("minecraft:water") || s.name().equals("minecraft:lava") || s.name().equals("minecraft:bubble_column");
        boolean replaceable = replaceableBlocks.contains(s.name()) && (!s.name().equals("minecraft:snow") || "1".equals(s.properties().getOrDefault("layers", "1")));
        // air is replaceable and hardness 0 too, but there is no occupant to sweep out of it
        boolean swept = replaceable && fluid == Fluid.NONE && facts.profile().hardness() == 0 && !BlockState.isAir(s.name());
        return new Entry(known, facts, support(s, facts), replaceable, fluid, liquid, swept);
    }

    private static Fluid fluid(BlockState s) {
        String level = s.properties().get("level");
        boolean source = level == null || level.equals("0");
        if (s.name().equals("minecraft:water")) return source ? Fluid.WATER : Fluid.FLOWING_WATER;
        if (s.name().equals("minecraft:lava")) return source ? Fluid.LAVA : Fluid.FLOWING_LAVA;
        return WET_PLANTS.contains(s.name()) || "true".equals(s.properties().get("waterlogged")) ? Fluid.WATER : Fluid.NONE;
    }

    /** Python build_plan._support_kind / _support_cell, as the face of the cell the support lies on. */
    private static Support support(BlockState s, Facts facts) {
        // the pack lists lanterns as unsupported; they hang from above or stand on a block
        if (Lanterns.small(s.name())) {
            return "true".equals(s.property("hanging")) ? new Support(SupportKind.ABOVE, Face.UP) : new Support(SupportKind.BELOW, Face.DOWN);
        }
        if (s.name().equals("minecraft:chorus_plant")) {
            if ("true".equals(s.property("down"))) return new Support(SupportKind.BELOW, Face.DOWN);
            for (Face side : new Face[] {Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST}) {
                if ("true".equals(s.property(side.id()))) return new Support(SupportKind.FACING_OPPOSITE, side); // a branch
            }
        }
        Face facing = Face.of(s.property("facing"));
        Face behind = facing == null ? null : facing.opposite();
        if (facts.needsSupport() == null) return NO_SUPPORT;
        return switch (facts.needsSupport()) {
            case "below" -> new Support(SupportKind.BELOW, Face.DOWN);
            case "above" -> new Support(SupportKind.ABOVE, Face.UP);
            case "facing_opposite" -> new Support(SupportKind.FACING_OPPOSITE, behind);
            case "any_face" -> new Support(SupportKind.ANY_FACE, switch (String.valueOf(s.property("face"))) {
                case "floor" -> Face.DOWN;
                case "ceiling" -> Face.UP;
                default -> behind;
            });
            default -> NO_SUPPORT;
        };
    }

    private static JsonObject obj(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static Set<String> tagged(JsonObject tags, String tag) {
        var out = new HashSet<String>();
        if (tags.has(tag)) tags.getAsJsonArray(tag).forEach(id -> out.add(id.getAsString()));
        return out;
    }

    private static String text(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private static boolean flag(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && !e.isJsonNull() && e.getAsBoolean();
    }

    private static double number(JsonObject o, String key, double fallback) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? fallback : e.getAsDouble();
    }
}
