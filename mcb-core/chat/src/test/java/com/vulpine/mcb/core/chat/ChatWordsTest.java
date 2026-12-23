package com.vulpine.mcb.core.chat;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ChatWordsTest {
    @ParameterizedTest
    @CsvSource({
        "mcbot2 come here, MCBot2, true", "hey @MCBot2!, MCBot2, true", "mcbot2 come here, MCBot, false",
        "mcbot12, MCBot2, false", "MCBot and MCBot2, MCBot, true", "mcbots are cool, MCBot, false", "xmcbot, MCBot, false"})
    void aBotIsNamedByItsOwnNameOnly(String line, String bot, boolean named) {
        assertEquals(named, ChatWords.names(line, bot));
    }

    @ParameterizedTest
    @ValueSource(strings = {"stop", "Stop!", "MCBot, stop", "mcbot stop it", "@mcbot halt", "wait", "freeze", "cancel",
        "enough", "stop stop", "please stop", "stop mcbot."})
    void aLineOfOnlyStopWordsIsAStop(String line) {
        assertTrue(ChatWords.isStop(line, "MCBot"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"mcbot stop digging that hole", "mcbot please", "", "mcbot2 stop", "now"})
    void anythingElseIsNot(String line) {
        assertFalse(ChatWords.isStop(line, "MCBot"));
    }

    @Test
    void groupWordsStandAlone() {
        for (String line : List.of("everyone grab wood", "team regroup", "All  Bots here", "both of you", "guys!"))
            assertTrue(ChatWords.isGroup(line), line);
        for (String line : List.of("teamwork", "robots", "hello")) assertFalse(ChatWords.isGroup(line), line);
    }

    @Test
    void aReplyIsOneOrTwoChatLines() {
        assertEquals(List.of("a b c"), ChatWords.lines("a\n\n  b  c"));
        assertEquals(List.of(), ChatWords.lines(" \n "));
        String words = IntStream.range(0, 120).mapToObj(i -> "word" + i).collect(Collectors.joining(" "));
        var lines = ChatWords.lines(words);
        assertEquals(2, lines.size());
        assertTrue(lines.stream().allMatch(l -> l.length() <= 256));
        assertTrue(lines.get(1).endsWith("..."));
        String two = "abcdefgh ".repeat(40).strip();
        assertEquals(two, String.join(" ", ChatWords.lines(two)));
        var cut = ChatWords.lines("x".repeat(900));
        assertEquals(List.of(256, 256), cut.stream().map(String::length).toList());
    }

    @Test
    void aCutNeverSplitsASurrogatePair() {
        var lines = ChatWords.lines("y".repeat(255) + "\uD83D\uDE00".repeat(200));
        for (String line : lines) {
            assertFalse(Character.isLowSurrogate(line.charAt(0)), line);
            assertFalse(Character.isHighSurrogate(line.replace("...", "").charAt(line.replace("...", "").length() - 1)), line);
        }
    }
}
