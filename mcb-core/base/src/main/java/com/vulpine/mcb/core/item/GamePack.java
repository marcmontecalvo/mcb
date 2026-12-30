package com.vulpine.mcb.core.item;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The game's own items, blocks and recipes, as the knowledge dump wrote them. Every unit reads this one
 * table; nothing in mcb-core keeps a second one. The vanilla pack is built into the jar from
 * {@code knowledge/} (see build.gradle).
 */
public final class GamePack {
    private static final class Vanilla {
        static final GamePack PACK = read(GamePack::resource);
    }

    private final ItemFacts items;
    private final RecipeTable recipes;
    private final BlockFacts blocks;
    private final Map<String, List<String>> tags;
    private final Set<String> itemIds;
    private final DropTable drops;
    private final Map<String, MobFacts> mobs;
    private final Map<String, SourceFacts> sources;
    private final List<Transform> transforms;
    private final OreHeights ores;

    private GamePack(Files4 known, String drops, String mobs, String sources, String transforms, String ores) {
        Map<String, ItemTable.Entry> entries = parseItems(known.items());
        this.items = new ItemTable(entries, Foods.NUTRITION);
        this.itemIds = Collections.unmodifiableSet(entries.keySet());
        this.tags = Collections.unmodifiableMap(parseItemTags(known.tags()));
        this.recipes = RecipeTable.of(parseRecipes(known.recipes(), tags));
        this.blocks = BlockFacts.fromJson(known.blocks());
        this.drops = DropTable.fromJson(drops);
        this.mobs = MobFacts.fromJson(mobs);
        this.sources = SourceFacts.fromJson(sources);
        this.transforms = Transform.fromJson(transforms);
        this.ores = OreHeights.fromJson(ores);
    }

    private GamePack(GamePack from, Map<String, SourceFacts> sources) {
        this.items = from.items;
        this.itemIds = from.itemIds;
        this.tags = from.tags;
        this.recipes = from.recipes;
        this.blocks = from.blocks;
        this.drops = from.drops;
        this.mobs = from.mobs;
        this.sources = sources;
        this.transforms = from.transforms;
        this.ores = from.ores;
    }

    /** This pack without the sources that lie in another dimension only. */
    public GamePack in(String dimension) {
        var here = new TreeMap<>(sources);
        here.values().removeIf(s -> s.dimension() != null && !s.dimension().equals(dimension));
        return new GamePack(this, Collections.unmodifiableMap(here));
    }

    /** The texts every pack has. */
    private record Files4(String items, String tags, String recipes, String blocks) {}

    /** The pack of the game version this project runs, loaded on first use. */
    public static GamePack vanilla() {
        return Vanilla.PACK;
    }

    /**
     * A pack folder: items.json, tags.json, recipes.json and blocks.json, and, where somebody gathers from it,
     * drops.json, mobs.json, sources.json, transforms.json and ores.json.
     */
    public static GamePack fromDir(Path dir) {
        return read(name -> Files.exists(dir.resolve(name)) ? Files.readString(dir.resolve(name)) : null);
    }

    /** A pack from its files' texts, with nothing said of where things come from. */
    public static GamePack of(String items, String tags, String recipes, String blocks) {
        return new GamePack(new Files4(items, tags, recipes, blocks), null, null, null, null, null);
    }

    public ItemFacts items() {
        return items;
    }

    public RecipeTable recipes() {
        return recipes;
    }

    public BlockFacts blocks() {
        return blocks;
    }

    /** What blocks drop, by harvest tier. */
    public DropTable drops() {
        return drops;
    }

    /** Creatures by id, in id order. */
    public Map<String, MobFacts> mobs() {
        return mobs;
    }

    /** What is worth looking for in the wild: blocks and creatures by id, in id order. */
    public Map<String, SourceFacts> sources() {
        return sources;
    }

    /** What tools make of placed blocks. */
    public List<Transform> transforms() {
        return transforms;
    }

    /** At what heights the ores of the overworld lie. */
    public OreHeights ores() {
        return ores;
    }

    /** The items of an item tag ({@code #minecraft:planks}), in id order; empty for a tag the pack does not define. */
    public List<String> tag(String tag) {
        return tags.getOrDefault(tag, List.of());
    }

    /** Whether the game has an item of this id. */
    public boolean knows(String item) {
        return itemIds.contains(item);
    }

