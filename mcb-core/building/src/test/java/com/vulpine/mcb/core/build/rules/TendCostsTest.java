package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.Golden;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** The bill the lab's chests are filled by (tests/test_tend.py reads the same table) is what the crew uses. */
class TendCostsTest {
    @Test
    void theyAgreeWithTheBill() throws IOException {
        Path table = Golden.dir().toAbsolutePath().getParent().getParent().resolve("tests/fixtures/tend-costs.json");
        JsonObject costs = JsonParser.parseString(Files.readString(table)).getAsJsonObject();
        assertFalse(costs.isEmpty());
        costs.entrySet().forEach(row -> {
            Map<String, Integer> want = new TreeMap<>();
            row.getValue().getAsJsonObject().entrySet().forEach(e -> want.put(e.getKey(), e.getValue().getAsInt()));
            assertEquals(want, new TreeMap<>(Materials.cost(row.getKey(), BlockFacts.vanilla())), row.getKey());
        });
    }
}
