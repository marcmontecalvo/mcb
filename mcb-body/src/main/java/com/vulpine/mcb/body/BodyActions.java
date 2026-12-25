package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.item.ItemKey;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.BlastFurnaceMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.RecipeBookMenu;
import net.minecraft.world.inventory.SmokerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Legal player actions through menus: craft, furnace load/collect/peek, equip. Nothing here creates an
 * item; stacks only move by the same menu clicks and recipe placement a real player's client triggers.
 * Everything runs synchronously on the server thread (open, act, close within one call).
 */
final class BodyActions {
    private BodyActions() {}

    /** A refused action; the message is the reason code reported in the *_failed event. */
    static class Fail extends RuntimeException {
        Fail(String reason) { super(reason); }
    }

    private static final int MAX_CRAFTS = 256;
    private static final int PLAYER_SLOTS_FIRST = 3, PLAYER_SLOTS_LAST = 38; // furnace menu: 27 inventory + 9 hotbar

    // ---- craft
    static Map<String, Object> craft(MinecraftServer server, ServerPlayer player, JsonObject request) {
        String recipeId = request.get("recipe").getAsString();
        int times = request.get("times").getAsInt();
        if (times < 1 || times > MAX_CRAFTS) throw new Fail("invalid_times");
        var id = Identifier.tryParse(recipeId);
        var holder = id == null ? java.util.Optional.<net.minecraft.world.item.crafting.RecipeHolder<?>>empty()
                : server.getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE, id));
        if (holder.isEmpty() || !(holder.get().value() instanceof CraftingRecipe recipe)) throw new Fail("unknown_recipe");
        boolean small = recipe instanceof ShapedRecipe shaped ? shaped.getWidth() <= 2 && shaped.getHeight() <= 2
                : recipe instanceof ShapelessRecipe && recipe.placementInfo().ingredients().size() <= 4;
        RecipeBookMenu menu;
        if (small) {
            menu = player.inventoryMenu;
        } else {
            if (!request.has("table")) throw new Fail("no_table");
            var pos = pos(request.getAsJsonArray("table"));
            if (!player.level().getBlockState(pos).is(Blocks.CRAFTING_TABLE)) throw new Fail("no_table");
            if (!player.isWithinBlockInteractionRange(pos, 0)) throw new Fail("out_of_reach");
            open(player, pos);
            if (!(player.containerMenu instanceof CraftingMenu table)) throw new Fail("no_table");
            menu = table;
        }
        Map<String, Integer> remainingUses = new LinkedHashMap<>(parseUses(request));
        int crafted = 0, items = 0;
        String stop = "times_done";
        try {
            var grid = (net.minecraft.world.inventory.AbstractCraftingMenu) menu;
            List<RecipeSlot> recipeSlots = remainingUses.isEmpty() ? List.of() : recipeSlots(grid, recipe);
            for (int i = 0; i < times; i++) {
                List<String> chosen = null;
                if (!recipeSlots.isEmpty()) {
                    if (!clearGrid(player, menu, grid)) { stop = "inventory_full"; break; }
                    chosen = pickCraftItems(player, menu, recipeSlots, remainingUses);
                    if (chosen == null) { stop = "missing_ingredients"; break; }
                    placeChosen(player, menu, recipeSlots, chosen);
                } else if (menu.handlePlacement(false, false, holder.get(), player.level(), player.getInventory())
                        == RecipeBookMenu.PostPlaceAction.PLACE_GHOST_RECIPE) {
                    stop = "missing_ingredients";
                    break;
                }
                var result = grid.getResultSlot();
                if (!result.hasItem()) { stop = "no_result"; break; }
                int produced = result.getItem().getCount();
                menu.clicked(result.index, 0, ContainerInput.QUICK_MOVE, player);
                if (result.hasItem()) { stop = "inventory_full"; break; }
                if (chosen != null) for (String item : chosen) remainingUses.merge(item, -1, Integer::sum);
                crafted++;
                items += produced;
            }
        } finally {
            if (menu == player.inventoryMenu) player.inventoryMenu.removed(player); // grid back to the inventory
            else player.closeContainer();
        }
        if (crafted == 0) throw new Fail(stop);
        var out = new LinkedHashMap<String, Object>();
        out.put("recipe", recipeId);
        out.put("crafted", crafted);
        out.put("crafted_items", items);
        out.put("stopped", stop);
        return out;
    }

    // ---- furnace
    static Map<String, Object> furnace(MinecraftServer server, ServerPlayer player, JsonObject request) {
        var pos = pos(request.getAsJsonArray("pos"));
        String action = request.get("action").getAsString();
        if (!java.util.Set.of("load", "collect", "peek").contains(action)) throw new Fail("invalid_action");
        if (!(player.level().getBlockState(pos).getBlock() instanceof AbstractFurnaceBlock)) throw new Fail("not_a_furnace");
        if (!player.isWithinBlockInteractionRange(pos, 0)) throw new Fail("out_of_reach");
        open(player, pos);
        if (!(player.containerMenu instanceof AbstractFurnaceMenu menu)) throw new Fail("cannot_open");
        var out = new LinkedHashMap<String, Object>();
        try {
            if (action.equals("load")) {
                if (!request.has("input") && !request.has("fuel")) throw new Fail("nothing_to_load");
                if (request.has("input")) {
                    int moved = moveInto(player, menu, AbstractFurnaceMenu.INGREDIENT_SLOT, request.get("input").getAsString(),
                            request.get("count").getAsInt(), stack -> smeltable(server, player, menu, stack), "not_smeltable");
                    out.put("input_moved", moved);
                }
                if (request.has("fuel")) {
                    int moved = moveInto(player, menu, AbstractFurnaceMenu.FUEL_SLOT, request.get("fuel").getAsString(),
                            request.get("fuel_count").getAsInt(), stack -> menu.getSlot(AbstractFurnaceMenu.FUEL_SLOT).mayPlace(stack), "not_fuel");
                    out.put("fuel_moved", moved);
                }
            } else if (action.equals("collect")) {
                var result = menu.getResultSlot();
                int before = result.getItem().getCount();
                String item = result.hasItem() ? itemId(result.getItem()) : "";
                if (before > 0) menu.clicked(AbstractFurnaceMenu.RESULT_SLOT, 0, ContainerInput.QUICK_MOVE, player);
                int collected = before - result.getItem().getCount();
                if (before > 0 && collected == 0) throw new Fail("inventory_full");
                out.put("collected", collected);
                out.put("collected_item", item);
            }
            out.put("furnace", furnaceState(menu));
        } finally { player.closeContainer(); }
        return out;
    }

    private static boolean smeltable(MinecraftServer server, ServerPlayer player, AbstractFurnaceMenu menu, ItemStack stack) {
        var input = new SingleRecipeInput(stack);
        var level = player.level();
        var manager = server.getRecipeManager();
        if (menu instanceof FurnaceMenu) return manager.getRecipeFor(RecipeType.SMELTING, input, level).isPresent();
        if (menu instanceof BlastFurnaceMenu) return manager.getRecipeFor(RecipeType.BLASTING, input, level).isPresent();
        if (menu instanceof SmokerMenu) return manager.getRecipeFor(RecipeType.SMOKING, input, level).isPresent();
        return false;
    }

    private static Map<String, Object> furnaceState(AbstractFurnaceMenu menu) {
        var out = new LinkedHashMap<String, Object>();
        out.put("input", stack(menu.getSlot(AbstractFurnaceMenu.INGREDIENT_SLOT).getItem()));
        out.put("fuel", stack(menu.getSlot(AbstractFurnaceMenu.FUEL_SLOT).getItem()));
        out.put("output", stack(menu.getSlot(AbstractFurnaceMenu.RESULT_SLOT).getItem()));
        out.put("lit", menu.isLit());
        out.put("cook_progress", menu.getBurnProgress());
        return out;
    }

    /**
     * Move up to count of an item from the player's inventory slots of an open menu into one menu slot,
     * by pickup / place / return clicks. Returns how many arrived.
     */
    private static int moveInto(ServerPlayer player, net.minecraft.world.inventory.AbstractContainerMenu menu, int target,
                                String itemId, int count, java.util.function.Predicate<ItemStack> acceptable, String refusal) {
        if (count < 1 || count > 64) throw new Fail("invalid_count");
        if (Identifier.tryParse(itemId) == null) throw new Fail("unknown_item");
        int remaining = count, moved = 0;
        boolean found = false;
        for (int i = PLAYER_SLOTS_FIRST; i <= PLAYER_SLOTS_LAST && remaining > 0; i++) {
            var source = menu.getSlot(i).getItem();
            if (source.isEmpty() || !itemId(source).equals(itemId)) continue;
            found = true;
            if (!acceptable.test(source)) throw new Fail(refusal);
            var held = menu.getSlot(target).getItem();
            if (!held.isEmpty() && !ItemStack.isSameItemSameComponents(held, source)) throw new Fail("slot_occupied");
            int before = held.getCount();
            int take = Math.min(remaining, source.getCount());
            menu.clicked(i, 0, ContainerInput.PICKUP, player); // lift the whole stack
            if (take >= menu.getCarried().getCount()) menu.clicked(target, 0, ContainerInput.PICKUP, player);
            else for (int k = 0; k < take; k++) menu.clicked(target, 1, ContainerInput.PICKUP, player); // one at a time
            if (!menu.getCarried().isEmpty()) menu.clicked(i, 0, ContainerInput.PICKUP, player); // put the rest back
            if (!menu.getCarried().isEmpty()) throw new Fail("could_not_return_stack");
            int arrived = menu.getSlot(target).getItem().getCount() - before;
            if (arrived <= 0) break;
            moved += arrived;
            remaining -= arrived;
        }
        if (!found) throw new Fail("missing_" + (target == AbstractFurnaceMenu.FUEL_SLOT ? "fuel" : "input"));
        return moved;
    }

    // ---- equip
    static Map<String, Object> equip(ServerPlayer player, JsonObject request) {
        String item = request.get("item").getAsString();
        if (!known(item)) throw new Fail("unknown_item");
        var inventory = player.getInventory();
        // The smallest stack: what is placed from it frees its slot soonest (ActionLogic.spendSlot).
        int found = ActionLogic.spendSlot(java.util.stream.IntStream.range(0, 36).mapToObj(inventory::getItem)
                .map(s -> new ActionLogic.Stack(ItemKeys.key(s, player.registryAccess()), s.getCount())).toList(), item);
        if (found < 0 && !player.isCreative()) throw new Fail("missing_item");
        int into = -1;
        // "slot": the hotbar slot to swap into (the caller keeps its tools and fill there).
        if (request.has("slot")) {
            into = request.get("slot").getAsInt();
            if (into < 0 || into > 8) throw new Fail("bad_slot");
        }
        int hotbar;
        if (found >= 0) hotbar = toHotbar(player, found, into);
        else {
            // A creative player takes the item from the creative menu into a hotbar slot.
            hotbar = into >= 0 ? into : ActionLogic.creativeSlot(java.util.stream.IntStream.range(0, 9).mapToObj(inventory::getItem)
                    .map(s -> new ActionLogic.Stack(itemId(s), s.getCount())).toList(), inventory.getSelectedSlot());
            var given = ItemKeys.stack(item, 1, player.registryAccess());
            given.setCount(given.getMaxStackSize());
            inventory.setItem(hotbar, given);
        }
        if (!ItemKey.serves(ItemKeys.key(inventory.getItem(hotbar), player.registryAccess()), item)) throw new Fail("swap_failed");
        inventory.setSelectedSlot(hotbar);
        var out = new LinkedHashMap<String, Object>();
        out.put("item", item);
        out.put("hotbar_slot", hotbar);
        return out;
    }

    /** Throws items out of the inventory toward the middle of a block, as the drop key does; all of them or none. */
    static Map<String, Object> drop(ServerPlayer player, JsonObject request) {
        var pos = BodyBuild.pos(request);
        var requested = BodyContainer.requested(request);
        if (requested == null || requested.isEmpty()) throw new Fail("missing_item");
        var inventory = player.getInventory();
        var wanted = ActionLogic.totals(requested);
        var held = java.util.stream.IntStream.range(0, 36).mapToObj(inventory::getItem).map(s -> new ActionLogic.Stack(ItemKeys.key(s, player.registryAccess()), s.getCount())).toList();
        boolean lacks = ActionLogic.firstMissing(requested, held) != null;
        if (lacks && !player.isCreative()) throw new Fail("missing_item");
        Vec3 eye = player.getEyePosition(), at = Vec3.atCenterOf(pos);
        BodyBuild.aim(player, (float) Math.toDegrees(Math.atan2(-(at.x - eye.x), at.z - eye.z)),
                PlacementLogic.pitchTo(at.x - eye.x, at.y - eye.y, at.z - eye.z));
        // off the creative palette
        if (lacks) wanted.forEach((item, n) -> player.drop(ItemKeys.stack(item, n, player.registryAccess()), true, net.minecraft.util.Prediction.SERVER_ONLY));
        // Smallest stacks first, so a surplus the size of a partial stack frees its slot (20261201T154922712741Z).
        else for (var take : ActionLogic.dropPlan(held, wanted)) {
            var stack = inventory.removeItem(take.slot(), take.count());
            player.drop(stack, true, net.minecraft.util.Prediction.SERVER_ONLY);
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("toward", java.util.List.of(pos.getX(), pos.getY(), pos.getZ()));
        out.put("dropped", wanted);
        return out;
    }

    /**
     * The hotbar slot holding inventory slot {@code found}'s stack: itself when on the hotbar,
     * else swapped up from the main inventory (9..35) into {@code into}, the first empty hotbar
     * slot, or the selected one, as a player does with the number keys over the inventory.
     */
    static int toHotbar(ServerPlayer player, int found, int into) {
        if (found < 9) return found;
        var inventory = player.getInventory();
        int hotbar = into;
        for (int i = 0; i < 9 && hotbar < 0; i++) if (inventory.getItem(i).isEmpty()) hotbar = i;
        if (hotbar < 0) hotbar = inventory.getSelectedSlot();
        if (player.containerMenu != player.inventoryMenu) player.closeContainer();
        // Menu slots: main inventory 9..35 keep their index; the swap button is the hotbar index.
        player.inventoryMenu.clicked(found, hotbar, ContainerInput.SWAP, player);
        return hotbar;
    }

    // ---- helpers
    private static void open(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        level.getBlockState(pos).useWithoutItem(level, player, hit);
    }

    private static BlockPos pos(com.google.gson.JsonArray a) {
        if (a == null || a.size() != 3) throw new Fail("invalid_pos");
        return new BlockPos(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }

    /** The game has the item an {@link ItemKey} names. */
    static boolean known(String key) {
        var id = Identifier.tryParse(ItemKey.id(key));
        return id != null && BuiltInRegistries.ITEM.containsKey(id);
    }

    private static String itemId(ItemStack stack) { return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(); }

    private static Map<String, Object> stack(ItemStack stack) {
        return stack.isEmpty() ? Map.of("item", "none", "count", 0) : Map.of("item", itemId(stack), "count", stack.getCount());
    }

    private record RecipeSlot(net.minecraft.world.inventory.Slot slot,
                              net.minecraft.world.item.crafting.Ingredient ingredient) {}

    private static Map<String, Integer> parseUses(JsonObject request) {
        if (!request.has("uses")) return Map.of();
        var uses = new LinkedHashMap<String, Integer>();
        for (var el : request.getAsJsonArray("uses")) {
            var row = el.getAsJsonObject();
            var id = Identifier.tryParse(row.get("item").getAsString());
            int count = row.get("count").getAsInt();
            if (id == null || count < 0) throw new Fail("invalid_uses");
            if (count > 0) uses.merge(id.toString(), count, Integer::sum);
        }
        return uses;
    }

    private static List<RecipeSlot> recipeSlots(net.minecraft.world.inventory.AbstractCraftingMenu grid,
                                                CraftingRecipe recipe) {
        var inputSlots = grid.getInputGridSlots();
        int gridWidth = grid.getGridWidth();
        var out = new ArrayList<RecipeSlot>();
        if (recipe instanceof ShapedRecipe shaped) {
            int w = shaped.getWidth(), h = shaped.getHeight();
            var ingredients = shaped.getIngredients();
            for (int r = 0; r < h; r++) {
                for (int c = 0; c < w; c++) {
                    var ing = ingredients.get(r * w + c);
                    if (ing.isPresent()) out.add(new RecipeSlot(inputSlots.get(r * gridWidth + c), ing.get()));
                }
            }
        } else if (recipe instanceof ShapelessRecipe && !recipe.placementInfo().isImpossibleToPlace()) {
            var ingredients = recipe.placementInfo().ingredients();
            for (int i = 0; i < ingredients.size(); i++) {
                out.add(new RecipeSlot(inputSlots.get(i), ingredients.get(i)));
            }
        }
        return out;
    }

    private static boolean clearGrid(ServerPlayer player, RecipeBookMenu menu,
                                     net.minecraft.world.inventory.AbstractCraftingMenu grid) {
        for (var slot : grid.getInputGridSlots()) {
            if (!slot.hasItem()) continue;
            menu.clicked(slot.index, 0, ContainerInput.QUICK_MOVE, player);
            if (slot.hasItem()) return false;
        }
        return menu.getCarried().isEmpty();
    }

    private static List<String> pickCraftItems(ServerPlayer player, RecipeBookMenu menu,
                                               List<RecipeSlot> recipeSlots, Map<String, Integer> remainingUses) {
        var held = new LinkedHashMap<String, Integer>();
        var matches = new ArrayList<Set<String>>(recipeSlots.size());
        for (int i = 0; i < recipeSlots.size(); i++) matches.add(new LinkedHashSet<>());
        for (var slot : menu.slots) {
            if (slot.container != player.getInventory() || slot.getContainerSlot() < 0 || slot.getContainerSlot() >= 36) continue;
            var stack = slot.getItem();
            if (stack.isEmpty()) continue;
            String id = itemId(stack);
            held.merge(id, stack.getCount(), Integer::sum);
            for (int i = 0; i < recipeSlots.size(); i++) {
                if (recipeSlots.get(i).ingredient().test(stack)) matches.get(i).add(id);
            }
        }
        return ActionLogic.chooseCraftItems(matches, remainingUses, held);
    }

    private static int smallestPlayerSlot(ServerPlayer player, RecipeBookMenu menu, String item) {
        int best = -1, bestCount = Integer.MAX_VALUE;
        for (var slot : menu.slots) {
            if (slot.container != player.getInventory() || slot.getContainerSlot() < 0 || slot.getContainerSlot() >= 36) continue;
            var stack = slot.getItem();
            if (stack.isEmpty() || !itemId(stack).equals(item)) continue;
            if (stack.getCount() < bestCount) {
                bestCount = stack.getCount();
                best = slot.index;
            }
        }
        return best;
    }

    private static void placeChosen(ServerPlayer player, RecipeBookMenu menu,
                                    List<RecipeSlot> recipeSlots, List<String> chosen) {
        for (int i = 0; i < recipeSlots.size(); i++) {
            int src = smallestPlayerSlot(player, menu, chosen.get(i));
            if (src < 0) throw new Fail("missing_ingredients");
            menu.clicked(src, 0, ContainerInput.PICKUP, player);
            menu.clicked(recipeSlots.get(i).slot().index, 1, ContainerInput.PICKUP, player);
            if (!menu.getCarried().isEmpty()) menu.clicked(src, 0, ContainerInput.PICKUP, player);
            if (!menu.getCarried().isEmpty()) throw new Fail("could_not_return_stack");
        }
    }
}
