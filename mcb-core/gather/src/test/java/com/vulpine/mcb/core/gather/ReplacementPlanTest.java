package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Recipe.Station;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * When a worn tool's replacement is planned. A tool that mines its own replacement's material keeps mining and is
 * replaced when it breaks; a replacement that needs something the job does not produce is made before the mining
 * that would break the tool.
 */
class ReplacementPlanTest {
    private static final GatherPlanner PLANNER = new GatherPlanner(GamePack.vanilla());
    private static final String COBBLE = "minecraft:cobblestone", DIAMOND = "minecraft:diamond",
        IRON = "minecraft:iron_ingot", RAW_IRON = "minecraft:raw_iron", LOG = "minecraft:oak_log",
        TABLE = "minecraft:crafting_table", STONE_PICK = "minecraft:stone_pickaxe",
        IRON_PICK = "minecraft:iron_pickaxe", WOODEN_PICK = "minecraft:wooden_pickaxe";

    private static GatherPlanner.Plan plan(Map<String, Integer> wants, Map<String, Integer> have, String worn,
                                           int uses, GatherPlanner.Options options) {
        return PLANNER.plan(wants, new Inventory(have, 30, Map.of(worn, List.of(uses))), options);
    }

    private static GatherPlanner.Options withTable() {
        return new GatherPlanner.Options(Set.of(Station.CRAFTING_TABLE), Set.of(), null, 0, false, null);
    }

    /**
     * What the plan does if the body runs it in order: every craft must have its ingredients when it comes.
     *
     * @param wornUses the blocks the held pickaxe mines before its replacement is made
     * @param minedBeforeReplacement the items gathered before the replacement is crafted
     */
    private record Walk(Map<String, Integer> end, int wornUses, List<String> minedBeforeReplacement, boolean replaced) {}

    private static Walk walk(GatherPlanner.Plan plan, Map<String, Integer> have, String worn) {
        var items = new HashMap<>(have);
        var before = new ArrayList<String>();
        String equipped = null;
        int spent = 0;
        boolean replaced = false;
        for (var step : plan.steps()) {
            switch (step) {
                case GatherStep.Equip equip -> equipped = equip.item();
                case GatherStep.Gather mine -> {
                    items.merge(mine.item(), mine.itemCount(), Integer::sum);
                    if (!replaced) {
                        before.add(mine.item());
                        if (worn.equals(equipped) && "pickaxe".equals(mine.toolKind())) spent += mine.count();
                    }
                }
                case GatherStep.Craft craft -> {
                    for (var in : craft.ingredients()) take(items, (String) in.get(0), (Integer) in.get(1), plan);
                    items.merge(craft.result(), craft.resultCount(), Integer::sum);
                    replaced |= craft.result().equals(worn);
                }
                case GatherStep.Smelt smelt -> {
                    take(items, smelt.ingredient(), smelt.count(), plan);
                    take(items, smelt.fuel(), smelt.fuelCount(), plan);
                    items.merge(smelt.result(), smelt.resultCount(), Integer::sum);
                }
                case GatherStep.PlaceStation place -> take(items, "minecraft:" + place.kind(), 1, plan);
                default -> {}
            }
        }
        return new Walk(items, spent, before, replaced);
    }

    private static void take(Map<String, Integer> items, String item, int count, GatherPlanner.Plan plan) {
        int left = items.merge(item, -count, Integer::sum);
        assertTrue(left >= 0, item + " used before it is got: " + plan);
    }

    private static int crafted(GatherPlanner.Plan plan, String item) {
        return plan.steps().stream().filter(s -> s instanceof GatherStep.Craft c && c.result().equals(item))
            .mapToInt(s -> ((GatherStep.Craft) s).resultCount()).sum();
    }

    private static int firstGather(GatherPlanner.Plan plan, String item) {
        for (int i = 0; i < plan.steps().size(); i++) {
            if (plan.steps().get(i) instanceof GatherStep.Gather g && g.item().equals(item)) return i;
        }
        throw new AssertionError("no gather of " + item + ": " + plan);
    }

