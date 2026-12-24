package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.item.ItemKey;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.phys.BlockHitResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** container op: deposit / withdraw / peek through legal menu clicks, in a chest, barrel, shulker box, hopper, dispenser or dropper. */
final class BodyContainer {
    private BodyContainer() {}

    private static final int PLAYER_SLOTS = 36; // the last 36 menu slots are the player's inventory

    /**
     * Runs the op; {@code eyes} is told what the box holds once it was opened, whether the op then succeeded or not (a
     * partial move stays moved), and that there is no box when there is none. It hears nothing of a hopper, dispenser or
     * dropper: what is in them is at work, and nobody's stock.
     */
    static Map<String, Object> run(ServerPlayer player, JsonObject request, ServerCrews.Eyes eyes) {
        BlockPos pos = BodyBuild.pos(request);
        String action = request.has("action") ? request.get("action").getAsString() : "";
        if (!List.of("deposit", "withdraw", "peek").contains(action)) throw new BodyActions.Fail("invalid_action");
        var level = player.level();
        var entity = level.getBlockEntity(pos);
        var cell = new com.vulpine.mcb.core.world.Cell(pos.getX(), pos.getY(), pos.getZ());
        boolean storage = entity instanceof ChestBlockEntity || entity instanceof BarrelBlockEntity || entity instanceof ShulkerBoxBlockEntity;
        if (!storage && !(entity instanceof DispenserBlockEntity || entity instanceof HopperBlockEntity)) {
            eyes.gone(cell);
            throw new BodyActions.Fail("not_a_container");
        }
        var requested = requested(request);
        BodyBuild.checkPermission(player, pos);
        StrikeSlot.unholdScaffold(player);
        var hit = BodyBuild.nearestHit(player, pos); // out_of_reach / no_line_of_sight
        open(player, pos, hit);
        var menu = player.containerMenu;
        var moved = new ArrayList<Map<String, Object>>();
        int boxSlots = menu.slots.size() - PLAYER_SLOTS;
        try {
            if (action.equals("deposit")) {
                if (requested == null) requested = defaultDeposit(player, menu, boxSlots);
                for (var stack : requested) moved.add(transfer(player, menu, boxSlots, stack, true));
            } else if (action.equals("withdraw")) {
                if (requested == null) throw new BodyActions.Fail("missing_item");
                for (var stack : requested) moved.add(transfer(player, menu, boxSlots, stack, false));
            }
            var out = new LinkedHashMap<String, Object>();
            out.put("pos", List.of(pos.getX(), pos.getY(), pos.getZ()));
            out.put("moved", moved.stream().filter(m -> (int) m.get("count") > 0).toList());
            out.put("contents", contents(player, menu, boxSlots));
            return out;
        } finally {
            try { if (storage) eyes.saw(cell, ServerCrews.totals(contents(player, menu, boxSlots))); }
            finally { player.closeContainer(); }
        }
    }

    /** Opens the block's menu as a use of it with nothing in mind does; cannot_open when it shows none. */
    static void open(ServerPlayer player, BlockPos pos, BlockHitResult hit) {
        boolean sneaking = player.isShiftKeyDown();
        player.setShiftKeyDown(false);
        try {
            player.level().getBlockState(pos).useWithoutItem(player.level(), player, hit);
        } finally { player.setShiftKeyDown(sneaking); }
        if (player.containerMenu == player.inventoryMenu) throw new BodyActions.Fail("cannot_open");
    }

    static List<ActionLogic.Stack> requested(JsonObject request) {
        if (!request.has("items")) return null;
        var out = new ArrayList<ActionLogic.Stack>();
        for (var element : request.getAsJsonArray("items")) {
            var entry = element.getAsJsonObject();
            String item = entry.get("item").getAsString();
            int count = entry.get("count").getAsInt();
            if (!BodyActions.known(item)) throw new BodyActions.Fail("unknown_item");
            if (count < 1 || count > 2304) throw new BodyActions.Fail("invalid_count");
            out.add(new ActionLogic.Stack(item, count));
        }
        return out;
    }

    private static String itemId(ItemStack stack) { return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(); }

    /** Everything except tools, food and the first hotbar slots, as whole-inventory totals. */
    private static List<ActionLogic.Stack> defaultDeposit(ServerPlayer player, AbstractContainerMenu menu, int boxSlots) {
        var slots = new ArrayList<ActionLogic.Slot>();
        var inv = player.getInventory();
        for (int i = 0; i < PLAYER_SLOTS; i++) {
            var s = inv.getItem(i);
            if (s.isEmpty()) continue;
            boolean keep = s.isDamageableItem() || s.has(DataComponents.FOOD) || s.has(DataComponents.TOOL);
            slots.add(new ActionLogic.Slot(i, itemId(s), s.getCount(), keep));
        }
        var out = new ArrayList<ActionLogic.Stack>();
        for (var e : ActionLogic.totals(ActionLogic.defaultDeposit(slots).stream()
                .map(s -> new ActionLogic.Stack(s.item(), s.count())).toList()).entrySet())
            out.add(new ActionLogic.Stack(e.getKey(), e.getValue()));
        return out;
    }

