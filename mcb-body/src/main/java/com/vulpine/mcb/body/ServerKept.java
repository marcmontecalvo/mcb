package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.vulpine.mcb.core.job.JobHub;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;

/**
 * {@code mcb-kept.json}: the finished builds whose cells stay owned ({@link JobHub#kept}), so the protection survives a
 * restart and goes only when an owner releases it. The format is the hub's ({@link JobHub#saveKept}); this is the file
 * beside it, written like {@code mcb-crews.json}. Free of Minecraft types (tested by {@code ServerKeptTest}).
 */
final class ServerKept {
    static final String FILE = "mcb-kept.json";
    private static final Gson GSON = new Gson();
    private static final java.lang.reflect.Type JSON_MAP = new com.google.gson.reflect.TypeToken<Map<String, Object>>() { }.getType();

    private ServerKept() { }

    /** Writes the hub's kept cells to a temp file, then moves it over {@code file}. Logged, never thrown. */
    static void save(JobHub hub, Path file) {
        var temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.writeString(temp, new GsonBuilder().setPrettyPrinting().create().toJson(hub.saveKept()), StandardCharsets.UTF_8);
            try { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException | RuntimeException error) {
            LoggerFactory.getLogger("mcb-body").error("Cannot save {}", file, error);
        }
    }

    /** Loads {@code file} when there is one; one that cannot be read is moved aside ({@code .broken}) and logged. */
    static void load(JobHub hub, Path file) {
        if (!Files.exists(file)) return;
        try {
            Map<String, Object> saved = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), JSON_MAP);
            if (saved == null) throw new IllegalArgumentException("empty file");
            hub.loadKept(saved);
        } catch (IOException | RuntimeException error) {
            var aside = file.resolveSibling(file.getFileName() + ".broken");
            LoggerFactory.getLogger("mcb-body").error("Cannot read {}; moved to {}, no build's cells are kept", file, aside, error);
            try { Files.move(file, aside, StandardCopyOption.REPLACE_EXISTING); }
            catch (IOException moveError) { LoggerFactory.getLogger("mcb-body").error("Cannot move {} aside", file, moveError); }
        }
    }

    /** Saves {@code file} whenever the hub's kept set changes (a build finishes, an owner releases), not only with the world. */
    static void watch(JobHub hub, Path file) {
        hub.onKeptChange(() -> save(hub, file));
    }
}
