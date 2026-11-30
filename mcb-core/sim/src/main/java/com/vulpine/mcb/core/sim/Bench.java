package com.vulpine.mcb.core.sim;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.job.JobStatus;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Runs one scenario with 1, 2, 3... bodies and reports the speedup over one body. Call
 * {@link #run} from a test with your own {@link Scenario}, or from the command line with a
 * built-in demo: {@code gradlew -p mcb-core :sim:bench --args="clear-far 1,2,3 [--json]"}.
 */
public final class Bench {
    private static final Gson GSON = new GsonBuilder().serializeNulls().create();
    private static final String USAGE =
        "usage: Bench <scenario> [counts, default 1,2,3] [--json]; scenarios: " + DemoScenarios.names();

    private Bench() {}

    /**
     * One row per body count, in the order given. Speedup is ticks of one body over ticks of N
     * (the 1-body run is made if it is not in {@code bodyCounts}); a run that did not end with
     * every job DONE has speedup 0.
     */
    public static Result run(Scenario scenario, int... bodyCounts) {
        if (bodyCounts.length == 0) throw new IllegalArgumentException("no body counts");
        List<Row> measured = new ArrayList<>();
        Row baseline = null;
        for (int n : bodyCounts) {
            if (n < 1) throw new IllegalArgumentException("body count must be at least 1: " + n);
            Row row = measure(scenario, n);
            if (n == 1 && baseline == null) baseline = row;
            measured.add(row);
        }
        // Not a requested row when 1 is absent, so it is measured on the side.
        if (baseline == null) baseline = measure(scenario, 1);
        List<Row> rows = new ArrayList<>();
        for (Row r : measured) {
            double speedup = baseline.done() && r.done() ? (double) baseline.ticks() / r.ticks() : 0;
            rows.add(new Row(r.bodies(), r.ticks(), r.done(), speedup, r.result()));
        }
        return new Result(scenario.name(), List.copyOf(rows));
    }

    private static Row measure(Scenario scenario, int bodies) {
        SimResult result = scenario.build(bodies).runJobs(scenario.maxTicks());
        boolean done = result.finished() && result.jobs().values().stream().allMatch(JobStatus.DONE.name()::equals);
        return new Row(bodies, result.ticks(), done, 0, result);
    }

    public record Row(int bodies, long ticks, boolean done, double speedup, SimResult result) {
        /** Speedup per body: 1.0 is linear. */
        public double efficiency() { return speedup / bodies; }

        /** Game seconds at 20 ticks per second. */
        public double seconds() { return ticks / 20.0; }
    }

    public record Result(String scenario, List<Row> rows) {
        /** The speedup measured for {@code bodies}; fails when that count was not run. */
        public double speedup(int bodies) {
            return rows.stream().filter(r -> r.bodies() == bodies).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("body count " + bodies + " was not run"))
                .speedup();
        }

        /** The summary table first, then each row's per-body table. */
        public String table() {
            List<String> lines = new ArrayList<>();
            lines.add("scenario " + scenario);
            lines.add(String.format(Locale.ROOT, "%6s %7s %8s %-5s %7s %10s",
                "bodies", "ticks", "seconds", "done", "speedup", "efficiency"));
            for (Row r : rows) {
                lines.add(String.format(Locale.ROOT, "%6d %7d %8.1f %-5s %7.2f %10.2f",
                    r.bodies(), r.ticks(), r.seconds(), r.done(), r.speedup(), r.efficiency()));
            }
            for (Row r : rows) {
                lines.add("");
                lines.add(r.bodies() + " bodies:");
                for (String line : r.result().table().split("\n")) lines.add("  " + line);
            }
            return String.join("\n", lines);
        }

        public String json() {
            List<Object> out = new ArrayList<>();
            for (Row r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("bodies", r.bodies());
                m.put("ticks", r.ticks());
                m.put("seconds", r.seconds());
                m.put("done", r.done());
                m.put("speedup", r.speedup());
                m.put("efficiency", r.efficiency());
                m.put("result", JsonParser.parseString(r.result().json()));
                out.add(m);
            }
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("scenario", scenario);
            root.put("rows", out);
            return GSON.toJson(root);
        }

        @Override
        public String toString() { return table(); }
    }

    /** {@code <scenario> [counts, default 1,2,3] [--json]}; scenarios: {@link DemoScenarios#names()}. */
    public static void main(String[] args) {
        int code = run(args, System.out, System.err);
        if (code != 0) System.exit(code);
    }

    /** The command line apart from {@code System.exit}, so tests can see the exit code. */
    static int run(String[] args, PrintStream out, PrintStream err) {
        boolean json = false;
        List<String> positional = new ArrayList<>();
        for (String a : args) {
            if (a.equals("--json")) json = true;
            else positional.add(a);
        }
        if (positional.isEmpty() || positional.size() > 2) return usage(err, null);
        Scenario scenario;
        try {
            scenario = DemoScenarios.named(positional.get(0));
        } catch (IllegalArgumentException e) {
            return usage(err, e.getMessage());
        }
        int[] counts = {1, 2, 3};
        if (positional.size() == 2) {
            try {
                counts = Arrays.stream(positional.get(1).split(",")).mapToInt(Integer::parseInt).toArray();
            } catch (NumberFormatException e) {
                return usage(err, "bad body counts '" + positional.get(1) + "'");
            }
            if (Arrays.stream(counts).anyMatch(n -> n < 1)) return usage(err, "body counts start at 1");
        }
        Result result = run(scenario, counts);
        out.println(json ? result.json() : result.table());
        return 0;
    }

    private static int usage(PrintStream err, String problem) {
        if (problem != null) err.println(problem);
        err.println(USAGE);
        return 2;
    }
}
