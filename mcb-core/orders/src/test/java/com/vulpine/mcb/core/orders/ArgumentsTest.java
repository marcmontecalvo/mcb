package com.vulpine.mcb.core.orders;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class ArgumentsTest {
    static JsonObject json(String text) { return JsonParser.parseString(text.replace('\'', '"')).getAsJsonObject(); }

    static void gives(String intent, String args, String clean) { assertEquals(json(clean), Arguments.check(intent, json(args)), intent + args); }

    static void refuses(String intent, String args, String saying) {
        var no = assertThrows(Refused.class, () -> Arguments.check(intent, json(args)), intent + args);
        assertTrue(no.getMessage().contains(saying), no.getMessage());
    }

    @Test
    void anUnknownIntentOrArgumentIsNamed() {
        refuses("dance", "{}", "Unknown intent 'dance'; use one of status, say");
        refuses("status", "{'verbose':true}", "Unknown argument 'verbose' for status");
        refuses("status", "{'when':'now'}", "Unknown argument");
        gives("status", "{}", "{}");
        assertEquals(new JsonObject(), Arguments.check("stop", null));
    }

    @Test
    void aWalkHasExactlyOneTarget() {
        gives("goto", "{'x':1,'y':64,'z':-3}", "{'target':{'pos':[1,64,-3]},'radius':2,'when':'now'}");
        gives("goto", "{'player':'Marc','radius':4}", "{'target':{'player':'Marc'},'radius':4,'when':'now'}");
        gives("goto", "{'place':' Home ','when':'next'}", "{'target':{'place':'home'},'radius':2,'when':'next'}");
        gives("guard", "{'place':'Gate','distance':5}", "{'target':{'place':'gate'},'distance':5,'when':'now'}");
        refuses("goto", "{}", "goto needs exactly one target");
        refuses("guard", "{'player':'Marc','place':'gate'}", "guard needs exactly one target");
        refuses("goto", "{'x':1,'z':2}", "give all of x, y and z");
        refuses("goto", "{'place':'!'}", "place must be a place name");
    }

    @Test
    void aWalkMayGoToAnotherDimension() {
        gives("goto", "{'dimension':'nether'}", "{'target':{'dimension':'minecraft:the_nether'},'radius':2,'when':'now'}");
        gives("goto", "{'dimension':' Overworld ','x':1,'y':64,'z':-3}",
                "{'target':{'pos':[1,64,-3],'dimension':'minecraft:overworld'},'radius':2,'when':'now'}");
        refuses("goto", "{'dimension':'end'}", "dimension must be one of overworld, nether");
        refuses("goto", "{'dimension':'nether','place':'home'}", "dimension goes with x/y/z or alone");
    }

    @Test
    void numbersAreWholeAndInRange() {
        for (String x : new String[] {"1.5", "true", "'1'", "99999999", "1e400"}) refuses("goto", "{'x':" + x + ",'y':64,'z':0}", "x must be an integer");
        refuses("goto", "{'x':0,'y':400,'z':0}", "y must be an integer from -64 to 320");
        refuses("goto", "{'place':'home','radius':9}", "radius must be");
        refuses("gather", "{'item':'oak_log','count':0}", "count must be an integer from 1 to 2304");
        refuses("gather", "{'item':'oak_log'}", "count must be");
        gives("gather", "{'item':'oak_log','count':16.0}", "{'item':'minecraft:oak_log','count':16,'when':'now'}");
        refuses("follow", "{'player':'Marc','distance':1}", "distance must be");
    }

    @Test
    void itemsAreIdsOrGroups() {
        for (var said : new String[][] {{"Oak_Log", "minecraft:oak_log"}, {"minecraft:cobblestone", "minecraft:cobblestone"},
                {"wood", "#minecraft:logs"}, {"Logs", "#minecraft:logs"}, {"log", "#minecraft:logs"}, {"plank", "#minecraft:planks"},
                {"planks", "#minecraft:planks"}, {"#minecraft:logs", "#minecraft:logs"}, {"#wool", "#minecraft:wool"}})
            assertEquals(said[1], Json.text(Arguments.check("gather", json("{'item':'" + said[0] + "','count':1}")), "item"));
        for (String bad : new String[] {"oak log", "othermod:thing", "#Not A Tag", "#othermod:logs", ""})
            refuses("gather", "{'item':'" + bad + "','count':1}", "item must be a Minecraft item id");
    }

    @Test
    void whenIsNowOrNext() {
        refuses("gather", "{'item':'dirt','count':1,'when':'later'}", "when must be");
        refuses("gather", "{'item':'dirt','count':1,'when':3}", "when must be");
        gives("follow", "{'player':'Marc'}", "{'player':'Marc','distance':3,'when':'now'}");
        refuses("follow", "{'player':'no spaces allowed'}", "player must be a player name");
    }

    @Test
    void aBuildHasANameAndMayHaveAPlace() {
        gives("build", "{'template':'house-small'}", "{'template':'house-small','origin':null,'rotation':0,'when':'now'}");
        gives("build", "{'template':'house-small','x':5,'y':64,'z':9,'rotation':90}",
                "{'template':'house-small','origin':[5,64,9],'rotation':90,'when':'now'}");
        for (String bad : new String[] {"../secrets", "a/b", "", "x".repeat(81)}) refuses("build", "{'template':'" + bad + "'}", "template must be");
        refuses("build", "{'template':'hut','rotation':45}", "rotation must be 0, 90, 180 or 270");
        refuses("build", "{'template':'hut','x':5}", "x, y and z");
    }

    @Test
    void whatIsSaidIsOneLine() {
        gives("say", "{'text':'hi'}", "{'text':'hi','to':null}");
        gives("say", "{'text':' hi\\nthere ','to':'Marc'}", "{'text':'hi there','to':'Marc'}");
        gives("team_say", "{'text':'  focus\\nBob! '}", "{'text':'focus Bob!'}");
        for (String bad : new String[] {"''", "' '", "3", "'" + "x".repeat(257) + "'"}) refuses("say", "{'text':" + bad + "}", "text must be 1 to 256");
    }

    @Test
    void placesAndJobsAreNamed() {
        gives("remember_place", "{'name':'Mine Entrance'}", "{'name':'mine entrance','pos':null}");
        gives("remember_place", "{'name':'base','x':1,'y':2,'z':3}", "{'name':'base','pos':[1,2,3]}");
        refuses("remember_place", "{'name':'!'}", "name must be");
        gives("job_status", "{'job_id':'j-1a2b3c'}", "{'job_id':'j-1a2b3c'}");
        refuses("job_status", "{'job_id':'no spaces'}", "job_id must be");
    }

    @Test
    void theGuardTakesHeartsAndRadii() {
        gives("defense", "{}", "{}");
        gives("defense", "{'floor_hearts':5}", "{'floor_health':10}");
        gives("defense", "{'floor_hearts':2.5,'threat_radius':16,'ally_radius':0,'base_radius':0}",
                "{'floor_health':5,'threat_radius':16,'ally_radius':0,'base_radius':0}");
        for (String bad : new String[] {"0", "10", "2.2", "'3'"}) refuses("defense", "{'floor_hearts':" + bad + "}", "floor_hearts must be");
        refuses("defense", "{'threat_radius':99}", "threat_radius must be");
    }

    @Test
    void anAttackHasExactlyOneFoe() {
        gives("attack", "{'player':'Bob'}", "{'target':{'player':'Bob'},'weapon':null,'when':'now'}");
        gives("attack", "{'mob':'Minecraft:Cow','weapon':'Iron_Sword','nearest_hostile':false,'when':'next'}",
                "{'target':{'mob':'minecraft:cow'},'weapon':'minecraft:iron_sword','when':'next'}");
        gives("attack", "{'nearest_hostile':true}", "{'target':{'nearest_hostile':true},'weapon':null,'when':'now'}");
        gives("attack", "{'arena':'vault'}", "{'target':{'arena':'vault'},'weapon':null,'when':'now'}");
        gives("attack", "{'arena':true}", "{'target':{'arena':true},'weapon':null,'when':'now'}");
        for (String none : new String[] {"{}", "{'nearest_hostile':false}", "{'player':'Marc','mob':'zombie'}",
                "{'mob':'zombie','nearest_hostile':true}", "{'arena':'vault','mob':'zombie'}"}) refuses("attack", none, "exactly one target");
        for (String bad : new String[] {"'Vault!'", "'" + "a".repeat(33) + "'", "false", "3"}) refuses("attack", "{'arena':" + bad + "}", "arena must be");
        refuses("attack", "{'mob':'Zom bie!'}", "mob must be an entity type");
        refuses("attack", "{'mob':'minecraft:player'}", "use player");
        refuses("attack", "{'nearest_hostile':'yes'}", "nearest_hostile must be");
        refuses("attack", "{'mob':'zombie','weapon':'#minecraft:swords'}", "weapon must be");
        refuses("attack", "{'mob':'zombie','boss':true}", "Unknown argument 'boss'");
    }

    @Test
    void aTacticNamesWhatItsModeNeeds() {
        gives("tactic", "{}", "{}");
        gives("tactic", "{'mode':'auto'}", "{'mode':'auto'}");
        gives("tactic", "{'mode':'focus','target':' Bob ','weapon':'bow','reason':' low\\nhp ','ttl_s':20}",
                "{'mode':'focus','target':'Bob','weapon':'minecraft:bow','reason':'low hp','ttl_s':20}");
        gives("tactic", "{'mode':'hold','x':10,'y':64,'z':-5,'ttl_s':0}", "{'mode':'hold','pos':[10,64,-5],'ttl_s':0}");
        gives("tactic", "{'mode':'protect','ally':'Ann'}", "{'mode':'protect','ally':'Ann'}");
        refuses("tactic", "{'mode':'charge'}", "mode must be one of auto, focus");
        refuses("tactic", "{'target':'Bob'}", "mode must be");
        refuses("tactic", "{'mode':'focus'}", "requires a target");
        refuses("tactic", "{'mode':'focus','target':'a b'}", "target must be");
        refuses("tactic", "{'mode':'protect'}", "requires an ally");
        refuses("tactic", "{'mode':'regroup'}", "ally or x/y/z");
        refuses("tactic", "{'mode':'split','ttl_s':999}", "ttl_s must be");
        refuses("tactic", "{'mode':'split','reason':3}", "reason must be a string");
        assertEquals(160, Json.text(Arguments.check("tactic", json("{'mode':'split','reason':'" + "x".repeat(200) + "'}")), "reason").length());
    }

    @Test
    void aDeviceIsRunByName() {
        gives("device", "{'device':'item_sorter','do':'load','item':'iron_ingot','count':12}",
                "{'device':'item_sorter','do':'load','item':'iron_ingot','count':12,'into':null,'when':'now'}");
        gives("device", "{'device':'kelp_farm','do':'empty','x':1,'y':64,'z':2}",
                "{'device':'kelp_farm','do':'empty','item':null,'count':null,'into':[1,64,2],'when':'now'}");
        refuses("device", "{'device':'kelp_farm'}", "do must be one of");
        refuses("device", "{'device':'kelp_farm','do':'dance'}", "do must be one of");
        refuses("device", "{'device':'Kelp farm!','do':'empty'}", "device must be");
        refuses("device", "{'device':'kelp_farm','do':'empty','count':3}", "count needs an item");
        refuses("device", "{'device':'kelp_farm','do':'empty','x':3}", "x, y and z");
        refuses("device", "{'device':'kelp_farm','do':'empty','item':'#minecraft:logs'}", "item must be");
        refuses("device", "{'device':'item_sorter','do':'load','x':1,'y':64,'z':2}", "only for empty");
        refuses("device", "{'device':'repeater_clock','do':'on','item':'dirt'}", "only for load and empty");
    }

    @Test
    void aJobMayAskForItsOwnLogLevel() {
        gives("goto", "{'place':'home','log':' LAB '}", "{'target':{'place':'home'},'radius':2,'when':'now','log':'lab'}");
        refuses("goto", "{'place':'home','log':'loud'}", "log must be one of lab, live");
        refuses("goto", "{'place':'home','log':3}", "log must be");
        gives("log_level", "{'level':'Live'}", "{'level':'live'}");
        gives("log_level", "{}", "{}");
        refuses("log_level", "{'level':'loud'}", "level must be");
    }

    @Test
    void aPortalAndWhereItLeads() {
        gives("portal", "{}", "{'when':'now'}");
        gives("portal", "{'x':1,'y':64,'z':-3}", "{'at':{'pos':[1,64,-3]},'when':'now'}");
        gives("portal", "{'place':'Home','to_x':5,'to_y':70,'to_z':6,'to_dimension':'nether'}",
                "{'at':{'place':'home'},'to':{'pos':[5,70,6],'dimension':'minecraft:the_nether'},'when':'now'}");
        gives("portal", "{'to_place':'roof'}", "{'to':{'place':'roof'},'when':'now'}");
        refuses("portal", "{'to_x':1}", "give all of to_x, to_y and to_z");
        refuses("portal", "{'to_dimension':'nether'}", "to_dimension goes with to_x/y/z");
        refuses("portal", "{'place':'home','x':1,'y':2,'z':3}", "give x/y/z or place, not both");
        refuses("portal", "{'x':1,'y':2,'z':3,'dimension':'end'}", "dimension must be one of overworld, nether");
    }

    @Test
    void aPostMayBeWhereTheBotStands() {
        gives("guard", "{'here':true}", "{'here':true,'distance':3,'when':'now'}");
        refuses("guard", "{'here':true,'player':'Marc'}", "here goes with no other target");
        refuses("guard", "{'here':false}", "guard needs exactly one target");
        refuses("guard", "{'here':'yes'}", "here must be true or false");
    }

    @Test
    void whatIsHandedOver() {
        gives("give", "{'item':'planks'}", "{'item':'#minecraft:planks','count':null,'player':null,'when':'now'}");
        gives("give", "{'item':'dirt','count':3,'player':'Marc'}", "{'item':'minecraft:dirt','count':3,'player':'Marc','when':'now'}");
        gives("gather", "{'item':'dirt','count':3,'bring':true}", "{'item':'minecraft:dirt','count':3,'bring':true,'when':'now'}");
        refuses("gather", "{'item':'dirt','count':3,'bring':true,'store':true}", "give bring or store, not both");
        refuses("give", "{}", "item must be");
    }

    @Test
    void aPlaceMayBeInAnotherDimension() {
        gives("remember_place", "{'name':'fort','x':1,'y':2,'z':3,'dimension':'nether'}", "{'name':'fort','pos':[1,2,3],'dimension':'minecraft:the_nether'}");
        refuses("remember_place", "{'name':'fort','dimension':'nether'}", "dimension goes with x/y/z");
        gives("forget_place", "{'name':'Fort'}", "{'name':'fort'}");
    }

    @Test
    void aStrangersToolsOnlyLook() {
        var names = Intents.tools(false).asList().stream().map(t -> Json.text(t.getAsJsonObject(), "name")).toList();
        assertEquals(java.util.List.of("status", "list_places"), names);
        assertEquals(24, Intents.tools(true).size());
        for (var tool : Intents.tools(true)) assertEquals(java.util.Set.of("name", "description", "input_schema"), tool.getAsJsonObject().keySet());
        assertTrue(Intents.job("goto") && !Intents.job("stop") && !Intents.job("dance"));
    }
}
