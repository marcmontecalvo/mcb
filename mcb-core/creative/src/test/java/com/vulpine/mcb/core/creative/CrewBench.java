package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.tend.Halves;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * How fast crews of different sizes build a large plan, and what each tick costs. Not a test: run it with
 * {@code :creative:crewBench -Pplan=<file> -Pcrews=1,2,5,10 -Pticks=3000}. {@code -Pleft=<file>} starts with all built
 * but the cells listed there, and is written with what is left when the file is not there yet: so the end of a long
 * build can be looked at by itself. {@code -Dbench.out=<file>} writes what is left at the end to another file, and every 10,000 ticks.
 * {@code -Dbench.box=x,y,z,x,y,z} builds only what lies between those two corners, {@code -Dbench.click} is the ticks from click to click,
 * {@code -Dbench.clock=x,y,z} has a redstone clock tick in that cell, and {@code -Dbench.end=true} prints each of the last 40 cells and every body until they are done.
 */
final class CrewBench {
    private CrewBench() {
    }

    public static void main(String[] args) {
        int floor = 64;
        Template template = Template.load(Path.of(args[0]), new Cell(0, floor - Integer.getInteger("bench.ground", 0), 0));
        Map<Cell, String> targets = new java.util.LinkedHashMap<>(template.cells());
        if (System.getProperty("bench.box") != null) {
            int[] b = Arrays.stream(System.getProperty("bench.box").split(",")).mapToInt(Integer::parseInt).toArray();
            targets.keySet().removeIf(c -> c.x() < b[0] || c.y() < b[1] || c.z() < b[2] || c.x() > b[3] || c.y() > b[4] || c.z() > b[5]);
        }
        System.out.println("BENCH cells " + targets.size());
        Thread bench = Thread.currentThread();
        Map<String, Integer> hot = new java.util.concurrent.ConcurrentHashMap<>();
        Thread sampler = Thread.ofPlatform().daemon().start(() -> sample(bench, hot));
        Arrays.stream(args[1].split(",")).parallel().map(n -> run(targets, template.data(), Integer.parseInt(n), Integer.parseInt(args[2]),
                args.length > 3 ? Path.of(args[3]) : null))
                .forEach(System.out::println);
        sampler.interrupt();
        hot.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(25)
                .forEach(e -> System.out.println("HOT " + e.getValue() + " " + e.getKey()));
    }

