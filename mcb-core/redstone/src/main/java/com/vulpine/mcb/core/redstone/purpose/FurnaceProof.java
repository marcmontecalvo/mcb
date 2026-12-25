package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;
import java.util.Map;

/** Smelts something in a furnace whose drawing does not show where that ends up: it burns, and nothing is left in it. */
final class FurnaceProof extends Proof {
    private static final String ORE = "minecraft:raw_iron", MADE = "minecraft:iron_ingot";
    private static final int EACH = 200, SPARE = 200;

    private final Cell ore, fuel, furnace;
    private final int count;
    private int lit;

    /** @param ore the block over it that fills it, {@code fuel} the one that brings the fuel, or the furnace itself */
    FurnaceProof(WorldView world, Cell ore, Cell fuel, Cell furnace, int count) {
        super(world);
        this.ore = ore;
        this.fuel = fuel;
        this.furnace = furnace;
        this.count = count;
    }

    @Override
    protected void see() {
        if ("true".equals(BlockState.property(String.valueOf(world.state(furnace)), "lit"))) lit++;
    }

    @Override
    protected void begin() {
        ask(Act.LOOK, fuel, Map.of(), inside -> {
            if (inside.isEmpty()) ask(Act.PUT, fuel, Map.of("minecraft:coal", 1), now -> put());
            else put();
        });
    }

    private void put() {
        ask(Act.PUT, ore, Map.of(ORE, count), inside -> watch(EACH * count + SPARE, () -> false, () -> ask(Act.LOOK, ore, Map.of(), above -> ask(Act.LOOK, furnace, Map.of(), in -> {
            int raw = count(above).getOrDefault(ORE, 0) + count(in).getOrDefault(ORE, 0), made = count(in).getOrDefault(MADE, 0);
            if (lit < EACH * count / 2) end(Verdict.FAILS, "the furnace at " + furnace.text() + (lit == 0 ? " does not burn" : " goes out too soon"));
            else if (raw > 0) end(Verdict.FAILS, raw + " of " + count + " raw iron are not smelted");
            else if (made > 0) end(Verdict.FAILS, "nothing takes the iron out of the furnace at " + furnace.text());
            else end(Verdict.WORKS, "the furnace at " + furnace.text() + " smelted " + count + " raw iron and passed the ingots on; the drawing does not show where to");
        }))));
    }
}
