package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * {@code mcb-projects/} in the world's folder: the jobs that go on after a restart of the server (a large build), each as
 * two files, {@code <id>.request.json.gz} (what was asked for, the template with it: written once) and
 * {@code <id>.progress.json.gz} (how far it is and who works on it, by name: a body's id lasts one session). They are
 * written with the world, so after a crash both go back to the same moment. Trouble with a file is logged, never thrown.
 * Free of Minecraft types (tested by {@code ServerProjectsTest}).
 */
final class ServerProjects {
    static final String FOLDER = "mcb-projects";
    private static final String REQUEST = ".request.json.gz", PROGRESS = ".progress.json.gz", BROKEN = ".broken";
    private static final int SCHEMA = 1;
    private static final Gson GSON = new Gson();
    private static final java.lang.reflect.Type JSON_MAP = new TypeToken<Map<String, Object>>() { }.getType();

    /** A job as it is kept: where it stands, and the names of the bodies that go on with it. */
    record Project(JobHub.Parked job, Set<String> names) {
        Project {
            names = Set.copyOf(names);
        }
    }

    private final Path folder;
    /** The jobs whose request is on disk: it does not change. */
    private final Set<String> written = new HashSet<>();

    ServerProjects(Path folder) {
        this.folder = folder;
    }

    /** Every project on disk that can be read; one that cannot is moved aside ({@code .broken}). */
    List<Project> load() {
        var out = new ArrayList<Project>();
        if (!Files.isDirectory(folder)) return out;
        List<Path> files;
        try (var found = Files.list(folder)) {
            files = found.filter(f -> f.getFileName().toString().endsWith(PROGRESS)).sorted().toList();
        } catch (IOException error) {
            LoggerFactory.getLogger("mcb-body").error("Cannot list {}; no build goes on", folder, error);
            return out;
        }
        for (Path file : files) {
            String name = file.getFileName().toString();
            String stem = name.substring(0, name.length() - PROGRESS.length());
            try {
                var project = read(folder.resolve(stem + REQUEST), file);
                if (!stem(project.job().id()).equals(stem)) throw new IllegalArgumentException("it is of " + project.job().id());
                written.add(project.job().id());
                out.add(project);
            } catch (IOException | RuntimeException error) {
                LoggerFactory.getLogger("mcb-body").error("Cannot read {}; moved aside, that job does not go on", file, error);
                aside(stem);
            }
        }
        return out;
    }

    /** Makes the folder hold these projects and no others. */
    void save(Collection<Project> projects) {
        var ids = new HashSet<String>();
        for (var project : projects) {
            ids.add(project.job().id());
            write(project);
        }
        if (!Files.isDirectory(folder)) return;
        try (var found = Files.list(folder)) {
            var keep = new HashSet<String>();
            for (String id : ids) {
                keep.add(stem(id) + REQUEST);
                keep.add(stem(id) + PROGRESS);
            }
            for (Path file : found.toList()) {
                String name = file.getFileName().toString();
                if ((name.endsWith(REQUEST) || name.endsWith(PROGRESS)) && !keep.contains(name)) Files.deleteIfExists(file);
            }
        } catch (IOException error) {
            LoggerFactory.getLogger("mcb-body").error("Cannot tidy {}", folder, error);
        }
        written.retainAll(ids);
    }

    void write(Project project) {
        var job = project.job();
        String stem = stem(job.id());
        try {
            Files.createDirectories(folder);
            if (!written.contains(job.id())) {
                var request = new LinkedHashMap<String, Object>();
                request.put("schema", SCHEMA);
                request.put("id", job.id());
                request.put("payload", job.payload());
                put(folder.resolve(stem + REQUEST), request);
                written.add(job.id());
            }
            var progress = new LinkedHashMap<String, Object>();
            progress.put("schema", SCHEMA);
            progress.put("id", job.id());
            progress.put("kind", job.kind());
            progress.put("dimension", job.dimension());
            progress.put("site", List.of(cell(job.site().min()), cell(job.site().max())));
            progress.put("names", new TreeSet<>(project.names()));
            progress.put("progress", job.progress());
            put(folder.resolve(stem + PROGRESS), progress);
        } catch (IOException | RuntimeException error) {
            LoggerFactory.getLogger("mcb-body").error("Cannot save {} in {}", job.id(), folder, error);
        }
    }

    /** The job is over for good: nothing of it comes back, not even after a crash. */
    void delete(String id) {
        written.remove(id);
        for (String kind : List.of(PROGRESS, REQUEST)) {
            try { Files.deleteIfExists(folder.resolve(stem(id) + kind)); }
            catch (IOException error) { LoggerFactory.getLogger("mcb-body").error("Cannot delete {} in {}", id, folder, error); }
        }
    }

    /** A job that cannot go on: its files stay to be looked at, but are not read again. */
    void setAside(String id) {
        written.remove(id);
        aside(stem(id));
    }

    private void aside(String stem) {
        for (String kind : List.of(PROGRESS, REQUEST)) {
            Path file = folder.resolve(stem + kind);
            try { if (Files.exists(file)) Files.move(file, folder.resolve(stem + kind + BROKEN), StandardCopyOption.REPLACE_EXISTING); }
            catch (IOException error) { LoggerFactory.getLogger("mcb-body").error("Cannot move {} aside", file, error); }
        }
    }

    private static Project read(Path request, Path progress) throws IOException {
        var asked = get(request);
        var stands = get(progress);
        String id = text(stands, "id");
        if (!id.equals(text(asked, "id"))) throw new IllegalArgumentException("the request is of " + asked.get("id"));
        var site = list(stands, "site");
        if (site.size() != 2) throw new IllegalArgumentException("site");
        var names = new TreeSet<String>();
        for (Object name : list(stands, "names")) names.add((String) name);
        return new Project(new JobHub.Parked(id, text(stands, "kind"), text(stands, "dimension"),
                Box.of(cell(site.get(0)), cell(site.get(1))), map(asked, "payload"), map(stands, "progress")), names);
    }

    private static Map<String, Object> get(Path file) throws IOException {
        try (var in = new InputStreamReader(new GZIPInputStream(Files.newInputStream(file)), StandardCharsets.UTF_8)) {
            Map<String, Object> out = GSON.fromJson(in, JSON_MAP);
            if (out == null) throw new IllegalArgumentException("empty file");
            if (!(out.get("schema") instanceof Number n) || n.intValue() != SCHEMA) throw new IllegalArgumentException("schema " + out.get("schema"));
            return out;
        }
    }

    private static void put(Path file, Map<String, Object> data) throws IOException {
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (var out = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(temp)), StandardCharsets.UTF_8)) {
            GSON.toJson(data, out);
        }
        try { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
    }

    /** The id as a file name on every system: what is not a small letter, a digit or {@code -} becomes {@code %} and its bytes. */
    static String stem(String id) {
        var out = new StringBuilder();
        for (byte b : id.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xff);
            if (c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-') out.append(c);
            else out.append(String.format("%%%02x", b & 0xff));
        }
        return out.toString();
    }

    private static List<Integer> cell(Cell c) { return List.of(c.x(), c.y(), c.z()); }

    private static Cell cell(Object saved) {
        if (!(saved instanceof List<?> at) || at.size() != 3) throw new IllegalArgumentException("site");
        return new Cell(((Number) at.get(0)).intValue(), ((Number) at.get(1)).intValue(), ((Number) at.get(2)).intValue());
    }

    private static String text(Map<String, Object> in, String key) {
        if (in.get(key) instanceof String s && !s.isEmpty()) return s;
        throw new IllegalArgumentException(key);
    }

    private static List<?> list(Map<String, Object> in, String key) {
        if (in.get(key) instanceof List<?> l) return l;
        throw new IllegalArgumentException(key);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Map<String, Object> in, String key) {
        if (in.get(key) instanceof Map<?, ?> m) return (Map<String, Object>) m;
        throw new IllegalArgumentException(key);
    }
}
