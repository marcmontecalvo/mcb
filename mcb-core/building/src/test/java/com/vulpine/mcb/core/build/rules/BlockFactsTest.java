package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.testing.Facts;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BlockFactsTest {
    @Test
    void shippedResourceIsTheRecordedPack() {
        BlockFacts shipped = BlockFacts.vanilla();
        assertSame(shipped, BlockFacts.vanilla(), "loaded once");
        BlockFacts golden = Facts.vanilla();
        // Same facts for every id the golden lists (spot-check the interesting kinds, then a full sweep).
        for (String id : new String[] {"minecraft:oak_door", "minecraft:wall_torch", "minecraft:sand", "minecraft:oak_fence"}) {
            assertEquals(golden.of(id), shipped.of(id), id);
            assertTrue(shipped.has(id), id);
        }
        String text = Golden.files().text("blocks/block_facts.json");
        assertEquals(text, new String(read(), java.nio.charset.StandardCharsets.UTF_8), "resource is a byte copy of the golden");
    }

    private static byte[] read() {
        try (var in = BlockFacts.class.getResourceAsStream("block_facts.json")) {
            return in.readAllBytes();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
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