    private static int firstCraft(GatherPlanner.Plan plan, String item) {
        for (int i = 0; i < plan.steps().size(); i++) {
            if (plan.steps().get(i) instanceof GatherStep.Craft c && c.result().equals(item)) return i;
        }
        throw new AssertionError("no craft of " + item + ": " + plan);
    }

    // The bare hand is the only other way to an axe's own material.

    @Test
    void aWornAxeThatCannotSupplyItsReplacementsLogsHasThemBrokenByHandAndTheRestWaits() {
        var plan = plan(Map.of(LOG, 40), Map.of("minecraft:wooden_axe", 1, TABLE, 1), "minecraft:wooden_axe", 1, withTable());
        var logs = plan.steps().stream().filter(s -> s instanceof GatherStep.Gather g && g.item().equals(LOG))
            .map(GatherStep.Gather.class::cast).toList();
        assertEquals(2, logs.size(), plan.toString());
        var first = logs.getFirst();
        assertEquals(null, first.toolKind(), plan.toString());
        assertEquals(List.of("minecraft:wooden_axe"), first.hold().barred(), plan.toString());
        assertEquals("minecraft:wooden_axe", logs.getLast().hold().awaits(), plan.toString());
        assertTrue(firstGather(plan, LOG) < firstCraft(plan, "minecraft:oak_planks"), plan.toString());
        assertTrue(walk(plan, Map.of("minecraft:wooden_axe", 1, TABLE, 1), "minecraft:wooden_axe").end().get(LOG) >= 40,
            plan.toString());
    }

    /** The iron needs a furnace and the furnace cobble, which another pickaxe has to be made to mine. */
    @Test
    void theCobbleOfTheFurnaceAReplacementSmeltsInIsMinedBeforeTheFurnaceIsCrafted() {
        var have = Map.of(IRON_PICK, 1, WOODEN_PICK, 1, TABLE, 1, LOG, 16);
        var plan = plan(Map.of(DIAMOND, 6), have, IRON_PICK, 3, withTable());
        assertEquals(List.of(), plan.missing(), plan.toString());
        var end = walk(plan, have, IRON_PICK).end();
        assertTrue(end.get(DIAMOND) >= 6, plan.toString());
    }

    // Held material counts once: toward the want that names it, or toward a replacement.

    /**
     * What is held of the cobble is the want's, so it does not lift the bar on the worn pickaxe: the replacement's
     * three are on top of the twenty. What is held goes into the replacement first and the new pickaxe mines it
     * back; whatever the held cobble leaves of the three is another pickaxe's.
     */
    @ParameterizedTest
    @ValueSource(ints = {0, 2, 3})
    void cobbleTheWantClaimsDoesNotSupplyTheReplacement(int held) {
        var have = new HashMap<>(Map.of(STONE_PICK, 1, WOODEN_PICK, 1, TABLE, 1));
        if (held > 0) have.put(COBBLE, held);
        var plan = plan(Map.of(COBBLE, 20), have, STONE_PICK, 1, withTable());
        var gathers = gathers(plan, COBBLE);
        assertEquals(1, crafted(plan, STONE_PICK), plan.toString());
        assertEquals(23 - held, gathers.stream().mapToInt(GatherStep.Gather::itemCount).sum(), plan.toString());
        assertEquals(3 - held, gathers.stream().filter(g -> g.hold().barred().contains(STONE_PICK))
            .mapToInt(GatherStep.Gather::itemCount).sum(), plan.toString());
        assertTrue(gathers.stream().allMatch(g -> g.hold().barred().contains(STONE_PICK)
            || STONE_PICK.equals(g.hold().awaits())), "the worn pickaxe is free to dig: " + plan);
        var walk = walk(plan, have, STONE_PICK);
        assertEquals(0, walk.wornUses(), plan.toString());
        assertTrue(walk.end().get(COBBLE) >= 20, plan.toString());
    }

