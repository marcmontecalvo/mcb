package com.vulpine.mcb.core.arena.series;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SeriesDeskTest {
    private final FakeField field = new FakeField();
    private final List<String> faults = new ArrayList<>();
    private final List<JsonObject> checked = new ArrayList<>();
    private final SeriesDesk desk = new SeriesDesk(field, checked::add, (id, fault) -> faults.add(id + " " + fault.getMessage()));

    @BeforeEach
    void people() {
        field.bot("MCBot");
        field.match = SeriesSpecTest.json("{'mode':'waves','state':'running','ticks':0,'wave_index':0,'waves':2,"
                + "'participants':[{'name':'MCBot','alive':true}]}");
    }

    private JsonObject ask(String request) { return desk.answer(SeriesSpecTest.json(request)); }

    private JsonObject begin(String id, String arena) {
        return ask("{'do':'start','id':'" + id + "','bots':['MCBot'],'matches':2,"
                + "'match':{'name':'" + arena + "','mode':'waves','waves':[{}],'participants':['MCBot']}}");
    }

    private String refused(String request) {
        return assertThrows(Field.Refused.class, () -> ask(request)).getMessage();
    }

    @Test
    void aSeriesStartsRunsAndIsReadById() {
        assertEquals("running", Json.text(begin("s1", "pit"), "state"));
        assertEquals("pit", Json.text(checked.getFirst(), "name"), "the match was checked before anything was started");
        desk.tick();
        var now = ask("{'do':'status','id':'s1'}");
        assertEquals("pit", Json.text(now, "arena"));
        assertEquals(1, field.starts.size());
        assertNull(desk.hunting(), "the bots are sent in on the next tick");
        assertTrue(ask("{'do':'hunting'}").get("hunting").isJsonNull());
        desk.tick();
        assertEquals("m-s1-1", Json.text(desk.hunting(), "match_id"));
        assertEquals(desk.hunting(), ask("{'do':'hunting'}").get("hunting"));
    }

    @Test
    void theCursorsLeaveOutWhatWasRead() {
        begin("s1", "pit");
        ask("{'do':'stop','id':'s1'}");
        desk.tick();
        var all = ask("{'do':'status','id':'s1'}");
        int notes = all.get("next_note").getAsInt();
        var rest = ask("{'do':'status','id':'s1','next_note':" + notes + ",'next_row':" + all.get("next_row").getAsInt() + "}");
        assertEquals(0, rest.getAsJsonArray("notes").size());
        assertEquals(0, rest.getAsJsonArray("rows").size());
    }

    @Test
    void anArenaRunsOneSeriesAtATimeAndKeepsItsLast() {
        begin("s1", "pit");
        assertEquals("series_running: pit runs series s1",
                assertThrows(Field.Refused.class, () -> begin("s2", "pit")).getMessage());
        assertEquals("stopped", Json.text(ask("{'do':'stop','id':'s1','why':'enough'}"), "state"));
        assertEquals("enough", Json.text(ask("{'do':'status','id':'s1'}"), "error"));
        begin("s2", "pit");
        assertEquals("unknown_series: s1", refused("{'do':'status','id':'s1'}"));
        assertEquals("running", Json.text(ask("{'do':'status','id':'s2'}"), "state"));
    }

    @Test
    void stoppingAnArenaEndsItsSeriesWhateverItIsDoing() {
        assertFalse(desk.end("pit", "stopped"), "no series there");
        begin("s1", "pit");
        begin("s2", "vault");
        assertTrue(desk.end("pit", "stopped"));
        assertEquals("stopped", Json.text(ask("{'do':'status','id':'s1'}"), "state"));
        assertEquals("running", Json.text(ask("{'do':'status','id':'s2'}"), "state"));
        assertFalse(desk.end("pit", "stopped"), "it is over already");
        begin("s3", "pit");
    }

    @Test
    void anIdIsUsedOnce() {
        begin("s1", "pit");
        assertEquals("series_exists: s1", assertThrows(Field.Refused.class, () -> begin("s1", "vault")).getMessage());
    }

    @Test
    void aBadRequestSaysWhatIsWrongWithIt() {
        for (var bad : List.of("{'do':'dance'}", "{'do':'hunting','id':'s1'}", "{}", "{'do':'status'}", "{'do':'stop','id':5}",
                "{'do':'status','id':'s1','next_note':'x'}", "{'do':'status','id':'s1','more':1}", "{'do':'start','id':'s1'}")) {
            assertThrows(IllegalArgumentException.class, () -> ask(bad), bad);
        }
    }

    @Test
    void aMatchTheArenaWouldRefuseStartsNoSeries() {
        var strict = new SeriesDesk(field, start -> { throw new Field.Refused("bad_request: no such mode"); }, (id, fault) -> { });
        var request = SeriesSpecTest.json("{'do':'start','id':'s1','match':{'name':'pit','mode':'waves','waves':[{}],'participants':['MCBot']}}");
        assertThrows(Field.Refused.class, () -> strict.answer(request));
        assertThrows(Field.Refused.class, () -> strict.answer(SeriesSpecTest.json("{'do':'status','id':'s1'}")));
    }

    @Test
    void aFaultEndsItsSeriesAndNotTheServer() {
        begin("s1", "pit");
        begin("s2", "vault");
        field.fault = new IllegalStateException("boom");
        desk.tick();
        assertEquals(List.of("s1 boom", "s2 boom"), faults);
        field.fault = null;
        desk.tick();
        var after = ask("{'do':'status','id':'s1'}");
        assertEquals("failed", Json.text(after, "state"));
        assertTrue(Json.text(after, "error").startsWith("internal: "), Json.text(after, "error"));
        assertNull(desk.hunting());
    }

    @Test
    void stepsAndReadyReachTheSeries() {
        field.join("Ann");
        ask("{'do':'start','id':'s1','wait_first':true,'match':{'name':'pit','mode':'waves','waves':[{}],'participants':['Ann']}}");
        desk.tick();
        assertEquals(0, field.starts.size());
        desk.heard("ann");
        desk.step("no-such-job", new JsonObject());
        for (int i = 0; i < 25; i++) desk.tick();
        assertEquals(1, field.starts.size());
    }
}
