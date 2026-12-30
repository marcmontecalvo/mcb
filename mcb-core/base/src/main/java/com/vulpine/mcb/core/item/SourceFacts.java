package com.vulpine.mcb.core.item;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.world.BlockState;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Where a block or creature is found in the wild. Only what is listed is worth looking for: every block
 * drops something, but nobody goes out to find a lantern.
 *
 * @param where tree, surface, field (what villagers and players sow, so seldom come by), underground or mob
 * @param requiresTool the tool kind without which it yields nothing (shears for a vine), or null
 * @param deposit how it lies in the world; null is bulk. Said in the file, never read from {@code where}: a vine
 *     hangs on a tree but is no tree to fell.
 * @param crop for what is sown and ripens, when it is ripe and what it gives then; null for the rest
 * @param dimension the one dimension it lies in, or null where the file names none
 */
public record SourceFacts(String where, String requiresTool, DepositKind deposit, Crop crop, String dimension) {
    /** How a source lies in the world: an ore vein, a tree, or bulk that is dug anywhere. */
    public enum DepositKind { VEIN, TREE, BULK }

    /**
     * A plant worth cutting only once it is ripe. The drop table has what a block of the default state drops, which for
     * a crop is one just sown.
     *
     * @param ripe the properties it has then
     * @param gives what one ripe plant drops
     * @param seed what is sown to have it again
     */
    public record Crop(Map<String, String> ripe, List<Loot> gives, String seed) {
        public Crop {
            ripe = Map.copyOf(ripe);
            gives = List.copyOf(gives);
        }
    }

    public SourceFacts {
        if (deposit == null) deposit = DepositKind.BULK;
    }

    /** A source of which the file says nothing about deposits: bulk. */
    public SourceFacts(String where, String requiresTool) {
        this(where, requiresTool, null);
    }

    public SourceFacts(String where, String requiresTool, DepositKind deposit) {
        this(where, requiresTool, deposit, null, null);
    }

    /** Whether the block in this state gives what the source is listed for: a crop only when it is ripe. */
    public boolean ripe(String state) {
        if (crop == null) return true;
        var is = BlockState.parse(state);
        return crop.ripe().entrySet().stream().allMatch(e -> e.getValue().equals(is.property(e.getKey())));
    }

    /** What one gives when it is ripe; empty where the drop table says it. */
    public List<Loot> gives() { return crop == null ? List.of() : crop.gives(); }

    /** What is sown to have it again; null for what is not sown. */
    public String seed() { return crop == null ? null : crop.seed(); }

    /** Parses a sources file, in id order; null is no sources. */
    static Map<String, SourceFacts> fromJson(String json) {
        if (json == null) return Map.of();
        Map<String, SourceFacts> out = new TreeMap<>();
        JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("sources").entrySet().forEach(e -> {
            JsonObject s = e.getValue().getAsJsonObject();
            out.put(e.getKey(), new SourceFacts(s.get("where").getAsString(),
                s.has("requires_tool") ? s.get("requires_tool").getAsString() : null,
                declaredDeposit(e.getKey(), s), crop(s), s.has("dimension") ? s.get("dimension").getAsString() : null));
        });
        return Collections.unmodifiableMap(out);
    }

    private static Crop crop(JsonObject source) {
        if (!source.has("ripe")) return null;
        var ripe = new TreeMap<String, String>();
        source.getAsJsonObject("ripe").entrySet().forEach(e -> ripe.put(e.getKey(), e.getValue().getAsString()));
        return new Crop(ripe, DropTable.loot(source.get("gives")), source.get("seed").getAsString());
    }

    /** {@code "deposit": "vein"} or {@code "tree"}; bulk is what has no field, so the file never says it. */
    private static DepositKind declaredDeposit(String id, JsonObject source) {
        if (!source.has("deposit")) return null;
        String said = source.get("deposit").getAsString();
        return switch (said) {
            case "vein", "tree" -> DepositKind.valueOf(said.toUpperCase(Locale.ROOT));
            default -> throw new IllegalArgumentException(id + ": unknown deposit " + said);
        };
    }
}
