package com.vulpine.mcb.core.arena.design;

import com.vulpine.mcb.core.arena.plan.PlanJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The plan file of each arena design ({@code arenas/<name>.json}): the lab's dashboard and lobby read the sizes, teams and
 * capacities offline from these. They are generated from {@link Designs} (Gradle task {@code :arena:generateArenaPlans}) and
 * a test fails when a committed file differs, so a design and its file cannot drift apart.
 */
public final class DesignFiles {
    private DesignFiles() {}

    /** The canonical text of design {@code name}'s plan, with its description. */
    public static String text(String name) {
        return PlanJson.toJson(Designs.build(name).withDescription(Designs.description(name)));
    }

    /** Writes {@code <name>.json} for every design into {@code dir}; other files there are left alone. */
    public static void write(Path dir) throws IOException {
        Files.createDirectories(dir);
        for (String name : Designs.NAMES) {
            Files.writeString(dir.resolve(name + ".json"), text(name), StandardCharsets.UTF_8);
        }
    }

    /** {@code DesignFiles <folder>}. */
    public static void main(String[] args) throws IOException {
        if (args.length != 1) throw new IllegalArgumentException("usage: DesignFiles <arenas folder>");
        write(Path.of(args[0]));
    }
}
