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
        assertEquals("Done: gathered dirt.", ended("gather", "{'item':'dirt'}", "succeeded", null));
        assertEquals("Finished building house.", ended("build", "{'template':'house'}", "succeeded", null));
        assertEquals("I'm there!", ended("goto", "{}", "succeeded", null));
        assertEquals("Done with the fight.", ended("attack", "{}", "succeeded", null));
        assertEquals("Finished follow.", ended("follow", "{}", "succeeded", null));
        assertEquals("Couldn't finish build (house): no wood.", ended("build", "{'template':'house'}", "failed", "no wood"));
        assertEquals("Couldn't finish goto: something went wrong.", ended("goto", "{}", "failed", null));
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
        assertNull(waits("j1", "build", "chat", "structure", ""));
        assertNotNull(waits("j1", "build", "chat", "waiting", "on job b for 9,65,0"));
        ended("build", "{'template':'x'}", "cancelled", null);
        assertNotNull(waits("j1", "build", "chat", "waiting", wait), "a finished job's waits are let go");
        assertNotNull(waits("j2", "build", "command", "waiting", wait));
        assertNull(waits("j3", "attack", "chat", "waiting", "the next wave"));
        assertNull(waits("j4", "build", "mcp", "waiting", wait));
        assertNull(waits("j5", "build", "chat", "waiting", ""));
    }
}
