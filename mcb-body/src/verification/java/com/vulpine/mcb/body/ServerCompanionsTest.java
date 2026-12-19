package com.vulpine.mcb.body;

import com.vulpine.mcb.core.companion.CompanionBook;
import com.vulpine.mcb.core.world.Cell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** mcb-companions.json: where each companion was last kept and its guard settings come back after a restart. */
public final class ServerCompanionsTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("companions");
        Path file = dir.resolve(ServerCompanions.FILE);

        var none = new CompanionBook();
        ServerCompanions.load(none, file);
        check(!none.known("Ada"), "no file, nobody known");

        var book = new CompanionBook();
        book.position("Ada", new Cell(10, 64, -3));
        book.defense("Ada", Map.of("floor_health", 12.0));
        ServerCompanions.save(book, file);
        check(Files.exists(file) && !Files.exists(dir.resolve(ServerCompanions.FILE + ".tmp")), "written through a temp file");

        var again = new CompanionBook();
        ServerCompanions.load(again, file);
        check(new Cell(10, 64, -3).equals(again.position("Ada")), "position back");
        check(again.defense("Ada").equals(Map.of("floor_health", 12.0)), "settings back");

        // wired: every change is saved at once
        var wired = new CompanionBook();
        Path wiredFile = dir.resolve("wired.json");
        ServerCompanions.watch(wired, wiredFile);
        wired.position("Bea", new Cell(1, 2, 3));
        var read = new CompanionBook();
        ServerCompanions.load(read, wiredFile);
        check(new Cell(1, 2, 3).equals(read.position("Bea")), "a position is saved");
        wired.position("Bea", null);
        var after = new CompanionBook();
        ServerCompanions.load(after, wiredFile);
        check(!after.known("Bea"), "a forgotten position is saved");

        // a file that cannot be read, or is of another version, is moved aside
        Path bad = dir.resolve("bad.json");
        Files.writeString(bad, "{\"companions\": [", StandardCharsets.UTF_8);
        ServerCompanions.load(new CompanionBook(), bad);
        check(!Files.exists(bad) && Files.exists(dir.resolve("bad.json.broken")), "moved aside");
        Path old = dir.resolve("old.json");
        Files.writeString(old, "{\"version\": 9, \"companions\": {}}", StandardCharsets.UTF_8);
        ServerCompanions.load(new CompanionBook(), old);
        check(!Files.exists(old), "another version is moved aside");
        Path empty = dir.resolve("empty.json");
        Files.writeString(empty, "", StandardCharsets.UTF_8);
        ServerCompanions.load(new CompanionBook(), empty);
        check(!Files.exists(empty), "an empty file is moved aside too");
        System.out.println("ServerCompanionsTest: " + checks + " checks passed");
    }
}
