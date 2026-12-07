package com.vulpine.mcb.body;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.companion.PlaceBook;
import com.vulpine.mcb.core.world.Cell;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * The place ops of a body, over its {@link PlaceBook}: {@code places} lists the body's places in its dimension,
 * {@code place_set {name, pos?}} stores one (the body's feet cell by default; kind {@code place} unless the name is
 * {@code home}; provenance {@code named}), {@code place_remove {name}} drops one. Replies {@code <op>_done}, or
 * {@code <op>_failed} ({@code reason} code, {@code detail}). The body records its own home and death with
 * {@link #recordHome} and {@link #recordDeath}. One server tick.
 */
final class PlaceOps {
    private PlaceOps() {}

    static final List<String> OPS = List.of("places", "place_set", "place_remove");

    static void run(String op, JsonObject request, long sequence, PlaceBook book, String bodyId, String dimension, Cell feet,
                    BiConsumer<String, Map<String, Object>> emit) {
        try {
            var reply = new LinkedHashMap<String, Object>();
            switch (op) {
                case "places" -> {
                    List<Map<String, Object>> out = new ArrayList<>();
                    for (var place : book.list(bodyId, dimension)) out.add(describe(place));
                    reply.put("places", out);
                }
                case "place_set" -> {
                    Cell cell = request.has("pos") ? cell(request.get("pos")) : feet;
                    reply.put("place", describe(book.set(bodyId, dimension, name(request), cell, "named")));
                }
                case "place_remove" -> reply.put("removed", book.remove(bodyId, dimension, name(request)));
                default -> throw new IllegalArgumentException("unknown_op: " + op);
            }
            reply.put("request_sequence", sequence);
            emit.accept(op + "_done", reply);
        } catch (RuntimeException error) {
            String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
            int colon = message.indexOf(':');
            emit.accept(op + "_failed", Map.of("request_sequence", sequence,
                    "reason", colon < 0 ? message : message.substring(0, colon),
                    "detail", colon < 0 ? "" : message.substring(colon + 1).strip()));
        }
    }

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

    private static Map<String, Object> describe(PlaceBook.Place place) {
        var out = new LinkedHashMap<String, Object>();
        out.put("name", place.name());
        out.put("kind", place.kind());
        out.put("position", List.of(place.cell().x(), place.cell().y(), place.cell().z()));
        out.put("provenance", place.provenance());
        return out;
    }

    private static String name(JsonObject request) {
        var value = request.get("name");
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("bad_request: name");
        }
        return value.getAsString();
    }

    private static Cell cell(com.google.gson.JsonElement value) {
        try {
            if (!(value instanceof JsonArray a) || a.size() != 3) throw new IllegalArgumentException("pos");
            return new Cell(BodyRuntime.exactInt(a.get(0), "pos"), BodyRuntime.exactInt(a.get(1), "pos"),
                    BodyRuntime.exactInt(a.get(2), "pos"));
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("bad_request: pos");
        }
    }
}
