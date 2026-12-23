package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.item.SlotItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.SelectableSlotContainer;
import net.minecraft.world.level.block.ShelfBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.LecternBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * fill op: brings single slots of any block that holds items to what is asked, as a player does. A block with a menu
 * (chest, hopper, furnace, brewing stand...) through its clicks; a shelf, lectern, jukebox or decorated pot by using the
 * item on it. What does not belong in a slot comes out first, what a slot holds beyond the ask stays. A slot that cannot
 * be filled does not keep the others from it: the reply always says what is in the block now, and the first reason why not.
 */
final class BodyFill {
    private BodyFill() {}

    private static final int PLAYER_SLOTS = 36; // the last 36 menu slots are the player's inventory
    /** Points tried across a shelf's front, each way: every slot of a 3 x 2 front has several. */
    private static final int GRID = 12;

    /** Some slot could not be filled; what the block holds goes with the reason. */
    static final class Partly extends BodyActions.Fail {
        final List<Map<String, Object>> inside;

        Partly(String reason, List<Map<String, Object>> inside) {
            super(reason);
            this.inside = inside;
        }
    }

    static Map<String, Object> run(ServerPlayer player, JsonObject request) {
        BlockPos pos = BodyBuild.pos(request);
        var entity = player.level().getBlockEntity(pos);
        var slots = slots(request);
        int size = size(entity);
        if (size == 0 || slots.stream().anyMatch(s -> s.slot() >= size)) throw new BodyActions.Fail("not_a_container");
        BodyBuild.checkArenaUse(player, pos);
        BodyBuild.checkPermission(player, pos);
        StrikeSlot.unholdScaffold(player);
        var hit = BodyBuild.nearestHit(player, pos); // out_of_reach / no_line_of_sight
        String why = byHand(player, pos, entity) ? use(player, pos, entity, slots, hit) : click(player, pos, entity, slots, hit);
        var inside = inside(player, entity);
        if (why != null) throw new Partly(why, inside);
        var out = new LinkedHashMap<String, Object>();
        out.put("pos", List.of(pos.getX(), pos.getY(), pos.getZ()));
        out.put("inside", inside);
        return out;
    }

    /** The {@code slots} of a request: {@code [{slot, item, count}]}; none is a look. */
    static List<SlotItem> slots(JsonObject request) {
        var out = new ArrayList<SlotItem>();
        if (!request.has("slots")) return out;
        for (var element : request.getAsJsonArray("slots")) {
            var entry = element.getAsJsonObject();
            int slot = entry.get("slot").getAsInt(), count = entry.get("count").getAsInt();
            if (slot < 0) throw new BodyActions.Fail("bad_slot");
            if (count < 1 || count > 99) throw new BodyActions.Fail("invalid_count");
            out.add(new SlotItem(slot, entry.get("item").getAsString(), count));
        }
        return out;
    }

    private static int size(BlockEntity entity) {
        if (entity instanceof LecternBlockEntity) return 1;
        return entity instanceof Container box ? box.getContainerSize() : 0;
    }

    private static ItemStack at(BlockEntity entity, int slot) {
        return entity instanceof LecternBlockEntity lectern ? lectern.getBook() : ((Container) entity).getItem(slot);
    }

