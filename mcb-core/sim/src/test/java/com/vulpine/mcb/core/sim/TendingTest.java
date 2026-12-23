package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.world.Box;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Items used on blocks that are lit, stacked and grown. */
class TendingTest {
    private static final String CANDLE = "minecraft:red_candle", MEAL = "minecraft:bone_meal", FLINT = "minecraft:flint_and_steel";
    private final Simulation sim = T.flat();
    private final SimBody body = sim.addBody("a", c(0, 1, 0), Map.of(CANDLE, 4, MEAL, 20, FLINT, 1, "minecraft:iron_shovel", 1,
        "minecraft:kelp", 3, "minecraft:tall_grass", 1, "minecraft:wooden_hoe", 1));

    private String used(int x, String state, String item) {
        sim.world().set(c(x, 1, 0), state);
        Action a = body.useBlock(c(x, 1, 0), item);
        assertEquals(Action.Status.DONE, a.status(), a.reason() + " " + a.detail());
        return sim.world().state(c(x, 1, 0));
    }

    @Test
    void oneMoreCandleAndALight() {
        assertEquals("minecraft:red_candle[candles=2,lit=false]", used(2, CANDLE + "[candles=1,lit=false]", CANDLE));
        assertEquals(3, body.items().count(CANDLE));
        assertEquals("minecraft:red_candle[candles=2,lit=true]", used(2, CANDLE + "[candles=2,lit=false]", FLINT));
        assertEquals("minecraft:campfire[lit=false]", used(2, "minecraft:campfire[lit=true]", "minecraft:iron_shovel"));
        assertEquals("minecraft:red_candle_cake[lit=false]", used(2, "minecraft:cake[bites=0]", CANDLE));
        assertEquals(1, body.items().count(FLINT));
        assertEquals("minecraft:red_candle[candles=4,lit=false]", used(2, CANDLE + "[candles=4,lit=false]", CANDLE));
    }

    @Test
    void boneMealGrows() {
        assertEquals("minecraft:sweet_berry_bush[age=2]", used(2, "minecraft:sweet_berry_bush[age=1]", MEAL));
        assertEquals("minecraft:tall_grass[half=lower]", used(2, "minecraft:short_grass", MEAL));
        assertEquals("minecraft:tall_grass[half=upper]", sim.world().state(c(2, 2, 0)));
        assertEquals(18, body.items().count(MEAL));
        sim.world().set(c(2, 1, 0), "minecraft:nether_wart[age=0]");
        assertEquals("no_effect", body.useBlock(c(2, 1, 0), MEAL).reason());
        assertEquals(18, body.items().count(MEAL));
    }

    @Test
    void aHoeAndAShovelTurnOpenEarth() {
        assertEquals("minecraft:farmland[moisture=0]", used(1, "minecraft:dirt", "minecraft:wooden_hoe"));
        assertEquals("minecraft:dirt_path", used(1, "minecraft:grass_block[snowy=false]", "minecraft:iron_shovel"));
    }

    @Test
    void aSaplingBecomesATree() {
        sim.world().set(c(2, 1, 0), "minecraft:birch_sapling[stage=0]");
        for (int i = 0; i < 20 && !sim.world().state(c(2, 1, 0)).contains("_log"); i++) body.useBlock(c(2, 1, 0), MEAL);
        assertEquals("minecraft:birch_log[axis=y]", sim.world().state(c(2, 5, 0)));
    }

    @Test
    void aStateThatNoClickMakesIsRefused() {
        assertEquals("state_unreachable", body.placeBlock(c(2, 1, 0), CANDLE + "[candles=2,lit=false]").reason());
        assertEquals("state_unreachable", body.placeBlock(c(2, 1, 0), "minecraft:wheat[age=7]", MEAL).reason());
        assertEquals(Action.Status.DONE, body.placeBlock(c(2, 1, 0), "minecraft:tall_grass[half=lower]").status());
    }

    @Test
    void aFlameMakesAFireOrAPortal() {
        assertEquals(Action.Status.DONE, body.useBlock(c(2, 1, 0), FLINT).status());
        assertEquals("minecraft:fire[age=0]", sim.world().state(c(2, 1, 0)));
        sim.world().fill(Box.of(c(3, 1, -2), c(3, 5, 1)), "minecraft:obsidian");
        sim.world().fill(Box.of(c(3, 2, -1), c(3, 4, 0)), "minecraft:air");
        sim.world().set(c(2, 1, 0), "minecraft:air");
        assertEquals(Action.Status.DONE, body.useBlock(c(3, 2, 0), FLINT).status());
        assertEquals("minecraft:nether_portal[axis=z]", sim.world().state(c(3, 4, -1)));
    }
}
