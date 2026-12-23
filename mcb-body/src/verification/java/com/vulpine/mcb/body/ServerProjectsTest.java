package com.vulpine.mcb.body;

import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** mcb-projects/: what is saved comes back, only what is under way stays, and a bad file costs one job. */
public final class ServerProjectsTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    private static ServerProjects.Project project(String id, double done, String... names) {
        return new ServerProjects.Project(new JobHub.Parked(id, "build", "minecraft:overworld",
                Box.of(new Cell(-3, 64, 2), new Cell(9, 80, 12)), Map.of("template", "large", "margin", 1.0),
                Map.of("done", done)), Set.of(names));
    }

    private static Set<String> files(Path dir) throws IOException {
        try (var found = Files.list(dir)) {
            var out = new TreeSet<String>();
            found.forEach(f -> out.add(f.getFileName().toString()));
            return out;
        }
    }

    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("projects").resolve(ServerProjects.FOLDER);
        check(new ServerProjects(dir).load().isEmpty(), "no folder, nothing to go on with");
        new ServerProjects(dir).save(List.of());
        check(!Files.exists(dir), "nothing under way makes no folder");

        var files = new ServerProjects(dir);
        var tower = project("Tower:1", 3, "Ada", "Bo");
        files.save(List.of(tower, project("dome", 1, "Cy")));
        var back = new ServerProjects(dir).load();
        check(back.size() == 2 && back.contains(tower), "back as they were: " + back);
        check(files(dir).size() == 4 && files(dir).stream().noneMatch(f -> f.contains(":") || f.endsWith(".tmp")),
                "names every system takes: " + files(dir));
        check(!ServerProjects.stem("A").equals(ServerProjects.stem("a")), "ids that differ in case only are two files");

        Path request = dir.resolve(ServerProjects.stem("dome") + ".request.json.gz");
        var written = Files.getLastModifiedTime(request);
        Files.setLastModifiedTime(request, java.nio.file.attribute.FileTime.fromMillis(1000));
        files.save(List.of(project("dome", 7, "Cy")));
        check(Files.getLastModifiedTime(request).toMillis() == 1000 && written.toMillis() > 1000, "the request is written once");
        back = new ServerProjects(dir).load();
        check(back.size() == 1 && back.get(0).job().progress().equals(Map.of("done", 7.0)), "the newest progress, and only what is under way: " + back);

        files.save(List.of(tower, project("dome", 7, "Cy")));
        Files.writeString(dir.resolve(ServerProjects.stem("dome") + ".progress.json.gz"), "not a gzip");
        back = new ServerProjects(dir).load();
        check(back.equals(List.of(tower)), "a bad file costs its own job only: " + back);
        check(files(dir).stream().filter(f -> f.endsWith(".broken")).count() == 2, "and is moved aside: " + files(dir));

        Files.delete(dir.resolve(ServerProjects.stem("Tower:1") + ".request.json.gz"));
        check(new ServerProjects(dir).load().isEmpty(), "progress without its request is no job");

        files = new ServerProjects(dir);
        files.write(tower);
        files.delete("Tower:1");
        check(files(dir).stream().allMatch(f -> f.endsWith(".broken")), "deleted: " + files(dir));
        files.write(tower);
        check(new ServerProjects(dir).load().size() == 1, "the request is written again after a delete");
        files.setAside("Tower:1");
        check(new ServerProjects(dir).load().isEmpty(), "set aside, it is not read again");
        System.out.println("ServerProjectsTest: " + checks + " checks passed");
    }
}
