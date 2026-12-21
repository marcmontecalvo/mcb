package com.vulpine.mcb.core.arena.series;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SeriesSpecTest {
    static JsonObject json(String text) { return JsonParser.parseString(text.replace('\'', '"')).getAsJsonObject(); }

    static SeriesSpec spec(String text) { return SeriesSpec.parse(json(text)); }

    @Test
    void theLeastItNeeds() {
        var s = spec("{'do':'start','id':'s1','match':{'name':'duel','mode':'waves','participants':['Ann']}}");
        assertEquals("s1", s.id());
        assertEquals("duel", s.arena());
        assertEquals(List.of("Ann"), s.people());
        assertNull(s.teams());
        assertNull(s.kit());
        assertEquals(1, s.matches());
        assertFalse(s.waitFirst());
        assertEquals(900 * 20, s.readyTicks());
        assertEquals(600 * 20, s.timeoutTicks());
        assertTrue(s.bots().isEmpty());
    }

    @Test
    void theBotsAreThePlayersOfThoseNamesHoweverTheyAreSpelled() {
        var s = spec("{'id':'s','match':{'name':'a','mode':'teams','teams':{'red':['Ann','mcbot'],'blue':['Ben']}},"
                + "'bots':['MCBot','Elsewhere'],'solo':['red'],'ops':{'Ann':true},'matches':3,'wait_first':true,"
                + "'ready_timeout_s':30,'timeout_s':12.5}");
        assertEquals(List.of("Ann", "mcbot", "Ben"), s.people());
        assertEquals(List.of("mcbot"), s.bots());
        assertEquals(List.of("Ann", "Ben"), s.humans());
        assertEquals("red", s.teamOf("MCBOT"));
        assertNull(s.teamOf("Nobody"));
        assertEquals(List.of("red"), s.solo());
        assertTrue(s.waitFirst());
        assertEquals(600, s.readyTicks());
        assertEquals(250, s.timeoutTicks());
    }

    @Test
    void theModDressesEveryoneWithKitsAndTheRoleHoldersWithRoles() {
        var kits = spec("{'id':'s','match':{'name':'a','mode':'waves','participants':['Ann','Ben'],'kits':{'mode':'same'}}}");
        assertTrue(kits.planned("ann") && kits.planned("Ben"));
        var roles = spec("{'id':'s','match':{'name':'a','mode':'waves','participants':['Ann','Ben'],'roles':{'players':{'Ben':'medic'},'preset':'raid'}}}");
        assertFalse(roles.planned("Ann"));
        assertTrue(roles.planned("ben"));
        assertEquals("medic", roles.roles().get("Ben"));
    }

    @Test
    void theStartOfAMatchSaysWhichOfTheSeriesItIsAndWhetherTheKitIsTheirOwn() {
        var own = spec("{'id':'s9','match':{'name':'a','mode':'waves','participants':['Ann']},'matches':3}").start(2);
        assertEquals(json("{'id':'s9','match':2,'of':3}"), own.getAsJsonObject("series"));
        assertTrue(own.get("keep_inventory").getAsBoolean());
        var given = spec("{'id':'s9','match':{'name':'a','mode':'waves','participants':['Ann']},'kit':[{'item':'minecraft:bow'}]}");
        assertFalse(given.start(1).get("keep_inventory").getAsBoolean());
        assertEquals(1, given.kit().size());
        assertEquals(Set.of("name", "mode", "participants", "series", "keep_inventory"), given.start(1).keySet());
        assertFalse(given.match().has("series"));
    }

    @Test
    void theOneSideOfAMatchWithoutTeamsPlaysSoloAsCoop() {
        var s = spec("{'id':'s','match':{'name':'a','mode':'waves','participants':['MCBot']},'bots':['MCBot'],'solo':['coop']}");
        assertEquals(List.of("coop"), s.solo());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{'match':{'name':'a','mode':'waves'}}",
        "{'id':'','match':{'name':'a','mode':'waves'}}",
        "{'id':'s'}",
        "{'id':'s','match':[]}",
        "{'id':'s','match':{'mode':'waves'}}",
        "{'id':'s','match':{'name':'a'}}",
        "{'id':'s','match':{'name':'a','mode':'waves','series':{}}}",
        "{'id':'s','match':{'name':'a','mode':'waves','keep_inventory':true}}",
        "{'id':'s','match':{'name':'a','mode':'waves','participants':'Ann'}}",
        "{'id':'s','match':{'name':'a','mode':'waves'},'matches':0}",
        "{'id':'s','match':{'name':'a','mode':'waves'},'matches':1001}",
        "{'id':'s','match':{'name':'a','mode':'waves'},'matches':'two'}",
        "{'id':'s','match':{'name':'a','mode':'waves'},'timeout_s':0}",
        "{'id':'s','match':{'name':'a','mode':'waves'},'ready_timeout_s':'x'}",
        "{'id':'s','match':{'name':'a','mode':'waves'},'kit':{}}",
        "{'id':'s','match':{'name':'a','mode':'waves'},'bots':[3]}",
        "{'id':'s','match':{'name':'a','mode':'waves'},'ops':{'Ann':'yes'}}",
        "{'id':'s','match':{'name':'a','mode':'waves'},'wait_first':1}",
        "{'id':'s','match':{'name':'a','mode':'waves'},'speed':2}",
        "{'id':'s','match':{'name':'a','mode':'teams','teams':[]}}",
        "{'id':'s','match':{'name':'a','mode':'teams','teams':{'red':'Ann'}}}",
        "{'id':'s','match':{'name':'a','mode':'teams','teams':{'red':['Ann']}},'solo':['green']}",
        "{'id':'s','match':{'name':'a','mode':'teams','teams':{'red':['Ann']}},'solo':['coop']}",
        "{'id':'s','match':{'name':'a','mode':'waves','participants':['Ann']},'solo':['red']}",
    })
    void whatMakesNoSenseIsRefused(String text) {
        assertThrows(IllegalArgumentException.class, () -> spec(text));
    }
}