    /** Every item, in id order. */
    public Set<String> itemIds() {
        return itemIds;
    }

    private interface Source {
        /** Null when there is no such file. */
        String text(String name) throws IOException;
    }

    private static GamePack read(Source source) {
        try {
            return new GamePack(new Files4(needed(source, "items.json"), needed(source, "tags.json"), needed(source, "recipes.json"),
                needed(source, "blocks.json")), source.text("drops.json"), source.text("mobs.json"), source.text("sources.json"),
                source.text("transforms.json"), source.text("ores.json"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String needed(Source source, String name) throws IOException {
        String text = source.text(name);
        if (text == null) throw new IOException("the game pack has no " + name);
        return text;
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = GamePack.class.getResourceAsStream("pack/" + name)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static JsonObject member(String json, String name) {
        JsonObject all = JsonParser.parseString(json).getAsJsonObject();
        return all.has(name) ? all.getAsJsonObject(name) : new JsonObject();
    }

    private static Map<String, ItemTable.Entry> parseItems(String json) {
        Map<String, ItemTable.Entry> entries = new TreeMap<>();
        member(json, "items").entrySet().forEach(e -> {
            JsonObject item = e.getValue().getAsJsonObject();
            entries.put(e.getKey(), new ItemTable.Entry(number(item, "stack", ItemFacts.DEFAULT_STACK), number(item, "durability", 0),
                number(item, "fuel_ticks", 0), tool(item)));
        });
        return entries;
    }

    private static ItemFacts.Tool tool(JsonObject item) {
        if (!item.has("tool")) return null;
        JsonObject t = item.getAsJsonObject("tool");
        return new ItemFacts.Tool(t.get("kind").getAsString(), t.get("tier").getAsString(), t.get("speed").getAsDouble());
    }

    private static int number(JsonObject o, String key, int missing) {
        return o.has(key) ? o.get(key).getAsInt() : missing;
    }

    private static Map<String, List<String>> parseItemTags(String json) {
        Map<String, List<String>> tags = new TreeMap<>();
        member(json, "items").entrySet().forEach(e -> tags.put(e.getKey(), strings(e.getValue().getAsJsonArray())));
        return tags;
    }

    /** The recipes with fixed inputs and a fixed result; the game's special ones (dyeing, imbuing, maps) have neither. */
    private static List<Recipe> parseRecipes(String json, Map<String, List<String>> tags) {
        List<Recipe> out = new ArrayList<>();
        for (JsonElement e : JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("recipes")) {
            JsonObject r = e.getAsJsonObject();
            if (!r.has("result") || !r.has("ingredients") || r.getAsJsonArray("ingredients").isEmpty()) continue;
            List<Recipe.Ingredient> inputs = new ArrayList<>();
            for (JsonElement i : r.getAsJsonArray("ingredients")) {
                JsonObject in = i.getAsJsonObject();
                inputs.add(new Recipe.Ingredient(options(strings(in.getAsJsonArray("options")), tags), in.get("count").getAsInt()));
            }
            JsonObject result = r.getAsJsonObject("result");
            out.add(new Recipe(r.get("id").getAsString(), inputs, result.get("item").getAsString(), result.get("count").getAsInt(),
                Recipe.Station.valueOf(r.get("station").getAsString().toUpperCase(Locale.ROOT)), number(r, "cook_ticks", 0)));
        }
        return out;
    }

    /**
     * The items an ingredient accepts, in order of preference. A tag comes in id order, which says nothing
     * about preference, except that a stripped log is a plain one somebody already worked on: those go last.
     */
    private static List<String> options(List<String> listed, Map<String, List<String>> tags) {
        Set<String> plain = new LinkedHashSet<>(), worked = new LinkedHashSet<>();
        for (String option : listed) {
            List<String> items = List.of(option);
            if (option.startsWith("#")) {
                items = tags.get(option);
                if (items == null) throw new IllegalArgumentException("the pack does not define " + option);
            }
            for (String item : items) (item.contains(":stripped_") ? worked : plain).add(item);
        }
        plain.addAll(worked);
        return List.copyOf(plain);
    }

    private static List<String> strings(JsonArray array) {
        List<String> out = new ArrayList<>(array.size());
        for (JsonElement e : array) out.add(e.getAsString());
        return out;
    }
}
