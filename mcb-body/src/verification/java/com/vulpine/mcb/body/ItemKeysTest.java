package com.vulpine.mcb.body;

import com.google.gson.JsonParser;
import com.vulpine.mcb.core.item.ItemKey;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Item keys against the game's own items: written, read back, and every key the big builds carry. */
public final class ItemKeysTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        HolderLookup.Provider world = net.minecraft.data.registries.VanillaRegistries.createWorldLookup();
        net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(world)
                .forEach(net.minecraft.core.component.DataComponentInitializers.PendingComponents::apply);

        var stone = new ItemStack(Items.STONE, 3);
        check(ItemKeys.key(stone, world).equals("minecraft:stone"), "a plain stack is its id");
        stone.set(DataComponents.CUSTOM_NAME, Component.literal("Item filter"));
        String filter = "minecraft:stone{\"minecraft:custom_name\":\"Item filter\"}";
        check(ItemKeys.key(stone, world).equals(filter), "a named stone: " + ItemKeys.key(stone, world));
        check(ItemStack.isSameItemSameComponents(stone, ItemKeys.stack(filter, 1, world)), "and read back");

        var axe = new ItemStack(Items.IRON_AXE);
        axe.setDamageValue(20);
        check(ItemKeys.key(axe, world).equals("minecraft:iron_axe"), "wear is no part of a key");
        check(ItemKeys.canonical("minecraft:dirt", world).equals("minecraft:dirt"), "a plain key stays");

        String banner = "minecraft:blue_banner{\"minecraft:banner_patterns\":[{\"pattern\":\"minecraft:border\",\"color\":\"white\"}]}";
        String written = ItemKeys.canonical(banner, world);
        check(written.contains("[{\"color\":\"white\",\"pattern\":\"minecraft:border\"}]"), "sorted: " + written);
        check(ItemKeys.canonical(written, world).equals(written), "and settled");

        for (String bad : List.of("minecraft:no_such_item", "minecraft:stone{\"minecraft:no_such_data\":1}")) {
            try {
                ItemKeys.stack(bad, 1, world);
                check(false, bad + " was read");
            } catch (IllegalArgumentException expected) { check(expected.getMessage().startsWith("unknown_item"), bad); }
        }

        var failed = new ArrayList<String>();
        for (String file : List.of("dome-base", "tower-large")) {
            var build = JsonParser.parseString(Files.readString(Path.of("../tests/fixtures/schematics/" + file + ".build.json"))).getAsJsonObject();
            int exact = 0;
            for (var item : build.getAsJsonArray("items")) {
                try {
                    String key = ItemKeys.canonical(item.getAsString(), world);
                    if (ItemKey.exact(key)) exact++;
                    if (!ItemKeys.key(ItemKeys.stack(key, 1, world), world).equals(key)) failed.add("not settled: " + key);
                } catch (IllegalArgumentException e) { failed.add(e.getMessage()); }
            }
            System.out.println(file + ": " + exact + " exact items");
            check(exact > 5, file + " has exact items");
        }
        check(failed.isEmpty(), failed.size() + " unreadable:\n" + String.join("\n", failed.subList(0, Math.min(12, failed.size()))));

        // the ops' pure choices, with keys
        var held = List.of(new ActionLogic.Stack(filter, 2), new ActionLogic.Stack("minecraft:stone", 9));
        check(ActionLogic.spendSlot(held, "minecraft:stone") == 1, "a plain stone is spent before a named one");
        check(ActionLogic.spendSlot(held, filter) == 0, "the named one when it is asked for");
        check(ActionLogic.spendSlot(held.subList(0, 1), "minecraft:stone") == 0, "the named one when there is no other");
        check(ActionLogic.spendSlot(held.subList(1, 2), filter) == -1, "a plain one never passes for it");
        check(ActionLogic.dropPlan(held, Map.of("minecraft:stone", 10)).equals(
                List.of(new ActionLogic.Take(1, 9), new ActionLogic.Take(0, 1))), "a drop takes plain ones first");
        check(ActionLogic.firstMissing(List.of(new ActionLogic.Stack("minecraft:stone", 11)), held) == null, "any stone will do");
        check(filter.equals(ActionLogic.firstMissing(List.of(new ActionLogic.Stack(filter, 3)), held)), "but not for a named one");

        System.out.println("ItemKeysTest ok (" + checks + " checks)");
    }
}
