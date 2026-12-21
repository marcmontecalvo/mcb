package com.vulpine.mcb.core.arena.series;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** What the Python driver made of the same steps, jobs and rows (series_rows.json.gz, recorded before it was deleted). */
class SeriesGoldenTest {
    private static final JsonObject FILE = Golden.files().json("arena/series_rows.json.gz").getAsJsonObject();

    @Test
    void aBotsRowIsTheRecordedOne() {
        int n = 0;
        for (var e : FILE.getAsJsonArray("bots")) {
            var c = e.getAsJsonObject();
            var tally = new BotTally();
            var lives = new ArrayList<Field.Job>();
            var ids = new TreeSet<String>();
            for (var run : c.getAsJsonArray("runs")) {
                var job = run.getAsJsonArray().get(1).getAsJsonObject();
                ids.add(run.getAsJsonArray().get(0).getAsString());
                lives.add(new Field.Job(job.get("state").getAsString(), Json.text(job, "error"), job.getAsJsonObject("result")));
            }
            for (var step : c.getAsJsonArray("steps")) {
                if (ids.contains(step.getAsJsonArray().get(0).getAsString())) tally.step(step.getAsJsonArray().get(1).getAsJsonObject());
            }
            for (var h : c.getAsJsonArray("healths")) if (!h.isJsonNull()) tally.health(h.getAsDouble());
            same("bot " + n++, c.get("row"), tally.row(lives, Json.text(c, "team"), c.getAsJsonObject("match"), Json.text(c, "outcome")));
        }
        assertEquals(80, n);
    }

    @Test
    void severalBotsAddUpAsRecorded() {
        for (var e : FILE.getAsJsonArray("totals")) {
            var per = new LinkedHashMap<String, JsonObject>();
            e.getAsJsonObject().getAsJsonObject("per").entrySet().forEach(b -> per.put(b.getKey(), b.getValue().getAsJsonObject()));
            same("totals", e.getAsJsonObject().get("totals"), BotTally.totals(per));
        }
    }

    @Test
    void theSummaryAndTheLinesAreTheRecordedOnes() {
        int n = 0;
        for (var e : FILE.getAsJsonArray("series")) {
            var c = e.getAsJsonObject();
            var rows = new ArrayList<JsonObject>();
            c.getAsJsonArray("rows").forEach(r -> rows.add(r.getAsJsonObject()));
            same("series " + n, c.get("summary"), SeriesSummary.of(rows));
            for (int i = 0; i < rows.size(); i++) {
                // The old line said "None" of what nobody knew: a length, the waves passed, a reason.
                var line = c.getAsJsonArray("lines").get(i).getAsString().replace(" in Nones", "").replace("None/", "?/").replace(" (None)", "");
                assertEquals(line, SeriesSummary.line(i + 1, rows.size(), rows.get(i)));
            }
            n++;
        }
        assertEquals(60, n);
    }

    @Test
    void theWorstHurtComesFirst() {
        var row = new JsonObject();
        var hurt = new JsonObject();
        hurt.addProperty("fall", 1.5);
        hurt.addProperty("Ann", 9);
        row.addProperty("outcome", "lost");
        row.add("hurt_by", hurt);
        assertEquals(List.of("Ann", "fall"), List.copyOf(SeriesSummary.of(List.of(row)).getAsJsonObject("hurt_by").keySet()));
    }

    /** Equal by value: 3 is 3.0, and a field that is null is a field left out. */
    static void same(String where, JsonElement want, JsonElement got) {
        boolean none = want == null || want.isJsonNull();
        if (none || got == null || got.isJsonNull()) {
            assertEquals(none ? null : want, got == null || got.isJsonNull() ? null : got, where);
        } else if (want.isJsonObject() && got.isJsonObject()) {
            var keys = new TreeSet<>(want.getAsJsonObject().keySet());
            keys.addAll(got.getAsJsonObject().keySet());
            for (var k : keys) same(where + "." + k, want.getAsJsonObject().get(k), got.getAsJsonObject().get(k));
        } else if (want.isJsonArray() && got.isJsonArray()) {
            assertEquals(want.getAsJsonArray().size(), got.getAsJsonArray().size(), where);
            for (int i = 0; i < want.getAsJsonArray().size(); i++) same(where + "[" + i + "]", want.getAsJsonArray().get(i), got.getAsJsonArray().get(i));
        } else if (want.getAsJsonPrimitive().isNumber()) {
            assertEquals(want.getAsDouble(), got.getAsDouble(), 1e-9, where);
        } else {
            assertEquals(want, got, where);
        }
    }
}
