package com.vulpine.mcb.core.chat;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class OpenAiChatTest {
    static JsonObject json(String text) { return JsonParser.parseString(text.replace('\'', '"')).getAsJsonObject(); }

    static final ChatSetup.Endpoint ATOM = new ChatSetup.Endpoint("http://x/v1/chat/completions", "qwen", "KEY", false, null, 20_000);

    static ModelReply parse(String body) { return OpenAiChat.parse(body.replace('\'', '"'), ATOM); }

    @Test
    void theRequestCarriesTheModelsSwitches() {
        var tools = new JsonArray();
        tools.add(json("{'name':'goto','description':'Walk','input_schema':{'type':'object'}}"));
        var body = OpenAiChat.request(ATOM, new JsonArray(), tools);
        assertEquals("qwen", body.get("model").getAsString());
        assertEquals(400, body.get("max_tokens").getAsInt());
        assertEquals("auto", body.get("tool_choice").getAsString());
        assertEquals(json("{'type':'function','function':{'name':'goto','description':'Walk','parameters':{'type':'object'}}}"),
                body.getAsJsonArray("tools").get(0));
        assertFalse(body.getAsJsonObject("chat_template_kwargs").get("enable_thinking").getAsBoolean());
        assertFalse(body.has("reasoning_effort"));
        assertFalse(body.toString().contains("KEY"));
    }

    @Test
    void noToolsAndAnEffort() {
        var body = OpenAiChat.request(new ChatSetup.Endpoint("u", "m", null, null, "none", 1), new JsonArray(), null);
        assertFalse(body.has("tools") || body.has("tool_choice") || body.has("chat_template_kwargs"));
        assertEquals("none", body.get("reasoning_effort").getAsString());
    }

    @Test
    void thinkingIsStrippedFromTheText() {
        assertEquals("Hi", parse("{'model':'q2','choices':[{'message':{'content':'<think>a\\nb</think> Hi '}}]}").text());
        assertEquals("", parse("{'choices':[{'message':{'content':'<think>never ends'}}]}").text());
        assertEquals("", parse("{'choices':[{'message':{'content':null}}]}").text());
        assertEquals("q2", parse("{'model':'q2','choices':[{'message':{'content':'x'}}]}").model());
        assertEquals("qwen", parse("{'choices':[{'message':{'content':'x'}}]}").model());
    }

    @Test
    void toolCallsInEveryShapeAModelSends() {
        var calls = OpenAiChat.parse("""
            {"choices":[{"message":{"content":"","tool_calls":[
              {"id":"a","function":{"name":"goto","arguments":"{\\"x\\":1}"}},
              {"function":{"name":"stop","arguments":""}},
              {"id":"c","function":{"name":"gather","arguments":"{oops"}},
              {"id":"d","function":{"name":"gather","arguments":"[1]"}},
              {"id":"e","function":{"name":"say","arguments":{"text":"hi"}}},
              {"id":"f","function":{}}, 7]}}]}""", ATOM).calls();
        assertEquals(5, calls.size());
        assertEquals(1, calls.get(0).args().get("x").getAsInt());
        assertEquals("call_1", calls.get(1).id());
        assertNull(calls.get(1).error());
        assertTrue(calls.get(2).error().contains("not valid JSON"));
        assertTrue(calls.get(3).error().contains("must be a JSON object"));
        assertEquals("hi", calls.get(4).args().get("text").getAsString());
    }

    @Test
    void aBadAnswerIsNamedWithoutItsText() {
        for (String body : new String[] {"{}", "{'choices':[]}", "{'choices':[{'message':7}]}", "[]"}) {
            var error = assertThrows(ModelError.class, () -> parse(body));
            assertEquals("malformed response", error.getMessage());
        }
        assertEquals("provider response was not JSON", assertThrows(ModelError.class, () -> parse("<html>secret")).getMessage());
    }
}
