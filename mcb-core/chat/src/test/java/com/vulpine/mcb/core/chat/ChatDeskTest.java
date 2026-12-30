package com.vulpine.mcb.core.chat;

import static com.vulpine.mcb.core.chat.OpenAiChatTest.json;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ChatDeskTest {
    static final Speaker OWNER = new Speaker("chat", "Owner", "U-1", List.of(1.0, 64.0, 2.0));
    static final Speaker KID = new Speaker("chat", "Kid", "u-2", null);
    static final Speaker ASK = new Speaker("command", "Owner", "u-1", null);

    /** The mod and the model, scripted. */
    static final class Fakes implements ChatDesk.World, ChatModel {
        final List<String> said = new ArrayList<>();
        final List<String> stopped = new ArrayList<>();
        final List<String> tools = new ArrayList<>();
        final Deque<String> answers = new ArrayDeque<>();
        final List<Map<String, Object>> turns = new ArrayList<>();
        final List<String> notes = new ArrayList<>();
        final Map<String, String> teams = new HashMap<>();
        final List<JsonArray> asked = new ArrayList<>();
        final List<JsonArray> offered = new ArrayList<>();
        final Deque<CompletableFuture<ModelReply>> script = new ArrayDeque<>();
        final Map<String, List<String>> foes = new LinkedHashMap<>();
        final List<String> orders = new ArrayList<>();
        boolean solo;
        boolean orderFails;
        boolean stopFails;
        boolean sayFails;
        ChatDesk desk;

        @Override public Map<String, Object> status(String bot) { return Map.of("job", bot.equals("MCBot2") ? "gather" : "idle", "health", 20); }
        @Override public void say(String bot, String text) {
            said.add(bot + ": " + text);
            if (sayFails) throw new IllegalStateException("no body");
            desk.said(bot, text, null);
        }
        @Override public void stop(String bot) {
            stopped.add(bot);
            if (stopFails) throw new IllegalStateException("boom");
        }
        @Override public String job(String bot) { return bot.equals("MCBot2") ? "gather" : null; }
        @Override public String teamOf(String name) { return teams.get(name); }
        @Override public Map<String, Object> team(String bot) {
            String team = teams.get(bot);
            return team == null ? Map.of() : Map.of("team", team, "solo", solo, "plan", "Focus Bob", "members",
                    teams.entrySet().stream().filter(e -> e.getValue().equals(team)).map(Map.Entry::getKey).sorted().toList());
        }
        @Override public Map<String, List<String>> foes(String name) { return foes; }
        @Override public void order(String bot, TeamWord call, String by) {
            if (orderFails) throw new IllegalStateException("no body");
            orders.add(bot + " " + call.mode() + " " + call.target() + " by " + by);
        }
        @Override public void teamNote(String team, String sender, String text, String channel) { notes.add(team + "/" + channel + "/" + sender + ": " + text); }
        @Override public boolean commands(Speaker who) { return "u-1".equalsIgnoreCase(who.uuid()); }
        @Override public JsonArray tools(boolean trusted) {
            var out = new JsonArray();
            for (String name : trusted ? List.of("status", "list_places", "gather", "stop") : List.of("status", "list_places"))
                out.add(json("{'name':'" + name + "','description':'','input_schema':{}}"));
            return out;
        }
        @Override public JsonObject run(String bot, String intent, JsonObject args, Speaker who) {
            tools.add(bot + " " + intent + " " + args + " for " + who.source() + " " + who.name());
            return answers.isEmpty() ? json("{'ok':true}") : json(answers.poll());
        }
        @Override public void emit(String type, Map<String, Object> data) {
            if (type.equals("chat_turn")) turns.add(data);
            else fail(type);
        }
        @Override public CompletableFuture<ModelReply> ask(ChatSetup.Endpoint endpoint, JsonArray messages, JsonArray tools) {
            asked.add(messages.deepCopy());
            offered.add(tools);
            return script.isEmpty() ? new CompletableFuture<>() : script.poll();
        }

        void text(String... replies) { for (String r : replies) script.add(CompletableFuture.completedFuture(reply(r))); }
        void calls(String... namesAndArgs) {
            var calls = new ArrayList<ModelReply.Call>();
            for (int i = 0; i < namesAndArgs.length; i += 2)
                calls.add(new ModelReply.Call("c" + i / 2, namesAndArgs[i], json(namesAndArgs[i + 1]), null));
            script.add(CompletableFuture.completedFuture(new ModelReply("", calls, "fake")));
        }
    }

    static ModelReply reply(String text) { return new ModelReply(text, List.of(), "fake"); }

    final Fakes f = new Fakes();
    long now = 1_000;
    ChatDesk desk;

    @BeforeEach
    void one() {
        desk = new ChatDesk(f, f, () -> now);
        f.desk = desk;
        desk.setup(setup("talker"));
    }

    static JsonObject bot(String id, String name, String mode) {
        return json("{'id':'" + id + "','name':'" + name + "','soul':'SOUL of " + name + "','mode':'" + mode + "',"
                + "'model':{'url':'http://m','model':'q','key_env':'K','deadline_ms':5000}}");
    }

    static JsonObject setup(String... modes) {
        var out = json("{'prompt':'PROMPT'}");
        var bots = new JsonArray();
        for (int i = 0; i < modes.length; i++) bots.add(bot(i == 0 ? "default" : "mcbot" + (i + 1), i == 0 ? "MCBot" : "MCBot" + (i + 1), modes[i]));
        out.add("bots", bots);
        return out;
    }

    ChatDesk.Heard hear(Speaker who, String text) {
        var heard = desk.route(who, text);
        desk.hear(heard);
        return heard;
    }

    void ticks(int n) { for (int i = 0; i < n; i++) desk.tick(); }

    String system(int ask) { return f.asked.get(ask).get(0).getAsJsonObject().get("content").getAsString(); }

    // ---- who a line is for

    @Test
    void aLineNamingTheBotIsAnswered() {
        f.text("hi");
        var heard = hear(OWNER, "hey MCBOT!");
        ticks(3);
        assertEquals(List.of("MCBot: hi"), f.said);
        assertEquals(List.of("default"), heard.addressed());
    }

    @Test
    void aLineNamingNobodyIsOnlyRemembered() {
        hear(OWNER, "nice house");
        ticks(3);
        assertTrue(f.asked.isEmpty() && f.said.isEmpty());
        f.text("yes");
        hear(OWNER, "mcbot is it?");
        ticks(3);
        assertTrue(system(0).contains("Owner: nice house"));
        assertFalse(system(0).contains("Owner: mcbot is it?"), "the line being answered is not room chat");
    }

    @Test
    void askGoesToTheFirstBotUnnamed() {
        desk.setup(setup("talker", "talker"));
        f.text("sure");
        assertEquals("ask", desk.route(ASK, "x").channel());
        hear(ASK, "what is your favourite block");
        ticks(3);
        assertEquals(List.of("MCBot: sure"), f.said);
    }

    @Test
    void askNamingAnotherBotGoesToThatOne() {
        desk.setup(setup("talker", "talker"));
        f.text("here");
        hear(ASK, "mcbot2 where are you");
        ticks(3);
        assertEquals(List.of("MCBot2: here"), f.said);
    }

    @Test
    void severalNamedBotsAnswerInTurn() {
        desk.setup(setup("talker", "talker"));
        var slow = new CompletableFuture<ModelReply>();
        f.script.add(slow);
        f.text("second");
        hear(OWNER, "MCBot and MCBot2 split up");
        ticks(5);
        assertEquals(1, f.asked.size(), "the second waits for the first");
        slow.complete(reply("first"));
        ticks(5);
        assertEquals(List.of("MCBot: first", "MCBot2: second"), f.said);
        assertTrue(system(1).contains("MCBot: first"), "and sees what it said");
    }

    @Test
    void theSecondBotDoesNotWaitForeverForTheFirst() {
        desk.setup(setup("talker", "talker"));
        f.script.add(new CompletableFuture<>());
        f.text("second");
        hear(OWNER, "MCBot and MCBot2 split up");
        ticks(3);
        now += ChatDesk.HANDOFF_MS;
        ticks(3);
        assertEquals("MCBot2: second", f.said.getLast());
    }

    @Test
    void aTeamedPlayersGroupCallIsForTheirSideOnly() {
        desk.setup(setup("talker", "talker"));
        f.teams.putAll(Map.of("Owner", "red", "MCBot2", "red", "MCBot", "blue"));
        assertEquals(List.of("mcbot2"), desk.route(ASK, "team where to").addressed());
        assertEquals(List.of("default", "mcbot2"), desk.route(new Speaker("command", "Kid", "u-2", null), "everyone come").addressed());
        f.teams.put("MCBot2", "blue");
        assertEquals(List.of(), desk.route(ASK, "team where to").addressed(), "never an enemy by default");
    }

    @Test
    void aTeamedLineIsWrittenOnTheTeamsBoard() {
        f.teams.put("Owner", "red");
        hear(OWNER, "enemy left");
        assertEquals(List.of("red/public/Owner: enemy left"), f.notes);
    }

    // ---- a call to the side

    void sides() {
        desk.setup(setup("talker", "talker", "off", "talker"));
        f.teams.putAll(Map.of("Owner", "red", "Kid", "red", "MCBot", "red", "MCBot2", "red", "MCBot3", "red", "MCBot4", "blue"));
        f.foes.put("MCBot4", List.of("bow", "archer"));
    }

    @Test
    void aCallGoesToEveryBotOfTheSideAtOnceAndOneAnswers() {
        sides();
        var heard = hear(KID, "focus the archer");
        assertEquals(List.of("MCBot focus MCBot4 by Kid", "MCBot2 focus MCBot4 by Kid"), f.orders, "not one that is off, nor the other side's");
        assertEquals(List.of("default", "mcbot2"), heard.engaged());
        assertEquals("focus", heard.call().mode());
        assertEquals(List.of("MCBot: On MCBot4!"), f.said);
        assertEquals("call", f.turns.getFirst().get("fast_path"));
        ticks(3);
        assertTrue(f.asked.isEmpty(), "no model is asked");
    }

    @Test
    void aCallWithNobodyToTakeItIsTalk() {
        sides();
        assertNull(hear(new Speaker("chat", "Nobody", "u-9", null), "on me").call(), "on no team");
        f.solo = true;
        assertNull(hear(KID, "on me").call(), "a side that plays each for itself");
        assertTrue(f.orders.isEmpty());
    }

    @Test
    void aCallNamingABotIsThatBotsToAnswerAndAStopIsAStop() {
        sides();
        f.text("ok");
        assertNull(hear(OWNER, "mcbot on me").call());
        assertNull(desk.route(OWNER, "stop").call());
        ticks(3);
        assertEquals(1, f.asked.size());
        assertTrue(f.orders.isEmpty());
    }

    @Test
    void aCallOnABotOfTheOtherSideIsStillACall() {
        sides();
        assertEquals("focus", hear(KID, "everyone focus MCBot4").call().mode());
        assertEquals(List.of("MCBot focus MCBot4 by Kid", "MCBot2 focus MCBot4 by Kid"), f.orders);
        assertNull(hear(KID, "MCBot4 you are done").call(), "talk to it is talk");
        assertNull(hear(KID, "mcbot2 focus MCBot4").call(), "one of the own side named: that one's to answer");
        ticks(3);
        assertEquals(2, f.orders.size());
    }

    @Test
    void otherWordsToTheSideAreAnsweredByOneOfIt() {
        sides();
        f.text("pushing left");
        hear(KID, "team what is the plan");
        ticks(3);
        assertEquals(List.of("MCBot: pushing left"), f.said);
        hear(KID, "nice shot");
        ticks(3);
        assertEquals(1, f.asked.size(), "what is said to nobody is only heard");
    }

    @Test
    void aCallIsAnsweredThoughAnOrderFails() {
        sides();
        f.orderFails = true;
        hear(KID, "on me");
        assertTrue(f.said.isEmpty());
        assertEquals("IllegalStateException", f.turns.getFirst().get("error"));
    }

    // ---- stop

    @Test
    void aStopIsImmediateAndNeverReachesTheModel() {
        var heard = hear(OWNER, "stop");
        assertEquals(List.of("MCBot"), f.stopped);
        assertEquals(List.of("MCBot: Stopped."), f.said);
        assertEquals(List.of("default"), heard.stopped());
        assertEquals("stop", f.turns.getFirst().get("fast_path"));
        ticks(3);
        assertTrue(f.asked.isEmpty());
    }

    @Test
    void aBareStopStopsEveryBotAndOneSaysIt() {
        desk.setup(setup("talker", "talker"));
        hear(OWNER, "stop");
        assertEquals(List.of("MCBot", "MCBot2"), f.stopped);
        assertEquals(List.of("MCBot: Stopped."), f.said);
    }

    @Test
    void aNamedStopIsForThatBot() {
        desk.setup(setup("talker", "talker"));
        hear(OWNER, "mcbot2 stop");
        assertEquals(List.of("MCBot2"), f.stopped);
        assertEquals(List.of("MCBot2: Stopped."), f.said);
    }

    @Test
    void aStopWorksWhoeverAnswersTheChat() {
        desk.setup(setup("external", "off"));
        assertEquals(List.of("default", "mcbot2"), hear(OWNER, "stop").stopped());
        assertEquals(List.of("MCBot", "MCBot2"), f.stopped);
        assertTrue(f.said.isEmpty());
    }

    @Test
    void onlyThoseWhoMayCommandStopIt() {
        assertEquals(List.of(), hear(KID, "stop").stopped());
        assertTrue(f.said.isEmpty());
        hear(KID, "mcbot stop");
        assertEquals(List.of("MCBot: Sorry, I only stop for my owner."), f.said);
        assertTrue(f.stopped.isEmpty());
    }

    @Test
    void aFailingStopStillReplies() {
        f.stopFails = true;
        hear(OWNER, "stop");
        assertEquals(List.of("MCBot: Stopped."), f.said);
        assertNotNull(f.turns.getFirst().get("error"));
    }

    @Test
    void aStopDoesNotWaitForASlowTurn() {
        hear(OWNER, "mcbot tell me a story");
        ticks(2);
        hear(OWNER, "stop");
        assertEquals(List.of("MCBot"), f.stopped);
    }

    @Test
    void aStopDropsTheOrderItWasStillThinkingAbout() {
        var thinking = new CompletableFuture<ModelReply>();
        f.script.add(thinking);
        hear(OWNER, "mcbot come here and follow me");
        hear(OWNER, "mcbot then get wood"); // still waiting its turn
        ticks(1);
        hear(OWNER, "mcbot stop");
        assertTrue(thinking.isCancelled());
        ticks(3);
        assertEquals(1, f.asked.size(), "neither order is taken up again");
        assertEquals(List.of(), f.tools);
        assertEquals(2, f.turns.stream().filter(t -> t.containsKey("dropped")).count());
        f.text("hi");
        hear(OWNER, "mcbot hello");
        ticks(2);
        assertEquals(2, f.asked.size(), "and it listens again");
    }

    @Test
    void aStopLeavesAStrangersQuestionAlone() {
        f.text("fine");
        hear(KID, "mcbot how are you");
        hear(OWNER, "mcbot stop");
        ticks(2);
        assertEquals(1, f.asked.size());
    }

    // ---- the model turn

    @Test
    void theModelIsToldWhoAndHowThingsStand() {
        desk.setup(setup("talker", "talker"));
        f.text("hi");
        hear(OWNER, "mcbot hi");
        ticks(3);
        String system = system(0);
        assertTrue(system.startsWith("PROMPT\n\nSOUL of MCBot\n\nYour in-game name is MCBot."));
        assertTrue(system.contains("\"health\":20"));
        assertTrue(system.contains("Other bots here: MCBot2 (gather)"));
        assertTrue(system.contains("Speaking now: Owner. Owner may command you."));
        assertEquals(json("{'role':'user','content':'mcbot hi'}"), f.asked.get(0).get(1));
        assertEquals(4, f.offered.get(0).size());
    }

    @Test
    void aStrangerMayLookOnly() {
        f.calls("gather", "{'item':'x'}");
        f.text("No.");
        hear(KID, "mcbot gather stuff");
        ticks(5);
        assertEquals(2, f.offered.get(0).size());
        assertTrue(system(0).contains("Kid may not command you"));
        assertTrue(f.tools.isEmpty());
        assertTrue(f.asked.get(1).get(3).toString().contains("not available"));
        assertEquals(List.of("MCBot: No."), f.said);
    }

    @Test
    void aToolRunsAsTheSpeakerAndItsAnswerGoesBack() {
        f.calls("gather", "{'item':'oak_log','count':16}");
        f.text("On it.");
        f.answers.add("{'ok':true,'result':{'job':{'id':'j-1'}}}");
        hear(OWNER, "mcbot get wood");
        assertEquals(List.of(), f.tools);
        ticks(1);
        assertEquals(List.of("MCBot gather {\"item\":\"oak_log\",\"count\":16} for chat Owner"), f.tools);
        ticks(3);
        var second = f.asked.get(1);
        assertEquals("assistant", second.get(2).getAsJsonObject().get("role").getAsString());
        assertEquals("c0", second.get(3).getAsJsonObject().get("tool_call_id").getAsString());
        assertTrue(second.get(3).getAsJsonObject().get("content").getAsString().contains("j-1"));
        assertEquals(List.of("MCBot: On it."), f.said);
        var turn = f.turns.getLast();
        assertEquals(List.of(new LinkedHashMap<>(Map.of("name", "gather", "ok", true, "args", json("{'item':'oak_log','count':16}")))), turn.get("tool_calls"));
        assertEquals(2, turn.get("rounds"));
        assertEquals("On it.", turn.get("reply"));
    }

    @Test
    void toolsRunOneAfterAnother() {
        f.calls("stop", "{}", "gather", "{'item':'x'}");
        f.text("ok");
        f.answers.add("{'ok':false,'error':'nope'}");
        hear(OWNER, "mcbot stop that and get x");
        ticks(3);
        assertEquals(List.of("MCBot stop {} for chat Owner", "MCBot gather {\"item\":\"x\"} for chat Owner"), f.tools);
        assertTrue(f.asked.get(1).get(3).toString().contains("nope"));
    }

    @Test
    void badArgumentsGoBackToTheModel() {
        f.script.add(CompletableFuture.completedFuture(new ModelReply("", List.of(
                new ModelReply.Call("c0", "gather", new JsonObject(), "arguments were not valid JSON")), "fake")));
        f.text("Sorry.");
        hear(OWNER, "mcbot go");
        ticks(5);
        assertTrue(f.tools.isEmpty());
        assertTrue(f.asked.get(1).get(3).toString().contains("not valid JSON"));
    }

    @Test
    void theLastRoundOffersNoTools() {
        for (int i = 0; i < 4; i++) f.calls("nonsense", "{}");
        f.text("giving up");
        hear(OWNER, "mcbot loop");
        ticks(20);
        assertEquals(5, f.asked.size());
        assertNull(f.offered.get(4));
        assertEquals(List.of("MCBot: giving up"), f.said);
    }

    @Test
    void anEmptyReplyStillSaysSomething() {
        f.text("");
        hear(OWNER, "mcbot hm");
        ticks(3);
        assertEquals(List.of("MCBot: Okay."), f.said);
    }

    // ---- failures

    @Test
    void aModelThatFailsIsSaidOnceAndNotRemembered() {
        f.script.add(CompletableFuture.failedFuture(new ModelError("provider unreachable (ConnectException)")));
        f.text("ok");
        hear(OWNER, "mcbot one");
        ticks(3);
        assertEquals(List.of("MCBot: I can't think right now (provider unreachable (ConnectException)), but stop still works."), f.said);
        assertEquals("provider unreachable (ConnectException)", f.turns.getLast().get("error"));
        hear(OWNER, "mcbot two");
        ticks(3);
        assertEquals(2, f.asked.get(1).size(), "a failed turn leaves no history");
    }

    @Test
    void anUnexpectedFailureKeepsItsTextToItself() {
        f.script.add(CompletableFuture.failedFuture(new IllegalStateException("secret internals")));
        hear(OWNER, "mcbot one");
        ticks(3);
        assertEquals(List.of("MCBot: I can't think right now (request failed), but stop still works."), f.said);
    }

    @Test
    void aModelThatNeverAnswersTimesOut() {
        var never = new CompletableFuture<ModelReply>();
        f.script.add(never);
        hear(OWNER, "mcbot one");
        ticks(3);
        now += 5_000;
        ticks(2);
        assertTrue(f.said.getFirst().contains("timed out after 5s"));
        assertTrue(never.isCancelled());
    }

    @Test
    void noModelConfigured() {
        var setup = setup("talker");
        var bot = setup.getAsJsonArray("bots").get(0).getAsJsonObject();
        bot.remove("model");
        bot.addProperty("model_error", "unknown backend 'x'");
        desk.setup(setup);
        hear(OWNER, "mcbot hi");
        ticks(3);
        assertTrue(f.said.getFirst().contains("(unknown backend 'x')"));
        hear(OWNER, "stop");
        assertEquals(List.of("MCBot"), f.stopped);
    }

    @Test
    void aFailedSayDoesNotStopTheTalker() {
        f.sayFails = true;
        f.text("a", "b");
        hear(OWNER, "mcbot one");
        hear(OWNER, "mcbot two");
        ticks(6);
        assertEquals(List.of("MCBot: a", "MCBot: b"), f.said);
    }

    // ---- memory, queue, modes

    /** A model shown only "On my way." for an old order copies it: it says so again and calls nothing. */
    @Test
    void anOldOrderIsRememberedWithTheToolsItCalled() {
        f.answers.add("{'ok':true,'job':'j1'}");
        f.calls("gather", "{'item':'oak_log'}");
        f.text("Gathering.", "Sure.");
        hear(OWNER, "MCBot get wood");
        ticks(2);
        ticks(2);
        hear(OWNER, "MCBot more wood");
        ticks(2);
        var sent = f.asked.get(2).asList().stream().map(m -> m.getAsJsonObject()).toList();
        assertEquals(List.of("system", "user", "assistant", "tool", "assistant", "user"),
                sent.stream().map(m -> m.get("role").getAsString()).toList());
        var call = sent.get(2).getAsJsonArray("tool_calls").get(0).getAsJsonObject();
        assertEquals("gather", call.getAsJsonObject("function").get("name").getAsString());
        assertEquals(call.get("id"), sent.get(3).get("tool_call_id"));
        assertTrue(sent.get(3).get("content").getAsString().contains("j1"));
        assertEquals("Gathering.", sent.get(4).get("content").getAsString());
    }

    @Test
    void sixExchangesPerPlayerAreRemembered() {
        for (int i = 0; i < 8; i++) {
            f.text("r" + i);
            hear(OWNER, "mcbot line " + i);
            ticks(3);
        }
        var last = f.asked.get(7);
        assertEquals(14, last.size());
        assertEquals("mcbot line 1", last.get(1).getAsJsonObject().get("content").getAsString());
        assertEquals("r1", last.get(2).getAsJsonObject().get("content").getAsString());
        f.text("x");
        hear(KID, "mcbot hello");
        ticks(3);
        assertEquals(2, f.asked.get(8).size());
    }

    @Test
    void theQueueIsBoundedAndDropsTheOldest() {
        var first = new CompletableFuture<ModelReply>();
        f.script.add(first);
        for (int i = 0; i < 7; i++) { hear(OWNER, "mcbot line " + i); ticks(1); }
        f.text("a", "b", "c", "d");
        first.complete(reply("0"));
        ticks(20);
        assertEquals(5, f.asked.size());
        assertEquals("mcbot line 3", f.asked.get(1).asList().getLast().getAsJsonObject().get("content").getAsString());
        assertEquals(2, f.turns.stream().filter(t -> Boolean.TRUE.equals(t.get("dropped"))).count());
    }

    @Test
    void anotherSetupKeepsTheConversation() {
        f.text("one", "two");
        hear(OWNER, "mcbot a");
        ticks(3);
        desk.setup(setup("talker", "talker"));
        hear(OWNER, "mcbot b");
        ticks(3);
        assertEquals(4, f.asked.get(1).size());
    }

    @Test
    void aBotThatIsGoneHearsNothing() {
        hear(OWNER, "mcbot a");
        ticks(2);
        desk.setup(setup());
        ticks(3);
        assertEquals(List.of(), hear(OWNER, "mcbot stop").addressed());
        assertTrue(f.stopped.isEmpty());
    }

    @Test
    void anExternalBotIsAddressedButNotAnsweredHere() {
        desk.setup(setup("external"));
        assertEquals(List.of("default"), hear(OWNER, "mcbot hi").addressed());
        ticks(3);
        assertTrue(f.asked.isEmpty() && f.said.isEmpty());
    }

    @Test
    void whatBotsSayIsRoomChat() {
        desk.setup(setup("talker", "talker"));
        desk.said("MCBot2", "heading out", null);
        desk.said("MCBot2", "psst", "MCBot");
        desk.said("MCBot2", "for a person", "Owner");
        f.teams.putAll(Map.of("MCBot", "red", "MCBot2", "red"));
        desk.teamSaid("red", "MCBot2", "flanking right");
        desk.said("MCBot2", "[red] flanking right", null);
        f.text("ok");
        hear(OWNER, "mcbot plan?");
        ticks(3);
        String system = system(0);
        assertTrue(system.contains("MCBot2: heading out\nMCBot2 (whisper): psst\nMCBot2 (team): flanking right\n\n"), system);
        assertTrue(system.contains("Team: red | Teammates: MCBot2 | Plan: Focus Bob"));
    }

    @Test
    void theRoomIsBounded() {
        for (int i = 0; i < 20; i++) hear(KID, "line " + i + " " + "z".repeat(150));
        f.text("ok");
        hear(OWNER, "mcbot?");
        ticks(3);
        String room = system(0).substring(system(0).indexOf("context only):\n") + 15, system(0).indexOf("\n\nSpeaking now"));
        assertEquals(ChatDesk.ROOM_CHARS, room.length());
        assertTrue(room.contains("line 19"));
    }

    @Test
    void jobNewsIsSaidInOrderAndOnlyByATalker() {
        var job = json("{'id':'j1','intent':'goto','args':{},'actor':{'source':'chat'},'state':'succeeded'}");
        var slow = new CompletableFuture<ModelReply>();
        f.script.add(slow);
        hear(OWNER, "mcbot hi");
        ticks(2);
        desk.news("mcbot", "job_finished", job);
        ticks(2);
        assertTrue(f.said.isEmpty(), "after the turn under way");
        slow.complete(reply("hello"));
        ticks(3);
        assertEquals(List.of("MCBot: hello", "MCBot: I'm there!"), f.said);
        desk.setup(setup("external"));
        desk.news("mcbot", "job_finished", job);
        desk.news("nobody", "job_finished", job);
        ticks(3);
        assertEquals(2, f.said.size());
    }

    @Test
    void aBadSetupChangesNothing() {
        assertThrows(IllegalArgumentException.class, () -> desk.setup(json("{'bots':7}")));
        assertThrows(IllegalArgumentException.class, () -> desk.setup(setup("loud")));
        assertEquals(List.of("default"), desk.route(OWNER, "mcbot hi").addressed());
    }

    // ---- the orders said all day

    @Test
    void anEverydayOrderNeedsNoModel() {
        var broken = setup("talker");
        broken.getAsJsonArray("bots").get(0).getAsJsonObject().add("model", null);
        desk.setup(broken);
        hear(OWNER, "MCBot come here please");
        assertEquals(List.of("MCBot goto {\"player\":\"" + OWNER.name() + "\"} for " + OWNER.source() + " " + OWNER.name()), f.tools);
        assertEquals(List.of("MCBot: On my way."), f.said);
        assertEquals("plain", f.turns.getLast().get("fast_path"));
        assertTrue(f.asked.isEmpty());
    }

    @Test
    void anEverydayOrderReplacesTheOneItWasStillThinkingAbout() {
        hear(OWNER, "MCBot get me some wood");
        ticks(1);
        assertEquals(1, f.asked.size());
        hear(OWNER, "MCBot what are you doing?");
        ticks(1);
        assertTrue(f.turns.stream().noneMatch(turn -> turn.containsKey("dropped")), "a question leaves it be");
        hear(OWNER, "MCBot follow me");
        assertEquals(Boolean.TRUE, f.turns.get(f.turns.size() - 2).get("dropped"));
        assertEquals("MCBot: Right behind you.", f.said.getLast());
    }

    @Test
    void aRefusedEverydayOrderSaysWhy() {
        f.answers.add("{'ok':false,'error':'Nothing was stopped'}");
        hear(OWNER, "MCBot carry on");
        assertEquals("MCBot: I can't: Nothing was stopped.", f.said.getLast());
    }

    @Test
    void aStrangersOrderIsTheModelsToAnswer() {
        hear(KID, "MCBot follow me");
        ticks(1);
        assertTrue(f.tools.isEmpty());
        assertEquals(1, f.asked.size());
    }
}
