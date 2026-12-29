package com.vulpine.mcb.body;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

/** The build files a bot is told to build by name. */
public final class SavedBuildsTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory("builds");
        var first = Files.createDirectory(root.resolve("a"));
        var second = Files.createDirectory(root.resolve("b"));
        Files.writeString(first.resolve("hut.build.json"), "{\"from\":\"a\"}");
        Files.writeString(second.resolve("hut.build.json"), "{\"from\":\"b\"}");
        Files.writeString(second.resolve("barn.build.json"), "{}");
        Files.writeString(second.resolve("notes.json"), "{}");
        Files.writeString(root.resolve("secret.build.json"), "{}");
        var builds = SavedBuilds.of(first + File.pathSeparator + root.resolve("none") + File.pathSeparator + second);
        check(builds.templates().equals(List.of("hut", "barn")), "each name once: " + builds.templates());
        check(builds.template("hut").get("from").getAsString().equals("a"), "the first folder wins");
        check(builds.template("castle") == null, "unknown");
        check(builds.template("../secret") == null, "nothing outside the folders");
        check(builds.devices().contains("repeater_clock"), "the devices too");
        check(SavedBuilds.of(null).templates().isEmpty() && SavedBuilds.of("").template("hut") == null, "no folders");
        System.out.println("SavedBuildsTest ok");
    }
}