    /** Three over the want are the replacement's. One short is the one block the worn pickaxe still mines; two are not. */
    @ParameterizedTest
    @CsvSource({"23, true", "22, true", "21, false"})
    void onlyCobbleOverTheWantIsOnHandForTheReplacement(int held, boolean supplied) {
        var wants = Map.of(COBBLE, 20);
        var inventory = new Inventory(Map.of(COBBLE, held, STONE_PICK, 1, TABLE, 1), 30, Map.of(STONE_PICK, List.of(1)));
        var replacements = decide(wants, inventory, Map.of(STONE_PICK, 1));
        assertEquals(supplied ? Set.of() : Set.of(STONE_PICK), replacements.of(COBBLE).barred());
    }

    /** With the replacement's three over the want, it is crafted from them and nothing is mined for it. */
    @Test
    void cobbleOverTheWantMakesTheReplacementWithoutMiningAny() {
        var have = Map.of(COBBLE, 23, STONE_PICK, 1, TABLE, 1);
        var plan = plan(Map.of(COBBLE, 20, RAW_IRON, 5), have, STONE_PICK, 1, withTable());
        assertEquals(List.of(), gathers(plan, COBBLE), plan.toString());
        assertEquals(1, crafted(plan, STONE_PICK), plan.toString());
        var walk = walk(plan, have, STONE_PICK);
        assertEquals(0, walk.wornUses(), plan.toString());
        assertTrue(walk.end().get(COBBLE) >= 20, plan.toString());
    }

    /** Two replacements cannot both be made of the same stock. */
    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void whatOneReplacementTakesFromStockIsNotOnHandForTheNext(int shortBy) {
        var bare = new CostModel(GamePack.vanilla(), new Inventory(Map.of(), 30), GatherPlanner.Options.DEFAULT);
        var have = new HashMap<String, Integer>();
        for (String pick : List.of(IRON_PICK, STONE_PICK)) {
            bare.chain(bare.toolPolicy.tool(pick), Map.of()).mined().forEach((item, count) -> have.merge(item, count, Integer::sum));
        }
        have.merge(COBBLE, -shortBy, Integer::sum);
        have.putAll(Map.of(IRON_PICK, 1, STONE_PICK, 1));
        var inventory = new Inventory(have, 30, Map.of(IRON_PICK, List.of(1), STONE_PICK, List.of(1)));
        var make = new LinkedHashMap<String, Integer>();
        make.put(IRON_PICK, 1);
        make.put(STONE_PICK, 1);
        var replacements = decide(Map.of(), inventory, make);
        assertEquals(shortBy == 0 ? Set.of() : Set.of(STONE_PICK), replacements.of(COBBLE).barred(), have.toString());
    }

    private static Replacements decide(Map<String, Integer> wants, Inventory inventory, Map<String, Integer> make) {
        var model = new CostModel(GamePack.vanilla(), inventory, GatherPlanner.Options.DEFAULT,
            HeldStock.of(wants, List.of(), inventory));
        return Replacements.decide(model, make, wants.keySet(), Replacements.Work.NONE);
    }

    private static List<GatherStep.Gather> gathers(GatherPlanner.Plan plan, String item) {
        return plan.steps().stream().filter(s -> s instanceof GatherStep.Gather g && g.item().equals(item))
            .map(GatherStep.Gather.class::cast).toList();
    }

    // What is on hand for the replacement, and what the rest of the plan does until it is crafted.

