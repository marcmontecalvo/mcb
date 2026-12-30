package com.vulpine.mcb.core.orders;

import static com.vulpine.mcb.core.orders.ArgumentsTest.json;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

class JobPlansTest {
    static final Actor STEVE = new Actor("chat", "Steve", "u", List.of(20.5, 70.0, 3.5));
    static final String RELIC = "minecraft:stone{\\\"minecraft:custom_name\\\":\\\"Relic\\\"}";

    /** One saved template, hut, and one device. */
    static final class Shelf implements Drawings {
        JsonObject hut = json("{'name':'hut','materials':{'minecraft:oak_planks':1}}");
        @Override public List<String> devices() { return List.of("repeater_clock", "iron_door"); }
        @Override public List<String> templates() { return List.of("hut"); }
        @Override public JsonObject template(String name) { return name.equals("hut") ? hut : null; }
    }

    final Shelf shelf = new Shelf();

    static JsonArray cell(int x, int y, int z) { return Json.tree(List.of(x, y, z)).getAsJsonArray(); }

    static final JsonArray FEET = cell(0, 64, 0);

    JobPlan plan(String intent, String args, Actor who, JsonArray feet) {
        return JobPlans.of(intent, Arguments.check(intent, json(args)), who, feet, shelf);
    }

    JobPlan plan(String intent, String args) { return plan(intent, args, Actor.API, FEET); }

    static JsonObject told(JobPlan plan, String state) { return plan.telling().apply(json(state)); }

    static JsonObject done(JobPlan plan, String state) { return plan.ending().apply(new JobPlan.End(json(state), null, FEET)); }

    static String fails(JobPlan plan, String state, JsonArray feet) {
        var at = json(state);
        return assertThrows(Refused.class, () -> plan.ending().apply(new JobPlan.End(at, OrderDesk.why("FAILED", at), feet))).getMessage();
    }

    static String fails(JobPlan plan, String state) { return fails(plan, state, FEET); }

    @Test
    void theReasonIsTheFirstOfReasonStopAndError() {
        assertNull(OrderDesk.why("DONE", json("{'reason':'ignored'}")));
        assertEquals("unreachable", OrderDesk.why("FAILED", json("{'reason':'unreachable','stop':'x','error':'y'}")));
        assertEquals("missing", OrderDesk.why("FAILED", json("{'reason':null,'stop':'missing','error':'y'}")));
        assertEquals("NullPointerException", OrderDesk.why("FAILED", json("{'reason':'','error':'NullPointerException'}")));
        assertEquals("failed", OrderDesk.why("FAILED", json("{}")));
    }

    @Test
    void aWalkTellsHowFarItIs() {
        var walk = plan("goto", "{'x':10,'y':64,'z':10}");
        assertEquals("goto", walk.kind());
        assertEquals(json("{'target':{'pos':[10,64,10]},'radius':2}"), walk.payload());
        assertEquals(json("{'stage':'walking','detail':'to 10 64 10, 12 blocks to go'}"), told(walk, "{'gap':12.4}"));
        assertEquals(json("{'stage':'walking','detail':'to 10 64 10'}"), told(walk, "{'stage':'walking'}"));
        assertEquals(json("{'arrived':'10 64 10','position':[0,64,0]}"), done(walk, "{}"));
        assertNull(walk.spent());
        assertEquals("I could not get to 10 64 10; I stopped at 0 64 0 (unreachable)", fails(walk, "{'reason':'unreachable'}"));
        assertEquals("I could not get to 10 64 10; I stopped at an unknown place (stuck)", fails(walk, "{'reason':'stuck'}", null));
    }

    @Test
    void aWalkToAPlaceSaysWhatTheJobSaysOfIt() {
        var walk = plan("goto", "{'place':'camp'}");
        assertEquals(json("{'place':'camp'}"), walk.payload().get("target"));
        assertEquals("camp", Json.text(done(walk, "{}"), "arrived"));
        assertEquals("I know no camp", fails(walk, "{'reason':'unknown_place','detail':'I know no camp'}"));
    }

