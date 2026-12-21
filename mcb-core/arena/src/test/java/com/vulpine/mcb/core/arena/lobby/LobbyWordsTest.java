package com.vulpine.mcb.core.arena.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.vulpine.mcb.core.arena.lobby.LobbyState.Respawns;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LobbyWordsTest {
    @Test
    void aTitleHasACapitalAfterAnythingThatIsNotALetter() {
        assertEquals("Iron Golem", LobbyWords.title("iron golem"));
        assertEquals("Vault 2B", LobbyWords.title("VAULT 2b"));
        assertEquals("Don'T", LobbyWords.title("don't"));
        assertEquals("", LobbyWords.title(""));
    }

    @Test
    void textIsCutByCharactersAndNeverThroughOne() {
        assertEquals("👑👑", LobbyWords.head("👑👑👑", 2));
        assertEquals("ab", LobbyWords.cut("ab cd", 3), "no space is left at the end");
        assertEquals("abc", LobbyWords.cut("abc", 3));
        assertEquals("👑 king", LobbyWords.upperFirst("👑 king"));
        assertEquals("No mobs", LobbyWords.upperFirst("no mobs"));
        assertEquals("", LobbyWords.upperFirst(""));
    }

    @Test
    void aLengthRoundsHalvesToTheEvenSecond() {
        assertEquals("0s", LobbyWords.duration(-4));
        assertEquals("2s", LobbyWords.duration(2.5));
        assertEquals("4s", LobbyWords.duration(3.5));
        assertEquals("1m 0s", LobbyWords.duration(59.6));
        assertEquals("2m 5s", LobbyWords.duration(125));
    }

    @Test
    void respawnWordsSayHowManyAndWhose() {
        assertEquals("1 respawn each", LobbyWords.respawnLabel(new Respawns("player", 1)));
        assertEquals("5 respawns per team, shared", LobbyWords.respawnLabel(new Respawns("team", 5)));
        assertEquals("No respawns", LobbyWords.respawnLabel(new Respawns("elimination", 0)));
        assertEquals("3 each", LobbyWords.respawnValue(new Respawns("player", 3)));
    }

    @Test
    void mobsAreNamedNotListedById() {
        assertEquals("1 Iron Golem", LobbyWords.mobText(new LobbyState.MobGroup("m-1", "red", "minecraft:iron_golem", 1)));
        assertEquals("3 Wither Skeletons", LobbyWords.mobText(new LobbyState.MobGroup("m-1", "red", "wither_skeleton", 3)));
        assertEquals("2 Witches", LobbyWords.mobText(new LobbyState.MobGroup("m-1", "red", "minecraft:witch", 2)));
    }

    @Test
    void livesReadBackWhatTheySay() {
        for (var respawns : new Respawns[] {new Respawns("elimination", 0), new Respawns("player", 1), new Respawns("team", 99)})
            assertEquals(respawns, LobbyWords.parseLives(LobbyWords.livesId(respawns)));
        for (var bad : new String[] {null, "", "player", "player:0", "team:100", "player:-1", "squad:3", "player:1234567890"})
            assertNull(LobbyWords.parseLives(bad), bad);
    }

    @Test
    void aDraftDropsWhatIsNotASetting() {
        var draft = SettingsDraft.NONE.with(Map.of("mode", " Waves ", "reroll", "on", "waves", 0, "uneven", "maybe", "then", "settings",
                "action", "settings_draft", "team_kit_", "tank", "team_kit_2", "tank", "team_kit_red", "Tank"));
        assertEquals(Map.of("mode", "waves", "reroll", true, "waves", false, "team_kit_red", "tank"), draft.values());
        assertEquals(draft, draft.with(Map.of("respawns", 100, "kit", "  ")), "out of range or empty changes nothing");
        assertEquals("team:3", draft.with(Map.of("respawns", 3, "shared", true)).values().get("lives"));
        assertEquals("elimination", draft.with(Map.of("respawns", 0, "shared", true)).values().get("lives"));
        assertEquals("player:4", draft.with(Map.of("respawns", "4")).values().get("lives"));
    }
}