    /**
     * Three uses left and all of the new pickaxe in the pack, as ingots or as raw iron and a furnace: no lesser one is made
     * to mine what is not needed, and the diamonds wait for the craft.
     */
    @ParameterizedTest
    @ValueSource(strings = {"minecraft:coal", COBBLE, "minecraft:lapis_lazuli"})
    void withTheReplacementsMaterialInThePackNoLesserToolIsMadeForIt(String also) {
        for (var made : List.of(Map.of(IRON, 3), Map.of(RAW_IRON, 3, "minecraft:furnace", 1))) {
            var have = new HashMap<>(Map.of(IRON_PICK, 1, TABLE, 1, LOG, 20));
            have.putAll(made);
            var plan = plan(Map.of(DIAMOND, 20, also, 10), have, IRON_PICK, 3, withTable());
            assertEquals(List.of(), plan.missing(), plan.toString());
            walk(plan, have, IRON_PICK);
            if (!"minecraft:coal".equals(also)) assertEquals(IRON_PICK, gather(plan, also).hold().awaits(), have + ": " + plan);
            assertTrue(plan.steps().stream().allMatch(s -> s.hold().barred().isEmpty()), have + ": " + plan);
            assertEquals(0, crafted(plan, WOODEN_PICK) + crafted(plan, STONE_PICK), have + ": " + plan);
            assertEquals(IRON_PICK, gather(plan, DIAMOND).hold().awaits(), have + ": " + plan);
        }
    }

    /** Eight held cobble are the furnace's that is asked for, not the replacement's as well. */
    @ParameterizedTest
    @CsvSource({"8, false", "9, false", "11, true"})
    void whatAnotherCraftUsesIsNotOnHandForTheReplacement(int held, boolean onHand) {
        var have = Map.of(STONE_PICK, 1, TABLE, 1, LOG, 20, COBBLE, held);
        var plan = plan(Map.of("minecraft:furnace", 1, RAW_IRON, 5), have, STONE_PICK, 1, withTable());
        assertEquals(List.of(), plan.missing(), plan.toString());
        assertEquals(1, crafted(plan, STONE_PICK), plan.toString());
        assertEquals(onHand ? 0 : 1, gathers(plan, COBBLE).stream()
            .filter(g -> g.hold().barred().contains(STONE_PICK)).count(), plan.toString());
        assertEquals(0, walk(plan, have, STONE_PICK).wornUses(), plan.toString());
    }

    // The tool mines its own replacement's material.

    @Test
    void aNearlyBrokenStonePickaxeOnCobblePlansNoLesserToolAndNoStockpile() {
        var have = Map.of(STONE_PICK, 1, TABLE, 1, LOG, 20);
        var plan = plan(Map.of(COBBLE, 300), have, STONE_PICK, 11, GatherPlanner.Options.DEFAULT);
        assertEquals(0, crafted(plan, WOODEN_PICK), plan.toString());
        assertEquals(1, plan.steps().stream().filter(s -> s instanceof GatherStep.Gather g && g.item().equals(COBBLE)).count(),
            plan.toString());
        assertTrue(plan.steps().stream().noneMatch(s -> s instanceof GatherStep.Gather g && g.item().equals(COBBLE)
            && g.itemCount() < 300), plan.toString());
    }

    @Test
    void withTheMaterialOnHandTheReplacementIsStillCraftedOnlyAfterTheMining() {
        var have = Map.of(STONE_PICK, 1, TABLE, 1, LOG, 20, COBBLE, 60);
        var plan = plan(Map.of(COBBLE, 120), have, STONE_PICK, 31, GatherPlanner.Options.DEFAULT);
        assertTrue(firstGather(plan, COBBLE) < firstCraft(plan, STONE_PICK), plan.toString());
        assertEquals(0, crafted(plan, WOODEN_PICK), plan.toString());
        var end = walk(plan, have, STONE_PICK).end();
        assertTrue(end.get(COBBLE) >= 120, "ends with " + end.get(COBBLE) + " cobble: " + plan);
    }

