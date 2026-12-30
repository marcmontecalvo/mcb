package com.vulpine.mcb.core.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PlainOrderTest {
    private static String means(String line) {
        var order = PlainOrder.of(line, "MCBot", "Marc");
        return order == null ? null : order.intent() + " " + order.args();
    }

    private static void all(String meaning, String... lines) {
        for (String line : lines) assertEquals(meaning, means(line), line);
    }

    @Test
    void theEverydayOrders() {
        all("goto {\"player\":\"Marc\"}", "MCBot come here", "mcbot, come here please!", "Come to me MCBot", "@MCBot come", "hey MCBot can you come over here?", "MCBot get over here");
        all("follow {\"player\":\"Marc\"}", "MCBot follow me", "MCBot, please follow me.", "everyone follow me", "MCBot come with me", "ok MCBot keep following me");
        all("guard {\"here\":true}", "MCBot stay here", "MCBot stay", "MCBot wait here", "MCBot, stay put!", "MCBot stay there");
        all("guard {\"player\":\"Marc\"}", "MCBot guard me", "MCBot protect me");
        all("goto {\"place\":\"home\"}", "MCBot go home", "MCBot go back home");
        all("goto {\"place\":\"base\"}", "MCBot go to the base", "MCBot go to base", "MCBot go back to base");
        all("resume {}", "MCBot carry on", "MCBot continue", "MCBot keep going", "MCBot go on", "MCBot resume");
        all("store {}", "MCBot put your stuff away", "MCBot empty your inventory");
    }

    @Test
    void theEverydayQuestions() {
        all("status {}", "MCBot what are you doing?", "MCBot why are you stuck", "MCBot, why are you stalled?", "MCBot what's wrong?", "MCBot status", "MCBot why did you stop?");
        assertTrue(PlainOrder.of("MCBot status", "MCBot", "Marc").asks());
        assertTrue(PlainOrder.of("MCBot what do you have?", "MCBot", "Marc").asks());
    }

    @Test
    void aLineThatSaysMoreIsTheModels() {
        for (String line : new String[] {"MCBot come here and bring wood", "MCBot follow Alex", "MCBot don't follow me", "MCBot stay away from the creeper", "MCBot build a house",
                "MCBot", "MCBot please", "MCBot did you come here yesterday", "MCBot stop", "MCBot wait", "MCBot what are you doing tomorrow", "MCBot come here when you are done"})
            assertNull(means(line), line);
    }

    @Test
    void theAnswerIsWhatTheOrderCameTo() {
        var come = PlainOrder.of("MCBot come here", "MCBot", "Marc");
        assertEquals("On my way.", come.reply(com.google.gson.JsonParser.parseString("{\"ok\":true,\"result\":{\"job\":{}}}").getAsJsonObject()));
        assertEquals("I can't: The bot is not in the world right now.", come.reply(com.google.gson.JsonParser.parseString("{\"ok\":false,\"error\":\"The bot is not in the world right now\"}").getAsJsonObject()));
        var status = PlainOrder.of("MCBot why are you stuck?", "MCBot", "Marc");
        assertEquals("Stalled on goto.", status.reply(com.google.gson.JsonParser.parseString("{\"ok\":true,\"result\":{\"explanation\":\"Stalled on goto.\"}}").getAsJsonObject()));
        var bag = PlainOrder.of("MCBot what are you carrying?", "MCBot", "Marc");
        assertEquals("I have 12 oak log, 3 torch.", bag.reply(com.google.gson.JsonParser.parseString("{\"ok\":true,\"result\":{\"inventory\":{\"minecraft:oak_log\":12,\"minecraft:torch\":3}}}").getAsJsonObject()));
        assertEquals("I have nothing.", bag.reply(com.google.gson.JsonParser.parseString("{\"ok\":true,\"result\":{\"inventory\":{}}}").getAsJsonObject()));
    }
}
