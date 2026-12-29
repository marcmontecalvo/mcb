package com.vulpine.mcb.core.orders;

import static com.vulpine.mcb.core.orders.ArgumentsTest.json;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuthorityTest {
    static final Actor MARC = new Actor("chat", "Marc", "U-1", null);
    static final Actor KID = new Actor("command", "Kid", "u-2", null);
    @TempDir Path folder;

    private Path config(String text) throws Exception { return Files.writeString(folder.resolve("companion.json"), text.replace('\'', '"')); }

    @Test
    void onlyTheListedCommandByUuidOrNameInAnyCase() throws Exception {
        var both = Authority.read(config("{'owners':['u-1'],'allowlist':['KID']}"));
        assertTrue(both.commands(MARC) && both.commands(KID) && both.attacksPlayers(KID));
        var one = Authority.read(config("{'owners':['u-1'],'allowlist':[]}"));
        assertTrue(one.commands(MARC) && !one.commands(KID) && !one.attacksPlayers(KID));
        assertFalse(one.commands(new Actor("chat", null, null, null)));
    }

    @Test
    void withNobodyListedEveryPlayerCommandsButNoneHasAPlayerHit() throws Exception {
        for (var open : List.of(Authority.read(null), Authority.read(folder.resolve("none.json")), Authority.read(config("{}")),
                Authority.read(config("{'owners':[],'allowlist':null}")))) {
            assertTrue(open.commands(KID));
            assertFalse(open.attacksPlayers(KID));
            assertTrue(open.attacksPlayers(Actor.API));
        }
    }

    @Test
    void aFileThatCannotBeReadLetsNoPlayerIn() throws Exception {
        for (String broken : new String[] {"{oops", "[]", "", "{'owners':'u-1'}", "{'owners':[{}]}", "{'owners':['']}"}) {
            var shut = Authority.read(config(broken));
            assertFalse(shut.commands(MARC), broken);
            assertTrue(shut.commands(Actor.API), broken);
        }
    }

    @Test
    void anotherBotOrdersNothing() {
        var bot = new Actor("bot", "MCBot", null, null);
        assertFalse(Authority.EVERYONE.commands(bot));
        assertFalse(Authority.parse(json("{'owners':['mcbot']}")).attacksPlayers(bot));
        assertTrue(Authority.EVERYONE.commands(new Actor("mcp", null, null, null)));
    }

    @Test
    void anEditCountsAtOnce() throws Exception {
        var file = new AuthorityFile(config("{'owners':['u-1']}"));
        assertFalse(file.get().commands(KID));
        assertSame(file.get(), file.get());
        Files.setLastModifiedTime(config("{'owners':['u-2']}"), FileTime.fromMillis(5_000));
        assertTrue(file.get().commands(KID));
        Files.delete(folder.resolve("companion.json"));
        assertTrue(file.get().commands(MARC));
        assertTrue(new AuthorityFile(null).get().anyone());
    }

    @Test
    void anActorReadsAsItIsWritten() {
        var there = new Actor("chat", "Marc", "u1", List.of(1.5, 64.0, -2.25));
        assertEquals(there, Actor.parse(there.toJson()));
        assertEquals(Actor.API, Actor.parse(json("{'source':'api'}")));
        assertThrows(IllegalArgumentException.class, () -> Actor.parse(json("{'source':'telepathy'}")));
        assertThrows(RuntimeException.class, () -> Actor.parse(json("{}")));
        assertThrows(IllegalArgumentException.class, () -> Actor.parse(null));
    }
}
