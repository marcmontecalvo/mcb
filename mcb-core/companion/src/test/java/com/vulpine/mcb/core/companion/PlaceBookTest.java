package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The named places: who owns them, how they are found, and how they are saved. */
class PlaceBookTest {
    private static final String OW = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";

    private final PlaceBook book = new PlaceBook();

    @Test
    void aPlaceIsFoundByNameAndSettingItAgainMovesIt() {
        book.set("alex", OW, "farm", new Cell(1, 64, 2), "named");
        book.set("alex", OW, "farm", new Cell(5, 70, 9), "named");
        assertEquals(new Cell(5, 70, 9), book.find("alex", OW, "farm").cell());
        assertEquals(1, book.list("alex", OW).size());
    }

    @Test
    void aPlaceIsSharedByEveryBody() {
        book.set("alex", OW, "farm", new Cell(1, 64, 2), "named");
        assertEquals(new Cell(1, 64, 2), book.find("bea", OW, "farm").cell());
        assertEquals("place", book.find("bea", OW, "farm").kind());
    }

    @Test
    void homeAndDeathBelongToOneBody() {
        book.set("alex", OW, "home", new Cell(0, 64, 0), "spawn");
        book.set("alex", OW, "death", new Cell(3, 60, 3), "died");
        assertEquals("home", book.find("alex", OW, "home").kind());
        assertEquals("death", book.find("alex", OW, "death").kind());
        assertNull(book.find("bea", OW, "home"));
        assertNull(book.find("bea", OW, "death"));
        book.set("bea", OW, "home", new Cell(9, 64, 9), "spawn");
        assertEquals(new Cell(0, 64, 0), book.find("alex", OW, "home").cell());
        assertEquals(new Cell(9, 64, 9), book.find("bea", OW, "home").cell());
    }

    @Test
    void dimensionsKeepTheirOwnPlaces() {
        book.set("alex", OW, "base", new Cell(1, 64, 1), "named");
        book.set("alex", NETHER, "base", new Cell(2, 64, 2), "named");
        assertEquals(new Cell(1, 64, 1), book.find("alex", OW, "base").cell());
        assertEquals(new Cell(2, 64, 2), book.find("alex", NETHER, "base").cell());
        assertNull(book.find("alex", "minecraft:the_end", "base"));
    }

    @Test
    void listHoldsTheBodysOwnAndTheSharedPlacesOfThatDimensionSortedByName() {
        book.set("alex", OW, "zed", new Cell(1, 64, 1), "named");
        book.set("alex", OW, "home", new Cell(0, 64, 0), "spawn");
        book.set("bea", OW, "home", new Cell(9, 64, 9), "spawn");
        book.set("alex", NETHER, "gate", new Cell(2, 64, 2), "named");
        List<String> names = book.list("alex", OW).stream().map(PlaceBook.Place::name).toList();
        assertEquals(List.of("home", "zed"), names);
        assertEquals(List.of("gate"), book.list("bea", NETHER).stream().map(PlaceBook.Place::name).toList());
    }

    @Test
    void removeDropsTheBodysOwnOrASharedPlaceAndSaysWhetherThereWasOne() {
        book.set("alex", OW, "farm", new Cell(1, 64, 2), "named");
        book.set("alex", OW, "home", new Cell(0, 64, 0), "spawn");
        assertTrue(book.remove("bea", OW, "farm"));
        assertNull(book.find("alex", OW, "farm"));
        assertFalse(book.remove("bea", OW, "home"));
        assertTrue(book.remove("alex", OW, "home"));
        assertFalse(book.remove("alex", OW, "home"));
    }

    @Test
    void namesAndCoordinatesAreChecked() {
        assertThrows(IllegalArgumentException.class, () -> book.set("alex", OW, "  ", new Cell(0, 0, 0), "named"));
        assertThrows(IllegalArgumentException.class, () -> book.set("alex", OW, "x".repeat(257), new Cell(0, 0, 0), "named"));
        assertThrows(IllegalArgumentException.class, () -> book.set("alex", OW, "far", new Cell(30_000_001, 0, 0), "named"));
        assertThrows(IllegalArgumentException.class, () -> book.set("alex", OW, "far", new Cell(0, 0, -30_000_001), "named"));
        book.set("alex", OW, "x".repeat(256), new Cell(30_000_000, 0, -30_000_000), "named");
        assertTrue(book.list("alex", OW).size() == 1);
    }