    /** Which methods of the builder the ticks are spent in, each counted once for a stack it is on. */
    private static void sample(Thread bench, Map<String, Integer> hot) {
        while (!Thread.currentThread().isInterrupted()) {
            java.util.Set<String> on = new java.util.HashSet<>();
            for (StackTraceElement at : bench.getStackTrace()) {
                if (at.getClassName().contains(".creative.") || at.getClassName().contains(".reach.")) {
                    on.add(at.getClassName().replaceAll(".*\\.", "") + "." + at.getMethodName() + ":" + at.getLineNumber());
                }
            }
            on.forEach(m -> hot.merge(m, 1, Integer::sum));
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private static String name(Cell cell) {
        return cell.x() + "," + cell.y() + "," + cell.z();
    }

    private static List<String> read(Path file) {
        try {
            return Files.readAllLines(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void write(Path file, List<String> lines) {
        try {
            Files.write(file, lines);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void save(Path file, Map<String, Object> progress) {
        try (var out = new java.io.ObjectOutputStream(Files.newOutputStream(file))) {
            out.writeObject(new HashMap<>(progress));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> load(Path file) {
        if (!Files.exists(file)) {
            return null;
        }
        try (var in = new java.io.ObjectInputStream(Files.newInputStream(file))) {
            return (Map<String, Object>) in.readObject();
        } catch (IOException | ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void keep(Path out, Map<Cell, String> targets, SimWorld world, CreativeBuildJob job) {
        write(out, Halves.mend(targets).entrySet().stream().filter(e -> !BlockMatch.matches(e.getValue(), world.state(e.getKey())))
                .map(e -> name(e.getKey()) + " " + world.state(e.getKey())).toList());
        job.saved().ifPresent(saved -> save(Path.of(out + ".done"), saved.progress()));
    }

    @SuppressWarnings("unchecked")
    private static String run(Map<Cell, String> targets, Map<Cell, CellData> data, int bodies, int limit, Path left) {
        SimWorld world = SimWorld.sparse().rest(c -> c.y() < 63 ? "minecraft:dirt"
                : c.y() == 63 ? "minecraft:grass_block[snowy=false]" : "minecraft:air");
        Simulation sim = new Simulation(world);
        List<SimBody> crew = new ArrayList<>();
        for (int i = 0; i < bodies; i++) {
            crew.add(sim.addBody("bot" + i, new Cell(-4, 64, 2 * i), Map.of()).creative(true));
        }
        sim.hub().onError((failed, where, error) -> {
            System.out.println("ERROR in " + where);
            error.printStackTrace(System.out);
        });
        Map<String, Object> done = null;
        if (left != null && Files.exists(left)) {
            Map<Cell, String> other = new HashMap<>();
            for (String line : read(left)) {
                String[] at = line.split(" ")[0].split(",");
                other.put(new Cell(Integer.parseInt(at[0]), Integer.parseInt(at[1]), Integer.parseInt(at[2])),
                        line.contains(" ") ? line.split(" ")[1] : "minecraft:air");
            }
            Halves.mend(targets).forEach((cell, state) -> world.set(cell, other.getOrDefault(cell, state)));
            done = load(Path.of(left + ".done"));
        }
        CreativeBuildJob job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets, data, world.entities())
                .within(Integer.getInteger("bench.slice", 20) * 1_000_000L).clickEvery(Integer.getInteger("bench.click", 1));
        if (done != null) {
            job.goOn(done);
        }
        world.listen(job.changes());
        sim.start(job);
        Path out = System.getProperty("bench.out") != null ? Path.of(System.getProperty("bench.out")) : left;
        long[] took = new long[limit];
        int[] at = System.getProperty("bench.clock") == null ? null : Arrays.stream(System.getProperty("bench.clock").split(",")).mapToInt(Integer::parseInt).toArray();
        Cell clock = at == null ? null : new Cell(at[0], at[1], at[2]);
        Map<String, Integer> doing = new TreeMap<>();
        int ticks = 0;
        int moved = 0;
        Object last = null;
        int[] shares = {50, 90, 98};
        int[] reached = new int[shares.length];
        for (; ticks < limit && !job.status().terminal(); ticks++) {
            if (clock != null) {
                world.set(clock, "minecraft:observer[facing=north,powered=" + (ticks % 4 < 2) + "]");
            }
            long began = System.nanoTime();
            sim.step();
            took[ticks] = System.nanoTime() - began;
            CrewTest.apart(crew);
            if (Boolean.getBoolean("bench.one") && ticks % 5 == 0) {
                System.out.println("ONE " + ticks + " " + crew.get(3).pose().cell() + " " + ((Map<?, ?>) job.snapshot().get("bodies")).get("bot3") + " " + job.focusOf("bot3"));
            }
            if (Boolean.getBoolean("bench.end") && ticks % Integer.getInteger("bench.each", 5) == 0 && job.snapshot().get("pending") instanceof Integer few && few <= 40) {
                System.out.println("END " + ticks + " " + job.left() + " " + crew.stream().map(b -> b.id() + " " + ((Map<?, ?>) ((Map<?, ?>)
                        job.snapshot().get("bodies")).get(b.id())).get("state") + " " + job.focusOf(b.id())).toList());
            }
            if (Boolean.getBoolean("bench.bodies") && ticks % 100 == 0) {
                System.out.println("AT " + ticks + " " + job.snapshot());
            }
            if (ticks % 10_000 == 9_999 && out != null && !out.equals(left)) {
                keep(out, targets, world, job);
            }
            Object right = job.snapshot().get("done");
            moved = right.equals(last) ? moved : ticks;
            last = right;
            for (int i = 0; i < shares.length; i++) {
                if (reached[i] == 0 && ((Number) right).longValue() * 100 >= shares[i] * ((Number) job.snapshot().get("total")).longValue()) {
                    reached[i] = ticks;
                }
            }
            if (ticks - moved >= 1500 && ticks - moved < 1600 && ticks % 5 == 0) {
                System.out.println("STILL " + ticks + " " + crew.stream().map(b -> b.id() + " " + b.pose().cell() + " "
                        + job.focusOf(b.id())).toList());
            }
            if (ticks % 1000 == 0) {
                Map<String, Object> now = job.snapshot();
                System.out.println("x" + bodies + " " + ticks + " done " + now.get("done") + " pending " + now.get("pending") + " " + doing
                        + " " + job.waits());
                doing.clear();
            }
            if (ticks % 20 == 0) {
                ((Map<String, Map<String, Object>>) job.snapshot().get("bodies")).values()
                        .forEach(b -> doing.merge(b.get("state").toString().split(" ")[0], 1, Integer::sum));
            }
        }
        if (out != null && !(out.equals(left) && Files.exists(left))) {
            keep(out, targets, world, job);
        }
        Halves.mend(targets).entrySet().stream().filter(e -> !BlockMatch.matches(e.getValue(), world.state(e.getKey()))).limit(40)
                .forEach(e -> System.out.println("LEFT " + name(e.getKey()) + " " + e.getValue() + " has " + world.state(e.getKey())
                        + " " + ((Map<?, ?>) job.snapshot().get("failed")).get(name(e.getKey()))));
        Map<String, Integer> spent = new java.util.LinkedHashMap<>();
        ((Map<String, Map<String, Object>>) job.snapshot().get("bodies")).values()
                .forEach(b -> ((Map<String, Integer>) b.get("ticks")).forEach((what, n) -> spent.merge(what, n, Integer::sum)));
        int all = spent.entrySet().stream().filter(e -> !List.of("of_detours", "flights").contains(e.getKey())).mapToInt(Map.Entry::getValue).sum();
        spent.forEach((what, n) -> System.out.printf("SPENT x%d %-10s %9d %5.1f%%%n", bodies, what, n, 100. * n / all));
        System.out.println("REACHED x" + bodies + " 50, 90 and 98% after " + Arrays.toString(reached) + " ticks, all after " + ticks);
        System.out.println("WAITS " + job.waits());
        System.out.println("ITSOWN " + job.movedByThemselves());
        System.out.println("GIVEN UP " + job.snapshot().get("failed"));
        System.out.println("WORST ticks " + java.util.stream.IntStream.range(0, ticks).boxed()
                .sorted(java.util.Comparator.comparingLong(i -> -took[i])).limit(8).toList());
        long[] sorted = Arrays.copyOfRange(took, Math.min(20, ticks), ticks);
        Arrays.sort(sorted);
        Map<String, Object> end = job.snapshot();
        return String.format("BENCH x%d %s: %d ticks, %s of %s done; ms per tick: first %.0f mean %.1f p95 %.1f p99 %.1f most %.1f; %s; failed %d",
                bodies, job.status(), ticks, end.get("done"), end.get("total"), took[0] / 1e6,
                Arrays.stream(sorted).average().orElse(0) / 1e6, sorted[sorted.length * 95 / 100] / 1e6,
                sorted[sorted.length * 99 / 100] / 1e6, sorted[sorted.length - 1] / 1e6, doing,
                ((Map<?, ?>) end.get("failed")).size());
    }
}
