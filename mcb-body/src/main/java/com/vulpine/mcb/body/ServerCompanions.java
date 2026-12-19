package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.vulpine.mcb.core.companion.CompanionBook;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;

/**
 * {@code mcb-companions.json}: where each companion was last kept and the guard settings it was given in play
 * ({@link CompanionBook}), beside {@code mcb-places.json} and written the same way. It replaces the Python host's
 * {@code companion-state.json} and {@code companion-defense.json}. Free of Minecraft types (tested by
 * {@code ServerCompanionsTest}).
 */
final class ServerCompanions {
    static final String FILE = "mcb-companions.json";
    private static final Gson GSON = new Gson();
    private static final java.lang.reflect.Type JSON_MAP = new com.google.gson.reflect.TypeToken<Map<String, Object>>() { }.getType();

    private ServerCompanions() { }

    /** Writes the book to a temp file, then moves it over {@code file}. Logged, never thrown. */
    static void save(CompanionBook book, Path file) {
        var temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.writeString(temp, new GsonBuilder().setPrettyPrinting().create().toJson(book.save()), StandardCharsets.UTF_8);
            try { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException | RuntimeException error) {
            LoggerFactory.getLogger("mcb-body").error("Cannot save {}", file, error);
        }
    }

    /** Loads {@code file} when there is one; one that cannot be read is moved aside ({@code .broken}) and logged. */
    static void load(CompanionBook book, Path file) {
        if (!Files.exists(file)) return;
        try {
            Map<String, Object> saved = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), JSON_MAP);
            if (saved == null) throw new IllegalArgumentException("empty file");
            book.load(saved);
        } catch (IOException | RuntimeException error) {
            var aside = file.resolveSibling(file.getFileName() + ".broken");
            LoggerFactory.getLogger("mcb-body").error("Cannot read {}; moved to {}, no companion is known", file, aside, error);
            try { Files.move(file, aside, StandardCopyOption.REPLACE_EXISTING); }
            catch (IOException moveError) { LoggerFactory.getLogger("mcb-body").error("Cannot move {} aside", file, moveError); }
        }
    }

    /** Saves {@code file} whenever a position or setting changes, not only with the world. */
    static void watch(CompanionBook book, Path file) {
        book.onChange(() -> save(book, file));
    }
}
