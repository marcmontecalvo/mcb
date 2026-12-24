package com.vulpine.mcb.body;

import com.vulpine.mcb.core.companion.PlaceBook;
import com.vulpine.mcb.core.world.Cell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** A book in a file, here the named places: they come back after a restart; a change is saved at once; a bad file is moved aside. */
public final class ServerBookTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    private static ServerBook file(PlaceBook book, Path file) { return new ServerBook(file, book::save, book::load); }

    private static final String OW = "minecraft:overworld";

    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("places");
        Path file = dir.resolve(ServerBook.PLACES);

        var none = new PlaceBook();
        file(none, file).load();
        check(none.list("a", OW).isEmpty(), "no file, no places");

        var book = new PlaceBook();
        book.set("a", OW, "farm", new Cell(1, 64, -2), "named");
        book.set("a", OW, "home", new Cell(0, 70, 0), "spawn");
        file(book, file).save();
        check(Files.exists(file) && !Files.exists(dir.resolve(ServerBook.PLACES + ".tmp")), "written through a temp file");

        var again = new PlaceBook();
        file(again, file).load();
        check(again.find("b", OW, "farm") != null && again.find("b", OW, "farm").cell().equals(new Cell(1, 64, -2)), "shared place back");
        check(again.find("a", OW, "home") != null && again.find("b", OW, "home") == null, "home is still a's alone");

        // wired: every change is saved
        var wired = new PlaceBook();
        Path wiredFile = dir.resolve("wired.json");
        wired.onChange(file(wired, wiredFile)::save);
        wired.set("a", OW, "mine", new Cell(5, 11, 5), "named");
        var read = new PlaceBook();
        file(read, wiredFile).load();
        check(read.find("a", OW, "mine") != null, "a set is saved");
        wired.remove("a", OW, "mine");
        var after = new PlaceBook();
        file(after, wiredFile).load();
        check(after.find("a", OW, "mine") == null, "a remove is saved");

        // a file that cannot be read is moved aside
        Path bad = dir.resolve("bad.json");
        Files.writeString(bad, "{\"places\": [", StandardCharsets.UTF_8);
        var third = new PlaceBook();
        file(third, bad).load();
        check(!Files.exists(bad) && Files.exists(dir.resolve("bad.json.broken")), "moved aside");
        Path empty = dir.resolve("empty.json");
        Files.writeString(empty, "", StandardCharsets.UTF_8);
        file(third, empty).load();
        check(!Files.exists(empty), "an empty file is moved aside too");
        System.out.println("ServerBookTest: " + checks + " checks passed");
    }
}
