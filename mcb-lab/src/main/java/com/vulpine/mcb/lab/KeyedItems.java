package com.vulpine.mcb.lab;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** Stacks for a kit from item keys: an item id, followed by its data components as JSON when it has any. */
final class KeyedItems {
    private KeyedItems() {}

    static String id(String key) {
        int brace = key.indexOf('{');
        return brace < 0 ? key : key.substring(0, brace);
    }

    static ItemStack stack(String key, int count, HolderLookup.Provider registries) {
        var id = Identifier.tryParse(id(key));
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) throw new IllegalArgumentException("unknown_item");
        var stack = new ItemStack(BuiltInRegistries.ITEM.getValue(id), count);
        int brace = key.indexOf('{');
        if (brace < 0) return stack;
        var nbt = JsonOps.INSTANCE.convertTo(NbtOps.INSTANCE, JsonParser.parseString(key.substring(brace)));
        stack.applyComponents(DataComponentPatch.CODEC.parse(registries.createSerializationContext(NbtOps.INSTANCE), nbt)
                .getOrThrow(why -> new IllegalArgumentException("unknown_item_data " + id(key) + ": " + why)));
        return stack;
    }
}