    // The replacements' cobble is counted with what is wanted, so the body ends with all that was asked for.
    @ParameterizedTest
    @CsvSource({"3, 300", "11, 300", "31, 120", "100, 500"})
    void theMaterialOfEveryReplacementIsMinedOnTopOfWhatIsWanted(int uses, int wanted) {
        var have = Map.of(STONE_PICK, 1, TABLE, 1, LOG, 20);
        var plan = plan(Map.of(COBBLE, wanted), have, STONE_PICK, uses, GatherPlanner.Options.DEFAULT);
        int copies = crafted(plan, STONE_PICK);
        assertTrue(copies > 0, plan.toString());
        var gathers = plan.steps().stream().filter(s -> s instanceof GatherStep.Gather g && g.item().equals(COBBLE)).toList();
        assertEquals(1, gathers.size(), plan.toString());
        assertEquals(wanted + 3 * copies, ((GatherStep.Gather) gathers.getFirst()).itemCount(), plan.toString());
        assertTrue(firstGather(plan, COBBLE) < firstCraft(plan, STONE_PICK), plan.toString());
        assertTrue(walk(plan, have, STONE_PICK).end().get(COBBLE) >= wanted, plan.toString());
    }

    @Test
    void aWornIronPickaxeOnRawIronCountsItsReplacementsIronAndMinesTheCobbleFirst() {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var plan = plan(Map.of(RAW_IRON, 150), have, IRON_PICK, 40, withTable());
        assertEquals(1, crafted(plan, IRON_PICK), plan.toString());
        assertTrue(firstGather(plan, COBBLE) < firstGather(plan, RAW_IRON), plan.toString());
        var walk = walk(plan, have, IRON_PICK);
        assertTrue(walk.end().get(RAW_IRON) >= 150, "ends with " + walk.end().get(RAW_IRON) + " raw iron: " + plan);
    }

    @Test
    void aToolThatBreaksBeforeItsOwnMaterialIsMinedGetsThatMaterialWithAnotherTool() {
        var have = Map.of(STONE_PICK, 1, TABLE, 1, LOG, 20);
        var plan = plan(Map.of(COBBLE, 300), have, STONE_PICK, 1, GatherPlanner.Options.DEFAULT);
        var walk = walk(plan, have, STONE_PICK);
        assertTrue(walk.replaced() && walk.wornUses() <= 1, plan.toString());
        assertTrue(walk.end().get(COBBLE) >= 300, plan.toString());
    }

