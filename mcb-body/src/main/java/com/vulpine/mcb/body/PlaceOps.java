package com.vulpine.mcb.body;

import com.vulpine.mcb.core.companion.PlaceBook;
import com.vulpine.mcb.core.world.Cell;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The places a body files in its {@link PlaceBook} itself, its home and its death, and how a place is told. */
final class PlaceOps {
    private PlaceOps() {}

    /** Sets the body's home where it stands, unless it has one in this dimension; true when it did. */
    static boolean recordHome(PlaceBook book, String bodyId, String dimension, Cell feet) {
        if (book.find(bodyId, dimension, PlaceBook.HOME) != null) return false;
        book.set(bodyId, dimension, PlaceBook.HOME, feet, "spawn");
        return true;
    }

    /** Sets where the body died, replacing the last. */
    static void recordDeath(PlaceBook book, String bodyId, String dimension, Cell where) {
        book.set(bodyId, dimension, PlaceBook.DEATH, where, "died");
    }

    /** {@code {name, kind, dimension, position, provenance}}. */
    static Map<String, Object> describe(PlaceBook.Place place) {
        var out = new LinkedHashMap<String, Object>();
        out.put("name", place.name());
        out.put("kind", place.kind());
        out.put("dimension", place.dimension());
        out.put("position", List.of(place.cell().x(), place.cell().y(), place.cell().z()));
        out.put("provenance", place.provenance());
        return out;
    }
}
