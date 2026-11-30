package com.vulpine.mcb.core.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.vulpine.mcb.core.item.Recipe.Ingredient;
import com.vulpine.mcb.core.item.Recipe.Station;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RecipeTest {
    private static final Recipe STICK = new Recipe("a:stick", List.of(new Ingredient(List.of("a:oak", "a:birch"), 2)),
        "a:stick", 4, Station.INVENTORY);

    @Test
    void consumeTakesTheOptionCarriedMost() {
        assertEquals(Map.of("a:birch", 4), STICK.consume(Map.of("a:oak", 1, "a:birch", 5), 2));
    }

    @Test
    void aTieGoesToTheFirstOption() {
        assertEquals(Map.of("a:oak", 2), STICK.consume(Map.of("a:oak", 2, "a:birch", 2), 1));
    }

    @Test
    void optionsMixWhenNoneIsEnoughAlone() {
        assertEquals(Map.of("a:oak", 1, "a:birch", 3), STICK.consume(Map.of("a:oak", 1, "a:birch", 3), 2));
    }

    @Test
    void shortOfSomethingIsNull() {
        assertNull(STICK.consume(Map.of("a:oak", 1), 1));
        assertNull(STICK.consume(Map.of(), 1));
    }

    @Test
    void twoIngredientsNeverCountTheSameItemTwice() {
        Recipe both = new Recipe("a:x", List.of(Ingredient.of("a:oak", 2), new Ingredient(List.of("a:oak", "a:birch"), 1)),
            "a:x", 1, Station.CRAFTING_TABLE);
        assertEquals(Map.of("a:oak", 2, "a:birch", 1), both.consume(Map.of("a:oak", 2, "a:birch", 1), 1));
        assertNull(both.consume(Map.of("a:oak", 2), 1));
    }

    @Test
    void inputItemsAreEveryOption() {
        assertEquals(Set.of("a:oak", "a:birch"), STICK.inputItems());
    }

    @Test
    void nonsenseIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new Ingredient(List.of(), 1));
        assertThrows(IllegalArgumentException.class, () -> new Ingredient(List.of("a:oak"), 0));
        assertThrows(IllegalArgumentException.class, () -> new Recipe("x", List.of(), "x", 1, Station.INVENTORY));
        assertThrows(IllegalArgumentException.class, () -> new Recipe("x", STICK.inputs(), "x", 0, Station.INVENTORY));
        assertThrows(IllegalArgumentException.class, () -> new Recipe("x", STICK.inputs(), "x", 1, Station.FURNACE, -1));
    }

    @Test
    void aTableNeedsDistinctIds() {
        assertThrows(IllegalArgumentException.class, () -> RecipeTable.of(List.of(STICK, STICK)));
    }
}