    @Test
    void aWalkToTheNetherSaysWhichPortalItTakes() {
        var walk = plan("goto", "{'dimension':'nether'}");
        assertEquals(json("{'dimension':'minecraft:the_nether'}"), walk.payload().get("target"));
        assertEquals(json("{'stage':'walking','detail':'to the nether, through the portal at 5 64 0 to the nether'}"),
                told(walk, "{'detail':'to the nether, through the portal at 5 64 0 to the nether'}"));
        assertEquals("the nether", Json.text(done(walk, "{}"), "arrived"));
        assertEquals("I could not get to the nether: I know no nether portal and see none near 0 64 0", fails(walk, "{'reason':'no_portal'}"));
        var there = plan("goto", "{'dimension':'nether','x':1,'y':70,'z':2}");
        assertEquals("1 70 2 in the nether", Json.text(done(there, "{}"), "arrived"));
    }

    @Test
    void aPortalTellsWhereItLeads() {
        var portal = plan("portal", "{'x':1,'y':64,'z':2,'to_place':'roof'}");
        assertEquals("portal", portal.kind());
        assertEquals(json("{'at':{'pos':[1,64,2]},'to':{'place':'roof'}}"), portal.payload());
        assertEquals(json("{'stage':'building','detail':'a portal at 1 64 2'}"), told(portal, "{'stage':'building','detail':'a portal at 1 64 2','portals':[]}"));
        assertEquals(json("{'detail':'lit at the portal at 1 64 2','portals':[]}"), done(portal, "{'detail':'lit at the portal at 1 64 2','portals':[],'stage':'done'}"));
        assertEquals("I could not finish the portal: there is no place", fails(portal, "{'reason':'no_spot','detail':'there is no place'}"));
    }

    @Test
    void whoeverAsksToBeWalkedToIsLookedForWhereTheyAsked() {
        assertEquals(cell(20, 70, 3), plan("goto", "{'player':'STEVE'}", STEVE, FEET).payload().get("hint"));
        assertEquals(cell(20, 70, 3), plan("guard", "{'player':'Steve'}", STEVE, FEET).payload().get("hint"));
        assertFalse(plan("goto", "{'player':'Alex'}", STEVE, FEET).payload().has("hint"));
        assertFalse(plan("follow", "{'player':'Steve'}", new Actor("chat", "Steve", "u", null), FEET).payload().has("hint"));
    }

    @Test
    void aPlayerWhoIsNotThereIsNamed() {
        for (var walk : List.of(plan("goto", "{'player':'Steve'}"), plan("follow", "{'player':'Steve'}"), plan("guard", "{'player':'Steve'}"))) {
            assertEquals("I can't see Steve", fails(walk, "{'reason':'not_seen'}"));
            assertEquals("Steve went to the nether; I am at 0 64 0",
                    fails(walk, "{'reason':'target_left_dimension','target_dimension':'minecraft:the_nether'}"));
            assertTrue(fails(walk, "{'reason':'target_left_dimension'}").startsWith("Steve went to another dimension"));
        }
    }

    @Test
    void anEscortTellsWhatTheJobDoes() {
        var follow = plan("follow", "{'player':'Steve'}");
        assertEquals(json("{'player':'Steve','distance':3}"), follow.payload());
        assertEquals(json("{'stage':'waiting','detail':'near Steve'}"), told(follow, "{'stage':'waiting','detail':'near Steve','gap':2}"));
        assertEquals("I could not follow Steve; I stopped at 0 64 0 (boom)", fails(follow, "{'error':'boom'}"));
        var guard = plan("guard", "{'x':1,'y':64,'z':-3}");
        assertEquals(json("{'target':{'pos':[1,64,-3]},'distance':3}"), guard.payload());
        assertEquals("I could not guard 1 64 -3; I stopped at 0 64 0 (boom)", fails(guard, "{'error':'boom'}"));
        assertEquals(json("{'stage':'x'}"), done(guard, "{'stage':'x'}"));
    }

