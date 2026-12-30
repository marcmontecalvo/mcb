package com.vulpine.mcb.core.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BoxedItemsTest {
    private static final ItemFacts FACTS = ItemFacts.of(Map.of("minecraft:oak_sign", 16), Map.of());

    private static Inventory.Stack stack(String key) {
        return new Inventory.Stack(0, ItemKey.id(key), 1, null, List.of(), Map.of(), ItemKey.data(key), 0);
    }

    @Test
    void aBoxListsWhatIsInIt() {
        Map<String, Integer> items = Map.of("minecraft:stone", 100, "minecraft:oak_sign", 20);
        String key = BoxedItems.key("minecraft:red_shulker_box", items, FACTS);
        assertEquals(items, BoxedItems.in(key));
        assertTrue(BoxedItems.filled(stack(key)));
    }

    @Test
    void itemsWithDataKeepIt() {
        String key = "minecraft:shulker_box{\"minecraft:container\":[{\"item\":{\"components\":{\"minecraft:custom_name\":\"Filter\"},\"id\":\"minecraft:stone\"},\"slot\":4}]}";
        assertEquals(Map.of("minecraft:stone{\"minecraft:custom_name\":\"Filter\"}", 1), BoxedItems.in(key));
    }

    @Test
    void anEmptyBoxAndANamedStoneHoldNothing() {
        assertFalse(BoxedItems.filled(stack("minecraft:shulker_box")));
        assertFalse(BoxedItems.filled(stack("minecraft:shulker_box{\"minecraft:custom_name\":\"mine\"}")));
        assertFalse(BoxedItems.filled(stack("minecraft:shulker_box{\"minecraft:container\":[]}")));
        assertEquals(Map.of(), BoxedItems.in("minecraft:stone{\"minecraft:custom_name\":\"mine\"}"));
    }

    @Test
    void aBoxTakes27Stacks() {
        assertThrows(IllegalArgumentException.class, () -> BoxedItems.key("minecraft:shulker_box", Map.of("minecraft:stone", 28 * 64), FACTS));
    }
}
