package com.vulpine.mcb.body;

import com.vulpine.mcb.core.companion.PlaceBook;
import com.vulpine.mcb.core.world.Cell;

import java.util.List;
import java.util.Map;

/** The home and the death a body files itself, and how a place is told. */
public final class PlaceOpsTest {
    private static final String OW = "minecraft:overworld";

    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    public static void main(String[] args) {
        Cell feet = new Cell(10, 64, -3);
        var fresh = new PlaceBook();
        check(PlaceOps.recordHome(fresh, "alex", OW, feet), "the first appearance sets a home");
        check(fresh.find("alex", OW, "home").provenance().equals("spawn"), "provenance spawn");
        check(!PlaceOps.recordHome(fresh, "alex", OW, new Cell(0, 0, 0)) && fresh.find("alex", OW, "home").cell().equals(feet), "a home is not replaced");
        check(PlaceOps.recordHome(fresh, "alex", "minecraft:the_nether", feet), "another dimension has no home yet");
        PlaceOps.recordDeath(fresh, "alex", OW, new Cell(5, 5, 5));
        PlaceOps.recordDeath(fresh, "alex", OW, new Cell(6, 6, 6));
        check(fresh.find("alex", OW, "death").cell().equals(new Cell(6, 6, 6)) && fresh.find("alex", OW, "death").provenance().equals("died"), "a death replaces the last");
        check(PlaceOps.describe(fresh.find("alex", OW, "home")).equals(Map.of("name", "home", "kind", "home", "dimension", OW, "position", List.of(10, 64, -3),
                "provenance", "spawn")), "told");
        System.out.println("PlaceOpsTest ok");
    }
}