    @Test
    void aFightCountsWhatItDid() {
        var fight = plan("attack", "{'mob':'zombie','weapon':'iron_sword'}");
        assertEquals(json("{'target':{'mob':'minecraft:zombie'},'weapon':'minecraft:iron_sword'}"), fight.payload());
        assertEquals(json("{'kills':2,'hits':7}"), done(fight, "{'stage':'done','detail':'it fell','reason':null,'kills':2,'hits':7}"));
        assertEquals("it got away", fails(fight, "{'detail':'it got away','reason':'lost_target'}"));
        assertEquals("low_health", fails(fight, "{'detail':'','reason':'low_health'}"));
        for (var any : List.of(fight, JobPlans.given("attack")))
            assertEquals(json("{'shots':13}"), any.spent().apply(json("{'stage':'fight','detail':'x','reason':'x','shots':13}")));
        assertEquals(json("{'target':{}}"), plan("attack", "{'nearest_hostile':true}").payload(), "the job takes no nearest_hostile");
        assertEquals(json("{'target':{'arena':true}}"), plan("attack", "{'arena':true}").payload());
        assertEquals(json("{'stage':'fighting','detail':'wave 1','done':0,'total':3}"),
                told(fight, "{'stage':'fighting','detail':'wave 1','waves':3,'waves_cleared':0}"));
    }

    @Test
    void aGatherCountsFromWhatItHeld() {
        var gather = plan("gather", "{'item':'oak_log','count':4}");
        assertEquals(json("{'want':{'minecraft:oak_log':4}}"), gather.payload());
        assertEquals(json("{'stage':'planning','done':1,'total':4,'detail':'0 tasks'}"),
                told(gather, "{'phase':'planning','have':{'minecraft:oak_log':1},'plan':[]}"));
        assertEquals(json("{'item':'minecraft:oak_log','held':4,'gathered':3,'tasks':2}"), done(gather, "{'have':{'minecraft:oak_log':4},'plan':[{},{}]}"));
        assertEquals("I have 1/4 oak log; gathering stopped (missing: no_source_in_view)",
                fails(gather, "{'have':{'minecraft:oak_log':1},'stop':'missing','missing':[{'reason':'no_source_in_view'},{'reason':'no_source_in_view'}]}"));
        String worn = "'missing':[{'item':'minecraft:raw_iron','reason':'no_source_in_view','replaces':'minecraft:iron_pickaxe'},"
                + "{'item':'minecraft:oak_log','reason':'no_reachable_source','replaces':'minecraft:iron_pickaxe'}]";
        assertEquals(json("{'item':'minecraft:oak_log','held':4,'gathered':3,'tasks':0,'note':'My iron pickaxe is worn out and I found no raw iron or oak log for a new one'}"),
                done(gather, "{'have':{'minecraft:oak_log':4}," + worn + "}"));
        assertEquals("I have 1/4 oak log; gathering stopped (missing). My iron pickaxe is worn out and I found no raw iron or oak log for a new one",
                fails(gather, "{'have':{'minecraft:oak_log':1},'stop':'missing'," + worn + "}"));
        assertEquals("I have 0/4 logs; gathering stopped (stalled)", fails(plan("gather", "{'item':'wood','count':4}"), "{'stop':'stalled'}"));
    }

    @Test
    void aDeviceJobSaysWhatIsWantedAndWhatCameOfIt() {
        assertEquals(json("{'device':'repeater_clock','do':'on'}"), plan("device", "{'device':'repeater_clock','do':'on'}").payload());
        var empty = plan("device", "{'device':'kelp_farm','do':'empty','item':'kelp','x':1,'y':64,'z':2}");
        assertEquals("run_device", empty.kind());
        assertEquals(json("{'device':'kelp_farm','do':'empty','items':{'minecraft:kelp':2304},'into':[1,64,2]}"), empty.payload());
        String state = "{'device':'kelp_farm','do':'empty','detail':'took out 9','origin':[5,64,5],'moved':{},'left':{}";
        assertEquals(json(state + "}"), done(empty, state + ",'stage':'ended','reason':''}"));
        assertEquals("I know of no kelp_farm here", fails(empty, "{'reason':'unknown_device','detail':'I know of no kelp_farm here'}"));
    }

