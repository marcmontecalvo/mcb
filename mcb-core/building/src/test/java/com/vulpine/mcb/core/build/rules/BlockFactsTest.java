package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.item.BlockFacts;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BlockFactsTest {
    /** The build rules were recorded against these facts: base's game pack must say the same of every block. */
    @Test
    void theSharedTableSaysWhatThePlannerWasRecordedWith() {
        BlockFacts shipped = BlockFacts.vanilla();
        assertSame(shipped, BlockFacts.vanilla(), "loaded once");
        BlockFacts golden = Facts.vanilla();
        var ids = JsonParser.parseString(Golden.files().text("blocks/block_facts.json"))
            .getAsJsonObject().getAsJsonObject("blocks").keySet();
        assertTrue(ids.size() > 1000, "the whole pack: " + ids.size());
        for (String id : ids) {
            assertTrue(shipped.has(id), id);
            BlockFacts.Fact recorded = golden.of(id);
            BlockFacts.Fact now = shipped.of(id);
            assertEquals(recorded.item(), now.item(), id);
            assertEquals(recorded.gravity(), now.gravity(), id);
            assertEquals(recorded.needsSupport(), now.needsSupport(), id);
            assertEquals(recorded.fullCube(), now.fullCube(), id);
        }
    }

    @Test
    void missingIdsReadAsEmptyFacts() {
        BlockFacts f = BlockFacts.vanilla();
        assertFalse(f.has("minecraft:not_a_block"));
        assertEquals(BlockFacts.NONE, f.of("minecraft:not_a_block"));
        assertNull(BlockFacts.NONE.item());
        assertTrue(BlockFacts.NONE.fullCube());
        assertFalse(BlockFacts.empty().has("minecraft:stone"));
    }

    @Test
    void jsonDefaultsAndNulls() {
        BlockFacts f = BlockFacts.fromJson("{\"blocks\":{\"a:b\":{},\"a:c\":{\"item\":null,\"gravity\":null,"
            + "\"needs_support\":null,\"full_cube\":null},\"a:d\":{\"item\":\"a:d\",\"gravity\":true,"
            + "\"needs_support\":\"below\",\"full_cube\":false}}}");
        assertEquals(new BlockFacts.Fact(null, false, null, true), f.of("a:b"));
        assertEquals(new BlockFacts.Fact(null, false, null, true), f.of("a:c"));
        assertEquals(new BlockFacts.Fact("a:d", true, "below", false), f.of("a:d"));
    }

    @Test
    void plusLetsTheOtherTableWin() {
        BlockFacts a = BlockFacts.of(Map.of("x:y", new BlockFacts.Fact("x:y", false, null, true)));
        BlockFacts b = BlockFacts.of(Map.of("x:y", new BlockFacts.Fact("x:z", true, null, true)));
        assertEquals("x:z", a.plus(b).of("x:y").item());
        assertEquals("x:y", a.of("x:y").item());
    }
}
