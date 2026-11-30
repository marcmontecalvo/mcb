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

    private GamePack(ItemFacts items, RecipeTable recipes, BlockFacts blocks) {
        this.items = items;
        this.recipes = recipes;
        this.blocks = blocks;
    }

    /** The pack of the game version this project runs, loaded on first use. */
    public static GamePack vanilla() {
        return Vanilla.PACK;
    }

    /** A pack folder: items.json, tags.json, recipes.json and blocks.json. */
    public static GamePack fromDir(Path dir) {
        return read(name -> Files.readString(dir.resolve(name)));
    }

    /** A pack from its files' texts. */
    public static GamePack of(String items, String tags, String recipes, String blocks) {
        return new GamePack(parseItems(items), RecipeTable.of(parseRecipes(recipes, parseItemTags(tags))), BlockFacts.fromJson(blocks));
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

    private interface Source {
        String text(String name) throws IOException;
    }

    private static GamePack read(Source source) {
        try {
            return of(source.text("items.json"), source.text("tags.json"), source.text("recipes.json"), source.text("blocks.json"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = GamePack.class.getResourceAsStream("pack/" + name)) {
            if (in == null) throw new IOException("pack/" + name + " is missing from the jar");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static JsonObject member(String json, String name) {
        JsonObject all = JsonParser.parseString(json).getAsJsonObject();
        return all.has(name) ? all.getAsJsonObject(name) : new JsonObject();
    }

    private static ItemFacts parseItems(String json) {
        Map<String, ItemTable.Entry> entries = new TreeMap<>();
        member(json, "items").entrySet().forEach(e -> {
            JsonObject item = e.getValue().getAsJsonObject();
            entries.put(e.getKey(), new ItemTable.Entry(number(item, "stack", ItemFacts.DEFAULT_STACK), number(item, "durability", 0),
                number(item, "fuel_ticks", 0), tool(item)));
        });
        return new ItemTable(entries, Foods.NUTRITION);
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