    /** How many the slots hold of what an {@link ItemKey} asks for: any stack of a plain id, only its own of an exact one. */
    private static int total(ServerPlayer player, AbstractContainerMenu menu, int from, int to, String item) {
        int n = 0;
        for (int i = from; i < to; i++) {
            var s = menu.getSlot(i).getItem();
            if (!s.isEmpty() && ItemKey.serves(ItemKeys.key(s, player.registryAccess()), item)) n += s.getCount();
        }
        return n;
    }

    /** The slots that serve {@code item}, those that hold exactly it first. */
    private static List<Integer> sources(ServerPlayer player, AbstractContainerMenu menu, int from, int to, String item) {
        var own = new ArrayList<Integer>();
        var others = new ArrayList<Integer>();
        for (int i = from; i < to; i++) {
            var s = menu.getSlot(i).getItem();
            if (s.isEmpty()) continue;
            String key = ItemKeys.key(s, player.registryAccess());
            if (key.equals(item)) own.add(i);
            else if (ItemKey.serves(key, item)) others.add(i);
        }
        own.addAll(others);
        return own;
    }

    /** Moves up to stack.count of an item between the box and the player's slots; fails when it cannot all move. */
    private static Map<String, Object> transfer(ServerPlayer player, AbstractContainerMenu menu, int boxSlots,
                                                ActionLogic.Stack stack, boolean deposit) {
        int total = menu.slots.size();
        int fromLo = deposit ? boxSlots : 0, fromHi = deposit ? total : boxSlots;
        int toLo = deposit ? 0 : boxSlots, toHi = deposit ? boxSlots : total;
        if (total(player, menu, fromLo, fromHi, stack.item()) < stack.count()) throw new BodyActions.Fail("missing_item");
        int before = total(player, menu, toLo, toHi, stack.item());
        int remaining = stack.count();
        for (int i : sources(player, menu, fromLo, fromHi, stack.item())) {
            if (remaining <= 0) break;
            var source = menu.getSlot(i).getItem();
            int take = Math.min(remaining, source.getCount());
            if (take == source.getCount()) {
                menu.clicked(i, 0, ContainerInput.QUICK_MOVE, player);
            } else {
                menu.clicked(i, 0, ContainerInput.PICKUP, player);
                for (int k = 0; k < take; k++) {
                    int target = targetSlot(menu, toLo, toHi, menu.getCarried());
                    if (target < 0) break;
                    menu.clicked(target, 1, ContainerInput.PICKUP, player); // one item
                }
                menu.clicked(i, 0, ContainerInput.PICKUP, player); // the rest goes back
                if (!menu.getCarried().isEmpty()) throw new BodyActions.Fail("could_not_return_stack");
            }
            int arrived = total(player, menu, toLo, toHi, stack.item()) - before;
            remaining = stack.count() - arrived;
        }
        int arrived = total(player, menu, toLo, toHi, stack.item()) - before;
        if (arrived < stack.count()) {
            if (arrived > 0) { /* partial moves stay moved; the failure reports the shortfall */ }
            throw new BodyActions.Fail(deposit ? "container_full" : "inventory_full");
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("item", stack.item());
        out.put("count", arrived);
        return out;
    }

    private static int targetSlot(AbstractContainerMenu menu, int lo, int hi, ItemStack carried) {
        int empty = -1;
        for (int i = lo; i < hi; i++) {
            var s = menu.getSlot(i).getItem();
            if (!menu.getSlot(i).mayPlace(carried)) continue;
            if (s.isEmpty()) { if (empty < 0) empty = i; }
            else if (ItemStack.isSameItemSameComponents(s, carried) && s.getCount() < s.getMaxStackSize()) return i;
        }
        return empty;
    }

    private static List<Map<String, Object>> contents(ServerPlayer player, AbstractContainerMenu menu, int boxSlots) {
        var out = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < boxSlots; i++) {
            var s = menu.getSlot(i).getItem();
            if (s.isEmpty()) continue;
            var entry = new LinkedHashMap<String, Object>();
            entry.put("slot", i);
            entry.put("item", itemId(s));
            entry.put("count", s.getCount());
            String data = ItemKeys.data(s, player.registryAccess());
            if (!data.isEmpty()) entry.put("data", data);
            out.add(entry);
        }
        return out;
    }
}
