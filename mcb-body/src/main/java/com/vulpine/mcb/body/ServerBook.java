package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * A book the mod keeps in a JSON file beside the world, so that it survives a restart: the named places
 * ({@code mcb-places.json}), the portals bodies went through ({@code mcb-portals.json}) and the devices that were built ({@code mcb-devices.json}). The format is the book's own, what
 * {@code content} gives and {@code reader} takes. Free of Minecraft types (tested by {@code ServerBookTest}).
 */
record ServerBook(Path file, Supplier<Map<String, Object>> content, Consumer<Map<String, Object>> reader) {
    static final String PLACES = "mcb-places.json", PORTALS = "mcb-portals.json", DEVICES = "mcb-devices.json";
    private static final Gson GSON = new Gson();
    private static final java.lang.reflect.Type JSON_MAP = new com.google.gson.reflect.TypeToken<Map<String, Object>>() { }.getType();

    /** Writes the book to a temp file, then moves it over {@link #file}. Logged, never thrown. */
    void save() {
        var temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.writeString(temp, new GsonBuilder().setPrettyPrinting().create().toJson(content.get()), StandardCharsets.UTF_8);
            try { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException | RuntimeException error) {
            LoggerFactory.getLogger("mcb-body").error("Cannot save {}", file, error);
        }
    }

    /** Reads {@link #file} when there is one; one that cannot be read is moved aside ({@code .broken}) and logged. */
    void load() {
        if (!Files.exists(file)) return;
        try {
            Map<String, Object> saved = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), JSON_MAP);
            if (saved == null) throw new IllegalArgumentException("empty file");
            reader.accept(saved);
        } catch (IOException | RuntimeException error) {
            var aside = file.resolveSibling(file.getFileName() + ".broken");
            LoggerFactory.getLogger("mcb-body").error("Cannot read {}; moved to {}, the book starts empty", file, aside, error);
            try { Files.move(file, aside, StandardCopyOption.REPLACE_EXISTING); }
            catch (IOException moveError) { LoggerFactory.getLogger("mcb-body").error("Cannot move {} aside", file, moveError); }
        }
    }
}