    // The replacement needs something the job does not produce.

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 6, 15})
    void aWornIronPickaxeOnDiamondsIsReplacedBeforeTheDiamondsAreMined(int uses) {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var plan = plan(Map.of(DIAMOND, 20), have, IRON_PICK, uses, withTable());
        assertTrue(firstCraft(plan, IRON_PICK) < firstGather(plan, DIAMOND), plan.toString());
        var walk = walk(plan, have, IRON_PICK);
        assertTrue(walk.wornUses() <= uses, "mines " + walk.wornUses() + " blocks with " + uses + " uses: " + plan);
        assertTrue(walk.end().get(DIAMOND) >= 20, plan.toString());
    }

    @Test
    void aWornIronPickaxeWithTheUsesForItsReplacementsMaterialMinesItItself() {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var plan = plan(Map.of(DIAMOND, 20), have, IRON_PICK, 15, withTable());
        assertEquals(0, crafted(plan, WOODEN_PICK) + crafted(plan, STONE_PICK), plan.toString());
    }

    @Test
    void ironOnHandMakesTheReplacementAtOnce() {
        var have = Map.of(IRON_PICK, 1, LOG, 20, IRON, 3);
        var plan = plan(Map.of(DIAMOND, 20), have, IRON_PICK, 3, withTable());
        assertTrue(firstCraft(plan, IRON_PICK) < firstGather(plan, DIAMOND), plan.toString());
        walk(plan, have, IRON_PICK);
    }

    // Mixed: the job produces some of what the replacement needs.

    // In either order of asking: smelting could burn coal, which the worn tool also mines.
    @ParameterizedTest
    @CsvSource({"3, true", "3, false", "15, true", "15, false"})
    void aJobThatAlsoWantsIronMakesTheReplacementBeforeTheDiamonds(int uses, boolean diamondsFirst) {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var wants = new LinkedHashMap<String, Integer>();
        if (diamondsFirst) wants.put(DIAMOND, 20);
        wants.put(IRON, 10);
        wants.put(DIAMOND, 20);
        var plan = plan(wants, have, IRON_PICK, uses, withTable());
        assertTrue(firstCraft(plan, IRON_PICK) < firstGather(plan, DIAMOND), plan.toString());
        var walk = walk(plan, have, IRON_PICK);
        if (uses < 11) assertTrue(walk.wornUses() <= uses, plan.toString());
        else {
            // The cobble for the furnace is not iron the job wants, so the worn tool mines it first.
            assertTrue(firstGather(plan, COBBLE) < firstGather(plan, RAW_IRON), plan.toString());
        }
        assertTrue(walk.end().get(DIAMOND) >= 20 && walk.end().get(IRON) >= 10, plan.toString());
    }

    @Test
    void aWornPickaxeWithTooFewUsesForTheRawIronWantedStillGetsItsReplacementsMaterialFirst() {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var plan = plan(Map.of(RAW_IRON, 40), have, IRON_PICK, 5, withTable());
        var walk = walk(plan, have, IRON_PICK);
        assertTrue(walk.wornUses() <= 5, plan.toString());
        assertTrue(walk.end().get(RAW_IRON) >= 40, plan.toString());
    }

    // A kit asks for spare pickaxes, so the worn one is also a thing asked for.
    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void aKitThatAsksForThePickaxeStillReplacesTheWornOneBeforeTheDiamonds(int spares) {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var options = new GatherPlanner.Options(Set.of(Station.CRAFTING_TABLE), Set.of(), null, 0, false,
            new GatherPlanner.Kit(spares, 0));
        var plan = plan(Map.of(DIAMOND, 20), have, IRON_PICK, 3, options);
        assertEquals(Math.max(1, spares - 1), crafted(plan, IRON_PICK), plan.toString());
        assertTrue(firstCraft(plan, IRON_PICK) < firstGather(plan, DIAMOND), plan.toString());
        var walk = walk(plan, have, IRON_PICK);
        assertTrue(walk.wornUses() <= 3, "mines " + walk.wornUses() + " blocks: " + plan);
    }

    @Test
    void aWornToolWithEnoughUsesForTheJobPlansNoReplacement() {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var plan = plan(Map.of(DIAMOND, 20), have, IRON_PICK, 100, withTable());
        assertEquals(0, crafted(plan, IRON_PICK), plan.toString());
        assertTrue(plan.steps().stream().allMatch(s -> s.hold().equals(GatherStep.Hold.NONE)), plan.toString());
    }

    // What the plan's steps tell the body, which takes whichever of them can start.

    @Test
    void theDiamondsWaitForTheReplacementAndItsMaterialMayNotWearTheOldPickaxe() {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var plan = plan(Map.of(DIAMOND, 20), have, IRON_PICK, 3, withTable());
        assertEquals(IRON_PICK, gather(plan, DIAMOND).hold().awaits(), plan.toString());
        assertEquals(List.of(), gather(plan, DIAMOND).hold().barred(), plan.toString());
        for (var item : List.of(COBBLE, RAW_IRON)) {
            assertEquals(new GatherStep.Hold(null, List.of(IRON_PICK)), gather(plan, item).hold(), plan.toString());
        }
    }

    @Test
    void aMaterialMinedAfterTheRestOfTheReplacementsWaitsWhileThatRestIsStillToBeMined() {
        var plan = plan(Map.of(RAW_IRON, 150), Map.of(IRON_PICK, 1, LOG, 20), IRON_PICK, 40, withTable());
        assertEquals(IRON_PICK, gather(plan, RAW_IRON).hold().awaits(), plan.toString());
        assertEquals(GatherStep.Hold.NONE, gather(plan, COBBLE).hold(), plan.toString());
    }

    @Test
    void withThatRestHeldTheMaterialWaitsForNothing() {
        var plan = plan(Map.of(RAW_IRON, 150), Map.of(IRON_PICK, 1, LOG, 20, COBBLE, 20), IRON_PICK, 40, withTable());
        assertEquals(GatherStep.Hold.NONE, gather(plan, RAW_IRON).hold(), plan.toString());
    }

    @Test
    void aToolsOwnMaterialWaitsForNothing() {
        var have = Map.of(STONE_PICK, 1, TABLE, 1, LOG, 20);
        var plan = plan(Map.of(COBBLE, 300), have, STONE_PICK, 11, GatherPlanner.Options.DEFAULT);
        assertEquals(GatherStep.Hold.NONE, gather(plan, COBBLE).hold(), plan.toString());
    }

    @Test
    void strippingLogsWaitsForTheAxeThatReplacesTheWornOne() {
        var have = Map.of("minecraft:stone_axe", 1, TABLE, 1, COBBLE, 30);
        var plan = plan(Map.of("minecraft:stripped_oak_log", 40), have, "minecraft:stone_axe", 5,
            GatherPlanner.Options.DEFAULT);
        var strip = plan.steps().stream().filter(s -> s instanceof GatherStep.Transform).findFirst()
            .orElseThrow(() -> new AssertionError(plan.toString()));
        assertEquals("minecraft:stone_axe", strip.hold().awaits(), plan.toString());
        assertTrue(firstCraft(plan, "minecraft:stone_axe") < plan.steps().indexOf(strip), plan.toString());
    }

    @Test
    void shearingWaitsForTheShearsThatReplaceTheWornOnes() {
        var have = Map.of("minecraft:shears", 1, STONE_PICK, 1, TABLE, 1, LOG, 20);
        var plan = plan(Map.of("minecraft:white_wool", 40), have, "minecraft:shears", 2, GatherPlanner.Options.DEFAULT);
        var shear = plan.steps().stream().filter(s -> s instanceof GatherStep.Shear).findFirst()
            .orElseThrow(() -> new AssertionError(plan.toString()));
        assertEquals("minecraft:shears", shear.hold().awaits(), plan.toString());
        assertTrue(firstCraft(plan, "minecraft:shears") < plan.steps().indexOf(shear), plan.toString());
    }

    // A replacement that is not to be had: the body found its material nowhere.

    private static GatherPlanner.Options unreplaceable(String tool) {
        return new GatherPlanner.Options(Set.of(Station.CRAFTING_TABLE), Set.of(), null, 0, false, null, Set.of(tool));
    }

    @Test
    void anUnreplaceableToolIsUsedForTheWorkWithNoCopyPlannedAndNothingMinedForOne() {
        var have = Map.of(IRON_PICK, 1, LOG, 20);
        var plan = plan(Map.of(DIAMOND, 20), have, IRON_PICK, 3, unreplaceable(IRON_PICK));
        assertEquals(0, crafted(plan, IRON_PICK), plan.toString());
        assertEquals(List.of(DIAMOND), plan.steps().stream().filter(s -> s instanceof GatherStep.Gather)
            .map(s -> ((GatherStep.Gather) s).item()).toList(), plan.toString());
        assertEquals(GatherStep.Hold.NONE, gather(plan, DIAMOND).hold(), plan.toString());
    }

    @Test
    void onceAnUnreplaceableToolIsGoneACopyIsPlannedAsForAnyBody() {
        var plan = PLANNER.plan(Map.of(DIAMOND, 20), new Inventory(Map.of(LOG, 20), 30), unreplaceable(IRON_PICK));
        assertEquals(1, crafted(plan, IRON_PICK), plan.toString());
    }

    private static GatherStep.Gather gather(GatherPlanner.Plan plan, String item) {
        return (GatherStep.Gather) plan.steps().get(firstGather(plan, item));
    }
}