    @Test
    void savedPlacesLoadBackEvenWhenTheNumbersComeBackAsDoubles() {
        book.set("alex", OW, "farm", new Cell(1, 64, -2), "named");
        book.set("alex", NETHER, "home", new Cell(0, 70, 0), "spawn");
        Map<String, Object> saved = book.save();
        PlaceBook loaded = new PlaceBook();
        loaded.load(asJsonLike(saved));
        assertEquals(new Cell(1, 64, -2), loaded.find("bea", OW, "farm").cell());
        assertEquals("named", loaded.find("bea", OW, "farm").provenance());
        assertEquals("home", loaded.find("alex", NETHER, "home").kind());
        assertNull(loaded.find("bea", NETHER, "home"));
    }

    @Test
    void anEntryThatCannotBeReadIsSkipped() {
        PlaceBook loaded = new PlaceBook();
        loaded.load(Map.of("places", List.of("junk", Map.of("name", "a"),
                Map.of("name", "ok", "kind", "place", "dimension", OW, "pos", List.of(1, 2, 3), "provenance", "named"),
                Map.of("name", "far", "kind", "place", "dimension", OW, "pos", List.of(99_999_999, 2, 3)))));
        assertEquals(List.of("ok"), loaded.list("alex", OW).stream().map(PlaceBook.Place::name).toList());
        loaded.load(Map.of());
        assertEquals(1, loaded.list("alex", OW).size());
    }

    @Test
    void theListenerHearsEachChangeButNotALoad() {
        List<String> heard = new ArrayList<>();
        book.onChange(() -> heard.add("changed"));
        book.set("alex", OW, "farm", new Cell(1, 64, 2), "named");
        book.remove("alex", OW, "farm");
        book.remove("alex", OW, "farm");
        assertEquals(2, heard.size());
        book.load(Map.of("places", List.of(
                Map.of("name", "ok", "kind", "place", "dimension", OW, "pos", List.of(1, 2, 3), "provenance", "named"))));
        assertEquals(2, heard.size());
    }

    /** What a JSON reader gives back: lists and maps of strings and doubles. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> asJsonLike(Map<String, Object> saved) {
        return (Map<String, Object>) convert(saved);
    }

    private static Object convert(Object o) {
        if (o instanceof Map<?, ?> m) {
            Map<String, Object> out = new java.util.LinkedHashMap<>();
            m.forEach((k, v) -> out.put((String) k, convert(v)));
            return out;
        }
        if (o instanceof List<?> l) return l.stream().map(PlaceBookTest::convert).toList();
        if (o instanceof Integer i) return i.doubleValue();
        return o;
    }

    /** A body gets a new id each session; its home is still its home. */
    @org.junit.jupiter.api.Test
    void whatIsABodysOwnOutlivesItsId() {
        var book = new PlaceBook();
        book.owners(id -> id.startsWith("body-") ? "MCBot" : id);
        var home = new com.vulpine.mcb.core.world.Cell(1, 64, 2);
        book.set("body-1", "minecraft:overworld", "home", home, "spawn");
        var next = new PlaceBook();
        next.load(book.save());
        next.owners(id -> id.equals("body-2") ? "MCBot" : id);
        org.junit.jupiter.api.Assertions.assertEquals(home, next.find("body-2", "minecraft:overworld", "home").cell());
        org.junit.jupiter.api.Assertions.assertEquals(1, next.list("body-2", "minecraft:overworld").size());
        org.junit.jupiter.api.Assertions.assertNull(next.find("body-3", "minecraft:overworld", "home"));
        org.junit.jupiter.api.Assertions.assertTrue(next.remove("body-2", "minecraft:overworld", "home"));
        next.set("body-9", "minecraft:overworld", "home", home, "spawn");
        next.set("body-2", "minecraft:overworld", "camp", home, "named");
        next.forgetOwners(owner -> owner.startsWith("body-"));
        org.junit.jupiter.api.Assertions.assertNull(next.find("body-9", "minecraft:overworld", "home"));
        org.junit.jupiter.api.Assertions.assertNotNull(next.find("body-9", "minecraft:overworld", "camp"));
    }
}
