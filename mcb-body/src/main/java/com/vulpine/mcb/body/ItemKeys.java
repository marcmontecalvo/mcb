package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.vulpine.mcb.core.item.ItemKey;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * {@link ItemKey}s of real stacks: the item id and the stack's own data components as the game writes them, sorted and
 * without wear. Two stacks have one key exactly when they differ in nothing but count and wear. Server thread.
 */
final class ItemKeys {
    private ItemKeys() {}

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int REMEMBERED = 4096;

    /** Data parts already written, by the components they were written from: an inventory is read many times a second. */
    private static final Map<DataComponentPatch, String> WRITTEN = new LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<DataComponentPatch, String> eldest) { return size() > REMEMBERED; }
    };

    static String id(ItemStack stack) { return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(); }

    static String key(ItemStack stack, HolderLookup.Provider registries) { return id(stack) + data(stack, registries); }

    /** The data part of the stack's key; empty for a plain or merely worn one. */
    static String data(ItemStack stack, HolderLookup.Provider registries) {
        var patch = stack.getComponentsPatch().forget(type -> type == DataComponents.DAMAGE || type == DataComponents.REPAIR_COST);
        if (patch.isEmpty()) return "";
        var known = WRITTEN.get(patch);
        if (known != null) return known;
        var json = DataComponentPatch.CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), patch)
                .getOrThrow(IllegalStateException::new);
        String written = GSON.toJson(sorted(json));
        WRITTEN.put(patch, written);
        return written;
    }

    /** {@code count} of the item a key names; IllegalArgumentException for one the game does not know. */
    static ItemStack stack(String key, int count, HolderLookup.Provider registries) {
        var id = Identifier.tryParse(ItemKey.id(key));
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) throw new IllegalArgumentException("unknown_item " + key);
        var stack = new ItemStack(BuiltInRegistries.ITEM.getValue(id), count);
        if (!ItemKey.exact(key)) return stack;
        // by way of NBT: a schematic's numbers and booleans are NBT's, and only its reader takes 1 for true
        var nbt = JsonOps.INSTANCE.convertTo(NbtOps.INSTANCE, JsonParser.parseString(ItemKey.data(key)));
        var patch = DataComponentPatch.CODEC.parse(registries.createSerializationContext(NbtOps.INSTANCE), nbt)
                .getOrThrow(why -> new IllegalArgumentException("unknown_item_data " + key + ": " + why));
        stack.applyComponents(patch);
        return stack;
    }

    /** The key as the game writes it: what a live stack of this item is named. */
    static String canonical(String key, HolderLookup.Provider registries) {
        return ItemKey.exact(key) ? key(stack(key, 1, registries), registries) : key;
    }

    private static JsonElement sorted(JsonElement e) {
        if (e.isJsonArray()) {
            var out = new JsonArray();
            e.getAsJsonArray().forEach(x -> out.add(sorted(x)));
            return out;
        }
        if (!e.isJsonObject()) return e;
        var out = new JsonObject();
        for (var name : new TreeSet<>(e.getAsJsonObject().keySet())) out.add(name, sorted(e.getAsJsonObject().get(name)));
        return out;
    }
}
