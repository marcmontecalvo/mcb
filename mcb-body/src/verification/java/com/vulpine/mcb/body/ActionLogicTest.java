package com.vulpine.mcb.body;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ActionLogicTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    public static void main(String[] args) {
        check(ActionLogic.allowedTarget(true, false, false, false, false), "cow ok");
        // a vex is Ownable (its evoker), not a pet: the vault raid's fight op refused one (20261124T043026Z)
        check(!ActionLogic.pet(true, true), "an owned monster is no pet");
        check(ActionLogic.pet(true, false), "an owned animal is a pet");
        check(!ActionLogic.pet(false, false), "no owner, no pet");
        check(!ActionLogic.allowedTarget(true, false, true, false, false), "tamed refused");
        check(!ActionLogic.allowedTarget(false, false, false, false, true), "villager refused");
        check(!ActionLogic.allowedTarget(true, false, false, true, false), "player refused");
        check(ActionLogic.allowedTarget(false, true, false, false, false), "zombie ok");
        check(!ActionLogic.allowedTarget(false, true, false, true, false), "hostile player refused");
        check(!ActionLogic.allowedTarget(false, true, false, false, true), "hostile villager refused");
        check(!ActionLogic.allowedTarget(false, true, true, false, false), "tamed hostile refused");
        check(!ActionLogic.allowedTarget(false, false, false, false, false), "neither animal nor hostile refused");
        // a commanded attack (the owner's /mcb attack) may name a player; the five-argument form never does
        check(ActionLogic.allowedTarget(false, false, false, true, false, true, false), "commanded player ok");
        check(!ActionLogic.allowedTarget(false, false, false, true, false, false, false), "player refused unless commanded");
        check(!ActionLogic.allowedTarget(false, false, false, true, false, true, true), "never the body itself");
        check(!ActionLogic.allowedTarget(false, true, false, false, true, true, false), "villager refused even when commanded");
        check(ActionLogic.allowedTarget(false, true, false, false, false, true, false), "zombie ok when commanded");
        check(!ActionLogic.allowedTarget(false, false, false, false, false, true, false), "commanded does not widen the mob kinds");
        check(!ActionLogic.allowedTarget(true, false, true, false, false, true, false), "tamed refused even when commanded");
        // what a commanded player target ends with
        check(ActionLogic.refusal(false, false, false, true, false, true, false, true) == null, "hurtable player fought");
        check("invulnerable".equals(ActionLogic.refusal(false, false, false, true, false, true, false, false)),
                "creative, spectator or invulnerable player ends invulnerable");
        check("not_allowed".equals(ActionLogic.refusal(false, false, false, true, false, false, false, true)), "player not commanded");
        check("not_allowed".equals(ActionLogic.refusal(false, false, false, true, false, true, true, true)), "self");
        check(ActionLogic.refusal(true, false, false, false, false, false, false, false) == null, "hurtable is only a player's question");
        check(ActionLogic.hurtable(false, false, false) && !ActionLogic.hurtable(true, false, false)
                && !ActionLogic.hurtable(false, true, false) && !ActionLogic.hurtable(false, false, true), "hurtable");
        check(!ActionLogic.shouldSwing(0.5f) && ActionLogic.shouldSwing(1f), "cooldown");
        check(ActionLogic.bestFood(Map.of("bread", 5)).equals("bread") && ActionLogic.bestFood(Map.of()) == null, "food");
        var inv = List.of(new ActionLogic.Slot(0, "a", 1, true), new ActionLogic.Slot(3, "log", 64, false),
                new ActionLogic.Slot(5, "beef", 2, true), new ActionLogic.Slot(9, "dirt", 3, false));
        check(ActionLogic.defaultDeposit(inv).size() == 2, "deposit skips tools, food, hotbar head");
        var have = List.of(new ActionLogic.Stack("log", 64), new ActionLogic.Stack("log", 10));
        check(ActionLogic.firstMissing(List.of(new ActionLogic.Stack("log", 74)), have) == null, "enough");
        check("log".equals(ActionLogic.firstMissing(List.of(new ActionLogic.Stack("log", 75)), have)), "missing");
        dropTakesTheSmallestStacksFirst();
        spendingTakesTheSmallestStackFirst();
        chooseCraftItemsChecks();
        System.out.println("ActionLogicTest ok");
    }

    private static void chooseCraftItemsChecks() {
        var planks = Set.of("minecraft:oak_planks", "minecraft:birch_planks");
        // Exact budget blocks birch even though birch is held
        var chosen = ActionLogic.chooseCraftItems(
                List.of(planks, planks),
                Map.of("minecraft:oak_planks", 2),
                Map.of("minecraft:birch_planks", 5, "minecraft:oak_planks", 4));
        check(List.of("minecraft:oak_planks", "minecraft:oak_planks").equals(chosen), "uses oak budget only: " + chosen);

        // Constrained slot must get its unique item before wide tag slot takes it
        var constrained = ActionLogic.chooseCraftItems(
                List.of(planks, Set.of("minecraft:oak_planks")),
                Map.of("minecraft:oak_planks", 1, "minecraft:birch_planks", 1),
                Map.of("minecraft:oak_planks", 1, "minecraft:birch_planks", 5));
        check(List.of("minecraft:birch_planks", "minecraft:oak_planks").equals(constrained), "MRV assigns narrow slot first: " + constrained);

        // Budget exhausted or inventory short returns null
        check(ActionLogic.chooseCraftItems(
                List.of(planks, planks),
                Map.of("minecraft:oak_planks", 1),
                Map.of("minecraft:oak_planks", 4, "minecraft:birch_planks", 4)) == null, "short budget returns null");
        check(ActionLogic.chooseCraftItems(
                List.of(planks, planks),
                Map.of("minecraft:oak_planks", 2),
                Map.of("minecraft:oak_planks", 1, "minecraft:birch_planks", 4)) == null, "short held returns null");
        check(ActionLogic.chooseCraftItems(List.of(), Map.of("minecraft:oak_planks", 1), Map.of()).isEmpty(), "empty slots");
    }

    private static void spendingTakesTheSmallestStackFirst() {
        // battery 20261206T213834Z, full_inventory (run 20261206T222652436459Z): 34 stacks of dirt and one free slot;
        // a stray dirt picked up took the free slot, the walk then placed from a full stack, and 63 + 1 held the
        // two slots 64 needs. The cobblestone had no room and the job ended inventory_full.
        var held = new java.util.ArrayList<ActionLogic.Stack>();
        held.add(new ActionLogic.Stack("minecraft:stone_pickaxe", 1));
        for (int i = 1; i < 35; i++) held.add(new ActionLogic.Stack(DIRT, 64));
        held.add(new ActionLogic.Stack(DIRT, 1));
        check(ActionLogic.spendSlot(held, DIRT) == 35, "the stray single is placed first, so its slot comes free");

        // a tie: the hotbar stack, which needs no swap
        check(ActionLogic.spendSlot(slots(DIRT, 64, DIRT, 16, AIR, 0, DIRT, 64, DIRT, 64, DIRT, 64, DIRT, 64, DIRT, 64,
                DIRT, 64, DIRT, 64, DIRT, 16), DIRT) == 1, "equal stacks: the hotbar's");
        check(ActionLogic.spendSlot(slots(COBBLE, 3, DIRT, 64, DIRT, 40), DIRT) == 2, "another item's smaller stack is not it");
        check(ActionLogic.spendSlot(slots(COBBLE, 3, AIR, 0), DIRT) == -1, "none held");

        // a creative player takes what it needs from the creative menu into a hotbar slot
        check(ActionLogic.creativeSlot(slots(COBBLE, 64, AIR, 0, DIRT, 1), 0) == 1, "the first empty hotbar slot");
        var sword = "minecraft:netherite_sword";
        check(ActionLogic.creativeSlot(slots(sword, 1, COBBLE, 64, DIRT, 64, DIRT, 64, DIRT, 64, DIRT, 64, DIRT, 64,
                DIRT, 64, DIRT, 64), 0) == 1, "a full hotbar: a block stack, never the sword in hand");
        check(ActionLogic.creativeSlot(slots(sword, 1, sword, 1, sword, 1, sword, 1, sword, 1, sword, 1, sword, 1,
                sword, 1, sword, 1), 4) == 4, "nothing but single items: the slot in hand");
    }

    private static final String DIRT = "minecraft:dirt", COBBLE = "minecraft:cobblestone", AIR = "minecraft:air";

    private static List<ActionLogic.Stack> slots(Object... itemCount) {
        var out = new java.util.ArrayList<ActionLogic.Stack>();
        for (int i = 0; i < itemCount.length; i += 2) out.add(new ActionLogic.Stack((String) itemCount[i], (Integer) itemCount[i + 1]));
        return out;
    }

    private static ActionLogic.Take take(int slot, int count) { return new ActionLogic.Take(slot, count); }

    private static void dropTakesTheSmallestStacksFirst() {
        // live run 20261201T154922712741Z, full_inventory: 34 stacks of 64 dirt, 8 dug into the last slot, the job
        // throws the 8 to free that slot; the op took them from the first full stack and no slot came free.
        var full = new java.util.ArrayList<ActionLogic.Stack>();
        for (int i = 0; i < 35; i++) full.add(new ActionLogic.Stack(DIRT, 64));
        full.set(34, new ActionLogic.Stack(DIRT, 8));
        full.add(new ActionLogic.Stack(AIR, 0));
        var plan = ActionLogic.dropPlan(full, Map.of(DIRT, 8));
        check(plan.equals(List.of(take(34, 8))), "a surplus equal to a partial stack empties that slot: " + plan);

        // more than the smallest stack: that one whole, the rest from the next smallest
        plan = ActionLogic.dropPlan(slots(DIRT, 64, DIRT, 40, AIR, 0, DIRT, 8, DIRT, 64), Map.of(DIRT, 20));
        check(plan.equals(List.of(take(3, 8), take(1, 12))), "whole smallest stack, then part of the next: " + plan);

        // whole stacks while they fit: 3 + 5 empties two slots
        plan = ActionLogic.dropPlan(slots(DIRT, 64, DIRT, 5, DIRT, 3), Map.of(DIRT, 8));
        check(plan.equals(List.of(take(2, 3), take(1, 5))), "every small stack that fits goes whole: " + plan);

        // several items: each from its own smallest stacks, other items untouched
        plan = ActionLogic.dropPlan(slots(DIRT, 64, COBBLE, 64, DIRT, 10, COBBLE, 2, "minecraft:stone_pickaxe", 1),
                new java.util.TreeMap<>(Map.of(DIRT, 10, COBBLE, 30)));
        check(plan.equals(List.of(take(3, 2), take(1, 28), take(2, 10))), "several items: " + plan);

        // equal stacks: the main inventory (9..35) gives before the hotbar (0..8)
        var tie = new java.util.ArrayList<ActionLogic.Stack>();
        for (int i = 0; i < 36; i++) tie.add(new ActionLogic.Stack(AIR, 0));
        tie.set(0, new ActionLogic.Stack(DIRT, 64));
        tie.set(4, new ActionLogic.Stack(DIRT, 16));
        tie.set(20, new ActionLogic.Stack(DIRT, 16));
        tie.set(30, new ActionLogic.Stack(DIRT, 64));
        plan = ActionLogic.dropPlan(tie, Map.of(DIRT, 16));
        check(plan.equals(List.of(take(20, 16))), "a tie keeps the hotbar stack: " + plan);
        plan = ActionLogic.dropPlan(tie, Map.of(DIRT, 40));
        check(plan.equals(List.of(take(20, 16), take(4, 16), take(30, 8))), "tie order, then the backpack's full stack: " + plan);

        // the whole of an item: every slot of it, nothing of anything else
        plan = ActionLogic.dropPlan(slots(DIRT, 64, COBBLE, 1, DIRT, 64), Map.of(DIRT, 128));
        check(plan.equals(List.of(take(2, 64), take(0, 64))), "all of it: " + plan);
        // too few: no plan is made from what is missing (the op fails missing_item before it plans)
        check(ActionLogic.dropPlan(slots(DIRT, 5), Map.of(DIRT, 6)).equals(List.of(take(0, 5))), "takes what there is");
    }
}