    @Test
    void aBuildIsItsTemplateAndItsPlace() {
        var build = plan("build", "{'template':'hut','x':10,'y':64,'z':10,'rotation':90}");
        var want = json("{'try':true,'origin':[10,64,10],'rotation':90,'survives_restart':true}");
        want.add("template", shelf.hut);
        assertEquals(want, build.payload());
        assertTrue(build.lasts());
        assertNull(build.notice());
        assertEquals(cell(3, 64, 2), plan("build", "{'template':'hut'}").payload().get("origin"), "beside the bot");
        assertThrows(Refused.class, () -> plan("build", "{'template':'hut'}", Actor.API, null));
        assertEquals(json("{'stage':'structure','done':1,'total':2,'detail':''}"), told(build, "{'phase':'structure','done':1,'total':2}"));
        assertEquals(json("{'template':'hut','origin':[10,64,10],'placed':2}"), done(build, "{'done':2}"));
        var device = plan("build", "{'template':'repeater_clock'}");
        assertEquals("repeater_clock", Json.text(device.payload(), "device"));
        assertFalse(device.payload().has("template"));
        assertTrue(Json.yes(done(device, "{'done':2,'works':true}"), "works"));
        assertNotNull(plan("build", "{'template':'hut.build.json'}"));
        String unknown = assertThrows(Refused.class, () -> plan("build", "{'template':'teleporter'}")).getMessage();
        assertEquals("No build template called 'teleporter'; known: hut; redstone devices: iron_door, repeater_clock", unknown);
    }

    @Test
    void aBuildTellsHowItsRedstoneStands() {
        var build = plan("build", "{'template':'hut'}");
        String seen = "{'machines':3,'as_drawn':2,'run':0,'differ':1,'unseen':0";
        var out = done(build, "{'done':2,'circuits':" + seen + ",'differing':[{'at':[1,2,3]}]},'purposes':[{'is':'lights','what':'switches a lamp'},"
                + "{'is':'lights','what':'switches a lamp'},{'is':'door','what':'opens a way'}]}");
        assertEquals(json(seen + "}"), out.get("redstone"));
        assertEquals(json("{'a':[[1,2,3]]}").get("a"), out.get("redstone_differs_at"));
        assertEquals(json("{'a':['door: opens a way','2 x lights: switches a lamp']}").get("a"), out.get("machines"));
        assertFalse(done(build, "{'done':2,'circuits':{'machines':0}}").has("redstone"));
    }

    @Test
    void aBuildThatEndsShortSaysWhy() {
        var build = plan("build", "{'template':'hut'}");
        assertEquals("The hut build stopped: blocked", fails(build, "{'stop':'blocked'}"));
        assertEquals("The hut build stopped: stalled (short of 2 oak planks, 1 torch)",
                fails(build, "{'stop':'stalled','shortfall':{'minecraft:torch':1,'minecraft:oak_planks':2}}"));
        var rows = new StringBuilder();
        for (int x = 0; x < 5; x++) rows.append(x == 0 ? "" : ",").append("{'cell':'" + x + ",65,3','block':'minecraft:chest','reason':'protected'}");
        assertEquals("I did not build the hut: its area overlaps something I must not touch (chest at 0 65 3, chest at 1 65 3, chest at 2 65 3 and 2 more)",
                fails(build, "{'stop':'site_blocked','site_blocked':[" + rows + "]}"));
        assertEquals("The hut build stopped: site_blocked", fails(build, "{'stop':'site_blocked','site_blocked':[{'reason':'x'}]}"));
    }

    @Test
    void aBuildGoneOnWithReadsLikeAnyBuild() {
        var build = JobPlans.given("build");
        assertTrue(build.lasts() && !JobPlans.given("attack").lasts());
        assertEquals(json("{'placed':2}"), done(build, "{'done':2}"));
        assertEquals("The build stopped: blocked (short of 2 oak planks)", fails(build, "{'stop':'blocked','shortfall':{'minecraft:oak_planks':2}}"));
        assertTrue(fails(build, "{'stop':'site_blocked','site_blocked':[{'cell':'1,65,3','block':'minecraft:chest','reason':'protected'}]}")
                .startsWith("I did not build the house:"));
    }

