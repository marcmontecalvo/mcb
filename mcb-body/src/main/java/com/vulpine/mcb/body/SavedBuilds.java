package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.orders.Drawings;
import com.vulpine.mcb.core.redstone.Devices;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The build files a bot can be told to build by name: {@code <name>.build.json} in the folders the server was started with
 * ({@code -Dmcb.builds}, the first one wins), and the redstone devices. Free of Minecraft types (tested by
 * {@code SavedBuildsTest}).
 */
final class SavedBuilds implements Drawings {
    static final String PROPERTY = "mcb.builds";
    private static final String SUFFIX = ".build.json";

    private final List<Path> folders;

    SavedBuilds(List<Path> folders) { this.folders = List.copyOf(folders); }

    /** The folders of a property like a path of the system's; null for none. */
    static SavedBuilds of(String property) {
        return new SavedBuilds(property == null ? List.of()
                : Arrays.stream(property.split(File.pathSeparator)).filter(folder -> !folder.isBlank()).map(Path::of).toList());
    }

    @Override public List<String> devices() { return Devices.ids(); }

    @Override public List<String> templates() {
        var out = new ArrayList<String>();
        for (var folder : folders) {
            if (!Files.isDirectory(folder)) continue;
            try (var files = Files.list(folder)) {
                files.filter(Files::isRegularFile).map(file -> file.getFileName().toString()).filter(name -> name.endsWith(SUFFIX))
                        .map(name -> name.substring(0, name.length() - SUFFIX.length())).sorted().filter(name -> !out.contains(name)).forEach(out::add);
            } catch (IOException error) {
                LoggerFactory.getLogger("mcb-body").error("Cannot list {}", folder, error);
            }
        }
        return out;
    }

    @Override public JsonObject template(String name) {
        for (var folder : folders) {
            var file = folder.resolve(name + SUFFIX);
            if (!folder.equals(file.getParent()) || !Files.isRegularFile(file)) continue;
            try {
                return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (IOException error) {
                throw new java.io.UncheckedIOException(error);
            }
        }
        return null;
    }
}
