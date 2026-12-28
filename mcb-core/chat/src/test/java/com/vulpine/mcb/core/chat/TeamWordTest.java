package com.vulpine.mcb.core.chat;

import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TeamWordTest {
    /** Nearest first. */
    static final Map<String, List<String>> FOES = new LinkedHashMap<>();
    static {
        FOES.put("Bob", List.of("sword"));
        FOES.put("Bobby", List.of("bow", "archer"));
        FOES.put("minecraft:cave_spider", List.of("cave spider"));
        FOES.put("Zed", List.of("bow", "archer"));
    }

    static void says(String line, String mode, String target) {
        var word = TeamWord.of(line, FOES);
        assertNotNull(word, line);
        assertEquals(mode, word.mode(), line);
        assertEquals(target, word.target(), line);
    }

    @Test
    void aFoeIsCalledByNameTypeOrWeapon() {
        says("focus Bob", "focus", "Bob");
        says("Everyone, get bobby NOW!", "focus", "Bobby");
        says("guys take out the archer please", "focus", "Bobby");
        says("kill the cave spiders", "focus", "minecraft:cave_spider");
        says("gang up on zed", "focus", "Zed");
        says("flank zed", "flank", "Zed");
    }

    @Test
    void theOtherCallsNeedNoTarget() {
        says("on me!", "regroup", null);
        says("team regroup", "regroup", null);
        says("stay with me", "regroup", null);
        says("hold here", "hold", null);
        says("spread out", "split", null);
        says("help me", "protect", null);
        says("cover me please", "protect", null);
        says("keep your distance", "kite", null);
        says("squad, do your thing", "auto", null);
    }

    @Test
    void whatIsNotWhollyACallIsTalk() {
        for (String line : List.of("focus", "focus the wizard", "nice shot Bob", "did you kill Bob?", "help me build a house",
                "i will hold here while you go", "", "team", "please"))
            assertNull(TeamWord.of(line, FOES), line);
    }

    @Test
    void theAnswerSaysWhatTheyDo() {
        assertEquals("On Bob!", TeamWord.of("focus bob", FOES).reply("Owner"));
        assertEquals("On the cave spider!", TeamWord.of("focus cave spider", FOES).reply("Owner"));
        for (String line : List.of("on me", "hold", "spread out", "help", "back off", "fight freely", "flank bob"))
            assertFalse(TeamWord.of(line, FOES).reply("Owner").isBlank());
        assertTrue(TeamWord.of("on me", FOES).reply("Owner").contains("Owner"));
    }
}
