package com.vulpine.mcb.core.arena.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class LobbyHostTest {
    private double now = 1000;
    private final FakeStage stage = new FakeStage();
    private int matches;
    private final LobbyHost host = new LobbyHost("L1", List.of(new LobbyMap("crossroads", List.of("red", "blue"), 4, 16)),
        FakeStage.presets(), new FakeShelf(new LinkedHashMap<>()), stage, () -> "g" + ++matches, () -> now);

    private static JsonObject json(String text) { return JsonParser.parseString(text.replace('\'', '"')).getAsJsonObject(); }

    private JsonObject report(String text) { return host.report(json(text)); }

    private String act(String payload) { return host.lobby().act("Ann", json(payload), true).get("message").getAsString(); }

    private LobbyState state() { return LobbyState.parse(host.lobby().snapshot()); }

    private JsonObject bot() { return host.lobby().snapshot().getAsJsonObject("bots").getAsJsonObject("default"); }

    private void after(double seconds) {
        now += seconds;
        host.tick();
    }

    @Test void aBotIsOrderedUntilTheHostSaysItIsDone() {
        assertEquals(json("{'lobby':'L1','orders':[]}"), report("{'bots':[]}"));
        act("{'action':'bot_add','team':'red'}");
        var order = "{'lobby':'L1','orders':[{'seq':1,'do':'add','id':'default','name':'MCBot'}]}";
        assertEquals(json(order), report("{'lobby':'L1','done':0,'bots':[]}"));
        assertEquals(json(order), report("{'lobby':'L1','done':0,'bots':[]}"), "a lost answer loses nothing");
        assertEquals("connecting", bot().get("status").getAsString());
        assertEquals(json("{'lobby':'L1','orders':[]}"), report("{'lobby':'L1','done':1,'bots':[{'id':'default','ready':true}]}"));
        after(0);
        assertEquals("connected", bot().get("status").getAsString());
    }

    @Test void theHostIsToldOfNewWorkOnce() {
        report("{'bots':[]}");
        assertNull(host.waiting());
        act("{'action':'bot_add','team':'red'}");
        assertEquals("1", host.waiting());
        act("{'action':'bot_add','team':'blue'}");
        assertEquals("2", host.waiting());
        report("{'lobby':'L1','done':2,'bots':[]}");
        assertNull(host.waiting());
    }

    @Test void whatAHostDidForAnotherLobbyDoesNotCountHere() {
        report("{'bots':[]}");
        act("{'action':'bot_add','team':'red'}");
        assertEquals(1, report("{'lobby':'L0','done':57,'bots':[]}").getAsJsonArray("orders").size());
    }

    @Test void onlyTheLatestOrderForABotStands() {
        report("{'bots':[{'id':'default','ready':true},{'id':'other','ready':true}]}");
        assertNull(host.restart("default", "Rex"));
        assertEquals(List.of(new Fleet.Row("other", true, null), new Fleet.Row("default", false, null)), host.rows());
        host.remove("default");
        assertEquals(List.of(new Fleet.Row("other", true, null)), host.rows());
        assertEquals(json("{'lobby':'L1','orders':[{'seq':2,'do':'remove','id':'default','name':null}]}"),
            report("{'lobby':'L1','bots':[]}"));
    }

    @Test void aBotThatCannotStartSaysWhyAndCanBeTriedAgain() {
        report("{'bots':[]}");
        act("{'action':'bot_add','team':'red'}");
        report("{'lobby':'L1','done':1,'bots':[{'id':'default','ready':false,'error':'no free account'}]}");
        after(1);
        assertEquals("failed", bot().get("status").getAsString());
        assertEquals("no free account", bot().get("error").getAsString());
        assertEquals("Retried MCBot: connecting.", act("{'action':'bot_retry','bot':'MCBot'}"));
        assertEquals(1, report("{'lobby':'L1','done':1,'bots':[]}").getAsJsonArray("orders").size());
    }

    @Test void withoutAHostABotFailsWithTheReason() {
        assertTrue(act("{'action':'bot_add','team':'red'}").endsWith("(Warning: MCBot failed: " + LobbyHost.NO_HOST + ")"));
        report("{'bots':[]}");
        assertNull(host.add("mcbot2", "MCBot2"));
        now += LobbyHost.GONE + 1;
        assertEquals(List.of(), host.rows());
        assertEquals(LobbyHost.NO_HOST, host.add("mcbot2", "MCBot2"));
        host.remove("mcbot2");
        assertEquals("remove", report("{'bots':[]}").getAsJsonArray("orders").get(0).getAsJsonObject().get("do").getAsString());
    }

    @Test void theHostsNamesCountOnceItHasNothingLeftToDo() {
        report("{'bots':[],'names':{'default':'Rex'}}");
        act("{'action':'bot_add','team':'red'}");
        assertEquals("Rex", bot().get("name").getAsString());
        act("{'action':'bot_rename','bot':'Rex','name':'Max'}");
        report("{'lobby':'L1','done':0,'bots':[],'names':{'default':'Rex'}}");
        assertEquals("Max", bot().get("name").getAsString());
        report("{'lobby':'L1','done':2,'bots':[],'names':{'default':'Max'}}");
        assertEquals("Max", bot().get("name").getAsString());
        report("{'lobby':'L1','done':2,'bots':[]}");
        assertEquals("Max", bot().get("name").getAsString());
    }

    /** Ann and Ben ready up and the countdown runs out. */
    private void start() {
        join();
        after(LobbyRounds.COUNTDOWN + 1);
        assertTrue(host.lobby().running());
    }

    private void join() {
        host.lobby().act("Ann", json("{'action':'join','team':'red'}"), false);
        host.lobby().act("Ben", json("{'action':'join','team':'blue'}"), false);
        host.lobby().act("Ann", json("{'action':'ready'}"), false);
        host.lobby().act("Ben", json("{'action':'ready'}"), false);
    }

    @Test void aMatchIsPlayedByTheServerWithoutAHostAndEndsWithItsResults() {
        start();
        assertEquals("g1", stage.series.get("id").getAsString());
        assertNull(host.waiting(), "the host has nothing to do with it");
        after(LobbyHost.GONE + 1);
        assertTrue(host.lobby().running());
        stage.ends("{'outcome':'won','winner':'red'}");
        after(1);
        assertEquals(LobbyState.Phase.RECAP, state().phase());
        assertEquals("red", host.lobby().snapshot().getAsJsonObject("last_recap").get("winner").getAsString());
        after(1);
        assertEquals(LobbyState.Phase.RECAP, state().phase());
    }

    @Test void theNextMatchIsANewOne() {
        start();
        stage.ends("{'outcome':'won','winner':'red'}");
        after(1);
        stage.now = json("{'state':'running','rows':[]}");
        for (var name : List.of("Ann", "Ben")) host.lobby().act(name, json("{'action':'rematch'}"), false);
        after(LobbyRounds.COUNTDOWN + 1);
        assertTrue(host.lobby().running());
        assertEquals("g2", stage.series.get("id").getAsString());
    }

    private void failed(String why) {
        assertEquals(LobbyState.Phase.OPEN, state().phase());
        assertEquals(why, host.lobby().snapshot().get("last_start_error").getAsString());
    }

    @Test void aMatchThatCannotRunReopensTheLobbyWithTheReason() {
        stage.refuseStart = FakeStage.refused("arena_busy: crossroads");
        join();
        after(LobbyRounds.COUNTDOWN + 1);
        failed("arena_busy: crossroads");
    }

    @Test void aReportThatMakesNoSenseIsRefused() {
        for (var bad : List.of("{}", "{'bots':[1]}", "{'bots':[{'ready':true}]}", "{'bots':[],'done':'x'}"))
            assertThrows(LobbyRefusal.class, () -> report(bad), bad);
    }
}
