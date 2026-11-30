package com.vulpine.mcb.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;

/**
 * Reads files from mcb-core/golden/ (reference outputs recorded from the Python code). The build
 * passes the folder as system property {@code mcb.golden}; names ending in .gz are unzipped.
 */
public final class Golden {
    private final Path dir;

    public Golden(Path dir) {
        this.dir = dir.toAbsolutePath().normalize();
    }

    /** The folder the build configured. */
    public static Path dir() {
        String value = System.getProperty("mcb.golden");
        if (value == null) throw new IllegalStateException("mcb.golden is not set: run tests through Gradle");
        return Path.of(value);
    }

    /** Golden files of this build. */
    public static Golden files() {
        return new Golden(dir());
    }

    public Path path(String relative) {
        Path p = dir.resolve(relative).normalize();
        if (!p.startsWith(dir)) throw new IllegalArgumentException("outside the golden folder: " + relative);
        return p;
    }

    public String text(String relative) {
        Path p = path(relative);
        try (InputStream in = open(p)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("golden file " + relative + " (" + p + ")", e);
        }
    }

    public JsonElement json(String relative) {
        return JsonParser.parseString(text(relative));
    }

    private static InputStream open(Path p) throws IOException {
        InputStream in = Files.newInputStream(p);
        return p.getFileName().toString().endsWith(".gz") ? new GZIPInputStream(in) : in;
    }
}
