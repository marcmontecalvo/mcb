package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.Assignment.Want;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.supply.SupplyRules;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A hand-off is sized against what the receiver really holds: it goes through no chest, where junk would be put away
 * first, so what it carries now takes its slots (run 20261218T232742729399Z: four new kinds into a bag with four slots
 * free, two of them gone to stray pickups on the way, and a stack that lay at its feet could not be taken).
 */
class HandoffRoomTest {
    private static final String PLANKS = "minecraft:oak_planks", STAIRS = "minecraft:oak_stairs", SLAB = "minecraft:oak_slab",
        BIRCH = "minecraft:birch_planks";
    private static final List<String> COLOURS = List.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink",
        "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

    private final SimWorld w = ScaffoldingTest.ground();
    private final BuildJob job = new BuildRig(w, new Simulation(w).hub()).job(
        BuildRig.template(new LinkedHashMap<>(Map.of(new Cell(2, 65, 0), ScaffoldingTest.STONE))), BuildOptions.defaults());
    private final Crew crew = job.crew();

    /** 32 kinds, one each, that the job has no use for: the receiver's bag in the run, with four slots free. */
    private static Map<String, Integer> junkBag() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String c : COLOURS) {
            out.put("minecraft:" + c + "_wool", 1);
            out.put("minecraft:" + c + "_concrete", 1);
        }
        return out;
    }

    private static ScriptedBody receiver(Map<String, Integer> held, int free) {
        return new ScriptedBody("r").pose(Puppet.at(new Cell(2, 65, 6))).inventory(new Inventory(held, free));
    }

    @Test
    void junkTakesItsSlotsFromARoomForAHandOff() {
        ScriptedBody b = receiver(junkBag(), 4);
        assertTrue(crew.supplies.canHold(b, Map.of(PLANKS, 10, STAIRS, 2)), "two slots: the headroom is kept");
        assertFalse(crew.supplies.canHold(b, Map.of(PLANKS, 10, STAIRS, 2, SLAB, 1)),
            "three kinds into four free slots leave one of the " + Supplies.SPARE_SLOTS + " kept for what breaking drops");
        assertFalse(crew.supplies.canHold(b, Map.of(PLANKS, 10, STAIRS, 2, SLAB, 1, BIRCH, 1)));
    }

    @Test
    void whatItHoldsOfAKindFillsItsPartialStackFirst() {
        ScriptedBody b = receiver(Map.of(PLANKS, 40), 35);
        assertTrue(crew.supplies.canHold(b, Map.of(PLANKS, 24)), "the stack is filled, no slot more");
        assertTrue(crew.supplies.canHold(b, Map.of(PLANKS, 24 + 64 * 33)));
        assertFalse(crew.supplies.canHold(b, Map.of(PLANKS, 24 + 64 * 33 + 1)), "a full bag less the headroom");
    }

    @Test
    void anEmptyBagHoldsAllButTheHeadroom() {
        ScriptedBody b = receiver(Map.of(), SupplyRules.INVENTORY_SLOTS);
        assertTrue(crew.supplies.canHold(b, Map.of(PLANKS, 64 * (SupplyRules.INVENTORY_SLOTS - Supplies.SPARE_SLOTS))));
        assertFalse(crew.supplies.canHold(b, Map.of(PLANKS, 64 * (SupplyRules.INVENTORY_SLOTS - Supplies.SPARE_SLOTS) + 1)));
    }

    @Test
    void stacksSplitAcrossSlotsCountForTheirSlotsNotTheirItems() {
        // 30 kinds of one item each take 30 slots: the bag is as full as its slots say, not its items
        Map<String, Integer> held = new LinkedHashMap<>();
        junkBag().keySet().stream().limit(30).forEach(i -> held.put(i, 1));
        ScriptedBody b = receiver(held, 6);
        assertTrue(crew.supplies.canHold(b, Map.of(PLANKS, 64 * 3)));
        assertFalse(crew.supplies.canHold(b, Map.of(PLANKS, 64 * 4 + 1)));
    }

    // ---- the plan a hand-off makes against it ----

    private static final Map<String, Cell> AT = Map.of("a", new Cell(12, 65, 4), "b", new Cell(2, 65, 6));

    /** 39 cells in a row: the first ten planks, then stairs, slabs and birch, and planks again. */
    private static List<Want> wall() {
        List<Want> out = new ArrayList<>();
        for (int x = 0; x < 39; x++) {
            String item = x < 10 || x > 15 ? PLANKS : x < 12 ? STAIRS : x < 14 ? SLAB : BIRCH;
            out.add(new Want(new Cell(x, 65, 0), Map.of(item, 1)));
        }
        return out;
    }

    private static Assignment assign() {
        Map<String, Map<String, Integer>> purses = new LinkedHashMap<>();
        purses.put("a", Map.of(PLANKS, 33, STAIRS, 2, SLAB, 2, BIRCH, 2));
        purses.put("b", Map.of());
        return Assignment.of(wall(), purses, cell -> null, Map.of(), false);
    }

    @Test
    void aShareIsTrimmedToWhatTheReceiversBagReallyHolds() {
        Assignment a = assign();
        Shares.Plan open = Shares.plan("b", a, AT, Map.of(), 27, items -> true);
        assertNotNull(open, "an empty-handed receiver is given a share");
        assertTrue(open.items().keySet().containsAll(List.of(PLANKS, STAIRS, SLAB)), String.valueOf(open.items()));

        ScriptedBody b = receiver(junkBag(), 4);
        Shares.Plan trimmed = Shares.plan("b", a, AT, Map.of(), 27, items -> crew.supplies.canHold(b, items));
        assertNotNull(trimmed, "what fits in the two slots is still worth the hand-off");
        assertEquals(2, trimmed.items().size(), "two new kinds is all the bag has room for: " + trimmed.items());
        assertTrue(trimmed.cells() < open.cells(), trimmed.cells() + " of " + open.cells());
    }

    @Test
    void aBagWithNoRoomAsksForNothing() {
        ScriptedBody b = receiver(junkBag(), 2);
        assertNull(Shares.plan("b", assign(), AT, Map.of(), 27, items -> crew.supplies.canHold(b, items)));
    }

    // ---- the food a teammate hands over is made room for the same way ----

    @Test
    void theBuildCallsWhatItHasNoUseForJunkAndNeverFoodOrTools() {
        ScriptedBody b = receiver(Map.of("minecraft:white_wool", 3, "minecraft:bread", 5, "minecraft:iron_pickaxe", 1,
            "minecraft:cooked_beef", 2, "minecraft:poppy", 9), 0);
        Map<String, Integer> junk = crew.handoffSpare().junk().apply(b);
        assertEquals(Map.of("minecraft:white_wool", 3, "minecraft:poppy", 9), junk, "what the food hand-off may throw away");
        assertEquals(crew.supplies.junk(b), junk, "the one rule: what a share throws away too");
    }

    // ---- what is thrown away is nobody's ----

    @Test
    void whatTheReceiverThrewAwayIsNotCollectedAsADropOfTheSite() {
        String cobble = "minecraft:cobblestone";
        List<Drop> there = new ArrayList<>();
        Fallen site = new Fallen((x, y, z, r) -> there.stream()
            .filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= r).toList(), null, false, state -> List.of(cobble));
        // a stone is broken out beside the spot where the receiver threw its stack of cobblestone
        site.changed(new Cell(8, 65, 0), "minecraft:stone", "minecraft:air", 1);
        site.discard(new Cell(6, 65, 0), List.of(cobble), 1);
        there.add(new Drop("thrown", cobble, 5, 6.5, 65, 0.5));
        there.add(new Drop("broken", cobble, 1, 10.5, 65, 0.5));
        site.look(2);
        Pose at = Puppet.at(new Cell(0, 65, 0));
        Drop first = site.claim("a", at, 40);
        assertNotNull(first);
        assertEquals("broken", first.uuid(), "the stone's own drop is of the site");
        assertNull(site.claim("b", at, 40), "the thrown stack is nobody's: it is not claimed back");
    }

    @Test
    void withoutBeingToldAStoneBrokenBesideTheThrownStackMakesItADropOfTheSite() {
        String cobble = "minecraft:cobblestone";
        List<Drop> there = new ArrayList<>();
        Fallen site = new Fallen((x, y, z, r) -> there.stream()
            .filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= r).toList(), null, false, state -> List.of(cobble));
        site.changed(new Cell(8, 65, 0), "minecraft:stone", "minecraft:air", 1);
        there.add(new Drop("thrown", cobble, 5, 6.5, 65, 0.5));
        site.look(2);
        assertEquals("thrown", site.claim("a", Puppet.at(new Cell(0, 65, 0)), 40).uuid(), "the premise of the test above");
    }

    @Test
    void whatWasThrownAwayIsOnlyLeftForAWhile() {
        String cobble = "minecraft:cobblestone";
        List<Drop> there = new ArrayList<>();
        Fallen site = new Fallen((x, y, z, r) -> there.stream()
            .filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= r).toList(), null, false, state -> List.of(cobble));
        site.discard(new Cell(6, 65, 0), List.of(cobble), 1);
        site.look(1 + 100);
        site.changed(new Cell(6, 65, 0), "minecraft:stone", "minecraft:air", 101);
        there.add(new Drop("later", cobble, 1, 6.5, 65, 0.5));
        site.look(102);
        assertEquals("later", site.claim("a", Puppet.at(new Cell(0, 65, 0)), 140).uuid(), "a stone broken long after is the site's");
    }
}
