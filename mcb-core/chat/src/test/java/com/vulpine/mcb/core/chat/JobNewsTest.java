package com.vulpine.mcb.core.chat;

import static com.vulpine.mcb.core.chat.OpenAiChatTest.json;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class JobNewsTest {
    private final JobNews news = new JobNews();

    private String ended(String intent, String args, String state, String error) {
        return news.line("job_finished", json("{'id':'j1','actor':{'source':'chat'},'intent':'" + intent + "','args':" + args
                + ",'state':'" + state + "','error':" + (error == null ? "null" : "'" + error + "'") + "}"));
    }

    private String waits(String id, String intent, String source, String stage, String detail) {
        return news.line("job_progress", json("{'id':'" + id + "','intent':'" + intent + "','actor':{'source':'" + source
                + "'},'progress':{'stage':'" + stage + "','detail':'" + detail + "'}}"));
    }

    @Test
    void howAJobEnded() {
        assertEquals("Done: gathered 16 oak_log.", ended("gather", "{'item':'minecraft:oak_log','count':16}", "succeeded", null));
        assertEquals("Done: gathered 16 redstone. My iron pickaxe is worn out.", news.line("job_finished", json("{'id':'j1','actor':{'source':'chat'},"
                + "'intent':'gather','args':{'item':'redstone','count':16},'state':'succeeded','result':{'note':'My iron pickaxe is worn out'}}")));
        assertEquals("Done: gathered 16 oak_log and put it in the chests at the base.",
                ended("gather", "{'item':'minecraft:oak_log','count':16,'store':true}", "succeeded", null));
        assertEquals("Done: gathered dirt.", ended("gather", "{'item':'dirt'}", "succeeded", null));
        assertEquals("Finished building house.", ended("build", "{'template':'house'}", "succeeded", null));
        assertEquals("I'm there!", ended("goto", "{}", "succeeded", null));
        assertEquals("Done with the fight.", ended("attack", "{}", "succeeded", null));
        assertEquals("Finished follow.", ended("follow", "{}", "succeeded", null));
        assertEquals("Couldn't finish build (house): no wood.", ended("build", "{'template':'house'}", "failed", "no wood"));
        assertEquals("Couldn't finish goto: something went wrong.", ended("goto", "{}", "failed", null));
    }

    @Test
    void whatWasHandedOverAndPutAway() {
        assertEquals("Here you go: 10 oak planks.", news.line("job_finished", json("{'id':'j1','actor':{'source':'command'},'intent':'give','state':'succeeded',"
                + "'result':{'given':{'minecraft:oak_planks':10}}}")));
        assertNull(ended("gather", "{'item':'dirt','count':4,'bring':true}", "succeeded", null), "handing it over says it");
        assertEquals("I put my things in the chests at the base.", ended("store", "{}", "succeeded", null));
    }

    private String follows(String stage, String detail) {
        return news.line("job_progress", json("{'id':'f1','intent':'follow','args':{'player':'Marc'},'actor':{'source':'chat'},'progress':{'stage':'" + stage + "','detail':'" + detail + "'}}"));
    }

    @Test
    void whomItLostIsSaidOnceEachTime() {
        assertNull(follows("following", "5 blocks from Marc"));
        assertEquals("I lost sight of Marc. I'll wait here; say \"follow me\" and I'll find you.", follows("lost sight", "where Marc was"));
        assertNull(follows("lost sight", "where Marc was"));
        assertNull(follows("following", "5 blocks from Marc"));
        assertNotNull(follows("lost sight", "where Marc was"));
        assertNull(follows("following", "5 blocks from Marc"));
        assertNull(follows("lost sight", "where Marc was (offline)"));
    }

    @Test
    void quietAboutCancelledJobsAndOthersOrders() {
        assertNull(ended("goto", "{}", "cancelled", "stopped"));
        assertNull(news.line("job_finished", json("{'id':'j','intent':'goto','state':'succeeded','actor':{'source':'mcp'}}")));
        assertNull(news.line("job_started", json("{'id':'j','actor':{'source':'chat'}}")));
    }

    @Test
    void aBuildHeldByAnotherJobIsSaidOncePerWait() {
        String wait = "on job gather-7 for 8,65,0";
        assertEquals("Waiting " + wait + ".", waits("j1", "build", "chat", "waiting", wait));
        assertNull(waits("j1", "build", "chat", "waiting", wait));
        assertEquals("The ground is ready. I'm putting up the walls.", waits("j1", "build", "chat", "structure", ""));
        assertNotNull(waits("j1", "build", "chat", "waiting", "on job b for 9,65,0"));
        ended("build", "{'template':'x'}", "cancelled", null);
        assertNotNull(waits("j1", "build", "chat", "waiting", wait), "a finished job's waits are let go");
        assertNotNull(waits("j2", "build", "command", "waiting", wait));
        assertNull(waits("j3", "attack", "chat", "waiting", "the next wave"));
        assertNull(waits("j4", "build", "mcp", "waiting", wait));
        assertNull(waits("j5", "build", "chat", "waiting", ""));
    }

    private String goes(String intent, String stage, String part, int done, int total) {
        return news.line("job_progress", json("{'id':'b1','intent':'" + intent + "','actor':{'source':'chat'},'progress':{'stage':'" + stage
                + "','detail':'','part':" + (part == null ? "null" : "'" + part + "'") + ",'done':" + done + ",'total':" + total + "}}"));
    }

    @Test
    void aBuildIsToldOfAsItGoes() {
        assertNull(goes("build", "site", null, 0, 1227));
        assertEquals("The ground is ready. I'm putting up the walls. I'll take the north side.", goes("build", "structure", "the north side", 3, 1227));
        assertNull(goes("build", "structure", "the middle", 200, 1227), "the ground is shared out anew: nobody wants to hear of it each time");
        assertEquals("A quarter done: 307 of 1227 blocks.", goes("build", "structure", "the middle", 307, 1227));
        assertNull(goes("build", "structure", "the middle", 400, 1227));
        assertEquals("Three quarters done: 1000 of 1227 blocks.", goes("build", "structure", null, 1000, 1227));
        assertNull(goes("build", "structure", null, 700, 1227), "a hole in the wall is no news of a half");
        assertEquals("Walls and roof are up. Doors, lights and furniture are next.", goes("build", "details", null, 1100, 1227));
        assertNull(goes("build", "structure", null, 1100, 1227));
        assertEquals("Everything is in place. I'm taking the scaffolding down.", goes("build", "cleanup", null, 1227, 1227));
    }

    @Test
    void aHelperSaysOnlyWhatIsItsOwn() {
        assertEquals("I'll take the roof.", goes("help", "structure", "the roof", 400, 1227));
        assertNull(goes("help", "structure", "the roof", 700, 1227));
        assertNull(goes("help", "cleanup", "the south side", 1227, 1227));
        assertNull(ended("help", "{}", "succeeded", null));
        assertEquals("The build is finished.", news.line("job_finished", json("{'id':'b2','actor':{'source':'chat'},'intent':'help','state':'succeeded','lead':true}")));
        assertNull(ended("help", "{}", "failed", "The build stopped: blocked"));
        assertEquals("I am off the build; the others go on.", ended("help", "{}", "failed", "I am off the build; the others go on"));
    }

    private String asked(String asked, String stage, String part) {
        return news.line("job_progress", json("{'id':'h1','intent':'help','actor':{'source':'chat'},'args':{'part':'" + asked + "'},'progress':{'stage':'" + stage
                + "','detail':'','part':'" + part + "','done':100,'total':360}}"));
    }

    /** Asked to take the roof while the walls go up, it helps there, and says so again when the roof's turn has come. */
    @Test
    void aBotThatIsAskedForAPartSaysWhenItGetsToIt() {
        assertEquals("I'll take the roof when it can be built. Until then I help with the north-east corner.", asked("roof", "structure", "the north-east corner"));
        assertNull(asked("roof", "structure", "the south side"));
        assertEquals("I'll take the roof.", asked("roof", "structure", "the roof"));
        assertNull(asked("roof", "structure", "the middle"));
        assertNull(asked("roof", "details", "the roof"));
        news.line("job_finished", json("{'id':'h1','actor':{'source':'chat'},'intent':'help','state':'succeeded'}"));
        assertEquals("I'll take the north side.", asked("north", "structure", "the north side"));
        assertEquals("I'll take upstairs.", asked("upstairs", "structure", "upstairs"), "asked for another part meanwhile");
    }

    @Test
    void aSmallBuildIsNotCounted() {
        assertNotNull(goes("build", "structure", null, 0, 40));
        assertNull(goes("build", "structure", null, 20, 40));
    }
}
