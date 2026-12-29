package com.vulpine.mcb.core.gather;

import static com.vulpine.mcb.core.gather.Wilds.GROUND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.world.BlockState;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Ripe crops as a source: food for a starving body, and an item like any other for a job that wants one. */
class HarvestTest {
    private static final String CARROTS = "minecraft:carrots", WHEAT = "minecraft:wheat", DIRT = "minecraft:dirt";
    private static final Vitals STARVING = new Vitals(20, 20, 10, 0);

    /** A field of five by four from {@code x}: rows of ripe crops, every fifth plant still growing, a ditch beside it. */
    private static Wilds field(Wilds wilds, int x, String crop, int ripe, int growing) {
        for (int dx = 0; dx < 5; dx++) {
            for (int dz = 0; dz < 4; dz++) {
                wilds.put(x + dx, GROUND - 1, dz, "minecraft:farmland[moisture=7]");
                wilds.put(x + dx, GROUND, dz, crop + "[age=" + (young(dx, dz) ? growing : ripe) + "]");
            }
            wilds.put(x + dx, GROUND - 1, -1, "minecraft:water[level=0]");
        }
        return wilds;
    }

    private static boolean young(int dx, int dz) { return (dx + dz) % 5 == 0; }

    /** The growing plants still grow, and nothing of the field lies bare: what was cut is sown again. */
    private static int sownAgain(Wilds wilds, int x, String crop, int growing) {
        int sown = 0;
        for (int dx = 0; dx < 5; dx++) for (int dz = 0; dz < 4; dz++) {
            var state = BlockState.parse(wilds.at(x + dx, GROUND, dz));
            assertEquals(crop, state.name(), () -> "a bare spot in the field\n" + wilds.report());
            if (young(dx, dz)) assertEquals(String.valueOf(growing), state.property("age"), "a growing plant is left");
            else if (state.property("age").equals("0")) sown++;
        }
        return sown;
    }

    @Test
    void aStarvingBodyHarvestsRipeCarrotsEatsAndSowsThemAgain() {
        var wilds = field(new Wilds(), 8, CARROTS, 7, 3);
        SimBody body = wilds.body("b0", 0, 0).vitals(STARVING);
        wilds.gather(DIRT, 8).until(() -> body.vitals().food() > 10, 1500).run(3000).print("carrots").done();
        assertTrue(body.vitals().food() > 10, wilds::report);
        assertTrue(sownAgain(wilds, 8, CARROTS, 3) > 0, wilds::report);
    }

    @Test
    void aStarvingBodyMakesBreadOfRipeWheat() {
        var wilds = field(new Wilds(), 8, WHEAT, 7, 5);
        SimBody body = wilds.body("b0", 0, 0, "minecraft:oak_log", 2).vitals(STARVING);
        wilds.gather(DIRT, 8).until(() -> body.vitals().food() > 10, 3000).run(3000).print("bread").done();
        assertTrue(body.vitals().food() > 10, wilds::report);
        sownAgain(wilds, 8, WHEAT, 5);
    }

    @Test
    void aFieldThatIsNotRipeIsLeftAlone() {
        var wilds = field(new Wilds(), 8, CARROTS, 6, 3);
        wilds.body("b0", 0, 0).vitals(STARVING);
        wilds.start(Map.of("want", Map.of(DIRT, 4), "starter_tools", false, "explore_cap", 0)).run(3000).done();
        assertEquals(0, sownAgain(wilds, 8, CARROTS, 3));
        assertEquals(0, wilds.held("minecraft:carrot"));
    }

    /** Too hurt to hunt (health 6 or less), it still walks into a field. */
    @Test
    void aStarvingBodyTooHurtToHuntHarvestsThoughACowIsNearer() {
        var wilds = field(new Wilds(), 10, CARROTS, 7, 3);
        wilds.sim.addAnimal("cow", "minecraft:cow", Wilds.c(-4, GROUND, 0), 1);
        SimBody body = wilds.body("b0", 0, 0, "minecraft:stone_sword", 1).vitals(new Vitals(5, 20, 4, 0));
        wilds.gather(DIRT, 8).until(() -> body.vitals().food() > 4, 1500);
        assertEquals(1, wilds.sim.animals().size(), wilds::report);
    }

    @Test
    void aStarvingBodyThatSeesNoFoodFindsAFieldFurtherOff() {
        var wilds = field(new Wilds(), 50, CARROTS, 7, 3);
        SimBody body = wilds.body("b0", 0, 0).vitals(STARVING);
        wilds.gather(DIRT, 8).until(() -> body.vitals().food() > 10, 6000).run(8000).print("field further off").done();
    }

    @Test
    void wheatIsGatheredLikeAnyOtherItemAndOnlyWhatIsRipe() {
        var wilds = field(new Wilds(), 8, WHEAT, 7, 5);
        wilds.body("b0", 0, 0);
        wilds.gather(WHEAT, 6).run(3000).print("wheat").done();
        assertTrue(wilds.held(WHEAT) >= 6, wilds::report);
        sownAgain(wilds, 8, WHEAT, 5);
    }

    @Test
    void theStepForWheatNamesTheCropAndItsYield() {
        var wilds = new Wilds();
        var body = wilds.body("b0", 0, 0);
        var plan = new GatherPlanner(wilds.pack).plan(Map.of(WHEAT, 6, "minecraft:carrot", 7), body.inventory(), GatherPlanner.Options.DEFAULT);
        var counts = new java.util.TreeMap<String, Integer>();
        for (var step : plan.steps()) if (step instanceof GatherStep.Gather mine) counts.put(mine.block(), mine.count());
        assertEquals(List.of(), plan.missing());
        assertEquals(Map.of(WHEAT, 6, CARROTS, 3), counts, "a plant gives 2 to 5, and one more is for a bad harvest");
    }
}
