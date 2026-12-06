package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Recipe.Station;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * What the body holds. It counts first toward the wants that name it, and only what is over is free to be used up; what
 * is held and can be made into something wanted is a source of it like any other, for as far as it goes.
 */
class HeldStockPlanTest {
    private static final GamePack PACK = GamePack.vanilla();
    private static final GatherPlanner PLANNER = new GatherPlanner(PACK);
    private static final GatherPlanner.Options BARE = GatherPlanner.Options.DEFAULT;
    private static final GatherPlanner.Options FURNACE = new GatherPlanner.Options(
        Set.of(Station.CRAFTING_TABLE, Station.FURNACE), Set.of(), null, 0, false, null);

    private static String id(String name) {
        return name.startsWith("#") ? "#minecraft:" + name.substring(1) : "minecraft:" + name;
    }

    private static Map<String, Integer> items(Object... pairs) {
        var result = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < pairs.length; i += 2) result.put(id((String) pairs[i]), (Integer) pairs[i + 1]);
        return result;
    }

    private static GatherPlanner.Plan plan(Map<String, Integer> wants, Map<String, Integer> held,
                                           GatherPlanner.Options options) {
        return PLANNER.plan(wants, new Inventory(held, 30), options);
    }

    /** What the body holds after running the plan in order; every step must have what it takes when it comes. */
    private static Map<String, Integer> run(GatherPlanner.Plan plan, Map<String, Integer> held) {
        var have = new HashMap<>(held);
        for (var step : plan.steps()) {
            switch (step) {
                case GatherStep.Equip equip -> assertTrue(have.getOrDefault(equip.item(), 0) > 0,
                    equip.item() + " equipped before it is got: " + plan);
                case GatherStep.Gather mine -> have.merge(mine.item(), mine.itemCount(), Integer::sum);
                case GatherStep.Hunt hunt -> have.merge(hunt.item(), hunt.itemCount(), Integer::sum);
                case GatherStep.Shear shear -> have.merge(shear.item(), shear.itemCount(), Integer::sum);
                case GatherStep.Craft craft -> {
                    for (var in : craft.ingredients()) take(have, (String) in.get(0), (Integer) in.get(1), plan);
                    have.merge(craft.result(), craft.resultCount(), Integer::sum);
                }
                case GatherStep.Smelt smelt -> {
                    take(have, smelt.ingredient(), smelt.count(), plan);
                    take(have, smelt.fuel(), smelt.fuelCount(), plan);
                    have.merge(smelt.result(), smelt.resultCount(), Integer::sum);
                }
                case GatherStep.Transform transform -> {
                    take(have, transform.input(), transform.count(), plan);
                    have.merge(transform.output(), transform.resultCount(), Integer::sum);
                }
                case GatherStep.PlaceStation place -> take(have, "minecraft:" + place.kind(), 1, plan);
            }
        }
        return have;
    }

    private static void take(Map<String, Integer> have, String item, int count, GatherPlanner.Plan plan) {
        int left = have.merge(item, -count, Integer::sum);
        assertTrue(left >= 0, item + " used before it is got: " + plan);
    }

    private static void assertMeets(Map<String, Integer> wants, Map<String, Integer> held, GatherPlanner.Plan plan) {
        assertEquals(List.of(), plan.missing(), plan.toString());
        var end = run(plan, held);
        wants.forEach((want, count) -> {
            int got = PLANNER.members(want).stream().mapToInt(item -> end.getOrDefault(item, 0)).sum();
            assertTrue(got >= count, want + " ends at " + got + " of " + count + ": " + plan);
        });
    }

    private static int smelted(GatherPlanner.Plan plan, String ingredient) {
        return plan.steps().stream().filter(s -> s instanceof GatherStep.Smelt smelt && smelt.ingredient().equals(id(ingredient)))
            .mapToInt(s -> ((GatherStep.Smelt) s).count()).sum();
    }

    private static int mined(GatherPlanner.Plan plan, String item) {
        return plan.steps().stream().filter(s -> s instanceof GatherStep.Gather mine && mine.item().equals(id(item)))
            .mapToInt(s -> ((GatherStep.Gather) s).itemCount()).sum();
    }

    @Test
    void heldIngotsThatAreWantedDoNotMakeThePickaxe() {
        var wants = items("iron_ingot", 3, "iron_pickaxe", 1);
        var held = items("iron_ingot", 3);
        var plan = plan(wants, held, BARE);
        assertMeets(wants, held, plan);
        assertEquals(3, smelted(plan, "raw_iron"), plan.toString());
    }

    @Test
    void aToolMadeForTheWorkIsAddedToTheCountThatIsPartlyHeld() {
        var wants = items("iron_ingot", 16);
        var held = items("iron_ingot", 8);
        assertMeets(wants, held, plan(wants, held, BARE));
    }

    @Test
    void whatIsOverTheWantIsFreeToUse() {
        var wants = items("iron_ingot", 3, "iron_pickaxe", 1);
        var held = items("iron_ingot", 6, "stick", 2);
        var plan = plan(wants, held, new GatherPlanner.Options(Set.of(Station.CRAFTING_TABLE), Set.of(), null, 0, false, null));
        assertMeets(wants, held, plan);
        assertEquals(1, plan.steps().size(), plan.toString());
    }

    @Test
    void membersHeldForAGroupWantAreKeptForIt() {
        var wants = items("#planks", 4, "chest", 1);
        var held = items("oak_planks", 4);
        assertMeets(wants, held, plan(wants, held, BARE));
    }

    @Test
    void membersOfAGroupWantHeldInPartAreKeptToo() {
        var wants = items("#planks", 8, "chest", 1);
        var held = items("oak_planks", 2, "birch_planks", 3);
        assertMeets(wants, held, plan(wants, held, BARE));
    }

    @ParameterizedTest
    @CsvSource({"coal_ore, coal, 64", "deepslate_coal_ore, coal, 64", "iron_ore, iron_ingot, 8",
        "deepslate_iron_ore, iron_ingot, 8", "copper_ore, copper_ingot, 8", "raw_copper, copper_ingot, 8"})
    void heldOreIsSmeltedRatherThanMinedAgain(String ore, String result, int count) {
        var wants = items(result, count);
        var held = items(ore, count);
        var plan = plan(wants, held, BARE);
        assertMeets(wants, held, plan);
        assertEquals(count, smelted(plan, ore), plan.toString());
        assertEquals(0, mined(plan, result) + mined(plan, "raw_iron") + mined(plan, "raw_copper"), plan.toString());
    }

    @ParameterizedTest
    @CsvSource({"coal_ore, coal, coal, 64, 8", "iron_ore, iron_ingot, raw_iron, 16, 8",
        "deepslate_copper_ore, copper_ingot, raw_copper, 20, 5"})
    void heldOreCoversWhatItCanAndTheRestIsGotTheUsualWay(String ore, String result, String usual, int count, int ores) {
        var wants = items(result, count);
        var held = items(ore, ores);
        var plan = plan(wants, held, FURNACE);
        assertMeets(wants, held, plan);
        assertEquals(ores, smelted(plan, ore), plan.toString());
        assertTrue(mined(plan, usual) >= count - ores, plan.toString());
    }

    @Test
    void miningStaysTheSourceWhenAFurnaceForALittleHeldOreCostsMore() {
        var wants = items("coal", 4);
        var held = items("coal_ore", 1);
        var plan = plan(wants, held, BARE);
        assertMeets(wants, held, plan);
        assertEquals(0, smelted(plan, "coal_ore"), plan.toString());
    }

    @Test
    void heldBlocksAreUnpackedAsFarAsTheyGo() {
        var wants = items("iron_ingot", 30);
        var held = items("iron_block", 2);
        var plan = plan(wants, held, FURNACE);
        assertMeets(wants, held, plan);
        assertTrue(mined(plan, "raw_iron") >= 12 && mined(plan, "raw_iron") < 30, plan.toString());
    }

    @Test
    void heldOreAndHeldBlocksAreBothUsed() {
        var wants = items("iron_ingot", 30);
        var held = items("iron_block", 2, "iron_ore", 12);
        var plan = plan(wants, held, FURNACE);
        assertMeets(wants, held, plan);
        assertEquals(12, smelted(plan, "iron_ore"), plan.toString());
        assertEquals(0, mined(plan, "raw_iron"), plan.toString());
    }

    /** The ore form of a supplied build (scripts/run-build.py): its queue of ore is what makes the coal. */
    @Test
    void theCoalOfASuppliedBuildIsSmeltedFromItsOre() {
        var wants = items("lantern", 24, "campfire", 1);
        var held = items("coal_ore", 32, "birch_log", 48, "iron_pickaxe", 1, "iron_axe", 1);
        var plan = plan(wants, held, BARE);
        assertEquals(List.of(), plan.missing(), plan.toString());
        assertEquals(0, mined(plan, "coal"), plan.toString());
        assertTrue(smelted(plan, "coal_ore") >= 6, plan.toString());
    }

    /** A copper pickaxe is cheap on paper, but its own copper cannot be mined with it. */
    @Test
    void aToolIsNeverTheMeansOfGettingItsOwnMaterial() {
        var wants = items("gold_nugget", 4, "oak_planks", 4);
        var held = items();
        assertMeets(wants, held, plan(wants, held, FURNACE));
    }

    /** All of a batch is crafted in one step, so all of what it takes is got before it, not one copy's worth. */
    @ParameterizedTest
    @CsvSource({"40, 0", "40, 17", "3, 2"})
    void aBatchOfTheToolThatMinesItsOwnMaterialWaitsForAllOfIt(int pickaxes, int cobblestone) {
        var wants = items("stone_pickaxe", pickaxes);
        var held = cobblestone == 0 ? items() : items("cobblestone", cobblestone);
        assertMeets(wants, held, plan(wants, held, FURNACE));
    }

    /** The golden pickaxe is cheap only while gold is held; its gold would take the pickaxes it is meant to precede. */
    @Test
    void aToolCheapOnlyForTheStockIsNotMadeToGetTheMeansOfGettingIt() {
        var wants = items("gold_block", 1, "crafting_table", 1, "gold_ingot", 17);
        var held = items("gold_nugget", 17, "cobblestone", 3, "charcoal", 1);
        assertMeets(wants, held, plan(wants, held, FURNACE));
    }

    /**
     * The worn axe's replacement takes cobblestone, so a pickaxe, so logs: logs, which can be got without an axe, are
     * not what waits for it.
     */
    @ParameterizedTest
    @CsvSource({"cobblestone, 3", "golden_sword, 1", "stone_pickaxe, 1"})
    void logsDoNotWaitForAWornAxeTheyCanBeGotWithout(String item, int count) {
        var wants = items(item, count);
        var held = items("stone_axe", 1);
        var plan = PLANNER.plan(wants, new Inventory(held, 30, Map.of(id("stone_axe"), List.of(68))), BARE);
        assertMeets(wants, held, plan);
        assertTrue(crafted(plan, "wooden_pickaxe"), plan.toString());
        assertFalse(crafted(plan, "golden_pickaxe"), plan.toString());
    }

    /**
     * A worn diamond axe is the tool for birch logs, and its replacement takes sticks, so planks, so birch logs. That
     * cycle must not cost the order in which the rest is counted: every plank the hooks take is got.
     */
    @Test
    void anEquippedCopperPickaxeIsHeld() {
        var wants = items("raw_iron", 3);
        var held = items("copper_pickaxe", 1);
        var plan = plan(wants, held, BARE);
        assertMeets(wants, held, plan);
        assertTrue(plan.steps().contains(new GatherStep.Equip(id("copper_pickaxe"))), plan.toString());
        assertFalse(plan.steps().stream().anyMatch(s -> s instanceof GatherStep.Craft), "a pickaxe is made: " + plan);
    }

    @Test
    void anIngredientIsChosenForTheCountNeededNotOneAtATime() {
        // One held birch plank is the cheapest plank, but a chest takes eight: the held oak logs make them all.
        var wants = items("chest", 1);
        var held = items("birch_planks", 1, "oak_log", 2);
        var plan = plan(wants, held, FURNACE);
        assertMeets(wants, held, plan);
        assertEquals(List.of(), plan.steps().stream().filter(s -> s instanceof GatherStep.Gather).toList(), plan.toString());
    }

    @Test
    void aMixedMiningJobCraftsAtMostOneWoodenPickaxe() {
        // Coal and cobble both want a wooden pickaxe; one lasts for both, so a player makes one.
        var wants = items("coal", 8, "cobblestone", 8);
        var held = items();
        var plan = plan(wants, held, BARE);
        assertMeets(wants, held, plan);
        int made = plan.steps().stream()
            .filter(s -> s instanceof GatherStep.Craft c && c.result().endsWith(":wooden_pickaxe"))
            .mapToInt(s -> ((GatherStep.Craft) s).times()).sum();
        assertTrue(made <= 1, plan.toString());
    }

    @Test
    void twoHeldPickaxesStillMineTheCobbleForTheFurnace() {
        // Neither held pickaxe is a furnace: smelting needs eight cobble mined with one of them.
        var wants = items("iron_ingot", 3);
        var held = items("wooden_pickaxe", 1, "stone_pickaxe", 1, "oak_log", 4);
        var plan = plan(wants, held, BARE);
        assertMeets(wants, held, plan);
        int cobble = plan.steps().stream()
            .filter(s -> s instanceof GatherStep.Gather g && g.item().endsWith(":cobblestone"))
            .mapToInt(s -> ((GatherStep.Gather) s).itemCount()).sum();
        assertTrue(cobble >= 8, plan.toString());
        assertTrue(plan.steps().stream().anyMatch(s -> s instanceof GatherStep.Craft c && c.result().endsWith(":furnace")),
            plan.toString());
    }

    @Test
    void logsShortOfTheCountAreNotStretchedThroughWoodMadeOfThem() {
        // Two held logs make eight planks; the other eight need logs got, not wood crafted out of the same two logs.
        var wants = items("oak_planks", 16);
        var held = items("oak_log", 2);
        var plan = plan(wants, held, FURNACE);
        assertMeets(wants, held, plan);
        assertTrue(plan.steps().stream().noneMatch(s -> s instanceof GatherStep.Craft c && c.result().endsWith("oak_wood")),
            plan.toString());
    }

    @Test
    void theStarterShovelIsCraftedOnceItsTableAndIngredientsAreThere() {
        var wants = items("stone_pickaxe", 1);
        var held = items("wooden_pickaxe", 1, "oak_log", 2);
        var plan = plan(wants, held, new GatherPlanner.Options(Set.of(), Set.of(), null, 0, true, null));
        assertMeets(wants, held, plan);
        int table = plan.steps().indexOf(new GatherStep.PlaceStation("crafting_table"));
        for (int i = 0; i < plan.steps().size(); i++) {
            if (plan.steps().get(i) instanceof GatherStep.Craft craft && craft.station().equals("crafting_table")) {
                assertTrue(table >= 0 && table < i, craft.result() + " crafted before the table is placed: " + plan);
            }
        }
        assertTrue(plan.steps().stream().anyMatch(s -> s instanceof GatherStep.Craft craft
            && craft.result().equals(id("wooden_shovel"))), plan.toString());
    }

    @Test
    void aWornHeldAxeDoesNotLeaveThePlanksItsLogsMakeWithoutASource() {
        var wants = items("tripwire_hook", 130);
        var held = items("stick", 34, "birch_log", 20, "diamond_axe", 1);
        var plan = PLANNER.plan(wants, new Inventory(held, 36, Map.of(id("diamond_axe"), List.of(686))),
            new GatherPlanner.Options(Set.of(), Set.of(), null, 0, false, null));
        assertMeets(wants, held, plan);
    }

    /** seeded_13 of the planner golden: only the terracotta, which takes a mob's drop, is out of reach. */
    @Test
    void aGroupWantHeldAsBirchPlanksIsNotMissing() {
        var wants = items("black_terracotta", 8, "tripwire_hook", 130, "blast_furnace", 2,
            "light_blue_concrete_powder", 1);
        var held = items("stick", 34, "white_wool", 21, "birch_log", 20, "charcoal", 37, "netherite_sword", 2,
            "golden_axe", 2, "diamond_axe", 1);
        var wear = Map.of(id("netherite_sword"), List.of(373, 1761), id("golden_axe"), List.of(22, 18),
            id("diamond_axe"), List.of(686));
        var plan = PLANNER.plan(wants, new Inventory(held, 36, wear), new GatherPlanner.Options(Set.of(),
            Set.of(id("redstone_ore"), id("sand"), id("pale_oak_log")), null, 0, true, null));
        assertEquals(List.of(id("black_terracotta")), plan.missing().stream().map(GatherPlanner.Missing::item).toList(),
            plan.toString());
        var end = run(plan, held);
        wants.forEach((want, count) -> {
            if (!want.equals(id("black_terracotta"))) {
                assertTrue(end.getOrDefault(want, 0) >= count, want + " ends at " + end.get(want) + ": " + plan);
            }
        });
    }

    private static boolean crafted(GatherPlanner.Plan plan, String item) {
        return plan.steps().stream().anyMatch(s -> s instanceof GatherStep.Craft craft && craft.result().equals(id(item)));
    }

    @Test
    void whateverIsHeldAPlanMeetsItsWantsInOrder() {
        var pool = List.of("oak_log", "oak_planks", "#planks", "stick", "coal", "charcoal", "coal_block", "coal_ore",
            "iron_ingot", "iron_block", "iron_nugget", "raw_iron", "raw_iron_block", "iron_ore", "copper_ingot",
            "copper_block", "raw_copper", "copper_ore", "gold_ingot", "gold_nugget", "gold_block", "cobblestone", "stone",
            "sand", "glass", "crafting_table", "furnace", "chest", "torch", "iron_pickaxe", "stone_pickaxe",
            "wooden_pickaxe", "bone_meal", "bone_block", "wheat", "hay_block");
        var failures = new ArrayList<String>();
        for (int seed = 0; seed < 1500; seed++) {
            var random = new Random(seed);
            var wants = new LinkedHashMap<String, Integer>();
            var held = new LinkedHashMap<String, Integer>();
            var counts = new int[] {1, 2, 3, 4, 8, 9, 17, 40};
            for (int i = random.nextInt(3); i >= 0; i--) {
                wants.put(id(pool.get(random.nextInt(pool.size()))), counts[random.nextInt(counts.length)]);
            }
            for (int i = random.nextInt(4); i >= 0; i--) {
                String item = id(pool.get(random.nextInt(pool.size())));
                if (!item.startsWith("#")) held.put(item, counts[random.nextInt(counts.length)]);
            }
            var options = random.nextBoolean() ? BARE : FURNACE;
            try {
                var plan = plan(wants, held, options);
                if (plan.missing().isEmpty()) assertMeets(wants, held, plan);
            } catch (AssertionError | RuntimeException failure) {
                failures.add("seed " + seed + " want " + wants + " held " + held + ": "
                    + String.valueOf(failure.getMessage()).split(": Plan\\[")[0]);
            }
        }
        assertEquals(List.of(), failures.stream().limit(12).toList(), failures.size() + " of 1500 plans fail");
    }
}