    @Test
    void aBuildThatWaitsForOthersSaysForWhat() {
        var build = plan("build", "{'template':'hut'}");
        String waits = "'waits':[{'on':'gather-7','cells':['10,65,0','2,65,0','3,65,0','1,65,0']},{'on':'build-2','cells':['9,65,0']}]";
        assertEquals("", Json.text(told(build, "{'phase':'structure','held':false," + waits + "}"), "detail"));
        var held = told(build, "{'phase':'structure','held':true," + waits + "}");
        assertEquals("waiting", Json.text(held, "stage"));
        assertEquals("on job gather-7 for 1,65,0 2,65,0 3,65,0 and 1 more; job build-2 for 9,65,0", Json.text(held, "detail"));
    }

    @Test
    void whatOnlyAPersonCanBringIsSaidBeforeAndAfter() {
        shelf.hut = json("{'materials':{'minecraft:oak_planks':1,'" + RELIC + "':2}}");
        var build = plan("build", "{'template':'hut'}");
        assertEquals("The hut needs items I can't make: 2 stone \"Relic\". Put them in a chest here or add them later; I build the rest", build.notice());
        var out = done(build, "{'done':1,'special_left':[{'item':'" + RELIC + "','count':1},{'item':'" + RELIC + "','count':1}]}");
        assertEquals("2 stone \"Relic\"", Json.text(out, "left_for_you"));
        assertEquals(2, out.getAsJsonArray("special_left").size());
    }

    @Test
    void theAnimalsNobodyBroughtAreNamedAfterwards() {
        shelf.hut = json("{'materials':{'minecraft:oak_planks':1}}");
        var out = done(plan("build", "{'template':'hut'}"), "{'done':1,'animals_left':[{'type':'minecraft:bee','cell':'1,2,3','reason':'no_gate'},"
                + "{'type':'minecraft:bee','cell':'1,2,4','reason':'no_gate'},{'type':'minecraft:skeleton_horse','cell':'1,2,5','reason':'yours_to_bring'}]}");
        assertEquals("2 bee, 1 skeleton horse", Json.text(out, "left_for_you"));
        assertEquals(3, out.getAsJsonArray("animals_left").size());
    }

    @Test
    void aSpecialItemReadsAsWords() {
        assertEquals("oak log", SpecialItems.describe("minecraft:oak_log"));
        assertEquals("patterned blue banner", SpecialItems.describe("minecraft:blue_banner{\"minecraft:banner_patterns\":[]}"));
        assertEquals("enchanted diamond sword \"Slayer\"", SpecialItems.describe("minecraft:diamond_sword{\"minecraft:custom_name\":"
                + "{\"text\":\"Sl\",\"extra\":[\"ayer\"]},\"minecraft:enchantments\":{}}"));
        assertEquals("decorated pot with sherds", SpecialItems.describe("minecraft:decorated_pot{\"minecraft:pot_decorations\":{}}"));
        assertEquals("special potion", SpecialItems.describe("minecraft:potion{\"minecraft:potion_contents\":{}}"));
        assertEquals("stone \"Ab\"", SpecialItems.describe("minecraft:stone{\"minecraft:custom_name\":[\"A\",\"b\"]}"));
        var many = new java.util.TreeMap<String, Integer>();
        for (int i = 0; i < 8; i++) many.put("minecraft:stone{\"minecraft:custom_name\":\"" + i + "\"}", 1);
        assertTrue(SpecialItems.listed(many).startsWith("1 stone \"0\", 1 stone \"1\"") && SpecialItems.listed(many).endsWith(" and 2 more kinds"));
    }

    @Test
    void feetAreTheCellAPlayerStandsIn() {
        assertEquals(cell(1, 64, -1), JobPlans.cellOf(List.of(1.5, 64.0, -0.5)));
        assertEquals(cell(1, 64, 2), JobPlans.cellOf(List.of(1.5, 63.9999995, 2.5)));
        assertThrows(Refused.class, () -> JobPlans.of("status", new JsonObject(), Actor.API, FEET, shelf));
    }
}
