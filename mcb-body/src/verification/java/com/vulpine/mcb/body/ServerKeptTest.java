package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.Cell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/** mcb-kept.json: the finished builds whose cells stay owned come back after a restart; a bad file is moved aside. */
public final class ServerKeptTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    private static final class Done implements Job {
        final String id;
        Done(String id) { this.id = id; }
        @Override public String id() { return id; }
        @Override public String kind() { return "house"; }
        @Override public void join(Body body) { }
        @Override public void leave(String bodyId) { }
        @Override public void suspend(String bodyId, String reason) { }
        @Override public void resume(String bodyId) { }
        @Override public void tick(long tick) { }
        @Override public void cancel(String why) { }
        @Override public JobStatus status() { return JobStatus.DONE; }
        @Override public Map<String, Object> snapshot() { return Map.of(); }
        @Override public Set<Cell> keeps() { return Set.of(new Cell(1, 65, 1), new Cell(2, 65, 1)); }
    }

    private static JobHub hubWithHouse() {
        var hub = new JobHub();
        hub.start(new Done("h1"), "minecraft:overworld", java.util.List.of());
        hub.tick(1);
        return hub;
    }

    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("kept");
        Path file = dir.resolve(ServerKept.FILE);

        var empty = new JobHub();
        ServerKept.load(empty, file);
        check(empty.kept().isEmpty(), "no file, nothing kept");

        var hub = hubWithHouse();
        check(hub.kept().size() == 1, "the house is kept: " + hub.kept());
        ServerKept.save(hub, file);
        check(Files.exists(file) && !Files.exists(dir.resolve(ServerKept.FILE + ".tmp")), "written through a temp file");

        var again = new JobHub();
        ServerKept.load(again, file);
        check(again.kept().size() == 1 && again.kept().get(0).id().equals("h1")
            && again.kept().get(0).cells().equals(hub.kept().get(0).cells()), "back after a restart");
        check(again.ownedByOther("x", "minecraft:overworld", new Cell(1, 65, 1)), "and still owned");

        // wired: a change of the kept set is saved
        var wired = hubWithHouse();
        Path wiredFile = dir.resolve("wired.json");
        ServerKept.watch(wired, wiredFile);
        check(wired.release("h1") && Files.exists(wiredFile), "a release is saved");
        var after = new JobHub();
        ServerKept.load(after, wiredFile);
        check(after.kept().isEmpty(), "and stays released");

        // a file that cannot be read is moved aside
        Path bad = dir.resolve("bad.json");
        Files.writeString(bad, "{\"kept\": [", StandardCharsets.UTF_8);
        var third = new JobHub();
        ServerKept.load(third, bad);
        check(!Files.exists(bad) && Files.exists(dir.resolve("bad.json.broken")) && third.kept().isEmpty(), "moved aside");
        Path empty2 = dir.resolve("empty.json");
        Files.writeString(empty2, "", StandardCharsets.UTF_8);
        ServerKept.load(third, empty2);
        check(!Files.exists(empty2), "an empty file is moved aside too");
        System.out.println("ServerKeptTest: " + checks + " checks passed");
    }
}