    private static List<Map<String, Object>> inside(ServerPlayer player, BlockEntity entity) {
        var out = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < size(entity); i++) {
            var s = at(entity, i);
            if (s.isEmpty()) continue;
            var row = new LinkedHashMap<String, Object>();
            row.put("slot", i);
            row.put("item", ItemKeys.id(s));
            row.put("count", s.getCount());
            String data = ItemKeys.data(s, player.registryAccess());
            if (!data.isEmpty()) row.put("data", data);
            out.add(row);
        }
        return out;
    }

    private static boolean serves(ServerPlayer player, ItemStack stack, String key) {
        return !stack.isEmpty() && ItemKey.serves(ItemKeys.key(stack, player.registryAccess()), key);
    }

    // ---- blocks with a menu

    private static String click(ServerPlayer player, BlockPos pos, BlockEntity entity, List<SlotItem> slots, BlockHitResult hit) {
        BodyContainer.open(player, pos, hit); // cannot_open
        try {
            var menu = player.containerMenu;
            String why = null;
            for (var s : slots) {
                int i = menuSlot(player, menu, pos, entity, s.slot());
                String no = i < 0 ? "not_a_container" : fill(player, menu, i, s);
                if (why == null) why = no;
            }
            return why;
        } finally { player.closeContainer(); }
    }

    /** The menu's slot for slot {@code own} of this block: a double chest shows its right half first, then its left. */
    private static int menuSlot(ServerPlayer player, AbstractContainerMenu menu, BlockPos pos, BlockEntity entity, int own) {
        var state = player.level().getBlockState(pos);
        for (int i = 0; i < menu.slots.size(); i++) {
            var slot = menu.getSlot(i);
            boolean both = slot.container instanceof CompoundContainer;
            if (!both && slot.container != entity) continue;
            boolean second = both && state.hasProperty(ChestBlock.TYPE) && state.getValue(ChestBlock.TYPE) == ChestType.LEFT;
            if (slot.getContainerSlot() == own + (second ? size(entity) : 0)) return i;
        }
        return -1;
    }

    private static String fill(ServerPlayer player, AbstractContainerMenu menu, int target, SlotItem asked) {
        var slot = menu.getSlot(target);
        boolean belongs = serves(player, slot.getItem(), asked.key());
        int lacks = asked.count() - (belongs ? slot.getItem().getCount() : 0);
        if (lacks <= 0) return null;
        boolean free = player.isCreative();
        if (!free && held(player, menu, asked.key()) < lacks) return "missing_item";
        if (!belongs && slot.hasItem()) {
            menu.clicked(target, 0, ContainerInput.QUICK_MOVE, player);
            if (slot.hasItem()) return "inventory_full";
        }
        if (free) {
            // off the creative palette, on the cursor
            menu.setCarried(slot.hasItem() ? slot.getItem().copyWithCount(lacks) : ItemKeys.stack(asked.key(), lacks, player.registryAccess()));
            menu.clicked(target, 0, ContainerInput.PICKUP, player);
            boolean in = menu.getCarried().isEmpty();
            menu.setCarried(ItemStack.EMPTY);
            return in ? null : "slot_refused";
        }
        for (int i = menu.slots.size() - PLAYER_SLOTS; i < menu.slots.size() && lacks > 0; i++) {
            var source = menu.getSlot(i).getItem();
            if (!serves(player, source, asked.key())) continue;
            // on a stack of another kind a click would swap the two
            if (slot.hasItem() && !ItemStack.isSameItemSameComponents(slot.getItem(), source)) continue;
            if (!slot.mayPlace(source)) return "slot_refused";
            int before = slot.getItem().getCount(), n = Math.min(lacks, source.getCount());
            boolean whole = n == source.getCount();
            menu.clicked(i, 0, ContainerInput.PICKUP, player);
            if (whole) menu.clicked(target, 0, ContainerInput.PICKUP, player);
            else for (int k = 0; k < n; k++) menu.clicked(target, 1, ContainerInput.PICKUP, player); // one item
            if (!menu.getCarried().isEmpty()) menu.clicked(i, 0, ContainerInput.PICKUP, player); // the rest goes back
            if (!menu.getCarried().isEmpty()) return "could_not_return_stack";
            int put = slot.getItem().getCount() - before;
            if (put <= 0) return "slot_refused";
            lacks -= put;
        }
        return lacks > 0 ? "missing_item" : null;
    }

    private static int held(ServerPlayer player, AbstractContainerMenu menu, String key) {
        int n = 0;
        for (int i = menu.slots.size() - PLAYER_SLOTS; i < menu.slots.size(); i++) {
            var s = menu.getSlot(i).getItem();
            if (serves(player, s, key)) n += s.getCount();
        }
        return n;
    }

    // ---- blocks an item is used on

    private static boolean byHand(ServerPlayer player, BlockPos pos, BlockEntity entity) {
        // a lectern has a menu only to read what lies on it
        return entity instanceof LecternBlockEntity
                || player.level().getBlockState(pos).getMenuProvider(player.level(), pos) == null;
    }

    private static String use(ServerPlayer player, BlockPos pos, BlockEntity entity, List<SlotItem> slots, BlockHitResult any) {
        String why = null;
        for (var s : slots) {
            String no;
            try {
                var hit = player.level().getBlockState(pos).getBlock() instanceof SelectableSlotContainer front
                        ? front(player, pos, front, s.slot()) : any;
                no = put(player, pos, entity, s, hit);
            } catch (BodyActions.Fail fail) { no = fail.getMessage(); }
            if (why == null) why = no;
        }
        return why;
    }

    private static String put(ServerPlayer player, BlockPos pos, BlockEntity entity, SlotItem asked, BlockHitResult hit) {
        boolean swaps = player.level().getBlockState(pos).getBlock() instanceof ShelfBlock;
        boolean belongs = serves(player, at(entity, asked.slot()), asked.key());
        int has = belongs ? at(entity, asked.slot()).getCount() : 0;
        if (has >= asked.count()) return null;
        if (swaps) {
            hand(player, asked.key(), asked.count()); // the whole stack changes places with what lies there
            click(player, hit);
        } else {
            if (!player.isCreative() && carried(player, asked.key()) < asked.count() - has) return "missing_item";
            if (!belongs && !at(entity, asked.slot()).isEmpty()) {
                if (entity instanceof LecternBlockEntity) return "slot_taken"; // only its menu gives the book back
                player.level().getBlockState(pos).useWithoutItem(player.level(), player, hit);
                if (!at(entity, asked.slot()).isEmpty()) return "slot_taken"; // a pot gives nothing back
            }
            for (; has < asked.count(); has++) {
                hand(player, asked.key(), 0);
                click(player, hit);
                if (at(entity, asked.slot()).getCount() <= has) return "slot_refused";
            }
        }
        var now = at(entity, asked.slot());
        return serves(player, now, asked.key()) && now.getCount() >= asked.count() ? null : "slot_refused";
    }

    private static void click(ServerPlayer player, BlockHitResult hit) {
        Vec3 eye = player.getEyePosition(), at = hit.getLocation();
        BodyBuild.aim(player, (float) Math.toDegrees(Math.atan2(-(at.x - eye.x), at.z - eye.z)),
                PlacementLogic.pitchTo(at.x - eye.x, at.y - eye.y, at.z - eye.z));
        player.gameMode.useItemOn(player, player.level(), player.getItemInHand(InteractionHand.MAIN_HAND), InteractionHand.MAIN_HAND, hit);
        if (player.containerMenu != player.inventoryMenu) player.closeContainer();
    }

    private static int carried(ServerPlayer player, String key) {
        int n = 0;
        for (int i = 0; i < PLAYER_SLOTS; i++) {
            var s = player.getInventory().getItem(i);
            if (serves(player, s, key)) n += s.getCount();
        }
        return n;
    }

    /** Holds the item; {@code exactly} that many of it in the hand when above 0, the rest elsewhere in the bag. */
    private static void hand(ServerPlayer player, String key, int exactly) {
        var bag = player.getInventory();
        if (player.isCreative()) {
            int to = bag.getSelectedSlot();
            for (int i = 0; i < 9; i++) if (bag.getItem(i).isEmpty()) { to = i; break; }
            bag.setItem(to, ItemKeys.stack(key, Math.max(1, exactly), player.registryAccess()));
            bag.setSelectedSlot(to);
            return;
        }
        if (exactly > 0 && carried(player, key) < exactly) throw new BodyActions.Fail("missing_item");
        BodyBuild.selectItem(player, key); // missing_item
        if (exactly == 0) return;
        var held = player.getItemInHand(InteractionHand.MAIN_HAND);
        if (held.getCount() > exactly) {
            int empty = -1;
            for (int i = 0; i < PLAYER_SLOTS && empty < 0; i++) if (bag.getItem(i).isEmpty()) empty = i;
            if (empty < 0) throw new BodyActions.Fail("inventory_full");
            bag.setItem(empty, held.split(held.getCount() - exactly));
        }
        for (int i = 0; i < PLAYER_SLOTS && held.getCount() < exactly; i++) {
            var other = bag.getItem(i);
            if (i == bag.getSelectedSlot() || !ItemStack.isSameItemSameComponents(other, held)) continue;
            int n = Math.min(other.getCount(), exactly - held.getCount());
            other.shrink(n);
            held.grow(n);
        }
        if (held.getCount() != exactly) throw new BodyActions.Fail("missing_item");
    }

    /** The visible point of a shelf's front that is this slot by the game's own reckoning. */
    private static BlockHitResult front(ServerPlayer player, BlockPos pos, SelectableSlotContainer shelf, int slot) {
        var level = player.level();
        Direction face = level.getBlockState(pos).getValue(BlockStateProperties.HORIZONTAL_FACING);
        Vec3 eye = player.getEyePosition();
        boolean reached = false;
        for (int u = 0; u < GRID; u++) for (int v = 0; v < GRID; v++) {
            double across = (u + 0.5) / GRID, up = (v + 0.5) / GRID;
            var plane = level.getBlockState(pos).getShape(level, pos);
            double depth = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? plane.max(face.getAxis()) : plane.min(face.getAxis());
            var point = face.getAxis() == Direction.Axis.X ? new Vec3(pos.getX() + depth, pos.getY() + up, pos.getZ() + across)
                    : new Vec3(pos.getX() + across, pos.getY() + up, pos.getZ() + depth);
            if (eye.distanceTo(point) > player.blockInteractionRange()) continue;
            reached = true;
            var beyond = point.add(point.subtract(eye).normalize().scale(0.05));
            var hit = level.clip(new ClipContext(eye, beyond, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(pos)) continue;
            var at = shelf.getHitSlot(hit, face);
            if (at.isPresent() && at.getAsInt() == slot) return hit;
        }
        throw new BodyActions.Fail(reached ? "no_line_of_sight" : "out_of_reach");
    }
}
