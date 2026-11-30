package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.world.Box;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class BenchTest {
    /** One 4-cell dirt box, bodies stand beside it. */
    private static final Scenario SMALL = new Scenario() {
        @Override public String name() { return "small"; }

        @Override
        public Simulation build(int bodies) {
            Simulation sim = T.flat();
            Box box = new Box(c(8, 1, 2), c(9, 1, 3));
            sim.world().fill(box, T.DIRT);
            for (int i = 0; i < bodies; i++) sim.addBody("b" + i, c(5, 1, i), T.items("minecraft:iron_shovel", 1));
            sim.start(new ClearBoxJob("clear", sim.world(), List.of(box)));
            return sim;
        }

        @Override public long maxTicks() { return 1000; }
    };

    /** A job that never ends: the run hits maxTicks. */
    private static final Scenario ENDLESS = new Scenario() {
        @Override public String name() { return "endless"; }

        @Override
        public Simulation build(int bodies) {
            Simulation sim = T.flat();
            sim.start(new T.ProbeJob("forever", t -> {}));
            return sim;
        }

        @Override public long maxTicks() { return 20; }
    };

    private static String[] cli(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Bench.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
            new PrintStream(err, true, StandardCharsets.UTF_8));
        return new String[] {String.valueOf(code), out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8)};
    }

    @Test
    void rowsFollowTheRequestedCountsAndSpeedupIsOverOneBody() {
        Bench.Result r = Bench.run(SMALL, 1, 2);
        assertEquals("small", r.scenario());
        assertEquals(List.of(1, 2), r.rows().stream().map(Bench.Row::bodies).toList());
        assertEquals(1.0, r.speedup(1));
        assertTrue(r.speedup(2) > 1.0, r.table());
        Bench.Row two = r.rows().get(1);
        assertTrue(two.done());
        assertEquals(two.speedup() / 2, two.efficiency(), 1e-12);
        assertEquals(two.ticks() / 20.0, two.seconds(), 1e-12);
        assertEquals(r.table(), r.toString());
        assertThrows(IllegalArgumentException.class, () -> r.speedup(3));
    }

    @Test
    void theBaselineIsMeasuredOnTheSideWhenOneIsNotRequested() {
        Bench.Result all = Bench.run(SMALL, 1, 2);
        Bench.Result onlyTwo = Bench.run(SMALL, 2);
        assertEquals(1, onlyTwo.rows().size());
        assertEquals(all.speedup(2), onlyTwo.speedup(2));
    }

    @Test
    void aRunThatDoesNotFinishHasNoSpeedup() {
        Bench.Result r = Bench.run(ENDLESS, 1, 2);
        for (Bench.Row row : r.rows()) {
            assertFalse(row.done());
            assertEquals(20, row.ticks());
            assertEquals(0.0, row.speedup());
        }
    }

    @Test
    void badCountsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> Bench.run(SMALL));
        assertThrows(IllegalArgumentException.class, () -> Bench.run(SMALL, 0));
    }

    @Test
    void theTableLeadsWithTheSummaryThenOneBodyTablePerRow() {
        String[] lines = Bench.run(SMALL, 1, 2).table().split("\n");
        assertEquals("scenario small", lines[0]);
        assertEquals("bodies   ticks  seconds done  speedup efficiency", lines[1]);
        assertTrue(lines[2].matches("\\s+1\\s+\\d+\\s+\\d+\\.\\d true\\s+1\\.00\\s+1\\.00"), lines[2]);
        assertTrue(lines[3].matches("\\s+2\\s+\\d+\\s+\\d+\\.\\d true\\s+\\d\\.\\d\\d\\s+\\d\\.\\d\\d"), lines[3]);
        assertEquals("", lines[4]);
        assertEquals("1 bodies:", lines[5]);
        assertTrue(lines[6].startsWith("  body"), lines[6]);
    }

    @Test
    void jsonNestsEachRowsResultInAStableOrder() {
        Bench.Result r = Bench.run(SMALL, 1, 2);
        JsonObject root = JsonParser.parseString(r.json()).getAsJsonObject();
        assertEquals(List.of("scenario", "rows"), List.copyOf(root.keySet()));
        JsonArray rows = root.getAsJsonArray("rows");
        assertEquals(2, rows.size());
        JsonObject row = rows.get(1).getAsJsonObject();
        assertEquals(List.of("bodies", "ticks", "seconds", "done", "speedup", "efficiency", "result"),
            List.copyOf(row.keySet()));
        assertEquals(2, row.get("bodies").getAsInt());
        assertEquals(JsonParser.parseString(r.rows().get(1).result().json()), row.get("result"));
    }

    @Test
    void theSameScenarioTwiceGivesIdenticalJson() {
        for (String name : DemoScenarios.names()) {
            assertEquals(Bench.run(DemoScenarios.named(name), 1, 2, 3).json(),
                Bench.run(DemoScenarios.named(name), 1, 2, 3).json(), name);
        }
    }

    @Test
    void theCommandLinePrintsATableOrJson() {
        String[] table = cli("clear-queue", "1,2");
        assertEquals("0", table[0]);
        assertTrue(table[1].startsWith("scenario clear-queue\n"), table[1]);
        assertEquals("", table[2]);
        String[] json = cli("clear-queue", "--json");
        assertEquals("0", json[0]);
        JsonObject root = JsonParser.parseString(json[1]).getAsJsonObject();
        assertEquals(3, root.getAsJsonArray("rows").size());
        assertEquals(1, JsonParser.parseString(cli("--json", "clear-queue", "1")[1]).getAsJsonObject()
            .getAsJsonArray("rows").size());
    }

    @Test
    void badArgumentsPrintUsageAndExitTwo() {
        for (String[] args : new String[][] {
            {}, {"--json"}, {"nope"}, {"clear-far", "1,x"}, {"clear-far", "0"}, {"clear-far", "1", "2"}}) {
            String[] r = cli(args);
            assertEquals("2", r[0], String.join(" ", args));
            assertEquals("", r[1]);
            assertTrue(r[2].contains("usage: Bench <scenario>"), r[2]);
        }
        assertTrue(cli("nope")[2].contains("unknown scenario 'nope'"));
        assertTrue(cli("clear-far", "1,x")[2].contains("bad body counts '1,x'"));
    }
}
